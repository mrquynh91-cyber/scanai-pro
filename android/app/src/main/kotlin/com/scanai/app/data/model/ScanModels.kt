package com.scanai.app.data.model

import com.scanai.app.scanner.LichAmDocScannerEngine
import com.scanai.app.scanner.NormPoint
import com.scanai.app.scanner.PageContentFingerprint
import kotlinx.serialization.Serializable

enum class AppBottomTab(val labelVi: String) {
  SCAN("Scan AI"),
  GEMINI("Gemini AI"),
  MEETING("Cuộc họp"),
  CARD("Danh thiếp"),
  TOOLS("PDF & Email"),
}

enum class ScanFilterMode(val labelVi: String) {
  ORIGINAL("Nguyên gốc"),
  COLOR_ENHANCED("Màu"),
  BLACK_AND_WHITE("Đen trắng"),
  GRAYSCALE("Độ xám"),
  INK_SAVER("Tiết kiệm mực"),
}

enum class AiWorkspaceMode(val labelVi: String) {
  AUDIT("Scan AI (Chính)"),
  FAST_WORD("Chuyển Word nhanh"),
  VECTOR_PDF("Tái tạo PDF AI"),
  CONTRACT("Soi Hợp đồng"),
  TRANSLATE("Dịch Song ngữ"),
}

enum class TranslationDirection(val apiValue: String, val labelVi: String) {
  AUTO("AUTO", "Tự động (Anh ↔ Việt)"),
  EN_TO_VI("EN_TO_VI", "Anh → Việt"),
  VI_TO_EN("VI_TO_EN", "Việt → Anh"),
}

enum class EmailAudience(val apiValue: String, val labelVi: String) {
  BOSS("BOSS", "Báo cáo Sếp"),
  CLIENT("CLIENT", "Gửi Khách hàng"),
  TEAM("TEAM", "Gửi Nội bộ Team"),
}

data class ScannedPage(
  val id: String,
  val originalPath: String,
  val processedPath: String,
  val corners: List<NormPoint> = LichAmDocScannerEngine.DEFAULT_FULL_CORNERS,
  val filterMode: ScanFilterMode = ScanFilterMode.COLOR_ENHANCED,
  val rotationDegrees: Int = 0,
  val dewarpEnabled: Boolean = true,
  val strongDewarpEnabled: Boolean = false,
  val removeShadowEnabled: Boolean = true,
  val removeFingersEnabled: Boolean = true,
  val sharpenTextEnabled: Boolean = true,
  val manualDeg: Float = 0f,
  val manualArch: Float = 0f,
  val manualTiltTop: Float = 0f,
  val straightenSummary: String = "",
  val ocrFingerprint: PageContentFingerprint? = null,
  val duplicateOfPageNumber: Int? = null,
  val duplicateSimilarity: Float = 0f,
  val duplicateWarningDismissed: Boolean = false,
  val orientationFixDegrees: Int = 0,
  val orientationWarningDismissed: Boolean = false,
  /** Original PDF physical page size in points (1 pt = 1/72 in = 20 twips), e.g. 1191x842 for A3 Landscape. 0 for camera scans. */
  val pageWidthPt: Int = 0,
  val pageHeightPt: Int = 0,
)

data class ImportedTextDocument(
  val fileName: String,
  val content: String,
)

@Serializable
data class TableData(
  val title: String = "Bảng dữ liệu",
  val headers: List<String> = emptyList(),
  val rows: List<List<String>> = emptyList(),
  val columnWidthsPct: List<Int> = emptyList(),
  val columnAligns: List<String> = emptyList(),
)

