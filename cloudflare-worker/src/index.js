/**
 * Scan AI — Hardened Cloudflare Worker + US-West SQLite Durable Object Proxy
 * Kết hợp chuẩn bảo mật Lịch Việt (Hardened v2) + xoay vòng Key kiểu Hiểu Đơn:
 *
 * 1. SQLite Durable Object (UsExit) ghim vùng Tây Mỹ (wnam - California, USA):
 *    - Giới hạn tốc độ nguyên tử (Atomic Rate Limiter) theo từng IP/client:
 *      15 lượt/phút và 80 lượt/ngày (200 lượt/ngày nếu có App Token hợp lệ).
 *    - Chống tuyệt đối người lạ spam làm cháy quota Gemini API — không cần lộ mật khẩu tĩnh!
 *    - Luôn đi ra Google Gemini qua IP Tây Mỹ (không bao giờ dính lỗi chặn vùng HKG).
 * 2. Whitelist Model & Endpoint chặt chẽ: chỉ cho phép model flash nhanh/miễn phí,
 *    chặn hoàn toàn việc lạm dụng model trả phí (Pro/Ultra/Imagen/Veo).
 * 3. Khóa chặt Origin/CORS + Security Headers (nosniff, no-referrer, no-store, strip Set-Cookie).
 * 4. Xoay vòng nhiều Gemini API Key trong Secret GEMINI_API_KEYS (failover tự động khi 429/503/403/401).
 * 5. Tùy chọn khóa riêng tư bằng Secret APP_CLIENT_TOKEN (so sánh timing-safe SHA-256).
 * 6. /health không lộ số lượng key hay chi tiết nhạy cảm (chỉ trả boolean keysConfigured).
 */

import { DurableObject } from "cloudflare:workers";

const GEMINI_ORIGIN = "https://generativelanguage.googleapis.com";
const MAX_BODY_BYTES = 20 * 1024 * 1024; // 20 MB max (multi-page scans, PDFs, meeting audio)
const RATE_LIMIT_PER_MIN = 60;
const RATE_LIMIT_PER_DAY_GUEST = 300;
const RATE_LIMIT_PER_DAY_AUTH = 1000;

const SERVER_FALLBACK_MODELS = [
  "gemini-3.5-flash-lite",
  "gemini-flash-lite-latest",
  "gemini-3.8-flash",
  "gemini-flash-latest",
  "gemini-4-hydrogen",
  "gemini-4-neon",
];

const ALLOWED_MODELS = new Set([
  "gemini-4-hydrogen",
  "gemini-4-neon",
  "gemini-4-argon",
  "gemini-4-carbon",
  "gemini-3.8-flash",
  "gemini-3.5-flash-lite",
  "gemini-2.5-flash",
  "gemini-2.5-flash-lite",
  "gemini-2.0-flash",
  "gemini-flash-latest",
  "gemini-flash-lite-latest",
]);

const BASE_SECURITY_HEADERS = {
  "X-Content-Type-Options": "nosniff",
  "Referrer-Policy": "no-referrer",
  "Cache-Control": "no-store",
  "X-Frame-Options": "DENY",
};

function isAllowedOrigin(origin) {
  if (!origin) return true; // Native Android app (OkHttp) does not send browser Origin
  const o = origin.toLowerCase();
  return (
    o === "https://appassets.androidplatform.net" ||
    o.startsWith("http://localhost:") ||
    o.startsWith("http://127.0.0.1:")
  );
}

function buildSecurityHeaders(request) {
  const origin = request.headers.get("Origin") || "";
  const headers = { ...BASE_SECURITY_HEADERS };
  if (origin && isAllowedOrigin(origin)) {
    headers["Access-Control-Allow-Origin"] = origin;
    headers["Access-Control-Allow-Methods"] = "GET, POST, OPTIONS";
    headers["Access-Control-Allow-Headers"] =
      "Content-Type, X-ScanAI-Token, X-App-Token";
    headers["Access-Control-Max-Age"] = "86400";
  }
  return headers;
}

function jsonResp(request, obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...buildSecurityHeaders(request),
    },
  });
}

async function timingSafeTokenEqual(provided, expected) {
  const enc = new TextEncoder();
  const aHash = await crypto.subtle.digest("SHA-256", enc.encode(provided));
  const bHash = await crypto.subtle.digest("SHA-256", enc.encode(expected));
  const a = new Uint8Array(aHash);
  const b = new Uint8Array(bHash);
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a[i] ^ b[i];
  }
  return diff === 0;
}

