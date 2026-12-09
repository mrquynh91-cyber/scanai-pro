import { GoogleGenAI, Type } from '@google/genai';

export interface ScanImageInput {
  mimeType: string;
  base64Data: string;
}

export interface AudioInput {
  mimeType: string;
  base64Data: string;
}

export interface DocumentInput {
  images?: ScanImageInput[];
  documentText?: string;
}

export interface ScanAnalysisResponse {
  documentType: string;
  extractedText: string;
  correctedText: string;
  tables: Array<{
    title: string;
    headers: string[];
    rows: string[][];
  }>;
  slides: Array<{
    title: string;
    bullets: string[];
    notes: string;
  }>;
  auditReport: {
    overallStatus: 'PASS' | 'WARNING' | 'ERROR';
    summary: string;
    punctuationAndSpellingIssues: Array<{
      location: string;
      original: string;
      suggested: string;
      reason: string;
      severity: 'INFO' | 'WARNING' | 'ERROR';
    }>;
    mathChecks: Array<{
      expression: string;
      foundResult: string;
      expectedResult: string;
      isCorrect: boolean;
      explanation: string;
    }>;
  };
}

export interface ContractReviewResponse {
  contractTitle: string;
  parties: string[];
  overallRiskLevel: 'LOW' | 'MEDIUM' | 'HIGH';
  executiveSummary: string;
  keyClauses: Array<{
    sectionRef: string;
    title: string;
    summary: string;
  }>;
  riskAlerts: Array<{
    severity: 'HIGH' | 'MEDIUM' | 'LOW';
    category: string;
    clauseQuote: string;
    riskExplanation: string;
    suggestedRevision: string;
  }>;
  negotiationTips: string[];
}

export type TranslationDirection = 'AUTO' | 'EN_TO_VI' | 'VI_TO_EN';

export interface BilingualTranslationResponse {
  documentTitle: string;
  detectedSourceLanguage: string;
  targetLanguage: string;
  summary: string;
  segments: Array<{
    section: string;
    sourceText: string;
    translatedText: string;
    terminologyNotes: string;
  }>;
  fullTranslatedText: string;
}

export interface MeetingStructureBranch {
  topic: string;
  subPoints: string[];
  owner: string;
}

export interface MeetingAnalysisResponse {
  meetingTitle: string;
  summary: string;
  transcript: string;
  keyDecisions: string[];
  actionItems: Array<{
    task: string;
    owner: string;
    deadline: string;
  }>;
  structureMap: {
    centralTopic: string;
    branches: MeetingStructureBranch[];
  };
}

export interface BusinessCardResponse {
  fullName: string;
  jobTitle: string;
  company: string;
  phones: string[];
  emails: string[];
  website: string;
  address: string;
  notes: string;
}

export type EmailAudience = 'BOSS' | 'CLIENT' | 'TEAM';

export interface EmailDraftResponse {
  subject: string;
  body: string;
  toneSummary: string;
}

export interface ChatHistoryTurn {
  role: 'user' | 'model';
  text: string;
}

export interface GeminiChatResponse {
  reply: string;
  model: string;
}

export interface VoiceTranscribeResponse {
  transcript: string;
}

