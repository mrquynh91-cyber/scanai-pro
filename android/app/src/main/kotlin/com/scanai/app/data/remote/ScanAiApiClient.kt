package com.scanai.app.data.remote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Base64
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.scanai.app.BuildConfig
import com.scanai.app.data.model.AiAnalysisResult
import com.scanai.app.data.model.AuditReport
import com.scanai.app.data.model.BilingualTranslationResult
import com.scanai.app.data.model.BusinessCardResult
import com.scanai.app.data.model.ChatMessage
import com.scanai.app.data.model.ContractReviewResult
import com.scanai.app.data.model.DocumentBlock
import com.scanai.app.data.model.DocumentLayout
import com.scanai.app.data.model.EmailAudience
import com.scanai.app.data.model.EmailDraftResult
import com.scanai.app.data.model.GeminiChatResponse
import com.scanai.app.data.model.MeetingAnalysisResult
import com.scanai.app.data.model.TranslationDirection
import com.scanai.app.data.model.VectorDocumentResult
import com.scanai.app.data.model.VoiceTranscribeResponse
import com.scanai.app.meeting.MeetingAudioHelper
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class GeminiEndpointConfig(
  val proxyUrl: String = "",
  val proxyToken: String = "",
  val personalApiKey: String = "",
  val preferredModel: String = ScanAiApiClient.DEFAULT_MODEL,
) {
  val cleanProxyUrl: String get() = proxyUrl.trim().trimEnd('/')
  val cleanProxyToken: String get() = proxyToken.trim()
  val cleanPersonalKey: String get() = personalApiKey.replace(Regex("\\s+"), "")

  val useProxy: Boolean get() = cleanPersonalKey.isEmpty() && cleanProxyUrl.isNotEmpty()
  val isReady: Boolean get() = cleanPersonalKey.isNotEmpty() || cleanProxyUrl.isNotEmpty()
}

class BackendConfigStore(context: Context) {
  private val prefs = context.getSharedPreferences("scan_ai_config", Context.MODE_PRIVATE)

  var baseUrl: String
    get() {
      val saved = prefs.getString("base_url", null)?.trim().orEmpty()
      // Auto-migrate old localhost or Hiểu Đơn default to dedicated ScanAI Pro Cloudflare Worker
      return if (
        saved.isBlank() ||
          saved == "http://10.0.2.2:3001" ||
          saved == "https://hieudon-gemini-proxy.mr-quynh91.workers.dev"
      ) {
        BuildConfig.GEMINI_PROXY_URL
      } else {
        saved
      }
    }
    set(value) {
      val clean = value.trim().trimEnd('/')
      prefs.edit().putString("base_url", clean.ifBlank { BuildConfig.GEMINI_PROXY_URL }).apply()
    }

  var appToken: String
    get() {
      val saved = prefs.getString("app_token", null)
      return if (saved == null || saved == "scanai-dev-token-change-me") {
        BuildConfig.GEMINI_PROXY_TOKEN
      } else {
        saved.trim()
      }
    }
    set(value) {
      val clean = value.trim()
      prefs.edit().putString("app_token", clean.ifBlank { BuildConfig.GEMINI_PROXY_TOKEN }).apply()
    }

  var personalApiKey: String
    get() = prefs.getString("personal_api_key", BuildConfig.GEMINI_API_KEY)?.trim().orEmpty()
    set(value) = prefs.edit().putString("personal_api_key", value.trim()).apply()

  var selectedModel: String
    get() {
      val saved = prefs.getString("gemini_model", null)?.trim().orEmpty()
      if (!prefs.getBoolean("migrated_fast_model_v102", false)) {
        val migrated =
          if (
            saved.isBlank() ||
              saved == "gemini-4-hydrogen" ||
              saved == "gemini-4-argon" ||
              saved == "gemini-2.5-flash"
          ) {
            ScanAiApiClient.DEFAULT_MODEL
          } else {
            saved
          }
        prefs
          .edit()
          .putString("gemini_model", migrated)
          .putBoolean("migrated_fast_model_v102", true)
          .apply()
        return migrated
      }
      return saved.ifBlank { ScanAiApiClient.DEFAULT_MODEL }
    }
    set(value) =
      prefs
        .edit()
        .putString("gemini_model", value.trim().ifBlank { ScanAiApiClient.DEFAULT_MODEL })
        .putBoolean("migrated_fast_model_v102", true)
        .apply()

  var otaSource: String
    get() {
      val saved = prefs.getString("ota_source", null)?.trim().orEmpty()
      return saved.ifBlank { BuildConfig.GITHUB_OTA_REPO }
    }
    set(value) {
      val clean = value.trim()
      prefs.edit().putString("ota_source", clean.ifBlank { BuildConfig.GITHUB_OTA_REPO }).apply()
    }

  var otaToken: String
    get() = prefs.getString("ota_token", BuildConfig.GITHUB_OTA_TOKEN)?.trim().orEmpty()
    set(value) = prefs.edit().putString("ota_token", value.trim()).apply()

  var autoCheckOta: Boolean
    get() = prefs.getBoolean("auto_check_ota", true)
    set(value) = prefs.edit().putBoolean("auto_check_ota", value).apply()
}

object ScanAiApiClient {
  private const val DIRECT_GEMINI_ORIGIN = "https://generativelanguage.googleapis.com"
  const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
  val SUPPORTED_MODELS =
    listOf(
      "gemini-3.5-flash-lite",
      "gemini-flash-lite-latest",
      "gemini-3.8-flash",
      "gemini-4-hydrogen",
      "gemini-4-neon",
      "gemini-4-carbon",
    )
  private val FAST_FALLBACK_MODELS =
    listOf(
      "gemini-3.5-flash-lite",
      "gemini-flash-lite-latest",
      "gemini-3.8-flash",
    )

  /** Caches models that recently returned 404/429/503 so we never waste round-trips retrying them. */
  private val modelCooldownUntilMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