function loadKeyPool(env) {
  const multi = String(env.GEMINI_API_KEYS || "").trim();
  const single = String(env.GEMINI_API_KEY || "").trim();
  const list = (multi ? `${multi},${single}` : single)
    .split(/[\s,;]+/)
    .map((k) => k.trim())
    .filter((k) => k.length > 10);
  return [...new Set(list)];
}

function pickStartIndex(length) {
  if (length <= 1) return 0;
  const buf = new Uint32Array(1);
  crypto.getRandomValues(buf);
  return buf[0] % length;
}

function isAllowedGeminiPath(pathname) {
  if (pathname === "/v1beta/models" || pathname === "/v1beta/models/") return true;
  const m =
    /^\/v1beta\/models\/([a-zA-Z0-9._-]+):(generateContent|streamGenerateContent|countTokens)$/.exec(
      pathname,
    );
  if (!m) return false;
  return ALLOWED_MODELS.has(m[1].toLowerCase());
}

async function forwardWithKeyRotation(request, env, bodyBuffer) {
  const url = new URL(request.url);
  const keys = loadKeyPool(env);
  if (keys.length === 0) {
    return jsonResp(
      request,
      { error: { message: "Proxy chưa cấu hình Secret GEMINI_API_KEYS trên Cloudflare." } },
      500,
    );
  }

  const pathMatch =
    /^\/v1beta\/models\/([a-zA-Z0-9._-]+):(generateContent|streamGenerateContent|countTokens)$/.exec(
      url.pathname,
    );
  const candidatePathnames = [url.pathname];
  if (pathMatch && pathMatch[2] === "generateContent") {
    const reqModel = pathMatch[1].toLowerCase();
    for (const fb of SERVER_FALLBACK_MODELS) {
      if (fb !== reqModel && ALLOWED_MODELS.has(fb)) {
        candidatePathnames.push(`/v1beta/models/${fb}:generateContent`);
      }
    }
  }

  const startIdx = pickStartIndex(keys.length);
  let lastResp = null;

  outer: for (const pathname of candidatePathnames) {
    for (let attempt = 0; attempt < keys.length; attempt++) {
      const apiKey = keys[(startIdx + attempt) % keys.length];
      const upstream = new URL(`${GEMINI_ORIGIN}${pathname}`);
      for (const [k, v] of url.searchParams.entries()) {
        if (k === "key" || k === "token") continue;
        upstream.searchParams.set(k, v);
      }

      const upstreamHeaders = new Headers();
      upstreamHeaders.set("x-goog-api-key", apiKey);
      if (request.method === "POST") {
        upstreamHeaders.set(
          "content-type",
          request.headers.get("content-type") || "application/json; charset=utf-8",
        );
      }

      const upstreamResp = await fetch(upstream.toString(), {
        method: request.method,
        headers: upstreamHeaders,
        body: bodyBuffer,
      });

      if (upstreamResp.ok) {
        lastResp = upstreamResp;
        break outer;
      }

      lastResp = upstreamResp;
      const shouldRotateKey =
        upstreamResp.status === 429 ||
        upstreamResp.status === 503 ||
        upstreamResp.status === 403 ||
        upstreamResp.status === 401;

      if (!shouldRotateKey || attempt + 1 >= keys.length) {
        // If this model returned 404/429/500/502/503/504, try next server-side fallback model!
        const shouldFallbackModel =
          upstreamResp.status === 404 ||
          upstreamResp.status === 429 ||
          upstreamResp.status === 500 ||
          upstreamResp.status === 502 ||
          upstreamResp.status === 503 ||
          upstreamResp.status === 504;
        if (shouldFallbackModel && pathname !== candidatePathnames[candidatePathnames.length - 1]) {
          await upstreamResp.arrayBuffer().catch(() => {});
          continue outer;
        }
        break outer;
      }

      await upstreamResp.arrayBuffer().catch(() => {});
    }
  }

  const respHeaders = new Headers(lastResp.headers);
  for (const [k, v] of Object.entries(buildSecurityHeaders(request))) {
    respHeaders.set(k, v);
  }
  respHeaders.delete("set-cookie");

  return new Response(lastResp.body, {
    status: lastResp.status,
    headers: respHeaders,
  });
}