const SCAN_RESPONSE_SCHEMA = {
  type: Type.OBJECT,
  properties: {
    documentType: { type: Type.STRING },
    extractedText: { type: Type.STRING },
    correctedText: { type: Type.STRING },
    tables: {
      type: Type.ARRAY,
      items: {
        type: Type.OBJECT,
        properties: {
          title: { type: Type.STRING },
          headers: { type: Type.ARRAY, items: { type: Type.STRING } },
          rows: {
            type: Type.ARRAY,
            items: { type: Type.ARRAY, items: { type: Type.STRING } },
          },
        },
        required: ['title', 'headers', 'rows'],
      },
    },
    slides: {
      type: Type.ARRAY,
      items: {
        type: Type.OBJECT,
        properties: {
          title: { type: Type.STRING },
          bullets: { type: Type.ARRAY, items: { type: Type.STRING } },
          notes: { type: Type.STRING },
        },
        required: ['title', 'bullets', 'notes'],
      },
    },
    auditReport: {
      type: Type.OBJECT,
      properties: {
        overallStatus: { type: Type.STRING, enum: ['PASS', 'WARNING', 'ERROR'] },
        summary: { type: Type.STRING },
        punctuationAndSpellingIssues: {
          type: Type.ARRAY,
          items: {
            type: Type.OBJECT,
            properties: {
              location: { type: Type.STRING },
              original: { type: Type.STRING },
              suggested: { type: Type.STRING },
              reason: { type: Type.STRING },
              severity: { type: Type.STRING, enum: ['INFO', 'WARNING', 'ERROR'] },
            },
            required: ['location', 'original', 'suggested', 'reason', 'severity'],
          },
        },
        mathChecks: {
          type: Type.ARRAY,
          items: {
            type: Type.OBJECT,
            properties: {
              expression: { type: Type.STRING },
              foundResult: { type: Type.STRING },
              expectedResult: { type: Type.STRING },
              isCorrect: { type: Type.BOOLEAN },
              explanation: { type: Type.STRING },
            },
            required: ['expression', 'foundResult', 'expectedResult', 'isCorrect', 'explanation'],
          },
        },
      },
      required: ['overallStatus', 'summary', 'punctuationAndSpellingIssues', 'mathChecks'],
    },
  },
  required: ['documentType', 'extractedText', 'correctedText', 'tables', 'slides', 'auditReport'],
};

const CONTRACT_REVIEW_SCHEMA = {
  type: Type.OBJECT,
  properties: {
    contractTitle: { type: Type.STRING },
    parties: { type: Type.ARRAY, items: { type: Type.STRING } },
    overallRiskLevel: { type: Type.STRING, enum: ['LOW', 'MEDIUM', 'HIGH'] },
    executiveSummary: { type: Type.STRING },
    keyClauses: {
      type: Type.ARRAY,
      items: {
        type: Type.OBJECT,
        properties: {
          sectionRef: { type: Type.STRING },
          title: { type: Type.STRING },
          summary: { type: Type.STRING },
        },
        required: ['sectionRef', 'title', 'summary'],
      },
    },
    riskAlerts: {
      type: Type.ARRAY,
      items: {
        type: Type.OBJECT,
        properties: {
          severity: { type: Type.STRING, enum: ['HIGH', 'MEDIUM', 'LOW'] },
          category: { type: Type.STRING },
          clauseQuote: { type: Type.STRING },
          riskExplanation: { type: Type.STRING },
          suggestedRevision: { type: Type.STRING },
        },
        required: ['severity', 'category', 'clauseQuote', 'riskExplanation', 'suggestedRevision'],
      },
    },
    negotiationTips: { type: Type.ARRAY, items: { type: Type.STRING } },
  },
  required: [
    'contractTitle',
    'parties',
    'overallRiskLevel',
    'executiveSummary',
    'keyClauses',
    'riskAlerts',
    'negotiationTips',
  ],
};

const BILINGUAL_TRANSLATION_SCHEMA = {
  type: Type.OBJECT,
  properties: {
    documentTitle: { type: Type.STRING },
    detectedSourceLanguage: { type: Type.STRING },
    targetLanguage: { type: Type.STRING },
    summary: { type: Type.STRING },
    segments: {
      type: Type.ARRAY,
      items: {
        type: Type.OBJECT,
        properties: {
          section: { type: Type.STRING },
          sourceText: { type: Type.STRING },
          translatedText: { type: Type.STRING },
          terminologyNotes: { type: Type.STRING },
        },
        required: ['section', 'sourceText', 'translatedText', 'terminologyNotes'],
      },
    },
    fullTranslatedText: { type: Type.STRING },
  },
  required: [
    'documentTitle',
    'detectedSourceLanguage',
    'targetLanguage',
    'summary',
    'segments',
    'fullTranslatedText',
  ],
};