@Serializable
data class DocumentBlock(
  /**
   * Preserves exact original document flow & visual formatting when exporting to Word / Excel / PowerPoint:
   * - "TITLE": centered/prominent document title
   * - "HEADING" / "SUBHEADING": section headers
   * - "PARAGRAPH": regular body text with exact align (LEFT/CENTER/RIGHT/JUSTIFY), bold, italic, underline, fontSizePt
   * - "BULLET": bulleted/numbered item
   * - "TWO_COLUMN": side-by-side 2-column block (e.g. Quốc hiệu/Tiêu ngữ, Người gửi/Người nhận, Chữ ký 2 bên)
   * - "KEY_VALUE": labeled metadata row (e.g. "Tổng tiền hàng:" + "21,100,000 VNĐ")
   * - "TABLE": native table placed at its EXACT original position in the document
   * - "IMAGE": cropped visual figure/diagram/chart/logo/stamp/grid from the scanned page embedded inline
   * - "DIVIDER": horizontal separator rule
   * - "PAGE_BREAK": explicit page break between scanned pages
   */
  val type: String = "PARAGRAPH",
  val text: String = "",
  val align: String = "LEFT",
  val bold: Boolean = false,
  val italic: Boolean = false,
  val underline: Boolean = false,
  val firstLineIndent: Boolean = false,
  val fontSizePt: Int = 11,
  val leftLines: List<String> = emptyList(),
  val rightLines: List<String> = emptyList(),
  val leftAlign: String = "CENTER",
  val rightAlign: String = "CENTER",
  val leftImageBbox: List<Int> = emptyList(), // Optional [ymin, xmin, ymax, xmax] (0..1000) for logo/stamp/signature in left col
  val rightImageBbox: List<Int> = emptyList(), // Optional [ymin, xmin, ymax, xmax] (0..1000) for stamp/signature in right col
  val label: String = "",
  val value: String = "",
  val tableTitle: String = "",
  val headers: List<String> = emptyList(),
  val rows: List<List<String>> = emptyList(),
  val columnWidthsPct: List<Int> = emptyList(),
  val columnAligns: List<String> = emptyList(),
  val pageIndex: Int = 0,
  val bbox: List<Int> = emptyList(), // [ymin, xmin, ymax, xmax] normalized 0..1000
  val caption: String = "",
  val widthPercent: Int = 60,
  val textColor: String = "", // Optional 6-digit hex color (e.g. "8B1A2B")
  val borderColor: String = "", // Optional 6-digit hex border color for boxed cards/tables
  val fillColor: String = "", // Optional 6-digit hex background fill color
  val borderless: Boolean = false, // Optional borderless grid for TABLE blocks
  val columns: List<List<String>> = emptyList(), // For MULTI_COLUMN (2..4 side-by-side columns)
  val columnImageBboxes: List<List<Int>> = emptyList(), // Optional [ymin,xmin,ymax,xmax] per column in MULTI_COLUMN
  val columnBorderColors: List<String> = emptyList(), // Optional border hex per column in MULTI_COLUMN
)

@Serializable
data class DocumentLayout(
  val orientation: String = "PORTRAIT", // "PORTRAIT" | "LANDSCAPE"
  val fontFamily: String = "Times New Roman", // "Times New Roman" | "Arial" | "Calibri"
  val blocks: List<DocumentBlock> = emptyList(),
)

@Serializable
data class SlideData(
  val title: String = "",
  val subtitle: String = "",
  val bullets: List<String> = emptyList(),
  val leftColumn: List<String> = emptyList(),
  val rightColumn: List<String> = emptyList(),
  val table: TableData? = null,
  val notes: String = "",
)

@Serializable
data class TextIssue(
  val location: String = "",
  val original: String = "",
  val suggested: String = "",
  val reason: String = "",
  val severity: String = "WARNING",
)

@Serializable
data class MathCheck(
  val expression: String = "",
  val foundResult: String = "",
  val expectedResult: String = "",
  val isCorrect: Boolean = true,
  val explanation: String = "",
)

@Serializable
data class AuditReport(
  val overallStatus: String = "PASS",
  val summary: String = "",
  val punctuationAndSpellingIssues: List<TextIssue> = emptyList(),
  val mathChecks: List<MathCheck> = emptyList(),
)

@Serializable
data class AiAnalysisResult(
  val documentType: String = "Tài liệu",
  val extractedText: String = "",
  val correctedText: String = "",
  val layout: DocumentLayout = DocumentLayout(),
  val tables: List<TableData> = emptyList(),
  val slides: List<SlideData> = emptyList(),
  val auditReport: AuditReport = AuditReport(),
)