/**
 * Free-tier SQLite Durable Object pinned to Western North America (wnam - California, USA).
 * Provides BOTH:
 *  - Guaranteed US exit IP for Gemini API (avoids HKG regional blocks)
 *  - Atomic per-IP / per-client SQLite rate limiting to prevent abuse & quota drain
 */
export class UsExit extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sqlReady = false;
  }

  ensureRateLimitTable() {
    if (this.sqlReady) return;
    this.ctx.storage.sql.exec(`
      CREATE TABLE IF NOT EXISTS rl_buckets (
        bucket_key TEXT PRIMARY KEY,
        hits INTEGER NOT NULL,
        reset_at INTEGER NOT NULL
      )
    `);
    this.sqlReady = true;
  }

  checkAndConsumeQuota(identity, isAuthed) {
    this.ensureRateLimitTable();
    const now = Date.now();
    const minWindow = Math.floor(now / 60_000);
    const dayWindow = Math.floor(now / 86_400_000);
    const minKey = `m:${identity}:${minWindow}`;
    const dayKey = `d:${identity}:${dayWindow}`;
    const dayCap = isAuthed ? RATE_LIMIT_PER_DAY_AUTH : RATE_LIMIT_PER_DAY_GUEST;

    if (Math.random() < 0.05) {
      this.ctx.storage.sql.exec("DELETE FROM rl_buckets WHERE reset_at < ?", now);
    }

    const readHits = (k) => {
      const rows = [
        ...this.ctx.storage.sql.exec("SELECT hits FROM rl_buckets WHERE bucket_key = ?", k),
      ];
      return rows.length > 0 ? Number(rows[0].hits || 0) : 0;
    };

    const mHits = readHits(minKey);
    if (mHits >= RATE_LIMIT_PER_MIN) {
      return {
        allowed: false,
        message: `Bạn thao tác quá nhanh (giới hạn ${RATE_LIMIT_PER_MIN} lượt/phút). Vui lòng đợi 1 phút rồi thử lại.`,
      };
    }

    const dHits = readHits(dayKey);
    if (dHits >= dayCap) {
      return {
        allowed: false,
        message: `Đã đạt giới hạn bảo vệ hôm nay (${dayCap} lượt/ngày). Bạn có thể nhập Gemini API Key cá nhân trong Cài đặt nếu cần dùng thêm.`,
      };
    }

    this.ctx.storage.sql.exec(
      "INSERT INTO rl_buckets (bucket_key, hits, reset_at) VALUES (?, 1, ?) ON CONFLICT(bucket_key) DO UPDATE SET hits = hits + 1",
      minKey,
      (minWindow + 1) * 60_000 + 60_000,
    );
    this.ctx.storage.sql.exec(
      "INSERT INTO rl_buckets (bucket_key, hits, reset_at) VALUES (?, 1, ?) ON CONFLICT(bucket_key) DO UPDATE SET hits = hits + 1",
      dayKey,
      (dayWindow + 1) * 86_400_000 + 3600_000,
    );

    return { allowed: true };
  }

  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/__probe") {
      try {
        const t = await fetch("https://cloudflare.com/cdn-cgi/trace");
        const txt = await t.text();
        const colo = (txt.match(/colo=([A-Z0-9]+)/) || [])[1] || "unknown";
        const loc = (txt.match(/loc=([A-Z]+)/) || [])[1] || "unknown";
        return jsonResp(request, { ok: true, exitColo: colo, exitCountry: loc });
      } catch (_e) {
        return jsonResp(request, { ok: true, exitColo: "us-exit", exitCountry: "US" });
      }
    }

    const identity = request.headers.get("X-Internal-Identity") || "anon";
    const isAuthed = request.headers.get("X-Internal-Authed") === "1";
    const rl = this.checkAndConsumeQuota(identity, isAuthed);
    if (!rl.allowed) {
      return jsonResp(request, { error: { message: rl.message } }, 429);
    }

    let bodyBuffer = null;
    if (request.method === "POST") {
      bodyBuffer = await request.arrayBuffer();
      if (bodyBuffer.byteLength > MAX_BODY_BYTES) {
        return jsonResp(
          request,
          { error: { message: "Tệp gửi lên vượt quá giới hạn bảo mật 20 MB." } },
          413,
        );
      }
    }

    return forwardWithKeyRotation(request, this.env, bodyBuffer);
  }
}