const MEETING_ANALYSIS_SCHEMA = {
  type: Type.OBJECT,
  properties: {
    meetingTitle: { type: Type.STRING },
    summary: { type: Type.STRING },
    transcript: { type: Type.STRING },
    keyDecisions: { type: Type.ARRAY, items: { type: Type.STRING } },
    actionItems: {
      type: Type.ARRAY,
      items: {
        type: Type.OBJECT,
        properties: {
          task: { type: Type.STRING },
          owner: { type: Type.STRING },
          deadline: { type: Type.STRING },
        },
        required: ['task', 'owner', 'deadline'],
      },
    },
    structureMap: {
      type: Type.OBJECT,
      properties: {
        centralTopic: { type: Type.STRING },
        branches: {
          type: Type.ARRAY,
          items: {
            type: Type.OBJECT,
            properties: {
              topic: { type: Type.STRING },
              subPoints: { type: Type.ARRAY, items: { type: Type.STRING } },
              owner: { type: Type.STRING },
            },
            required: ['topic', 'subPoints', 'owner'],
          },
        },
      },
      required: ['centralTopic', 'branches'],
    },
  },
  required: ['meetingTitle', 'summary', 'transcript', 'keyDecisions', 'actionItems', 'structureMap'],
};

const BUSINESS_CARD_SCHEMA = {
  type: Type.OBJECT,
  properties: {
    fullName: { type: Type.STRING },
    jobTitle: { type: Type.STRING },
    company: { type: Type.STRING },
    phones: { type: Type.ARRAY, items: { type: Type.STRING } },
    emails: { type: Type.ARRAY, items: { type: Type.STRING } },
    website: { type: Type.STRING },
    address: { type: Type.STRING },
    notes: { type: Type.STRING },
  },
  required: ['fullName', 'jobTitle', 'company', 'phones', 'emails', 'website', 'address', 'notes'],
};

const EMAIL_DRAFT_SCHEMA = {
  type: Type.OBJECT,
  properties: {
    subject: { type: Type.STRING },
    body: { type: Type.STRING },
    toneSummary: { type: Type.STRING },
  },
  required: ['subject', 'body', 'toneSummary'],
};

const SCAN_SYSTEM_PROMPT = `Bạn là chuyên gia AI OCR & Kiểm toán tài liệu (Scan AI).
Nhiệm vụ của bạn khi nhận các ảnh scan hoặc nội dung file PDF/Word:
1. TRÍCH XUẤT VĂN BẢN CHUẨN XÁC (extractedText) và bản đã sửa chuẩn (correctedText).
2. CẤU TRÚC BẢNG BIỂU CHO EXCEL (tables) và TÓM TẮT SLIDE CHO POWERPOINT (slides).
3. KIỂM TRA & ĐỐI SOÁT NỘI DUNG (auditReport):
   - Kiểm tra dấu chấm (.), dấu phẩy (,), khoảng trắng, chính tả, định dạng số tiền/ngày tháng.
   - Kiểm tra TẤT CẢ phép tính cộng, trừ, nhân, chia, tổng tiền, thành tiền = số lượng × đơn giá, VAT, tổng cước, COD.
   - overallStatus: "ERROR" nếu có phép tính sai/lỗi nặng; "WARNING" nếu có lỗi dấu câu/chính tả; "PASS" nếu chuẩn xác.`;

const CONTRACT_SYSTEM_PROMPT = `Bạn là luật sư thương mại & chuyên gia thẩm định hợp đồng tại Việt Nam.
Khi nhận ảnh scan hoặc văn bản PDF/Word của hợp đồng:
1. Tóm tắt tên hợp đồng, các bên tham gia, executiveSummary và các điều khoản chính (keyClauses).
2. Cảnh báo điều khoản bất lợi (riskAlerts) với severity (HIGH/MEDIUM/LOW), phân loại (Phạt vi phạm, Thời hạn thanh toán, Chấm dứt hợp đồng, Bồi thường, Bảo mật, Pháp lý), trích dẫn gốc, giải thích rủi ro và đề xuất câu chữ sửa đổi cân bằng hơn.
3. Đưa ra gợi ý thương lượng (negotiationTips) trước khi ký.`;

