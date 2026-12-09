import 'dotenv/config';
import express, { Request, Response } from 'express';
import cors from 'cors';
import helmet from 'helmet';
import rateLimit from 'express-rate-limit';
import { decryptApiKey } from './crypto.js';
import {
  analyzeMeetingAudio,
  analyzeScannedImages,
  AudioInput,
  ChatHistoryTurn,
  chatWithGemini,
  DocumentInput,
  draftQuickEmail,
  EmailAudience,
  extractBusinessCard,
  reviewContractDocument,
  ScanImageInput,
  transcribeVoiceAudio,
  translateBilingualDocument,
  TranslationDirection,
} from './geminiScanner.js';

const PORT = Number(process.env.PORT || 3001);
const APP_AUTH_TOKEN = process.env.APP_AUTH_TOKEN || '';
const MASTER_SECRET = process.env.MASTER_SECRET || '';
const ENCRYPTED_GEMINI_API_KEY = process.env.ENCRYPTED_GEMINI_API_KEY || '';
const GEMINI_MODEL = process.env.GEMINI_MODEL || 'gemini-2.5-flash';

let cachedGeminiApiKey: string | null = null;
if (ENCRYPTED_GEMINI_API_KEY && MASTER_SECRET) {
  try {
    cachedGeminiApiKey = decryptApiKey(ENCRYPTED_GEMINI_API_KEY, MASTER_SECRET);
    console.log('[ScanAI Backend] Gemini API Key decrypted in memory successfully.');
  } catch (err) {
    console.error('[ScanAI Backend] Failed to decrypt ENCRYPTED_GEMINI_API_KEY:', err);
  }
} else {
  console.warn(
    '[ScanAI Backend] ENCRYPTED_GEMINI_API_KEY or MASTER_SECRET is missing. Set them in .env before scanning.',
  );
}

const app = express();
app.use(helmet());
app.use(cors());
app.use(express.json({ limit: '45mb' }));

const apiLimiter = rateLimit({
  windowMs: 60 * 1000,
  max: 30,
  standardHeaders: true,
  legacyHeaders: false,
  message: { error: 'Quá nhiều yêu cầu, vui lòng thử lại sau 1 phút.' },
});

function validateAuth(req: Request, res: Response): string | null {
  if (APP_AUTH_TOKEN) {
    const clientToken = req.header('x-app-token');
    if (clientToken !== APP_AUTH_TOKEN) {
      res.status(401).json({ error: 'Unauthorized: invalid x-app-token' });
      return null;
    }
  }
  if (!cachedGeminiApiKey) {
    res.status(503).json({
      error: 'Server chưa cấu hình ENCRYPTED_GEMINI_API_KEY & MASTER_SECRET hợp lệ.',
    });
    return null;
  }
  return cachedGeminiApiKey;
}

function validateDocumentPayload(
  req: Request,
  res: Response,
): { apiKey: string; input: DocumentInput } | null {
  const apiKey = validateAuth(req, res);
  if (!apiKey) return null;

  const body = req.body as { images?: ScanImageInput[]; documentText?: string };
  const images = Array.isArray(body?.images) ? body.images : [];
  const documentText = typeof body?.documentText === 'string' ? body.documentText.trim() : '';

  if (images.length === 0 && documentText.length === 0) {
    res.status(400).json({ error: 'Thiếu ảnh scan (images) hoặc nội dung tài liệu (documentText).' });
    return null;
  }
  if (images.length > 10) {
    res.status(400).json({ error: 'Tối đa 10 trang ảnh mỗi lần phân tích.' });
    return null;
  }
  if (documentText.length > 120_000) {
    res.status(400).json({ error: 'Nội dung văn bản quá dài (tối đa 120.000 ký tự).' });
    return null;
  }

  return {
    apiKey,
    input: {
      images: images.length > 0 ? images : undefined,
      documentText: documentText.length > 0 ? documentText : undefined,
    },
  };
}

app.get('/health', (_req, res) => {
  res.json({
    ok: true,
    model: GEMINI_MODEL,
    keyConfigured: Boolean(cachedGeminiApiKey),
    features: [
      'scan-and-analyze',
      'contract-review',
      'translate-bilingual',
      'meeting-analyze',
      'business-card',
      'draft-email',
      'chat',
      'transcribe-voice',
    ],
  });
});

app.post('/api/v1/scan-and-analyze', apiLimiter, async (req, res) => {
  const validated = validateDocumentPayload(req, res);
  if (!validated) return;
  try {
    const result = await analyzeScannedImages(validated.apiKey, GEMINI_MODEL, validated.input);
    res.json(result);
  } catch (err) {
    console.error('[ScanAI Backend] scan-and-analyze error:', err);
    res.status(500).json({ error: err instanceof Error ? err.message : 'Lỗi gọi Gemini' });
  }
});

app.post('/api/v1/contract-review', apiLimiter, async (req, res) => {
  const validated = validateDocumentPayload(req, res);
  if (!validated) return;
  try {
    const result = await reviewContractDocument(validated.apiKey, GEMINI_MODEL, validated.input);
    res.json(result);
  } catch (err) {
    console.error('[ScanAI Backend] contract-review error:', err);
    res.status(500).json({ error: err instanceof Error ? err.message : 'Lỗi soi hợp đồng' });
  }
});