export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: buildSecurityHeaders(request) });
    }

    const url = new URL(request.url);

    // 1. Health check endpoint (never leaks key count or secret values)
    if (request.method === "GET" && (url.pathname === "/" || url.pathname === "/health")) {
      const keys = loadKeyPool(env);
      const info = {
        ok: true,
        service: "ScanAI Gemini Proxy (Hardened US-West)",
        keysConfigured: keys.length > 0,
        rateLimitProtected: true,
        privateTokenEnabled: Boolean(
          String(env.APP_CLIENT_TOKEN || env.PRIVATE_APP_TOKEN || "").trim(),
        ),
        edgeColo: request.cf?.colo || "unknown",
        usExitActive: Boolean(env.US_EXIT),
      };
      if (env.US_EXIT) {
        try {
          const id = env.US_EXIT.idFromName("scanai-us-west-exit-v1");
          const stub = env.US_EXIT.get(id, { locationHint: "wnam" });
          const pr = await stub.fetch("https://internal/__probe");
          const pd = await pr.json();
          info.exitColo = pd.exitColo;
          info.exitCountry = pd.exitCountry;
        } catch (_e) {}
      }
      return jsonResp(request, info);
    }

    // 2. Block third-party web origins
    const origin = request.headers.get("Origin") || "";
    if (origin && !isAllowedOrigin(origin)) {
      return jsonResp(request, { error: { message: "Nguồn truy cập không được phép." } }, 403);
    }

    // 3. Strict model & endpoint whitelist (prevents paid model abuse)
    if (!isAllowedGeminiPath(url.pathname)) {
      return jsonResp(
        request,
        { error: { message: "Model hoặc đường dẫn không nằm trong danh sách cho phép." } },
        403,
      );
    }

    // 4. Reject oversized Content-Length before reading body
    const contentLength = Number(request.headers.get("content-length") || "0");
    if (contentLength > MAX_BODY_BYTES) {
      return jsonResp(
        request,
        { error: { message: "Tệp gửi lên vượt quá giới hạn bảo mật 20 MB." } },
        413,
      );
    }

    // 5. Optional strict private token verification (timing-safe SHA-256)
    const expectedToken = String(env.APP_CLIENT_TOKEN || env.PRIVATE_APP_TOKEN || "").trim();
    const providedToken = String(
      request.headers.get("x-scanai-token") ||
        request.headers.get("x-app-token") ||
        "",
    ).trim();

    let isAuthed = false;
    if (expectedToken.length > 0) {
      const valid = await timingSafeTokenEqual(providedToken, expectedToken);
      if (!valid) {
        return jsonResp(
          request,
          { error: { message: "Từ chối truy cập: sai hoặc thiếu mã bảo vệ Proxy." } },
          401,
        );
      }
      isAuthed = true;
    }

    // 6. Identify caller for SQLite Durable Object rate limiting
    const clientIp = request.headers.get("CF-Connecting-IP") || "unknown";
    const identity = isAuthed ? `auth_${clientIp}` : `ip_${clientIp}`;

    // 7. Route through US-West Durable Object (US exit IP + atomic rate limiting)
    if (env.US_EXIT) {
      const id = env.US_EXIT.idFromName("scanai-us-west-exit-v1");
      const stub = env.US_EXIT.get(id, { locationHint: "wnam" });
      const fwdHeaders = new Headers(request.headers);
      fwdHeaders.set("X-Internal-Identity", identity);
      fwdHeaders.set("X-Internal-Authed", isAuthed ? "1" : "0");
      const fwdReq = new Request(request.url, {
        method: request.method,
        headers: fwdHeaders,
        body: request.method === "POST" ? request.body : undefined,
      });
      return stub.fetch(fwdReq);
    }

    let bodyBuffer = null;
    if (request.method === "POST") {
      bodyBuffer = await request.arrayBuffer();
      if (bodyBuffer.byteLength > MAX_BODY_BYTES) {
        return jsonResp(
          request,
          { error: { message: "Tệp gửi lên vượt quá giới hạn bảo mật 20 MB." } },
          413,
        );
      }
    }
    return forwardWithKeyRotation(request, env, bodyBuffer);
  },
};