const BILINGUAL_SYSTEM_PROMPT = `Bạn là biên dịch viên chuyên nghiệp dịch thuật song ngữ Anh – Việt.
1. Giữ nguyên ý nghĩa, ngữ cảnh, con số, ngày tháng, tên riêng và thuật ngữ chuyên ngành.
2. Chia đối chiếu từng đoạn song ngữ (segments: section, sourceText, translatedText, terminologyNotes).
3. Tạo fullTranslatedText hoàn chỉnh để xuất Word/PDF.`;

const MEETING_SYSTEM_PROMPT = `Bạn là Thư ký AI chuyên nghiệp ghi chép và cấu trúc hóa cuộc họp bằng tiếng Việt (hoặc giữ song ngữ nếu cuộc họp nói tiếng Anh).
Khi nhận file ghi âm cuộc họp (hoặc bản ghi văn bản):
1. CHUYỂN ĐỔI ÂM THANH THÀNH VĂN BẢN (transcript): Ghi lại rõ ràng nội dung cuộc trao đổi, phân tách theo người nói (ví dụ: Người nói 1, Người nói 2 hoặc theo tên nếu có nhắc tới) và mốc nội dung.
2. TÓM TẮT & QUYẾT ĐỊNH CHÍNH (summary, keyDecisions): Tóm tắt súc tích mục tiêu, kết luận đã chốt.
3. DANH SÁCH ĐẦU VIỆC (actionItems): Liệt kê từng công việc cần làm, người phụ trách (owner - nếu không rõ ghi "Chưa chỉ định"), hạn chót (deadline - nếu không rõ ghi "Chưa chốt").
4. SƠ ĐỒ CẤU TRÚC CUỘC HỌP (structureMap):
   - centralTopic: Chủ đề trung tâm của cuộc họp.
   - branches: 3-7 nhánh chính đại diện cho các mảng thảo luận/cấu trúc công việc trong cuộc họp, mỗi nhánh có topic, subPoints (2-5 ý con ngắn gọn), và owner (người/nhóm liên quan).`;

const BUSINESS_CARD_SYSTEM_PROMPT = `Bạn là AI chuyên đọc danh thiếp (Business Card OCR).
Từ ảnh chụp danh thiếp (1 mặt hoặc 2 mặt):
- Trích xuất chính xác: fullName (Họ và tên), jobTitle (Chức vụ), company (Tên công ty/tổ chức), phones (mảng tất cả số điện thoại, chuẩn hóa sạch dấu cách thừa), emails (mảng email), website, address (địa chỉ), notes (các thông tin bổ sung như mã số thuế, Zalo, chi nhánh, slogan).
- Nếu trường nào không có trên danh thiếp, trả về chuỗi rỗng "" hoặc mảng rỗng [].`;

const EMAIL_DRAFT_SYSTEM_PROMPT = `Bạn là trợ lý soạn thảo Email công việc chuyên nghiệp bằng tiếng Việt.
Dựa vào nội dung tài liệu scan, báo cáo hợp đồng hoặc biên bản cuộc họp được cung cấp:
- Soạn một email rõ ràng, lịch sự, chuyên nghiệp, đúng đối tượng người nhận:
  * BOSS (Báo cáo Sếp): Ngắn gọn, đi thẳng vào kết quả/số liệu/rủi ro cần xin ý kiến, gạch đầu dòng rõ ràng, đề xuất phương án.
  * CLIENT (Gửi Khách hàng / Đối tác): Trang trọng, thiện chí, nêu rõ thông tin cần xác nhận hoặc bước tiếp theo.
  * TEAM (Gửi Nội bộ nhóm): Rõ ràng đầu việc, phân công phụ trách và mốc thời gian.
- Không bịa thêm số liệu ngoài tài liệu gốc. Trả về subject (tiêu đề), body (nội dung email sẵn sàng gửi, có lời chào & chữ ký mẫu) và toneSummary.`;