app.post('/api/v1/translate-bilingual', apiLimiter, async (req, res) => {
  const validated = validateDocumentPayload(req, res);
  if (!validated) return;
  const rawDirection = (req.body as { direction?: string })?.direction;
  const direction: TranslationDirection =
    rawDirection === 'EN_TO_VI' || rawDirection === 'VI_TO_EN' ? rawDirection : 'AUTO';
  try {
    const result = await translateBilingualDocument(
      validated.apiKey,
      GEMINI_MODEL,
      validated.input,
      direction,
    );
    res.json(result);
  } catch (err) {
    console.error('[ScanAI Backend] translate-bilingual error:', err);
    res.status(500).json({ error: err instanceof Error ? err.message : 'Lỗi dịch song ngữ' });
  }
});

app.post('/api/v1/meeting-analyze', apiLimiter, async (req, res) => {
  const apiKey = validateAuth(req, res);
  if (!apiKey) return;

  const body = req.body as { audio?: AudioInput; notesText?: string };
  const hasAudio = Boolean(body?.audio?.base64Data);
  const hasNotes = Boolean(body?.notesText?.trim());
  if (!hasAudio && !hasNotes) {
    res.status(400).json({ error: 'Thiếu file ghi âm cuộc họp (audio) hoặc ghi chú (notesText).' });
    return;
  }

  try {
    const result = await analyzeMeetingAudio(apiKey, GEMINI_MODEL, body.audio, body.notesText);
    res.json(result);
  } catch (err) {
    console.error('[ScanAI Backend] meeting-analyze error:', err);
    res.status(500).json({ error: err instanceof Error ? err.message : 'Lỗi phân tích cuộc họp' });
  }
});

app.post('/api/v1/business-card', apiLimiter, async (req, res) => {
  const apiKey = validateAuth(req, res);
  if (!apiKey) return;

  const body = req.body as { images?: ScanImageInput[] };
  if (!Array.isArray(body?.images) || body.images.length === 0) {
    res.status(400).json({ error: 'Thiếu ảnh danh thiếp (images).' });
    return;
  }

  try {
    const result = await extractBusinessCard(apiKey, GEMINI_MODEL, body.images.slice(0, 2));
    res.json(result);
  } catch (err) {
    console.error('[ScanAI Backend] business-card error:', err);
    res.status(500).json({ error: err instanceof Error ? err.message : 'Lỗi đọc danh thiếp' });
  }
});

app.post('/api/v1/draft-email', apiLimiter, async (req, res) => {
  const apiKey = validateAuth(req, res);
  if (!apiKey) return;

  const body = req.body as {
    sourceContent?: string;
    audience?: string;
    extraInstruction?: string;
  };
  const sourceContent = body?.sourceContent?.trim() || '';
  if (!sourceContent) {
    res.status(400).json({ error: 'Thiếu nội dung nguồn để soạn email (sourceContent).' });
    return;
  }

  const audience: EmailAudience =
    body?.audience === 'CLIENT' || body?.audience === 'TEAM' ? body.audience : 'BOSS';

  try {
    const result = await draftQuickEmail(
      apiKey,
      GEMINI_MODEL,
      sourceContent.slice(0, 80_000),
      audience,
      body.extraInstruction,
    );
    res.json(result);
  } catch (err) {
    console.error('[ScanAI Backend] draft-email error:', err);
    res.status(500).json({ error: err instanceof Error ? err.message : 'Lỗi soạn email AI' });
  }
});

app.post('/api/v1/chat', apiLimiter, async (req, res) => {
  const apiKey = validateAuth(req, res);
  if (!apiKey) return;

  const body = req.body as {
    message?: string;
    history?: ChatHistoryTurn[];
    contextText?: string;
    image?: ScanImageInput;
  };
  const message = body?.message?.trim() || '';
  if (!message && !body?.image?.base64Data) {
    res.status(400).json({ error: 'Vui lòng nhập câu hỏi hoặc đính kèm hình ảnh.' });
    return;
  }

  try {
    const result = await chatWithGemini(
      apiKey,
      GEMINI_MODEL,
      message,
      Array.isArray(body.history) ? body.history : [],
      body.contextText,
      body.image,
    );
    res.json(result);
  } catch (err) {
    console.error('[ScanAI Backend] chat error:', err);
    res.status(500).json({ error: err instanceof Error ? err.message : 'Lỗi hỏi đáp Gemini AI' });
  }
});

app.post('/api/v1/transcribe-voice', apiLimiter, async (req, res) => {
  const apiKey = validateAuth(req, res);
  if (!apiKey) return;

  const body = req.body as { audio?: AudioInput };
  if (!body?.audio?.base64Data) {
    res.status(400).json({ error: 'Thiếu dữ liệu âm thanh (audio).' });
    return;
  }

  try {
    const result = await transcribeVoiceAudio(apiKey, GEMINI_MODEL, body.audio);
    res.json(result);
  } catch (err) {
    console.error('[ScanAI Backend] transcribe-voice error:', err);
    res.status(500).json({ error: err instanceof Error ? err.message : 'Lỗi chuyển giọng nói thành chữ' });
  }
});

app.listen(PORT, () => {
  console.log(`[ScanAI Backend] Listening on http://0.0.0.0:${PORT}`);
});