  private val json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
  }

  /**
   * Resilient DNS resolver: tries Android system DNS first, then falls back to DNS-over-HTTPS
   * via raw IP endpoints (1.1.1.1 / 8.8.8.8) so Vietnamese carrier DNS issues on *.workers.dev
   * never cause "Unable to resolve host".
   */
  private val dohHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(6, TimeUnit.SECONDS)
      .readTimeout(6, TimeUnit.SECONDS)
      .build()

  private val dnsCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<InetAddress>>>()

  private val resilientDns =
    object : Dns {
      override fun lookup(hostname: String): List<InetAddress> {
        try {
          val sys = Dns.SYSTEM.lookup(hostname)
          if (sys.isNotEmpty()) return sys
        } catch (_: UnknownHostException) {
          // Fall through to cached / DoH IP resolution
        }

        val now = System.currentTimeMillis()
        dnsCache[hostname]?.let { (expiresAt, addrs) ->
          if (expiresAt > now && addrs.isNotEmpty()) return addrs
        }

        val dohUrls =
          listOf(
            "https://1.1.1.1/dns-query?name=$hostname&type=A",
            "https://8.8.8.8/resolve?name=$hostname&type=A",
          )
        for (url in dohUrls) {
          val resolved =
            runCatching {
                val req =
                  Request.Builder()
                    .url(url)
                    .addHeader("Accept", "application/dns-json")
                    .get()
                    .build()
                dohHttpClient.newCall(req).execute().use { resp ->
                  if (!resp.isSuccessful) return@use emptyList()
                  val body = resp.body?.string().orEmpty()
                  val answers = json.parseToJsonElement(body).jsonObject["Answer"]?.jsonArray
                  answers
                    ?.mapNotNull { el ->
                      val obj = el.jsonObject
                      val type = obj["type"]?.jsonPrimitive?.intOrNull
                      val data = obj["data"]?.jsonPrimitive?.contentOrNull?.trim()
                      if (type == 1 && !data.isNullOrBlank()) {
                        runCatching { InetAddress.getByName(data) }.getOrNull()
                      } else {
                        null
                      }
                    }
                    .orEmpty()
                }
              }
              .getOrDefault(emptyList())
          if (resolved.isNotEmpty()) {
            dnsCache[hostname] = (now + 5 * 60_000L) to resolved
            return resolved
          }
        }
        throw UnknownHostException("Unable to resolve host \"$hostname\" (System DNS & DoH 1.1.1.1/8.8.8.8 failed)")
      }
    }

  private val client =
    OkHttpClient.Builder()
      .dns(resilientDns)
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(90, TimeUnit.SECONDS)
      .writeTimeout(45, TimeUnit.SECONDS)
      .build()

  /** Faster 32s-timeout client for Chuyển Word nhanh so a stuck batch never stalls for 90s+. */
  private val fastClient =
    OkHttpClient.Builder()
      .dns(resilientDns)
      .connectTimeout(12, TimeUnit.SECONDS)
      .readTimeout(32, TimeUnit.SECONDS)
      .writeTimeout(30, TimeUnit.SECONDS)
      .build()

  /** Extended-timeout client for long Meeting audio uploads & full-transcript generation (up to 60 min). */
  private val meetingClient =
    OkHttpClient.Builder()
      .dns(resilientDns)
      .connectTimeout(20, TimeUnit.SECONDS)
      .readTimeout(180, TimeUnit.SECONDS)
      .writeTimeout(90, TimeUnit.SECONDS)
      .build()

  suspend fun checkProxyHealth(proxyUrl: String): String =
    withContext(Dispatchers.IO) {
      val clean = proxyUrl.trim().trimEnd('/')
      if (clean.isEmpty()) error("Chưa nhập đường dẫn Cloudflare Worker.")
      if (!clean.startsWith("https://", ignoreCase = true)) {
        error("Chỉ chấp nhận đường dẫn bảo mật HTTPS (https://...).")
      }
      val req = Request.Builder().url("$clean/health").get().build()
      client.newCall(req).execute().use { resp ->
        val body = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          error("Server trả về HTTP ${resp.code}: ${body.take(160)}")
        }
        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        val ok = obj?.get("ok")?.jsonPrimitive?.booleanOrNull == true
        val keysBool = obj?.get("keysConfigured")?.jsonPrimitive?.booleanOrNull
        val keysInt = obj?.get("keysConfigured")?.jsonPrimitive?.intOrNull
        val hasKeys = (keysBool == true) || ((keysInt ?: 0) > 0)
        val rateLimited = obj?.get("rateLimitProtected")?.jsonPrimitive?.booleanOrNull == true
        val exitCountry = obj?.get("exitCountry")?.jsonPrimitive?.contentOrNull
        val service = obj?.get("service")?.jsonPrimitive?.contentOrNull ?: "Cloudflare Proxy"
        if (ok) {
          val badges = buildList {
            if (hasKeys) add("API Key bảo mật: OK") else add("Chưa cấu hình GEMINI_API_KEYS")
            if (rateLimited) add("Chống spam Rate Limit")
            if (!exitCountry.isNullOrBlank()) add("Exit: $exitCountry")
          }
          "Kết nối thành công ($service) • ${badges.joinToString(" | ")}"
        } else {
          "Server phản hồi: ${body.take(140)}"
        }
      }
    }

  private fun encodeFilePart(filePath: String, mimeType: String): JsonObject {
    val bytes = File(filePath).readBytes()
    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
    return buildJsonObject {
      putJsonObject("inlineData") {
        put("mimeType", mimeType)
        put("data", b64)
      }
    }
  }

  private fun buildDocumentParts(
    imagePaths: List<String>,
    documentText: String?,
    instruction: String,
    maxImageEdge: Int = 1280,
    jpegQuality: Int = 78,
  ): JsonArray = buildJsonArray {
    imagePaths.forEach { path ->
      val f = File(path)
      if (f.exists() && f.length() > 0) {
        add(encodeResizedJpegPart(path, maxEdge = maxImageEdge, quality = jpegQuality))
      }
    }
    if (!documentText.isNullOrBlank()) {
      addJsonObject {
        put(
          "text",
          "--- NỘI DUNG TÀI LIỆU ---\n${documentText.trim().take(80_000)}\n--- HẾT NỘI DUNG ---",
        )
      }
    }
    addJsonObject { put("text", instruction) }
  }

  internal fun buildOrderedCandidateModels(
    preferredModel: String,
    nowMs: Long = System.currentTimeMillis(),
  ): List<String> {
    val cleanPreferred = preferredModel.trim().ifBlank { DEFAULT_MODEL }
    val ordered = (listOf(cleanPreferred) + FAST_FALLBACK_MODELS).distinct()
    val healthy = ordered.filter { (modelCooldownUntilMs[it] ?: 0L) <= nowMs }
    return if (healthy.isNotEmpty()) healthy else ordered
  }

  private fun markModelCooldown(model: String, httpCode: Int) {
    val durationMs =
      when (httpCode) {
        404 -> 30 * 60_000L // Model unavailable on key -> skip for 30 min
        429, 503 -> 3 * 60_000L // Overloaded / quota exceeded -> skip for 3 min
        else -> return
      }
    modelCooldownUntilMs[model] = System.currentTimeMillis() + durationMs
  }

  private fun callGeminiWithFallback(
    endpoint: GeminiEndpointConfig,
    systemPrompt: String,
    contents: JsonArray,
    expectJson: Boolean,
    temperature: Double,
    maxOutputTokens: Int? = null,
    fastMode: Boolean = false,
    longRunning: Boolean = false,
  ): Pair<String, String> {
    if (!endpoint.isReady) {
      error("Chưa cấu hình Cloudflare Worker URL hoặc Gemini API Key trong Cài đặt.")
    }
    if (endpoint.useProxy && !endpoint.cleanProxyUrl.startsWith("https://", ignoreCase = true)) {
      error("Bảo mật HTTPS bắt buộc: URL Cloudflare Proxy phải bắt đầu bằng https://")
    }

    val payload = buildJsonObject {
      putJsonObject("systemInstruction") {
        putJsonArray("parts") {
          addJsonObject { put("text", systemPrompt) }
        }
      }
      put("contents", contents)
      putJsonArray("safetySettings") {
        listOf(
          "HARM_CATEGORY_HARASSMENT",
          "HARM_CATEGORY_HATE_SPEECH",
          "HARM_CATEGORY_SEXUALLY_EXPLICIT",
          "HARM_CATEGORY_DANGEROUS_CONTENT",
          "HARM_CATEGORY_CIVIC_INTEGRITY",
        ).forEach { cat ->
          addJsonObject {
            put("category", cat)
            put("threshold", "BLOCK_NONE")
          }
        }
      }
      putJsonObject("generationConfig") {
        put("temperature", temperature)
        if (expectJson) {
          put("responseMimeType", "application/json")
        }
        if (maxOutputTokens != null) {
          put("maxOutputTokens", maxOutputTokens)
        }
      }
    }

    val bodyJson = payload.toString()
    val mediaType = "application/json; charset=utf-8".toMediaType()
    var lastError = "Không thể kết nối máy chủ Gemini AI"

    val activeHttpClient =
      when {
        fastMode -> fastClient
        longRunning -> meetingClient
        else -> client
      }
    val maxAttempts = if (fastMode) 1 else 2

    // Try healthy preferred model first, then fast fallback models (max 2 in fastMode so we never stall).
    // If Gemini returns RECITATION / SAFETY empty candidate, abort immediately instead of retrying every model!
    for (attempt in 0 until maxAttempts) {
      if (attempt > 0) {
        Thread.sleep(1500L)
      }
      val rawCandidates =
        if (attempt == 0) buildOrderedCandidateModels(endpoint.preferredModel)
        else (listOf(endpoint.preferredModel.trim().ifBlank { DEFAULT_MODEL }) + FAST_FALLBACK_MODELS).distinct()
      val candidateModels = if (fastMode) rawCandidates.take(2) else rawCandidates
      var sawTransientSpike = false

      for (model in candidateModels) {
        val baseOrigin = if (endpoint.useProxy) endpoint.cleanProxyUrl else DIRECT_GEMINI_ORIGIN
        val url = "$baseOrigin/v1beta/models/$model:generateContent"

        val reqBuilder =
          Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(bodyJson.toRequestBody(mediaType))

        if (endpoint.useProxy) {
          if (endpoint.cleanProxyToken.isNotEmpty()) {
            reqBuilder.addHeader("x-scanai-token", endpoint.cleanProxyToken)
            reqBuilder.addHeader("x-app-token", endpoint.cleanProxyToken)
          }
        } else {
          reqBuilder.addHeader("x-goog-api-key", endpoint.cleanPersonalKey)
        }

        activeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
          val respBody = resp.body?.string().orEmpty()
          if (resp.isSuccessful) {
            val text = runCatching { extractCandidateText(respBody) }.getOrNull()
            if (!text.isNullOrBlank()) {
              modelCooldownUntilMs.remove(model)
              return text to model
            }
            val finishReason = extractFinishReason(respBody)
            lastError =
              if (!finishReason.isNullOrBlank()) "Gemini AI dừng ($finishReason - $model)."
              else "Gemini AI trả về nội dung trống ($model)."
            // Content-based blocks (RECITATION / SAFETY / PROHIBITED_CONTENT) fail on ALL models ->
            // stop immediately so single-page offline OCR rescues the page in 0.2s instead of waiting minutes!
            if (finishReason in setOf("RECITATION", "SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST")) {
              error(lastError)
            }
            sawTransientSpike = true
            continue
          }
          val errMsg = extractApiErrorMessage(respBody, resp.code)
          lastError = errMsg
          if (resp.code in setOf(404, 429, 500, 502, 503, 504)) {
            if (resp.code != 404) sawTransientSpike = true
            markModelCooldown(model, resp.code)
          } else {
            error(errMsg)
          }
        }
      }
      if (!sawTransientSpike) break
    }
    error(lastError)
  }

  private fun extractFinishReason(rawResponse: String): String? =
    runCatching {
      val root = json.parseToJsonElement(rawResponse).jsonObject
      root["candidates"]
        ?.jsonArray
        ?.firstOrNull()
        ?.jsonObject
        ?.get("finishReason")
        ?.jsonPrimitive
        ?.contentOrNull
        ?.uppercase()
        ?: root["promptFeedback"]
          ?.jsonObject
          ?.get("blockReason")
          ?.jsonPrimitive
          ?.contentOrNull
          ?.uppercase()
    }.getOrNull()

  private fun extractCandidateText(rawResponse: String): String {
    val root = json.parseToJsonElement(rawResponse).jsonObject
    val candidates = root["candidates"]?.jsonArray
    val first = candidates?.firstOrNull()?.jsonObject
    val parts = first?.get("content")?.jsonObject?.get("parts")?.jsonArray
    val text =
      parts
        ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
        ?.joinToString("")
        ?.trim()
    if (text.isNullOrEmpty()) {
      error("Gemini AI trả về nội dung trống.")
    }
    return text
  }

  private fun extractApiErrorMessage(rawResponse: String, httpCode: Int): String {
    val parsed =
      runCatching {
          json
            .parseToJsonElement(rawResponse)
            .jsonObject["error"]
            ?.jsonObject
            ?.get("message")
            ?.jsonPrimitive
            ?.contentOrNull
        }
        .getOrNull()
    return parsed ?: "HTTP $httpCode: ${rawResponse.take(200)}"
  }

  private fun cleanJsonResponse(raw: String): String {
    var trimmed = raw.trim()
    if (trimmed.startsWith("```")) {
      val firstNewline = trimmed.indexOf('\n')
      if (firstNewline != -1) trimmed = trimmed.substring(firstNewline + 1)
      if (trimmed.endsWith("```")) trimmed = trimmed.removeSuffix("```")
    }
    return trimmed.trim()
  }

  // ==================== 1. SCAN AI & AUDIT ====================
  suspend fun analyzePages(
    endpoint: GeminiEndpointConfig,
    imagePaths: List<String>,
    documentText: String? = null,
    onProgress: ((String) -> Unit)? = null,
  ): AiAnalysisResult =
    withContext(Dispatchers.IO) {
      val systemPrompt =
        """
        Bạn là chuyên gia AI OCR, Tái tạo Bố cục Office (Word/Excel/PowerPoint) & Kiểm toán tài liệu (Scan AI).
        Hãy đọc toàn bộ tài liệu (ảnh scan hoặc văn bản PDF/Word) và CHỈ trả về 1 JSON object hợp lệ đúng cấu trúc sau:
        {
          "documentType": "Loại tài liệu (vd: Phiếu gửi hàng EMS, Hóa đơn, Phiếu bảo hành, Hợp đồng, Thông báo...)",
          "extractedText": "Toàn bộ văn bản gốc đọc được theo đúng thứ tự từ trên xuống dưới",
          "correctedText": "Văn bản đã chuẩn hóa sạch lỗi dấu câu/chính tả (không bịa thêm thông tin)",
          "layout": {
            "orientation": "PORTRAIT hoặc LANDSCAPE (khớp hướng giấy gốc: phiếu ngang/bảng rộng chọn LANDSCAPE, văn bản A4 dọc chọn PORTRAIT)",
            "fontFamily": "Arial (cho hóa đơn/phiếu bảng/EMS) hoặc Times New Roman (cho công văn/hợp đồng/thông báo hành chính)",
            "blocks": [
              {"type": "TWO_COLUMN", "leftLines": ["CƠ QUAN BAN HÀNH / Nơi nhận:", "- Như trên;"], "rightLines": ["KT. BỘ TRƯỞNG", "THỨ TRƯỞNG", "Họ và tên người ký"], "leftAlign": "LEFT", "rightAlign": "CENTER", "bold": false, "fontSizePt": 11, "pageIndex": 0, "rightImageBbox": [600, 500, 740, 780]},
              {"type": "TITLE", "text": "TIÊU ĐỀ CHÍNH CỦA VĂN BẢN", "align": "CENTER", "bold": true, "fontSizePt": 15},
              {"type": "KEY_VALUE", "label": "Tổng tiền hàng:", "value": "21,100,000 VNĐ", "bold": true, "align": "LEFT", "fontSizePt": 11},
              {"type": "HEADING", "text": "1. Tên mục hoặc tiêu đề bảng", "align": "LEFT", "bold": true, "fontSizePt": 12},
              {"type": "TABLE", "tableTitle": "", "headers": ["Cột 1", "Cột 2", "Số tiền"], "rows": [["gt1", "gt2", "1,000,000"]], "columnWidthsPct": [15, 60, 25], "columnAligns": ["CENTER", "LEFT", "RIGHT"], "borderless": false, "borderColor": "", "textColor": ""},
              {"type": "MULTI_COLUMN", "columns": [["[#8B1A2B]**Cột 1**[/#]", "Nội dung..."], ["[#8B1A2B]**Cột 2**[/#]", "Nội dung..."], ["**HẠNG**", "[#8B1A2B]ECONOMY[/#]"]], "columnWidthsPct": [37, 37, 26], "columnAligns": ["LEFT", "LEFT", "LEFT"], "columnBorderColors": ["", "", "8B1A2B"], "fontSizePt": 10},
              {"type": "IMAGE", "pageIndex": 0, "bbox": [15, 340, 145, 660], "align": "CENTER", "widthPercent": 45, "caption": ""},
              {"type": "PARAGRAPH", "text": "Đoạn văn có **chữ in đậm**, *chữ in nghiêng* hoặc ***vừa đậm vừa nghiêng*** giữ nguyên căn lề & thụt đầu dòng như bản gốc", "align": "JUSTIFY", "firstLineIndent": true, "bold": false, "italic": false, "underline": false, "fontSizePt": 13},
              {"type": "BULLET", "text": "Ý gạch đầu dòng", "align": "LEFT", "bold": false, "fontSizePt": 11},
              {"type": "PAGE_BREAK"}
            ]
          },
          "tables": [{"title": "Tên bảng", "headers": ["Cột 1", "Cột 2"], "rows": [["gt1", "gt2"]], "columnWidthsPct": [40, 60], "columnAligns": ["LEFT", "RIGHT"]}],
          "slides": [{"title": "Tiêu đề slide", "subtitle": "Phụ đề ngắn", "bullets": ["Ý 1", "Ý 2"], "notes": "Ghi chú"}],
          "auditReport": {
            "overallStatus": "PASS | WARNING | ERROR",
            "summary": "Tóm tắt kết quả kiểm toán bằng tiếng Việt",
            "punctuationAndSpellingIssues": [
              {"location": "Vị trí", "original": "Đoạn gốc", "suggested": "Đề xuất sửa", "reason": "Lý do lỗi dấu chấm/phẩy/chính tả", "severity": "INFO | WARNING | ERROR"}
            ],
            "mathChecks": [
              {"expression": "Biểu thức cộng/trừ/nhân/chia", "foundResult": "Kết quả trên giấy", "expectedResult": "Kết quả đúng", "isCorrect": true, "explanation": "Giải thích"}
            ]
          }
        }
        QUY TẮC BẮT BUỘC GIỮ NGUYÊN ĐỊNH DẠNG GỐC (layout.blocks):
        1. Phải tái tạo ĐẦY ĐỦ 100% nội dung tài liệu vào mảng `layout.blocks` theo ĐÚNG THỨ TỰ từ trên xuống dưới (KHÔNG bỏ sót dòng nào, KHÔNG lặp lại bảng ở cuối).
        2. BẮT BUỘC dùng `TWO_COLUMN` cho mọi khối 2 cột ngang hàng: Quốc hiệu/Tiêu ngữ (cả 2 cột `CENTER`), Thông tin bên A/bên B, VÀ ĐẶC BIỆT LÀ phần chân trang công văn (`leftLines`: `["Nơi nhận:", "- Như trên;", "- Lưu: VT..."]`, `leftAlign: "LEFT"`; `rightLines`: `["KT. BỘ TRƯỞNG", "THỨ TRƯỞNG", "Trần Văn Thuấn"]`, `rightAlign: "CENTER"`). Nếu cột ký tên THỰC SỰ CÓ **con dấu tròn/vuông hoặc nét chữ ký viết tay**, mới điền tọa độ `rightImageBbox: [ymin, xmin, ymax, xmax]` (0..1000, CHỈ ôm sát RIÊNG nét bút chữ ký/con dấu ở khoảng trống giữa, TUYỆT ĐỐI KHÔNG bao gồm dòng chức danh phía trên hay họ tên phía dưới) và `pageIndex` vào ngay block `TWO_COLUMN` đó. Nếu chỉ có dòng chữ in để trống chưa ký (như `Khách mua hàng Ký xác nhận`) thì KHÔNG điền `rightImageBbox` và KHÔNG tạo block `IMAGE`! TUYỆT ĐỐI KHÔNG xếp dọc thành 1 cột và KHÔNG ghi chữ `(Đóng dấu)` thay cho con dấu thật!
        3. Dùng `TABLE` tại ĐÚNG VỊ TRÍ bảng xuất hiện trên giấy; giữ đủ số cột, tỷ lệ `columnWidthsPct` (tổng ~100), và `columnAligns` (số/tiền tệ dùng `RIGHT`, STT dùng `CENTER`, văn bản dùng `LEFT`).
        4. BẮT BUỘC GIỮ NGUYÊN FONT & IN ĐẬM / IN NGHIÊNG BÊN TRONG ĐOẠN VĂN: Công văn/hành chính dùng `"fontFamily": "Times New Roman"`, cỡ chữ nội dung `"fontSizePt": 13`; hóa đơn/phiếu bảng dùng `"Arial"`, cỡ `11`. Khi trong cùng 1 đoạn văn có cụm từ **in đậm**, *in nghiêng* (ví dụ đoạn trích dẫn điều luật trong ngoặc kép `*"Người hành nghề..."*`) hoặc ***vừa đậm vừa nghiêng*** (ví dụ `***Trả lời:***`), BẮT BUỘC bọc đúng bằng `**...**`, `*...*`, `***...***` trong trường `"text"`. Giữ đúng căn lề (`CENTER`, `RIGHT`, `JUSTIFY`) và `"firstLineIndent": true` cho đoạn thụt đầu dòng. Nếu có nhiều trang ảnh, chèn `{"type": "PAGE_BREAK"}` giữa các trang.
        5. BẮT BUỘC GIỮ NGUYÊN MỌI HÌNH VẼ / SƠ ĐỒ / BIỂU ĐỒ / LOGO / CON DẤU / KHUNG Ô LY: Nếu trang tài liệu có hình vẽ kỹ thuật, ảnh sản phẩm (kể cả ảnh lớn nằm đầu trang), hình học, sơ đồ, biểu đồ, logo, mã vạch/QR, con dấu hoặc khung kẻ ô ly làm bài, PHẢI đặt tại ĐÚNG VỊ TRÍ THẬT trên giấy theo thứ tự từ trên xuống dưới. Với **mã vạch hóa đơn** nằm ngay dưới tiêu đề `PHIẾU XUẤT KHO...` ở cột TRÁI ngang hàng với `Địa chỉ / Ngày` ở cột PHẢI: dùng 1 block `TWO_COLUMN` duy nhất ngay dưới tiêu đề với `leftImageBbox` (CHỈ ôm sát phần vạch đen của mã vạch), `leftLines: ["HD00xxxx"]`, `rightLines: ["Địa chỉ: ...", "Ngày: ..."]` — TUYỆT ĐỐI KHÔNG đặt mã vạch lên dòng đầu trang phía trên tiêu đề và KHÔNG lặp mã vạch 2 lần! KHÔNG cắt chữ viết tay ngày tháng/số liệu trong bảng (như `6/3/2027`) thành khối `IMAGE` — hãy đọc và điền thẳng chữ/số vào ô bảng `TABLE`. Khi cuối trang có 3–4 mục ký tên xếp ngang trên cùng 1 hàng (như `NGƯỜI LẬP BIỂU | TRƯỞNG BCGD | KẾ TOÁN TRƯỞNG | GIÁM ĐỐC CHI NHÁNH`), BẮT BUỘC dùng **1 block `MULTI_COLUMN` 3–4 cột ngang** (KHÔNG tách thành 2 block `TWO_COLUMN` chồng dọc). Trong bảng `TABLE`, nếu 1 ô chỉ chứa icon nhỏ thì để chuỗi rỗng `""`, KHÔNG ghi chữ `[Image]`.
        6. Kiểm tra kỹ dấu chấm (.), dấu phẩy (,), định dạng tiền tệ/ngày tháng và TẤT CẢ phép tính cộng, trừ, nhân, chia, tổng tiền, thành tiền, VAT, COD.
        """.trimIndent()

      // Process 1 page per Gemini call in parallel (up to 3 pages at once) so consecutive pages
      // with identical templates (e.g. multiple invoices/receipts) are NEVER skipped by the model,
      // and every page's bbox/pageIndex is 100% exact!
      if (imagePaths.size <= 1) {
        return@withContext analyzePagesBatch(endpoint, imagePaths, documentText, systemPrompt, pageOffset = 0)
      }

      val total = imagePaths.size
      val batches = imagePaths.mapIndexed { idx, path -> idx to listOf(path) }
      val semaphore = Semaphore(permits = 3)
      val completedBatches = AtomicInteger(0)
      onProgress?.invoke("Đang phân tích song song $total trang bằng Gemini AI...")

      val chunkResults =
        coroutineScope {
          batches
            .map { (start, batchPaths) ->
              async(Dispatchers.IO) {
                semaphore.withPermit {
                  val batchRes =
                    analyzePagesBatch(endpoint, batchPaths, null, systemPrompt, pageOffset = start)
                  val done = completedBatches.incrementAndGet()
                  onProgress?.invoke("Đã phân tích xong $done/$total trang...")
                  start to batchRes
                }
              }
            }
            .awaitAll()
            .sortedBy { it.first }
        }
      mergeChunkResults(chunkResults)
    }

  /**
   * Ultra-fast OCR + editable Word layout extraction (NO spelling/math audit, NO duplicate
   * extractedText/correctedText, NO slides). Runs up to 3 chunks of 3 pages in parallel so a
   * 9-page PDF converts to a 100% editable .docx in ~6-12 seconds instead of ~60-90 seconds.
   */
  suspend fun extractForFastWord(
    endpoint: GeminiEndpointConfig,
    imagePaths: List<String>,
    documentText: String? = null,
    onProgress: ((String) -> Unit)? = null,
  ): AiAnalysisResult =
    withContext(Dispatchers.IO) {
      val systemPrompt =
        """
        Bạn là chuyên gia chuyển đổi tài liệu sang Microsoft Word (.docx) siêu tốc, giữ nguyên 100% nội dung và bố cục gốc.
        KHÔNG kiểm tra chính tả, KHÔNG soát lỗi dấu câu, KHÔNG kiểm tra phép tính, KHÔNG tạo slide, KHÔNG lặp lại văn bản ngoài `layout.blocks`.
        CHỈ trả về 1 JSON object gọn nhẹ đúng cấu trúc sau:
        {
          "documentType": "Loại tài liệu ngắn gọn",
          "layout": {
            "orientation": "PORTRAIT hoặc LANDSCAPE",
            "fontFamily": "Times New Roman (công văn/hợp đồng/văn bản hành chính) hoặc Arial (hóa đơn/phiếu bảng)",
            "blocks": [
              {"type": "TWO_COLUMN", "leftLines": ["Nơi nhận:", "- Như trên;", "- Lưu: VT."], "rightLines": ["KT. BỘ TRƯỞNG", "THỨ TRƯỞNG", "Trần Văn Thuấn"], "leftAlign": "LEFT", "rightAlign": "CENTER", "bold": false, "fontSizePt": 11, "pageIndex": 0, "rightImageBbox": [600, 500, 740, 780]},
              {"type": "MULTI_COLUMN", "columns": [["[#8B1A2B]**Lưu ý**[/#]", "Nội dung cột 1..."], ["[#8B1A2B]**Khởi hành**[/#]", "Nội dung cột 2..."], ["**HẠNG**", "[#8B1A2B]ECONOMY[/#]", "**MÃ ĐẶT CHỖ**", "[#8B1A2B]5OPGUR[/#]"]], "columnWidthsPct": [37, 37, 26], "columnAligns": ["LEFT", "LEFT", "LEFT"], "columnBorderColors": ["", "", "8B1A2B"], "fontSizePt": 10},
              {"type": "TITLE", "text": "TIÊU ĐỀ CHÍNH", "align": "CENTER", "bold": true, "fontSizePt": 14, "textColor": "8B1A2B"},
              {"type": "HEADING", "text": "1. Tiêu đề mục", "align": "LEFT", "bold": true, "fontSizePt": 12, "textColor": ""},
              {"type": "TABLE", "tableTitle": "", "headers": ["Cột 1", "Cột 2"], "rows": [["gt1", "gt2"]], "columnWidthsPct": [30, 70], "columnAligns": ["LEFT", "LEFT"], "borderless": false, "borderColor": "", "textColor": ""},
              {"type": "IMAGE", "pageIndex": 0, "bbox": [15, 340, 145, 660], "align": "CENTER", "widthPercent": 45, "caption": ""},
              {"type": "PARAGRAPH", "text": "Đoạn văn có **chữ đậm**, *trích dẫn in nghiêng*, [#8B1A2B]**chữ màu**[/#] hoặc ***Trả lời:*** giữ nguyên 100% chữ gốc", "align": "JUSTIFY", "firstLineIndent": true, "bold": false, "italic": false, "underline": false, "fontSizePt": 13},
              {"type": "BULLET", "text": "Ý gạch đầu dòng (KHÔNG thêm bullet trước a), b), 1., -)", "align": "LEFT", "fontSizePt": 13}
            ]
          }
        }
        QUY TẮC BẮT BUỘC GIỮ NGUYÊN ĐỊNH DẠNG, MÀU SẮC, BỐ CỤC NHIỀU CỘT & CON DẤU:
        1. Giữ NGUYÊN 100% chữ tiếng Việt có dấu, con số, mã văn bản theo đúng bản gốc. Công văn/văn bản hành chính dùng `"fontFamily": "Times New Roman"`, nội dung `"fontSizePt": 13`; hóa đơn/vé máy bay/phiếu hiện đại dùng `"Arial"`, `"fontSizePt": 10` hoặc `11`. KHÔNG chèn `PAGE_BREAK` và KHÔNG chép số trang đơn lẻ (2, 3, 4...) ở đầu trang để văn bản chảy tự nhiên đúng số trang gốc.
        2. BẮT BUỘC dùng `TWO_COLUMN` cho Quốc hiệu/Tiêu ngữ, phần chân trang công văn (`Nơi nhận:` bên trái `leftAlign: "LEFT"`, giữ nguyên dấu `- `; `KT. BỘ TRƯỞNG / Chức vụ / Họ tên` bên phải `rightAlign: "CENTER"`), VÀ cho khối **Mã vạch hóa đơn** nằm ngang hàng với Địa chỉ/Ngày (ví dụ ngay dưới tiêu đề `PHIẾU XUẤT KHO...`, bên TRÁI là `leftImageBbox` ôm sát RIÊNG phần vạch đen của mã vạch kèm `leftLines: ["HD00xxxx"]`, bên PHẢI là `rightLines: ["Địa chỉ: ...", "Ngày: ..."]` — TUYỆT ĐỐI KHÔNG đặt mã vạch lên dòng đầu trang phía trên tiêu đề `PHIẾU XUẤT KHO` và KHÔNG chèn trùng mã vạch 2 lần trên cùng 1 trang!). Khi Logo nằm trái & Barcode/QR nằm phải trên cùng 1 hàng thì dùng `leftImageBbox` và `rightImageBbox` trong 1 block `TWO_COLUMN`.
        3. BẮT BUỘC GIỮ BỐ CỤC 2–4 CỘT, KHUNG VIỀN & MÀU SẮC (VÉ MÁY BAY / HÓA ĐƠN / TỜ RƠI / CV):
           - TUYỆT ĐỐI KHÔNG gộp văn bản nhiều cột (ví dụ phần `CÁC BƯỚC TIẾP THEO` có 2 cột hướng dẫn + 1 khung hộp thông tin bên phải) thành 1 danh sách dọc làm trộn lẫn thứ tự! PHẢI dùng `MULTI_COLUMN` với đúng số cột trong `columns` (2–4 cột), `columnWidthsPct`, và nếu cột nào có khung viền riêng (như khung `HẠNG / MÃ ĐẶT CHỖ / SỐ VÉ`) thì điền màu viền vào `columnBorderColors` (ví dụ `["", "", "8B1A2B"]`).
           - Giữ nguyên màu chữ đặc trưng của tài liệu bằng `"textColor": "RRGGBB"` (ví dụ đỏ đô `"8B1A2B"`, xanh dương `"1565C0"`) hoặc bọc màu trực tiếp trong chuỗi bằng `[#RRGGBB]...[/#]`. Giữ đúng cỡ chữ lớn (24–32pt) cho mã sân bay/tiêu đề nổi bật (`HAN`, `SGN`).
           - Với bảng thông tin ngang không kẻ lưới xám (như thanh `CHUYẾN BAY / GHẾ / GIỜ LÊN MÁY BAY / NHÓM / CỬA`), đặt `"borderless": true` (và `"borderColor": "8B1A2B"` nếu có khung viền ngoài màu đỏ/xanh bao quanh).
        4. BẮT BUỘC GIỮ BẢNG CHỈNH SỬA ĐƯỢC, CON DẤU, CHỮ KÝ & HÌNH ẢNH MINH HỌA:
           - **TUYỆT ĐỐI KHÔNG CẮT BẢNG DỮ LIỆU THÀNH ẢNH & KHÔNG DÙNG `MULTI_COLUMN` CHO BẢNG KẺ Ô**: Mọi bảng dữ liệu có kẻ ô lưới (như bảng danh sách dự án STT / Năm / Hạng mục / Tên công trình / Giá trị trên trang đôi Hồ sơ năng lực) BẮT BUỘC phải xuất thành khối `"type": "TABLE"` có đầy đủ `headers` và từng dòng `rows` (điền mã màu thanh tiêu đề vào `"fillColor"`, ví dụ `"0B6CB8"`). KHÔNG BAO GIỜ dùng `IMAGE`, `leftImageBbox`/`rightImageBbox`, hay `MULTI_COLUMN` để thay thế cho bảng dữ liệu `TABLE`!
           - CHỈ dùng `IMAGE` cho **ảnh chụp thật, hình vẽ kỹ thuật, sơ đồ, logo, hoặc cụm ảnh chụp hợp đồng thu nhỏ** (như mục `CÁC HỢP ĐỒNG TIÊU BIỂU` bên nửa phải Trang 2: gom TRỌN BỘ lưới ảnh hợp đồng vào 1 block `IMAGE` duy nhất để không bị cắt ngang thân tờ hợp đồng).
           - Khi phần ký tên trong `TWO_COLUMN` THỰC SỰ CÓ con dấu tròn/vuông hoặc nét chữ ký viết tay, PHẢI điền `rightImageBbox: [ymin, xmin, ymax, xmax]` (CHỈ ôm sát RIÊNG nét ký/con dấu ở giữa). Nếu chỗ ký để trống chưa ký thì KHÔNG tạo `IMAGE` / `rightImageBbox`.
           - KHÔNG cắt ngày tháng/số liệu viết tay trong bảng (như `6/3/2027`) thành `IMAGE` — hãy điền thẳng chữ vào bảng `TABLE`.
           - Với trang đôi Brochure / Hồ sơ năng lực: xuất lần lượt `TABLE` nửa trái → `TABLE` nửa phải (nếu có 2 bảng), hoặc `TABLE` nửa trái → `TITLE`/`HEADING` + `IMAGE` nửa phải. Hệ thống Word sẽ tự đặt song song 2 bên trên cùng 1 trang Ngang!
           - Khi cuối trang có 3–4 mục ký tên nằm ngang cùng 1 hàng, PHẢI dùng **1 block `MULTI_COLUMN` 3–4 cột**. Với mã vạch (barcode), `bbox` chỉ ôm chặt RIÊNG phần vạch đen của mã vạch. Trong ô bảng `TABLE`, KHÔNG ghi chữ `[Image]`.
        5. BẮT BUỘC GIỮ NGUYÊN IN ĐẬM / IN NGHIÊNG TRONG TỪNG ĐOẠN: Khi trong 1 đoạn văn có phần chữ **in đậm**, *in nghiêng* (đặc biệt là các câu trích dẫn điều luật trong dấu ngoặc kép `*"..."*`, cụm `***Trả lời:***`, tiêu đề mục `**1.1.**`), PHẢI bọc chính xác bằng `**...**`, `*...*`, `***...***` trong trường `"text"`. Đặt `"firstLineIndent": true` và `"align": "JUSTIFY"` CHỈ cho đoạn văn dài (>= 60 ký tự) có thụt đầu dòng; KHÔNG đặt `"JUSTIFY"` cho dòng ngắn (< 50 ký tự) hay dòng đáp án trắc nghiệm. Dùng `TABLE` cho bảng biểu đúng số cột. Không dùng `BULLET` cho dòng đã có sẵn `a)`, `b)`, `1.`, `-`.
        6. ĐỀ THI / CÔNG THỨC TOÁN HỌC & HÌNH VẼ: Mọi công thức toán học (phân số, căn bậc hai, số mũ, chỉ số dưới, góc `\widehat{ABC}`, hệ phương trình `\begin{cases}...\end{cases}`, kí hiệu `\pi, \le, \ge, \Leftrightarrow, \perp, \parallel, \Delta`) PHẢI bọc chuẩn LaTeX `${'$'}...${'$'}` (hoặc `${'$'}${'$'}...${'$'}${'$'}` cho công thức đứng riêng dòng) — hệ thống sẽ tự chuyển sang Microsoft Word Equation gốc chỉnh sửa được! KHÔNG chép lặp dòng header/footer lặp lại ở đầu/chân mỗi trang (ví dụ tên giáo viên, số trang, tiêu đề lặp đầu trang). Với hình vẽ hình học/đồ thị/biểu đồ (`IMAGE`), đặt `bbox` ôm CHẶT đúng vùng hình vẽ + nhãn điểm (`A, B, C, O, x, y`), KHÔNG cắt lẹm sang dòng chữ câu hỏi/đáp án phía trên hoặc phía dưới.
        """.trimIndent()

      if (imagePaths.size <= 1) {
        onProgress?.invoke("Đang chuyển nhanh ${imagePaths.size.coerceAtLeast(1)} trang sang Word...")
        return@withContext runCatching {
          extractFastWordBatch(endpoint, imagePaths, documentText, systemPrompt, pageOffset = 0)
        }.getOrElse { err ->
          if (imagePaths.size == 1) {
            extractFastWordSinglePageWithRecovery(endpoint, imagePaths[0], systemPrompt, pageOffset = 0)
          } else {
            throw err
          }
        }
      }

      // Process 1 page per Gemini call in parallel (up to 3 concurrent to prevent burst 429 rate-limits)
      // so consecutive pages with identical templates are NEVER skipped and every page gets full layout!
      val total = imagePaths.size
      val semaphore = Semaphore(permits = 3)
      val completedPages = AtomicInteger(0)
      onProgress?.invoke("Đang chuyển song song $total trang sang Word...")

      val chunkResults =
        coroutineScope {
          imagePaths
            .mapIndexed { pageIdx, singlePath ->
              async(Dispatchers.IO) {
                semaphore.withPermit {
                  val pageRes =
                    extractFastWordSinglePageWithRecovery(
                      endpoint = endpoint,
                      singlePath = singlePath,
                      systemPrompt = systemPrompt,
                      pageOffset = pageIdx,
                    )
                  val done = completedPages.incrementAndGet()
                  onProgress?.invoke("Chuyển Word nhanh: xong $done/$total trang...")
                  pageIdx to pageRes
                }
              }
            }
            .awaitAll()
            .sortedBy { it.first }
        }
      mergeChunkResults(chunkResults)
    }

  /**
   * Resilient 1-page fallback when a multi-page JSON batch hits RECITATION / MAX_TOKENS / empty candidate:
   * 1) Try 1-page structured JSON;
   * 2) If empty/truncated, retry in plain-text OCR mode (expectJson = false) and wrap into editable paragraphs;
   * 3) Last resort: embed the single page as an IMAGE block so the remaining pages still export cleanly!
   */
  private fun extractFastWordSinglePageWithRecovery(
    endpoint: GeminiEndpointConfig,
    singlePath: String,
    systemPrompt: String,
    pageOffset: Int,
  ): AiAnalysisResult {
    // Attempt 1: Fast structured JSON (tables, signatures, barcodes, Portrait/Landscape)
    val structured =
      runCatching {
        extractFastWordBatch(endpoint, listOf(singlePath), null, systemPrompt, pageOffset = pageOffset, fastMode = true)
      }.getOrNull()
    if (structured != null && structured.layout.blocks.isNotEmpty()) {
      return structured
    }

    // Attempt 2: Retry structured JSON after brief 1.5s backoff with full-quality model
    // so a transient 429 rate-limit or JSON hiccup NEVER degrades a structured invoice page
    // into broken plain-text offline OCR!
    runCatching { Thread.sleep(1500L) }
    val retriedStructured =
      runCatching {
        extractFastWordBatch(endpoint, listOf(singlePath), null, systemPrompt, pageOffset = pageOffset, fastMode = false)
      }.getOrNull()
    if (retriedStructured != null && retriedStructured.layout.blocks.isNotEmpty()) {
      return retriedStructured
    }

    val plainText =
      runCatching {
        val contents = buildJsonArray {
          addJsonObject {
            put("role", "user")
            put(
              "parts",
              buildDocumentParts(
                imagePaths = listOf(singlePath),
                documentText = null,
                instruction =
                  "Hãy OCR và chép lại toàn bộ văn bản trong ảnh trang ${pageOffset + 1} thành văn bản tiếng Việt thuần (giữ **in đậm** và *in nghiêng* nếu có, mỗi đoạn 1 dòng). Không giải thích thêm.",
                maxImageEdge = 1024,
                jpegQuality = 75,
              ),
            )
          }
        }
      val (raw, _) =
          callGeminiWithFallback(
            endpoint = endpoint,
            systemPrompt = "Bạn là công cụ OCR tiếng Việt chính xác. Chỉ xuất nội dung văn bản trong ảnh.",
            contents = contents,
            expectJson = false,
            temperature = 0.25,
            maxOutputTokens = 8192,
            fastMode = true,
          )
        raw.trim()
      }.getOrNull()

    if (!plainText.isNullOrBlank()) {
      val blocks =
        plainText
          .lines()
          .map { it.trim() }
          .filter { it.isNotEmpty() }
          .map { line ->
            DocumentBlock(
              type = "PARAGRAPH",
              text = line,
              align = "JUSTIFY",
              firstLineIndent = true,
              fontSizePt = 13,
            )
          }
      return AiAnalysisResult(
        documentType = "Văn bản",
        extractedText = plainText,
        correctedText = plainText,
        layout = DocumentLayout(orientation = "PORTRAIT", fontFamily = "Times New Roman", blocks = blocks),
        auditReport = AuditReport(overallStatus = "PASS", summary = "Chế độ Chuyển Word nhanh."),
      )
    }

    // Fallback 2: On-device Google ML Kit OCR (100% offline, ZERO RECITATION/quota filter!)
    // Rescues verbatim legal/government pages (e.g. pages 2, 4, 5) into 100% editable Word text!
    val mlKitText = runOfflineMlKitOcr(singlePath)
    if (!mlKitText.isNullOrBlank()) {
      val blocks =
        mlKitText
          .split(Regex("\\n\\s*\\n"))
          .map { it.replace(Regex("\\s+"), " ").trim() }
          .filter { it.isNotEmpty() && !Regex("^\\d{1,3}$").matches(it) }
          .map { para ->
            val isHeading = para.startsWith("Trả lời:", ignoreCase = true)
            DocumentBlock(
              type = "PARAGRAPH",
              text = if (isHeading) "***$para***" else para,
              align = if (isHeading) "LEFT" else "JUSTIFY",
              firstLineIndent = true,
              fontSizePt = 13,
            )
          }
      return AiAnalysisResult(
        documentType = "Văn bản",
        extractedText = mlKitText,
        correctedText = mlKitText,
        layout = DocumentLayout(orientation = "PORTRAIT", fontFamily = "Times New Roman", blocks = blocks),
        auditReport = AuditReport(overallStatus = "PASS", summary = "Chế độ Chuyển Word nhanh (OCR offline cứu trang)."),
      )
    }

    // Last resort: embed the single page as an IMAGE block if completely blank/unreadable
    return AiAnalysisResult(
      documentType = "Văn bản",
      extractedText = "[Trang ${pageOffset + 1}]",
      correctedText = "[Trang ${pageOffset + 1}]",
      layout =
        DocumentLayout(
          orientation = "PORTRAIT",
          fontFamily = "Times New Roman",
          blocks =
            listOf(
              DocumentBlock(
                type = "IMAGE",
                pageIndex = 0,
                bbox = listOf(0, 0, 1000, 1000),
                align = "CENTER",
                widthPercent = 94,
              )
            ),
        ),
      auditReport = AuditReport(overallStatus = "PASS", summary = "Chế độ Chuyển Word nhanh."),
    )
  }

  private fun extractFastWordBatch(
    endpoint: GeminiEndpointConfig,
    imagePaths: List<String>,
    documentText: String?,
    systemPrompt: String,
    pageOffset: Int,
    fastMode: Boolean = true,
  ): AiAnalysisResult {
    val pageHint =
      if (pageOffset > 0) " (trang ${pageOffset + 1}..${pageOffset + imagePaths.size})"
      else ""
    val contents = buildJsonArray {
      addJsonObject {
        put("role", "user")
        put(
          "parts",
          buildDocumentParts(
            imagePaths = imagePaths,
            documentText = documentText,
            instruction =
              "Chuyển toàn bộ tài liệu$pageHint sang JSON `layout.blocks` để xuất Word chỉnh sửa được. BẮT BUỘC: (1) mọi bảng dữ liệu PHẢI xuất thành khối `TABLE` gõ sửa được 100%, TUYỆT ĐỐI KHÔNG cắt bảng thành ảnh `IMAGE` hay `leftImageBbox`/`rightImageBbox`!; (2) giữ đúng font Times New Roman cỡ 13 (công văn) hoặc Arial 11 (phiếu bảng/hồ sơ năng lực) và màu tiêu đề bảng `fillColor`; (3) giữ chữ **in đậm**, *in nghiêng*, khối 2 cột `TWO_COLUMN` và 3–4 cột ngang `MULTI_COLUMN`; (4) CHỈ dùng `IMAGE` cho ảnh chụp thật/ảnh hợp đồng thu nhỏ/sơ đồ/logo và chữ ký/con dấu thật. KHÔNG kiểm lỗi.",
            maxImageEdge = 1408,
            jpegQuality = 82,
          ),
        )
      }
    }
    val (text, _) =
      callGeminiWithFallback(
        endpoint = endpoint,
        systemPrompt = systemPrompt,
        contents = contents,
        expectJson = true,
        temperature = 0.05,
        maxOutputTokens = 16384,
        fastMode = fastMode,
      )
    val parsed = json.decodeFromString<AiAnalysisResult>(cleanJsonResponse(text))
    val synthesizedText =
      parsed.extractedText.ifBlank { flattenBlocksToPlainText(parsed.layout.blocks) }
    return parsed.copy(
      extractedText = synthesizedText,
      correctedText = synthesizedText,
      auditReport =
        AuditReport(
          overallStatus = "PASS",
          summary = "Chế độ Chuyển Word nhanh (không kiểm lỗi — tối ưu tốc độ tối đa).",
        ),
    )
  }

  /** Runs on-device ML Kit Text Recognition to rescue pages blocked by Gemini RECITATION. */
  private fun runOfflineMlKitOcr(imagePath: String): String? {
    val bmp = runCatching { BitmapFactory.decodeFile(imagePath) }.getOrNull() ?: return null
    val recognizer = runCatching { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }.getOrNull()
    if (recognizer == null) {
      bmp.recycle()
      return null
    }
    return try {
      val input = InputImage.fromBitmap(bmp, 0)
      val result = Tasks.await(recognizer.process(input), 12, TimeUnit.SECONDS)
      val paragraphs =
        result.textBlocks
          .sortedBy { it.boundingBox?.top ?: 0 }
          .mapNotNull { block ->
            val joined =
              block.lines
                .sortedBy { it.boundingBox?.top ?: 0 }
                .joinToString(" ") { it.text.trim() }
                .trim()
            joined.takeIf { it.isNotEmpty() }
          }
      paragraphs.joinToString("\n\n").takeIf { it.isNotBlank() }
    } catch (_: Exception) {
      null
    } finally {
      runCatching { recognizer.close() }
      bmp.recycle()
    }
  }

  /** Locally flattens [DocumentBlock]s into readable plain text at zero AI token cost. */
  internal fun flattenBlocksToPlainText(blocks: List<DocumentBlock>): String {
    if (blocks.isEmpty()) return ""
    val sb = StringBuilder()
    blocks.forEach { block ->
      when (block.type.uppercase()) {
        "TWO_COLUMN" -> {
          val left = block.leftLines.joinToString("\n").trim()
          val right = block.rightLines.joinToString("\n").trim()
          if (left.isNotEmpty() && right.isNotEmpty()) sb.appendLine("$left  |  $right")
          else if (left.isNotEmpty()) sb.appendLine(left)
          else if (right.isNotEmpty()) sb.appendLine(right)
        }
        "KEY_VALUE" -> {
          val line = listOf(block.label.trim(), block.value.trim()).filter { it.isNotEmpty() }.joinToString(" ")
          if (line.isNotEmpty()) sb.appendLine(line)
        }
        "TABLE" -> {
          if (block.tableTitle.isNotBlank()) sb.appendLine(block.tableTitle.trim())
          if (block.headers.isNotEmpty()) sb.appendLine(block.headers.joinToString(" | "))
          block.rows.forEach { row ->
            if (row.any { it.isNotBlank() }) sb.appendLine(row.joinToString(" | "))
          }
        }
        "PAGE_BREAK" -> sb.appendLine("\n---\n")
        "IMAGE" -> {
          if (block.caption.isNotBlank()) sb.appendLine("[Hình: ${block.caption.trim()}]")
        }
        else -> {
          val t = block.text.trim()
          if (t.isNotEmpty()) sb.appendLine(t)
        }
      }
    }
    return sb.toString().trim()
  }

  private fun analyzePagesBatch(
    endpoint: GeminiEndpointConfig,
    imagePaths: List<String>,
    documentText: String?,
    systemPrompt: String,
    pageOffset: Int,
  ): AiAnalysisResult {
    val pageHint =
      if (pageOffset > 0) " (đây là trang ${pageOffset + 1}..${pageOffset + imagePaths.size} của tài liệu nhiều trang)"
      else ""
    val contents = buildJsonArray {
      addJsonObject {
        put("role", "user")
        put(
          "parts",
          buildDocumentParts(
            imagePaths,
            documentText,
            "Hãy scan toàn bộ nội dung tài liệu$pageHint, tái tạo chính xác 100% bố cục gốc vào layout.blocks (bao gồm đầy đủ văn bản, bảng, 2 cột, căn lề, đậm/nghiêng VÀ tất cả hình vẽ hình học/sơ đồ/biểu đồ/logo/khung ô ly bằng khối IMAGE có tọa độ bbox [ymin, xmin, ymax, xmax] 0..1000) và kiểm tra lỗi dấu chấm, dấu phẩy, chính tả cũng như tất cả phép tính cộng trừ nhân chia.",
          ),
        )
      }
    }
    val (text, _) =
      callGeminiWithFallback(
        endpoint,
        systemPrompt,
        contents,
        expectJson = true,
        temperature = 0.1,
        maxOutputTokens = 16384,
      )
    return json.decodeFromString<AiAnalysisResult>(cleanJsonResponse(text))
  }

  /**
   * Decides whether to insert an explicit Word `PAGE_BREAK` between two adjacent scanned pages:
   * - Returns `false` ONLY when page k clearly ends mid-sentence and page k+1 continues that
   *   sentence (flowing multi-page reports/circulars), preventing 9-page docs from turning into 18.
   * - Returns `true` for independent forms, invoices, terms sheets, and pages starting with a
   *   TITLE / TWO_COLUMN / HEADING / TABLE / IMAGE or following a signature footer so each original
   *   page stays cleanly on its own Word page!
   */
  internal fun shouldInsertPageBreakBetween(
    prevLast: DocumentBlock,
    nextFirst: DocumentBlock,
  ): Boolean {
    val prevType = prevLast.type.uppercase()
    val nextType = nextFirst.type.uppercase()
    if (prevType == "TWO_COLUMN" || prevType == "MULTI_COLUMN") return true
    if (nextType == "TITLE" || nextType == "TWO_COLUMN" || nextType == "MULTI_COLUMN" || nextType == "IMAGE") {
      return true
    }
    if ((prevType == "PARAGRAPH" || prevType == "BULLET") &&
      (nextType == "PARAGRAPH" || nextType == "BULLET")
    ) {
      val prevText = prevLast.text.trim().trimEnd('*', '_', ' ')
      val nextText = nextFirst.text.trim().trimStart('*', '_', ' ')
      val endsWithTerminal =
        prevText.isEmpty() || prevText.last() in charArrayOf('.', ':', '!', '?', ';', ')', '"', '”', '…')
      val nextStartsLowercase = nextText.firstOrNull()?.isLowerCase() == true
      if (!endsWithTerminal && nextStartsLowercase) {
        return false
      }
    }
    return true
  }

  /** Merges sequential multi-page chunk results into one unified [AiAnalysisResult]. */
  internal fun mergeChunkResults(chunks: List<Pair<Int, AiAnalysisResult>>): AiAnalysisResult {
    if (chunks.isEmpty()) return AiAnalysisResult()
    if (chunks.size == 1 && chunks[0].first == 0) return chunks[0].second

    val first = chunks[0].second
    val mergedBlocks = mutableListOf<DocumentBlock>()
    chunks.forEachIndexed { chunkIdx, (pageOffset, res) ->
      val chunkBlocks =
        res.layout.blocks.filterNot { it.type.equals("PAGE_BREAK", ignoreCase = true) }
      if (chunkIdx > 0 && mergedBlocks.isNotEmpty() && chunkBlocks.isNotEmpty()) {
        if (shouldInsertPageBreakBetween(mergedBlocks.last(), chunkBlocks.first())) {
          mergedBlocks.add(DocumentBlock(type = "PAGE_BREAK"))
        }
      }
      chunkBlocks.forEach { block ->
        val hasImageRef =
          block.type.equals("IMAGE", ignoreCase = true) ||
            block.leftImageBbox.size == 4 ||
            block.rightImageBbox.size == 4 ||
            block.columnImageBboxes.any { it.size == 4 }
        val remapped =
          if (hasImageRef) {
            block.copy(pageIndex = block.pageIndex + pageOffset)
          } else {
            // Stamp source pageIndex onto every block so DocumentExporter knows the exact
            // Portrait/Landscape orientation of each page when generating Word sections!
            block.copy(pageIndex = pageOffset)
          }
        mergedBlocks.add(remapped)
      }
    }

    val allIssues = chunks.flatMap { it.second.auditReport.punctuationAndSpellingIssues }
    val allMath = chunks.flatMap { it.second.auditReport.mathChecks }
    val overallStatus =
      when {
        chunks.any { it.second.auditReport.overallStatus.equals("ERROR", ignoreCase = true) } -> "ERROR"
        chunks.any { it.second.auditReport.overallStatus.equals("WARNING", ignoreCase = true) } -> "WARNING"
        else -> "PASS"
      }
    val mergedSummary =
      chunks
        .map { it.second.auditReport.summary.trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(" ")

    return AiAnalysisResult(
      documentType = first.documentType,
      extractedText = chunks.map { it.second.extractedText.trim() }.filter { it.isNotBlank() }.joinToString("\n\n"),
      correctedText = chunks.map { it.second.correctedText.trim() }.filter { it.isNotBlank() }.joinToString("\n\n"),
      layout =
        DocumentLayout(
          orientation = first.layout.orientation,
          fontFamily = first.layout.fontFamily,
          blocks = mergedBlocks,
        ),
      tables = chunks.flatMap { it.second.tables },
      slides = chunks.flatMap { it.second.slides },
      auditReport =
        AuditReport(
          overallStatus = overallStatus,
          summary = mergedSummary,
          punctuationAndSpellingIssues = allIssues,
          mathChecks = allMath,
        ),
    )
  }

  // ==================== 2. CONTRACT REVIEW ====================
  suspend fun reviewContract(
    endpoint: GeminiEndpointConfig,
    imagePaths: List<String>,
    documentText: String? = null,
  ): ContractReviewResult =
    withContext(Dispatchers.IO) {
      val systemPrompt =
        """
        Bạn là luật sư thương mại cao cấp tại Việt Nam chuyên soi hợp đồng.
        CHỈ trả về 1 JSON object hợp lệ đúng cấu trúc sau:
        {
          "contractTitle": "Tên hợp đồng",
          "parties": ["Bên A...", "Bên B..."],
          "overallRiskLevel": "LOW | MEDIUM | HIGH",
          "executiveSummary": "Tóm tắt ngắn gọn bằng tiếng Việt",
          "keyClauses": [{"sectionRef": "Điều 1", "title": "Tên điều khoản", "summary": "Tóm tắt"}],
          "riskAlerts": [
            {
              "severity": "HIGH | MEDIUM | LOW",
              "category": "Phạt vi phạm / Thời hạn thanh toán / Chấm dứt / Bồi thường / Bảo mật / Pháp lý",
              "clauseQuote": "Trích dẫn đoạn gây bất lợi",
              "riskExplanation": "Giải thích rủi ro thực tế",
              "suggestedRevision": "Đề xuất câu chữ chỉnh sửa cân bằng hơn"
            }
          ],
          "negotiationTips": ["Gợi ý thương lượng 1", "Gợi ý thương lượng 2"]
        }
        """.trimIndent()

      val contents = buildJsonArray {
        addJsonObject {
          put("role", "user")
          put(
            "parts",
            buildDocumentParts(
              imagePaths,
              documentText,
              "Hãy soi kỹ hợp đồng này: tóm tắt điều khoản chính, cảnh báo toàn bộ điều khoản bất lợi (phạt vi phạm, thời hạn thanh toán, chấm dứt hợp đồng, trách nhiệm bồi thường) và gợi ý thương lượng.",
            ),
          )
        }
      }
      val (text, _) = callGeminiWithFallback(endpoint, systemPrompt, contents, expectJson = true, temperature = 0.15)
      json.decodeFromString<ContractReviewResult>(cleanJsonResponse(text))
    }

  // ==================== 3. BILINGUAL TRANSLATION ====================
  suspend fun translateBilingual(
    endpoint: GeminiEndpointConfig,
    imagePaths: List<String>,
    documentText: String? = null,
    direction: TranslationDirection = TranslationDirection.AUTO,
  ): BilingualTranslationResult =
    withContext(Dispatchers.IO) {
      val dirPrompt =
        when (direction) {
          TranslationDirection.EN_TO_VI -> "Dịch từ Tiếng Anh sang Tiếng Việt (giữ nguyên ý, con số, thuật ngữ)."
          TranslationDirection.VI_TO_EN -> "Dịch từ Tiếng Việt sang Tiếng Anh chuyên nghiệp (giữ nguyên ý, con số, thuật ngữ)."
          TranslationDirection.AUTO -> "Tự động phát hiện ngôn ngữ Anh <-> Việt; nếu gốc là tiếng Anh dịch sang tiếng Việt, nếu gốc tiếng Việt dịch sang tiếng Anh."
        }
      val systemPrompt =
        """
        Bạn là biên dịch viên chuyên nghiệp dịch thuật song ngữ Anh – Việt.
        CHỈ trả về 1 JSON object hợp lệ đúng cấu trúc sau:
        {
          "documentTitle": "Tiêu đề tài liệu",
          "detectedSourceLanguage": "Tiếng Anh / Tiếng Việt",
          "targetLanguage": "Tiếng Việt / Tiếng Anh",
          "summary": "Tóm tắt ngắn",
          "segments": [
            {"section": "Mục/Đoạn 1", "sourceText": "Nguyên văn gốc", "translatedText": "Bản dịch giữ nguyên ý", "terminologyNotes": "Ghi chú thuật ngữ nếu có"}
          ],
          "fullTranslatedText": "Toàn văn bản dịch hoàn chỉnh"
        }
        """.trimIndent()

      val contents = buildJsonArray {
        addJsonObject {
          put("role", "user")
          put("parts", buildDocumentParts(imagePaths, documentText, dirPrompt))
        }
      }
      val (text, _) = callGeminiWithFallback(endpoint, systemPrompt, contents, expectJson = true, temperature = 0.15)
      json.decodeFromString<BilingualTranslationResult>(cleanJsonResponse(text))
    }

  // ==================== 4. MEETING RECORDER & MIND MAP ====================
  suspend fun analyzeMeeting(
    endpoint: GeminiEndpointConfig,
    audioFilePath: String?,
    audioMimeType: String = "audio/mp4",
    notesText: String? = null,
  ): MeetingAnalysisResult =
    withContext(Dispatchers.IO) {
      val systemPrompt =
        """
        Bạn là Thư ký AI chuyên nghiệp nghe ghi âm cuộc họp, chuyển thành văn bản và vẽ sơ đồ cấu trúc cuộc họp bằng tiếng Việt.
        CHỈ trả về 1 JSON object hợp lệ đúng cấu trúc sau:
        {
          "meetingTitle": "Tên cuộc họp",
          "summary": "Tóm tắt súc tích",
          "transcript": "Bản ghi chi tiết lời thoại cuộc họp",
          "keyDecisions": ["Quyết định 1", "Quyết định 2"],
          "actionItems": [{"task": "Đầu việc", "owner": "Người phụ trách", "deadline": "Hạn chót"}],
          "structureMap": {
            "centralTopic": "Chủ đề trung tâm cuộc họp",
            "branches": [
              {"topic": "Nhánh chủ đề 1", "subPoints": ["Ý con 1", "Ý con 2"], "owner": "Người/Nhóm phụ trách"}
            ]
          }
        }
        """.trimIndent()

      val parts = buildJsonArray {
        audioFilePath?.let { path ->
          val f = File(path)
          if (!f.exists()) error("Không tìm thấy file ghi âm cuộc họp.")
          MeetingAudioHelper.validateAudioFileSize(f.length())?.let { sizeErr -> error(sizeErr) }
          val safeMime = MeetingAudioHelper.normalizeGeminiAudioMime(audioMimeType, f.name)
          add(encodeFilePart(path, safeMime))
        }
        if (!notesText.isNullOrBlank()) {
          addJsonObject { put("text", "Ghi chú bổ sung: ${notesText.trim()}") }
        }
        addJsonObject {
          put(
            "text",
            "Hãy nghe toàn bộ cuộc họp, chuyển thành văn bản tiếng Việt chính xác (transcript, phân tách lượt nói rõ ràng nếu có nhiều người), tổng hợp quyết định, đầu việc và vẽ sơ đồ cấu trúc cuộc họp (structureMap) đầy đủ các nhánh.",
          )
        }
      }
      val contents = buildJsonArray {
        addJsonObject {
          put("role", "user")
          put("parts", parts)
        }
      }
      val (text, _) =
        callGeminiWithFallback(
          endpoint = endpoint,
          systemPrompt = systemPrompt,
          contents = contents,
          expectJson = true,
          temperature = 0.2,
          maxOutputTokens = 16384,
          longRunning = true,
        )
      json.decodeFromString<MeetingAnalysisResult>(cleanJsonResponse(text))
    }

  // ==================== 5. BUSINESS CARD ====================
  suspend fun extractBusinessCard(
    endpoint: GeminiEndpointConfig,
    imagePaths: List<String>,
  ): BusinessCardResult =
    withContext(Dispatchers.IO) {
      val systemPrompt =
        """
        Bạn là AI chuyên đọc danh thiếp (Business Card OCR).
        CHỈ trả về 1 JSON object hợp lệ đúng cấu trúc sau:
        {
          "fullName": "Họ và tên",
          "jobTitle": "Chức vụ",
          "company": "Tên công ty",
          "phones": ["0901234567"],
          "emails": ["email@company.com"],
          "website": "https://...",
          "address": "Địa chỉ",
          "notes": "Ghi chú khác nếu có"
        }
        """.trimIndent()

      val contents = buildJsonArray {
        addJsonObject {
          put("role", "user")
          put(
            "parts",
            buildDocumentParts(
              imagePaths,
              null,
              "Đọc chính xác thông tin danh thiếp này để lưu vào Danh bạ điện thoại.",
            ),
          )
        }
      }
      val (text, _) = callGeminiWithFallback(endpoint, systemPrompt, contents, expectJson = true, temperature = 0.1)
      json.decodeFromString<BusinessCardResult>(cleanJsonResponse(text))
    }

  // ==================== 6. QUICK EMAIL ====================
  suspend fun draftQuickEmail(
    endpoint: GeminiEndpointConfig,
    sourceContent: String,
    audience: EmailAudience,
    extraInstruction: String? = null,
  ): EmailDraftResult =
    withContext(Dispatchers.IO) {
      val audienceDesc =
        when (audience) {
          EmailAudience.BOSS -> "Báo cáo Sếp / Lãnh đạo (ngắn gọn, rõ số liệu/rủi ro, có đề xuất)"
          EmailAudience.CLIENT -> "Gửi Khách hàng / Đối tác (trang trọng, thiện chí, rõ bước tiếp theo)"
          EmailAudience.TEAM -> "Gửi Nội bộ Team (rõ đầu việc, người phụ trách và hạn chót)"
        }
      val systemPrompt =
        """
        Bạn là trợ lý soạn Email công việc chuyên nghiệp bằng tiếng Việt.
        CHỈ trả về 1 JSON object hợp lệ đúng cấu trúc sau:
        {
          "subject": "Tiêu đề email rõ ràng",
          "body": "Nội dung email hoàn chỉnh sẵn sàng gửi (có lời chào và chữ ký mẫu)",
          "toneSummary": "Phong cách email (vd: Chuyên nghiệp - Báo cáo Sếp)"
        }
        """.trimIndent()

      val prompt =
        buildString {
          appendLine("Đối tượng nhận: $audienceDesc")
          if (!extraInstruction.isNullOrBlank()) appendLine("Yêu cầu thêm: ${extraInstruction.trim()}")
          appendLine("--- NỘI DUNG TÀI LIỆU / BIÊN BẢN ---")
          appendLine(sourceContent.trim().take(60_000))
          appendLine("--- HẾT ---")
          appendLine("Hãy soạn 1 email hoàn chỉnh dựa trên nội dung trên, không bịa thêm số liệu.")
        }
      val contents = buildJsonArray {
        addJsonObject {
          put("role", "user")
          putJsonArray("parts") { addJsonObject { put("text", prompt) } }
        }
      }
      val (text, _) = callGeminiWithFallback(endpoint, systemPrompt, contents, expectJson = true, temperature = 0.3)
      json.decodeFromString<EmailDraftResult>(cleanJsonResponse(text))
    }

  // ==================== 7. GEMINI AI CHAT ====================
  suspend fun sendChatMessage(
    endpoint: GeminiEndpointConfig,
    message: String,
    history: List<ChatMessage>,
    contextText: String? = null,
    imagePath: String? = null,
  ): GeminiChatResponse =
    withContext(Dispatchers.IO) {
      val systemPrompt =
        """
        Bạn là Trợ lý Gemini AI thông minh tích hợp trong ứng dụng Scan AI.
        Hỗ trợ hỏi đáp mọi vấn đề về văn bản, tài liệu scan, hóa đơn/phép tính, hợp đồng, dịch thuật Anh–Việt, biên bản cuộc họp và công việc hằng ngày.
        Trả lời bằng tiếng Việt rõ ràng, mạch lạc, dùng gạch đầu dòng và in đậm (**...**) các ý chính để dễ đọc trên điện thoại.
        """.trimIndent()

      val contents = buildJsonArray {
        history.takeLast(14).forEach { msg ->
          if (msg.text.isNotBlank()) {
            addJsonObject {
              put("role", if (msg.isUser) "user" else "model")
              putJsonArray("parts") { addJsonObject { put("text", msg.text) } }
            }
          }
        }
        addJsonObject {
          put("role", "user")
          putJsonArray("parts") {
            imagePath?.let { path ->
              val f = File(path)
              if (f.exists() && f.length() > 0) {
                add(encodeResizedJpegPart(path, maxEdge = 1280, quality = 78))
              }
            }
            val prompt =
              if (!contextText.isNullOrBlank()) {
                "--- NGỮ CẢNH ĐƯỢC GHIM ---\n${contextText.trim().take(40_000)}\n--- HẾT NGỮ CẢNH ---\n\nCâu hỏi: $message"
              } else {
                message.ifBlank { "Phân tích hình ảnh này giúp tôi." }
              }
            addJsonObject { put("text", prompt) }
          }
        }
      }
      val (reply, usedModel) =
        callGeminiWithFallback(endpoint, systemPrompt, contents, expectJson = false, temperature = 0.35)
      GeminiChatResponse(reply = reply, model = usedModel)
    }

  // ==================== 8. VOICE TRANSCRIPTION ====================
  suspend fun transcribeVoice(
    endpoint: GeminiEndpointConfig,
    audioFilePath: String,
    mimeType: String = "audio/mp4",
  ): VoiceTranscribeResponse =
    withContext(Dispatchers.IO) {
      val safeMime = MeetingAudioHelper.normalizeGeminiAudioMime(mimeType, File(audioFilePath).name)
      val contents = buildJsonArray {
        addJsonObject {
          put("role", "user")
          putJsonArray("parts") {
            add(encodeFilePart(audioFilePath, safeMime))
            addJsonObject {
              put(
                "text",
                "Nghe đoạn ghi âm này và chép lại CHÍNH XÁC thành văn bản tiếng Việt (giữ nguyên từ tiếng Anh nếu có). Chỉ trả về đúng lời nói, không thêm lời giải thích.",
              )
            }
          }
        }
      }
      val (transcript, _) =
        callGeminiWithFallback(
          endpoint,
          systemPrompt = "Bạn là bộ chuyển giọng nói thành văn bản chính xác.",
          contents = contents,
          expectJson = false,
          temperature = 0.05,
        )
      VoiceTranscribeResponse(transcript = transcript.trim())
    }

  // ==================== 9. TÁI TẠO TÀI LIỆU THÀNH PDF VECTOR (HTML5 + CSS + BARCODE/QR) ====================
  private fun encodeResizedJpegPart(filePath: String, maxEdge: Int = 1600, quality: Int = 85): JsonObject {
    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
    var bmp = BitmapFactory.decodeFile(filePath, opts) ?: error("Không đọc được ảnh: $filePath")
    val exifDeg =
      runCatching {
          when (ExifInterface(filePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
          }
        }
        .getOrDefault(0f)
    if (exifDeg != 0f) {
      val m = Matrix().apply { postRotate(exifDeg) }
      val rot = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
      if (rot !== bmp) bmp.recycle()
      bmp = rot
    }
    if (bmp.width > maxEdge || bmp.height > maxEdge) {
      val scale = maxEdge.toFloat() / maxOf(bmp.width, bmp.height)
      val scaled =
        Bitmap.createScaledBitmap(
          bmp,
          (bmp.width * scale).roundToInt().coerceAtLeast(1),
          (bmp.height * scale).roundToInt().coerceAtLeast(1),
          true,
        )
      if (scaled !== bmp) bmp.recycle()
      bmp = scaled
    }
    val baos = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.JPEG, quality, baos)
    bmp.recycle()
    val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    return buildJsonObject {
      putJsonObject("inlineData") {
        put("mimeType", "image/jpeg")
        put("data", b64)
      }
    }
  }

  private fun stripHtmlFence(raw: String): String {
    var s = raw.trim()
    val fenceRegex = Regex("^```(?:html|HTML)?\\s*\\n?")
    s = s.replace(fenceRegex, "")
    if (s.endsWith("```")) s = s.removeSuffix("```")
    val docStart = s.indexOf("<!DOCTYPE", ignoreCase = true).takeIf { it >= 0 }
      ?: s.indexOf("<html", ignoreCase = true).takeIf { it >= 0 }
    if (docStart != null && docStart > 0) {
      s = s.substring(docStart)
    }
    val docEnd = s.lastIndexOf("</html>", ignoreCase = true)
    if (docEnd != -1) {
      s = s.substring(0, docEnd + 7)
    }
    return s.trim()
  }

  suspend fun reconstructVectorDocument(
    endpoint: GeminiEndpointConfig,
    imagePaths: List<String>,
    documentText: String? = null,
    onStageChange: ((String) -> Unit)? = null,
  ): VectorDocumentResult =
    withContext(Dispatchers.IO) {
      onStageChange?.invoke("Đang tối ưu ảnh (1600px) & đọc tài liệu...")

      val systemPrompt =
        """
        Bạn là chuyên gia số hóa & tái tạo tài liệu in ấn thành mã HTML5/CSS vector siêu sắc nét.
        Nhiệm vụ của bạn khi nhận ảnh chụp tài liệu (phiếu gửi hàng EMS, hóa đơn, biên lai, hợp đồng, bảng biểu...):

        QUY TẮC BẮT BUỘC:
        1. NHẬN DIỆN HƯỚNG GIẤY & KHUNG TRANG:
           - Tự nhận diện tài liệu gốc là giấy NGANG (landscape) hay DỌC (portrait).
           - Bắt buộc đặt thẻ `<meta name="scanai-orientation" content="landscape">` (nếu ngang) hoặc `<meta name="scanai-orientation" content="portrait">` (nếu dọc) trong `<head>`.
           - Cấu hình `@page { size: A4 landscape; margin: 8mm; }` (hoặc `A4 portrait` khớp tỷ lệ tài liệu gốc).
           - Nền trắng tuyệt đối (`background: #FFFFFF; color: #000000;`), sử dụng font: `font-family: 'Be Vietnam Pro', 'Segoe UI', Arial, sans-serif; -webkit-font-smoothing: antialiased; text-rendering: optimizeLegibility;`.
        2. PHÂN CẤP TYPOGRAPHY & ĐƯỜNG KẺ CHUẨN PHIẾU IN (TUYỆT ĐỐI KHÔNG IN ĐẬM TRÀN LAN):
           - **Khung bảng mảnh sắc nét:**
             * Bảng chính: `table { width: 100%; border-collapse: collapse; table-layout: fixed; border: 1.2px solid #000; page-break-inside: avoid; break-inside: avoid; }`
             * Ô bên trong: `td, th { box-sizing: border-box; border: 0.75px solid #222; padding: 5px 7px; vertical-align: top; word-wrap: break-word; overflow-wrap: break-word; }`
             * Khai báo rõ `width` theo `%` cho các cột (`<colgroup>`) tổng đúng 100%, không bao giờ tràn/đè cột.
           - **Phân cấp độ đậm nhạt rõ ràng:**
             * Tiêu đề chính (VD: "Đến: 793501..."): `font-size: 15px; font-weight: 700; color: #000;`
             * Nhãn mục (VD: "1. Họ tên, địa chỉ người gửi:", "8. Tổng cước:", "9. Khối lượng:"): `font-size: 10.5px; font-weight: 600; color: #222;`
             * Nội dung dữ liệu (Tên, địa chỉ, nội dung hàng hóa, ghi chú): `font-size: 11px; font-weight: 400; line-height: 1.35; color: #000;` (**chữ thường mảnh, KHÔNG in đậm tràn lan**).
             * Số liệu quan trọng (Tiền cước, COD, khối lượng, đơn giá): dùng class `.num` với `text-align: right; font-variant-numeric: tabular-nums; font-size: 11px; font-weight: 400;` — **CHỈ in đậm (`font-weight: 700`) con số tổng cước / tổng tiền quan trọng nhất**.
             * Chữ ghi chú nhỏ / Footer / Hotline: `font-size: 9.5px; font-weight: 400; color: #333; line-height: 1.3;`
           - **Header 1 hàng ngang gọn đẹp:** Logo/Tên dịch vụ (trái) + Mã vạch (giữa) + Ô SL/mã phụ (phải) đặt trong 1 hàng có `padding-top: 8px;` để không cắt đỉnh mã vạch.
        3. CHÍNH XÁC 100% NỘI DUNG — TUYỆT ĐỐI KHÔNG BỊA SỐ LIỆU:
           - Đọc đúng 100% tiếng Việt có dấu, con số, mã vận đơn, SĐT, địa chỉ, tiền COD, ngày giờ, trọng lượng, thuế VAT.
           - Nếu vùng nào quá mờ không đọc chắc chắn được, PHẢI điền `[Kiểm tra lại]` (không tự bịa).
           - Ô chữ ký tay / dấu mộc để trống gọn gàng kèm nhãn in (vd: "Chữ ký người gửi", "Dấu bưu cục").
        4. MÃ VẠCH (BARCODE) & MÃ QR — KHÔNG TỰ VẼ SVG & KHÔNG LẶP MÃ:
           - TUYỆT ĐỐI KHÔNG tự vẽ đường nét SVG hay ảnh cho mã vạch hoặc mã QR.
           - Xuất ĐÚNG thẻ placeholder chuẩn:
             * Mã vạch: `<svg class="ai-barcode" data-value="MÃ_VẬN_ĐƠN_CHÍNH_XÁC"></svg>`
             * Mã QR: `<div class="ai-qrcode" data-value="NỘI_DUNG_QR_HOẶC_MÃ_VẬN_ĐƠN"></div>`
           - QUAN TRỌNG: Thư viện JsBarcode đã tự in dòng chữ mã vận đơn ngay bên dưới mã vạch — TUYỆT ĐỐI KHÔNG viết thêm dòng text lặp lại mã vận đơn phía dưới thẻ `<svg class="ai-barcode">`.
           - Ô chứa mã QR để vừa vặn (`width: 84px; text-align: center; vertical-align: middle;`).
        5. ĐẦU RA:
           - CHỈ trả về DUY NHẤT 1 tài liệu HTML5 + CSS hoàn chỉnh (`<!DOCTYPE html>...</html>`), KHÔNG thêm bất kỳ lời giải thích nào bên ngoài mã HTML.
        """.trimIndent()

      val parts = buildJsonArray {
        imagePaths.forEach { path ->
          val f = File(path)
          if (f.exists() && f.length() > 0) {
            add(encodeResizedJpegPart(path, maxEdge = 1500, quality = 82))
          }
        }
        if (!documentText.isNullOrBlank()) {
          addJsonObject {
            put("text", "--- NỘI DUNG VĂN BẢN ---\n${documentText.trim().take(60_000)}\n--- HẾT ---")
          }
        }
        addJsonObject {
          put(
            "text",
            "Hãy tái tạo toàn bộ tài liệu này thành 1 file HTML5 + CSS nền trắng tinh chuẩn in PDF vector, giữ đúng bố cục bảng biểu, chính xác 100% chữ tiếng Việt & con số, dùng placeholder .ai-barcode và .ai-qrcode cho mã vạch/QR.",
          )
        }
      }

      onStageChange?.invoke("Gemini AI đang dựng lại bảng biểu & bố cục...")
      val contents = buildJsonArray {
        addJsonObject {
          put("role", "user")
          put("parts", parts)
        }
      }

      val (rawResponse, usedModel) =
        callGeminiWithFallback(
          endpoint = endpoint,
          systemPrompt = systemPrompt,
          contents = contents,
          expectJson = false,
          temperature = 0.1,
          maxOutputTokens = 8192,
        )

      onStageChange?.invoke("Đang tạo mã vạch/QR chuẩn & hoàn tất...")
      val cleanHtml = stripHtmlFence(rawResponse)
      val isLandscape =
        cleanHtml.contains("content=\"landscape\"", ignoreCase = true) ||
          cleanHtml.contains("content='landscape'", ignoreCase = true) ||
          cleanHtml.contains("A4 landscape", ignoreCase = true) ||
          cleanHtml.contains("A5 landscape", ignoreCase = true)

      VectorDocumentResult(
        rawHtml = cleanHtml,
        isLandscape = isLandscape,
        modelUsed = usedModel,
      )
    }
}