const CHAT_SYSTEM_PROMPT = `Bạn là Trợ lý Gemini AI thông minh tích hợp trong ứng dụng Scan AI.
Nhiệm vụ của bạn:
- Hỗ trợ hỏi đáp mọi vấn đề về văn bản, tài liệu scan, kế toán/hóa đơn, hợp đồng, dịch thuật Anh–Việt, biên bản cuộc họp và công việc văn phòng hằng ngày.
- Nếu người dùng có ghim ngữ cảnh (tài liệu vừa scan, hợp đồng, hoặc biên bản cuộc họp) hoặc đính kèm hình ảnh, hãy trả lời bám sát chính xác nội dung đó.
- Trả lời bằng tiếng Việt rõ ràng, mạch lạc, dùng gạch đầu dòng và in đậm (**...**) các ý trọng tâm để dễ đọc trên điện thoại.`;

function buildContentParts(input: DocumentInput, instructionText: string) {
  const parts: Array<{ inlineData?: { mimeType: string; data: string }; text?: string }> = [];
  if (input.images && input.images.length > 0) {
    for (const img of input.images) {
      parts.push({ inlineData: { mimeType: img.mimeType || 'image/jpeg', data: img.base64Data } });
    }
  }
  if (input.documentText && input.documentText.trim().length > 0) {
    parts.push({
      text: `--- NỘI DUNG TÀI LIỆU ---\n${input.documentText.trim()}\n--- HẾT NỘI DUNG ---`,
    });
  }
  parts.push({ text: instructionText });
  return parts;
}

export async function analyzeScannedImages(
  apiKey: string,
  modelName: string,
  input: DocumentInput,
): Promise<ScanAnalysisResponse> {
  const ai = new GoogleGenAI({ apiKey });
  const parts = buildContentParts(
    input,
    'Hãy scan toàn bộ nội dung tài liệu, chuẩn hóa văn bản, trích xuất bảng/slide và kiểm tra kỹ lỗi dấu chấm, dấu phẩy, chính tả cũng như tất cả phép tính cộng trừ nhân chia.',
  );
  const response = await ai.models.generateContent({
    model: modelName,
    contents: [{ role: 'user', parts }],
    config: {
      systemInstruction: SCAN_SYSTEM_PROMPT,
      responseMimeType: 'application/json',
      responseSchema: SCAN_RESPONSE_SCHEMA,
      temperature: 0.1,
    },
  });
  if (!response.text) throw new Error('Gemini returned empty response');
  return JSON.parse(response.text) as ScanAnalysisResponse;
}

export async function reviewContractDocument(
  apiKey: string,
  modelName: string,
  input: DocumentInput,
): Promise<ContractReviewResponse> {
  const ai = new GoogleGenAI({ apiKey });
  const parts = buildContentParts(
    input,
    'Hãy soi kỹ hợp đồng này: tóm tắt điều khoản chính, cảnh báo toàn bộ điều khoản bất lợi (phạt vi phạm, thời hạn thanh toán, chấm dứt hợp đồng, trách nhiệm bồi thường) và gợi ý thương lượng.',
  );
  const response = await ai.models.generateContent({
    model: modelName,
    contents: [{ role: 'user', parts }],
    config: {
      systemInstruction: CONTRACT_SYSTEM_PROMPT,
      responseMimeType: 'application/json',
      responseSchema: CONTRACT_REVIEW_SCHEMA,
      temperature: 0.15,
    },
  });
  if (!response.text) throw new Error('Gemini returned empty response');
  return JSON.parse(response.text) as ContractReviewResponse;
}