@Serializable
data class ContractKeyClause(
  val sectionRef: String = "",
  val title: String = "",
  val summary: String = "",
)

@Serializable
data class ContractRiskAlert(
  val severity: String = "MEDIUM",
  val category: String = "",
  val clauseQuote: String = "",
  val riskExplanation: String = "",
  val suggestedRevision: String = "",
)

@Serializable
data class ContractReviewResult(
  val contractTitle: String = "Hợp đồng",
  val parties: List<String> = emptyList(),
  val overallRiskLevel: String = "MEDIUM",
  val executiveSummary: String = "",
  val keyClauses: List<ContractKeyClause> = emptyList(),
  val riskAlerts: List<ContractRiskAlert> = emptyList(),
  val negotiationTips: List<String> = emptyList(),
)

@Serializable
data class BilingualSegment(
  val section: String = "",
  val sourceText: String = "",
  val translatedText: String = "",
  val terminologyNotes: String = "",
)

@Serializable
data class BilingualTranslationResult(
  val documentTitle: String = "Tài liệu song ngữ",
  val detectedSourceLanguage: String = "",
  val targetLanguage: String = "",
  val summary: String = "",
  val segments: List<BilingualSegment> = emptyList(),
  val fullTranslatedText: String = "",
)

@Serializable
data class MeetingActionItem(
  val task: String = "",
  val owner: String = "",
  val deadline: String = "",
)

@Serializable
data class MeetingStructureBranch(
  val topic: String = "",
  val subPoints: List<String> = emptyList(),
  val owner: String = "",
)

@Serializable
data class MeetingStructureMap(
  val centralTopic: String = "",
  val branches: List<MeetingStructureBranch> = emptyList(),
)

@Serializable
data class MeetingAnalysisResult(
  val meetingTitle: String = "Biên bản cuộc họp",
  val summary: String = "",
  val transcript: String = "",
  val keyDecisions: List<String> = emptyList(),
  val actionItems: List<MeetingActionItem> = emptyList(),
  val structureMap: MeetingStructureMap = MeetingStructureMap(),
)

@Serializable
data class BusinessCardResult(
  val fullName: String = "",
  val jobTitle: String = "",
  val company: String = "",
  val phones: List<String> = emptyList(),
  val emails: List<String> = emptyList(),
  val website: String = "",
  val address: String = "",
  val notes: String = "",
)

@Serializable
data class EmailDraftResult(
  val subject: String = "",
  val body: String = "",
  val toneSummary: String = "",
)

enum class ChatContextPin(val labelVi: String) {
  AUTO_NONE("Hỏi tự do (Không ghim)"),
  CURRENT_SCAN("Ghim tài liệu đang Scan"),
  CONTRACT_REVIEW("Ghim kết quả Soi Hợp đồng"),
  MEETING_MINUTES("Ghim biên bản Cuộc họp"),
}

@Serializable
data class ChatMessage(
  val id: String,
  val isUser: Boolean,
  val text: String,
  val imagePath: String? = null,
  val timestampMs: Long = System.currentTimeMillis(),
)

@Serializable
data class SavedChatSession(
  val id: String,
  val title: String,
  val contextLabel: String = "",
  val savedAtMs: Long = System.currentTimeMillis(),
  val messages: List<ChatMessage> = emptyList(),
)

@Serializable
data class GeminiChatResponse(
  val reply: String = "",
  val model: String = "gemini-2.5-flash",
)

@Serializable
data class VoiceTranscribeResponse(
  val transcript: String = "",
)

data class VectorDocumentResult(
  val rawHtml: String = "",
  val isLandscape: Boolean = false,
  val modelUsed: String = "gemini-2.5-flash",
)

enum class ExportFormat(val label: String, val extension: String, val mimeType: String) {
  PDF("PDF (Bản scan)", "pdf", "application/pdf"),
  EXCEL(
    "Excel (.xlsx)",
    "xlsx",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
  ),
  WORD(
    "Word (.docx)",
    "docx",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
  ),
  POWERPOINT(
    "PowerPoint (.pptx)",
    "pptx",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
  ),
}