export async function translateBilingualDocument(
  apiKey: string,
  modelName: string,
  input: DocumentInput,
  direction: TranslationDirection,
): Promise<BilingualTranslationResponse> {
  const ai = new GoogleGenAI({ apiKey });
  const directionInstruction =
    direction === 'EN_TO_VI'
      ? 'Chế độ dịch: Tiếng Anh -> Tiếng Việt (EN_TO_VI).'
      : direction === 'VI_TO_EN'
        ? 'Chế độ dịch: Tiếng Việt -> Tiếng Anh (VI_TO_EN).'
        : 'Chế độ dịch: Tự động nhận diện Anh <-> Việt (AUTO).';
  const parts = buildContentParts(
    input,
    `${directionInstruction}\nTrả về bản dịch song ngữ đối chiếu từng đoạn và toàn văn bản dịch giữ nguyên ý.`,
  );
  const response = await ai.models.generateContent({
    model: modelName,
    contents: [{ role: 'user', parts }],
    config: {
      systemInstruction: BILINGUAL_SYSTEM_PROMPT,
      responseMimeType: 'application/json',
      responseSchema: BILINGUAL_TRANSLATION_SCHEMA,
      temperature: 0.15,
    },
  });
  if (!response.text) throw new Error('Gemini returned empty response');
  return JSON.parse(response.text) as BilingualTranslationResponse;
}

export async function analyzeMeetingAudio(
  apiKey: string,
  modelName: string,
  audio?: AudioInput,
  notesText?: string,
): Promise<MeetingAnalysisResponse> {
  const ai = new GoogleGenAI({ apiKey });
  const parts: Array<{ inlineData?: { mimeType: string; data: string }; text?: string }> = [];
  if (audio) {
    parts.push({
      inlineData: {
        mimeType: audio.mimeType || 'audio/mp4',
        data: audio.base64Data,
      },
    });
  }
  if (notesText && notesText.trim().length > 0) {
    parts.push({ text: `Ghi chú bổ sung của người dùng:\n${notesText.trim()}` });
  }
  parts.push({
    text: 'Hãy nghe toàn bộ cuộc họp, chuyển thành văn bản (transcript), tóm tắt quyết định, liệt kê action items và xây dựng sơ đồ cấu trúc cuộc họp (structureMap).',
  });

  const response = await ai.models.generateContent({
    model: modelName,
    contents: [{ role: 'user', parts }],
    config: {
      systemInstruction: MEETING_SYSTEM_PROMPT,
      responseMimeType: 'application/json',
      responseSchema: MEETING_ANALYSIS_SCHEMA,
      temperature: 0.2,
    },
  });
  if (!response.text) throw new Error('Gemini returned empty response');
  return JSON.parse(response.text) as MeetingAnalysisResponse;
}

export async function extractBusinessCard(
  apiKey: string,
  modelName: string,
  images: ScanImageInput[],
): Promise<BusinessCardResponse> {
  const ai = new GoogleGenAI({ apiKey });
  const parts = buildContentParts(
    { images },
    'Hãy đọc chính xác toàn bộ thông tin trên danh thiếp này (Họ tên, Chức vụ, Công ty, SĐT, Email, Website, Địa chỉ) để lưu vào Danh bạ.',
  );
  const response = await ai.models.generateContent({
    model: modelName,
    contents: [{ role: 'user', parts }],
    config: {
      systemInstruction: BUSINESS_CARD_SYSTEM_PROMPT,
      responseMimeType: 'application/json',
      responseSchema: BUSINESS_CARD_SCHEMA,
      temperature: 0.1,
    },
  });
  if (!response.text) throw new Error('Gemini returned empty response');
  return JSON.parse(response.text) as BusinessCardResponse;
}

export async function draftQuickEmail(
  apiKey: string,
  modelName: string,
  sourceContent: string,
  audience: EmailAudience,
  extraInstruction?: string,
): Promise<EmailDraftResponse> {
  const ai = new GoogleGenAI({ apiKey });
  const audienceLabel =
    audience === 'BOSS'
      ? 'Báo cáo Sếp / Lãnh đạo (BOSS)'
      : audience === 'CLIENT'
        ? 'Gửi Khách hàng / Đối tác (CLIENT)'
        : 'Gửi Nội bộ Team (TEAM)';

  const prompt = [
    `Đối tượng nhận Email: ${audienceLabel}`,
    extraInstruction?.trim() ? `Yêu cầu thêm: ${extraInstruction.trim()}` : '',
    `--- NỘI DUNG TÀI LIỆU / BIÊN BẢN ---\n${sourceContent.trim()}\n--- HẾT ---`,
    'Hãy soạn giúp 1 email hoàn chỉnh sẵn sàng gửi.',
  ]
    .filter(Boolean)
    .join('\n\n');

  const response = await ai.models.generateContent({
    model: modelName,
    contents: [{ role: 'user', parts: [{ text: prompt }] }],
    config: {
      systemInstruction: EMAIL_DRAFT_SYSTEM_PROMPT,
      responseMimeType: 'application/json',
      responseSchema: EMAIL_DRAFT_SCHEMA,
      temperature: 0.3,
    },
  });
  if (!response.text) throw new Error('Gemini returned empty response');
  return JSON.parse(response.text) as EmailDraftResponse;
}

export async function chatWithGemini(
  apiKey: string,
  modelName: string,
  message: string,
  history: ChatHistoryTurn[] = [],
  contextText?: string,
  image?: ScanImageInput,
): Promise<GeminiChatResponse> {
  const ai = new GoogleGenAI({ apiKey });

  const contents: Array<{
    role: 'user' | 'model';
    parts: Array<{ text?: string; inlineData?: { mimeType: string; data: string } }>;
  }> = [];

  for (const turn of history.slice(-14)) {
    if (turn.text?.trim()) {
      contents.push({
        role: turn.role === 'model' ? 'model' : 'user',
        parts: [{ text: turn.text.trim() }],
      });
    }
  }

  const userParts: Array<{ text?: string; inlineData?: { mimeType: string; data: string } }> = [];
  if (image?.base64Data) {
    userParts.push({
      inlineData: {
        mimeType: image.mimeType || 'image/jpeg',
        data: image.base64Data,
      },
    });
  }
  const promptText = contextText?.trim()
    ? `--- NGỮ CẢNH ĐƯỢC GHIM ---\n${contextText.trim().slice(0, 40_000)}\n--- HẾT NGỮ CẢNH ---\n\nCâu hỏi của người dùng: ${message.trim()}`
    : message.trim();
  userParts.push({ text: promptText || 'Hãy phân tích hình ảnh này giúp tôi.' });

  contents.push({ role: 'user', parts: userParts });

  const response = await ai.models.generateContent({
    model: modelName,
    contents,
    config: {
      systemInstruction: CHAT_SYSTEM_PROMPT,
      temperature: 0.35,
    },
  });

  if (!response.text) throw new Error('Gemini returned empty response');
  return {
    reply: response.text.trim(),
    model: modelName,
  };
}

export async function transcribeVoiceAudio(
  apiKey: string,
  modelName: string,
  audio: AudioInput,
): Promise<VoiceTranscribeResponse> {
  const ai = new GoogleGenAI({ apiKey });
  const response = await ai.models.generateContent({
    model: modelName,
    contents: [
      {
        role: 'user',
        parts: [
          {
            inlineData: {
              mimeType: audio.mimeType || 'audio/mp4',
              data: audio.base64Data,
            },
          },
          {
            text: 'Hãy nghe đoạn ghi âm giọng nói này và chép lại CHÍNH XÁC thành văn bản tiếng Việt (hoặc giữ nguyên từ tiếng Anh nếu có). Chỉ trả về đúng lời nói, không thêm bình luận thừa.',
          },
        ],
      },
    ],
    config: { temperature: 0.05 },
  });

  return { transcript: (response.text || '').trim() };
}
