package com.scanai.app.ui.main

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scanai.app.BuildConfig
import com.scanai.app.data.local.ChatHistoryStore
import com.scanai.app.data.model.AiAnalysisResult
import com.scanai.app.data.model.AiWorkspaceMode
import com.scanai.app.data.model.AppBottomTab
import com.scanai.app.data.model.BilingualTranslationResult
import com.scanai.app.data.model.BusinessCardResult
import com.scanai.app.data.model.ChatContextPin
import com.scanai.app.data.model.ChatMessage
import com.scanai.app.data.model.ContractReviewResult
import com.scanai.app.data.model.EmailAudience
import com.scanai.app.data.model.EmailDraftResult
import com.scanai.app.data.model.ExportFormat
import com.scanai.app.data.model.ImportedTextDocument
import com.scanai.app.data.model.MeetingAnalysisResult
import com.scanai.app.data.model.SavedChatSession
import com.scanai.app.data.model.ScanFilterMode
import com.scanai.app.data.model.ScannedPage
import com.scanai.app.data.model.TranslationDirection
import com.scanai.app.data.model.VectorDocumentResult
import com.scanai.app.data.remote.BackendConfigStore
import com.scanai.app.data.remote.GeminiEndpointConfig
import com.scanai.app.data.remote.ScanAiApiClient
import com.scanai.app.export.DocumentExporter
import com.scanai.app.export.PdfCompressionLevel
import com.scanai.app.export.PdfToolOutcome
import com.scanai.app.export.PdfToolkit
import com.scanai.app.meeting.MeetingAudioHelper
import com.scanai.app.meeting.MeetingAudioRecorder
import com.scanai.app.ota.OtaReleaseInfo
import com.scanai.app.scanner.DuplicatePageDetector
import com.scanai.app.ota.OtaUpdateState
import com.scanai.app.ota.OtaUpdater
import com.scanai.app.scanner.DocumentImportHelper
import com.scanai.app.scanner.ImageProcessor
import com.scanai.app.scanner.ImportedDocument
import com.scanai.app.scanner.LichAmDocScannerEngine
import com.scanai.app.scanner.LinkImageImportHelper
import com.scanai.app.scanner.LinkImportResult
import com.scanai.app.scanner.NormPoint
import com.scanai.app.util.DeviceActionHelper
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ScanAiUiState(
  val currentTab: AppBottomTab = AppBottomTab.SCAN,

  // Tab 1: Scan AI (Main) + Contract / Translate add-ons
  val pages: List<ScannedPage> = emptyList(),
  val importedTextDoc: ImportedTextDocument? = null,
  val selectedPageIndex: Int = 0,
  val activeMode: AiWorkspaceMode = AiWorkspaceMode.AUDIT,
  val translationDirection: TranslationDirection = TranslationDirection.AUTO,
  val isProcessingImage: Boolean = false,
  val isAnalyzingAi: Boolean = false,
  val isExporting: Boolean = false,
  val aiResult: AiAnalysisResult? = null,
  val vectorResult: VectorDocumentResult? = null,
  val vectorProgressStage: String? = null,
  val vectorErrorMessage: String? = null,
  val contractResult: ContractReviewResult? = null,
  val translationResult: BilingualTranslationResult? = null,
  val useCorrectedText: Boolean = false,
  val editableText: String = "",
  val editableTranslationText: String = "",
  val processingLogs: List<String> = emptyList(),

  // Tab 2: Gemini AI Chat (like Hiểu Đơn)
  val chatMessages: List<ChatMessage> = emptyList(),
  val savedChatSessions: List<SavedChatSession> = emptyList(),
  val chatContextPin: ChatContextPin = ChatContextPin.AUTO_NONE,
  val isChatReplying: Boolean = false,
  val geminiModelName: String = ScanAiApiClient.DEFAULT_MODEL,

  // Tab 3: Meeting Recorder & Mind Map AI
  val isRecordingMeeting: Boolean = false,
  val recordingSeconds: Int = 0,
  val recordedAudioPath: String? = null,
  val recordedAudioDisplayName: String? = null,
  val recordedAudioMime: String = "audio/mp4",
  val meetingNotesInput: String = "",
  val isAnalyzingMeeting: Boolean = false,
  val meetingResult: MeetingAnalysisResult? = null,

  // Tab 3: Business Card Scanner -> Save to Contacts
  val businessCardImagePath: String? = null,
  val isScanningCard: Boolean = false,
  val businessCardResult: BusinessCardResult? = null,

  // Tab 4: PDF Toolkit (Merge / Split / Compress) & 1-Tap Quick Email
  val isRunningPdfTool: Boolean = false,
  val splitPdfUri: Uri? = null,
  val splitPdfName: String = "",
  val splitPdfTotalPages: Int = 0,
  val splitPageRange: String = "1-2",
  val compressLevel: PdfCompressionLevel = PdfCompressionLevel.ZALO_LITE,
  val lastPdfToolOutcome: PdfToolOutcome? = null,

  val emailAudience: EmailAudience = EmailAudience.BOSS,
  val emailSourceContent: String = "",
  val emailExtraInstruction: String = "",
  val isDraftingEmail: Boolean = false,
  val emailDraft: EmailDraftResult? = null,

  // Global Config, OTA & Feedback
  val backendUrl: String = "",
  val appToken: String = "",
  val personalApiKey: String = "",
  val isCheckingProxyHealth: Boolean = false,
  val proxyHealthResult: String? = null,
  val otaSource: String = BuildConfig.GITHUB_OTA_REPO,
  val otaToken: String = BuildConfig.GITHUB_OTA_TOKEN,
  val autoCheckOta: Boolean = true,
  val otaState: OtaUpdateState = OtaUpdateState.Idle,
  val showOtaStartupPrompt: Boolean = false,
  val statusMessage: String? = null,
  val errorMessage: String? = null,
  val lastExportedFile: File? = null,
) {
  val endpointConfig: GeminiEndpointConfig
    get() =
      GeminiEndpointConfig(
        proxyUrl = backendUrl,
        proxyToken = appToken,
        personalApiKey = personalApiKey,
        preferredModel = geminiModelName,
      )
  val hasAnyDocument: Boolean
    get() = pages.isNotEmpty() || importedTextDoc != null

  val hasResultForActiveMode: Boolean
    get() =
      when (activeMode) {
        AiWorkspaceMode.AUDIT, AiWorkspaceMode.FAST_WORD -> aiResult != null
        AiWorkspaceMode.VECTOR_PDF -> vectorResult != null
        AiWorkspaceMode.CONTRACT -> contractResult != null
        AiWorkspaceMode.TRANSLATE -> translationResult != null
      }
}

class ScanAiViewModel(application: Application) : AndroidViewModel(application) {
  private val configStore = BackendConfigStore(application)
  private val chatHistoryStore = ChatHistoryStore(application)
  private val audioRecorder = MeetingAudioRecorder(application)
  private val otaUpdater = OtaUpdater(application)
  private var recordingTimerJob: Job? = null
  private var otaDownloadJob: Job? = null
  private var sessionFilterMode: ScanFilterMode = ScanFilterMode.BLACK_AND_WHITE
  private val activeImageTasks = java.util.concurrent.atomic.AtomicInteger(0)

  private val _uiState =
    MutableStateFlow(
      ScanAiUiState(
        backendUrl = configStore.baseUrl,
        appToken = configStore.appToken,
        personalApiKey = configStore.personalApiKey,
        geminiModelName = configStore.selectedModel,
        otaSource = configStore.otaSource,
        otaToken = configStore.otaToken,
        autoCheckOta = configStore.autoCheckOta,
        savedChatSessions = chatHistoryStore.loadSessions(),
      )
    )
  val uiState: StateFlow<ScanAiUiState> = _uiState.asStateFlow()

  init {
    viewModelScope.launch {
      otaUpdater.state.collect { st ->
        _uiState.update { it.copy(otaState = st) }
      }
    }
    if (!BuildConfig.IS_PLAY_STORE_BUILD && configStore.autoCheckOta && configStore.otaSource.isNotBlank()) {
      viewModelScope.launch {
        val result =
          otaUpdater.checkForUpdate(
            source = configStore.otaSource,
            currentVersion = BuildConfig.VERSION_NAME,
            githubToken = configStore.otaToken,
            silentOnError = true,
          )
        if (result.getOrNull() is OtaUpdateState.UpdateAvailable) {
          _uiState.update { it.copy(showOtaStartupPrompt = true) }
        }
      }
    }
  }

  override fun onCleared() {
    super.onCleared()
    recordingTimerJob?.cancel()
    audioRecorder.release()
  }

  fun selectTab(tab: AppBottomTab) {
    _uiState.update { it.copy(currentTab = tab) }
  }

  fun updateBackendConfig(
    selectedModel: String,
    url: String,
    token: String,
    personalKey: String = "",
  ) {
    configStore.selectedModel = selectedModel
    configStore.baseUrl = url
    configStore.appToken = token
    configStore.personalApiKey = personalKey
    _uiState.update {
      it.copy(
        geminiModelName = configStore.selectedModel,
        backendUrl = configStore.baseUrl,
        appToken = configStore.appToken,
        personalApiKey = configStore.personalApiKey,
        proxyHealthResult = null,
        statusMessage = "Đã lưu cấu hình Gemini (${configStore.selectedModel}).",
      )
    }
  }

  fun checkCloudflareProxyHealth(url: String) {
    viewModelScope.launch {
      _uiState.update { it.copy(isCheckingProxyHealth = true, proxyHealthResult = null) }
      try {
        val msg = ScanAiApiClient.checkProxyHealth(url)
        _uiState.update { it.copy(isCheckingProxyHealth = false, proxyHealthResult = msg) }
      } catch (e: Exception) {
        _uiState.update {
          it.copy(
            isCheckingProxyHealth = false,
            proxyHealthResult = "Lỗi kết nối: ${e.message}",
          )
        }
      }
    }
  }

  fun clearMessages() {
    _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
  }

  fun reportAiMessage(messageId: String, reason: String) {
    _uiState.update { state ->
      state.copy(
        statusMessage = "Đã ghi nhận báo cáo nội dung AI ($reason). Cảm ơn phản hồi của bạn!",
      )
    }
  }

  fun clearAllLocalData() {
    val ctx = getApplication<Application>()
    viewModelScope.launch(Dispatchers.IO) {
      runCatching {
        File(ctx.cacheDir, "scans").deleteRecursively()
        File(ctx.cacheDir, "direct_scans").deleteRecursively()
        File(ctx.cacheDir, "pdf_editor").deleteRecursively()
        File(ctx.cacheDir, "link_imports").deleteRecursively()
        chatHistoryStore.saveSessions(emptyList())
      }
      _uiState.update { state ->
        state.copy(
          pages = emptyList(),
          importedTextDoc = null,
          selectedPageIndex = 0,
          aiResult = null,
          vectorResult = null,
          contractResult = null,
          translationResult = null,
          chatMessages = emptyList(),
          savedChatSessions = emptyList(),
          processingLogs = emptyList(),
          statusMessage = "Đã xóa toàn bộ ảnh scan tạm và lịch sử trò chuyện trên máy.",
        )
      }
    }
  }

  // ==================== TAB 1: SCAN AI / CONTRACT / TRANSLATE ====================
  fun selectMode(mode: AiWorkspaceMode) {
    _uiState.update { it.copy(activeMode = mode) }
  }

  fun selectTranslationDirection(direction: TranslationDirection) {
    _uiState.update { it.copy(translationDirection = direction) }
  }

  private fun appendProcessingLog(message: String) {
    val clean = message.trim()
    if (clean.isEmpty()) return
    val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
    val entry = "$ts • $clean"
    _uiState.update { state ->
      val lastMsg = state.processingLogs.lastOrNull()?.substringAfter(" • ")
      if (lastMsg == clean) state
      else state.copy(processingLogs = (state.processingLogs + entry).takeLast(30))
    }
  }

  fun clearImportedTextDocument() {
    _uiState.update {
      it.copy(
        importedTextDoc = null,
        aiResult = null,
        vectorResult = null,
        vectorErrorMessage = null,
        contractResult = null,
        translationResult = null,
        processingLogs = emptyList(),
      )
    }
  }

  fun importPdfOrWordUri(uri: Uri) {
    val ctx = getApplication<Application>()
    viewModelScope.launch {
      _uiState.update { it.copy(isProcessingImage = true, errorMessage = null) }
      try {
        when (
          val imported =
            DocumentImportHelper.importDocument(
              context = ctx,
              uri = uri,
              onProgress = { cur, total ->
                _uiState.update { it.copy(statusMessage = "Đang mở PDF: trang $cur/$total...") }
              },
            )
        ) {
          is ImportedDocument.PdfPages -> {
            val newPages =
              imported.imagePaths.mapIndexed { idx, path ->
                val sizePt = imported.pageSizesPt.getOrNull(idx)
                ScannedPage(
                  id = UUID.randomUUID().toString(),
                  originalPath = path,
                  processedPath = path,
                  filterMode = ScanFilterMode.ORIGINAL,
                  rotationDegrees = 0,
                  pageWidthPt = sizePt?.first ?: 0,
                  pageHeightPt = sizePt?.second ?: 0,
                )
              }
            val note =
              if (imported.totalPdfPages > newPages.size) {
                "Đã mở ${imported.fileName} (${newPages.size}/${imported.totalPdfPages} trang đầu)."
              } else {
                "Đã mở ${imported.fileName} (${newPages.size} trang PDF)."
              }
            _uiState.update { state ->
              state.copy(
                pages = newPages,
                importedTextDoc = null,
                selectedPageIndex = 0,
                isProcessingImage = false,
                aiResult = null,
                vectorResult = null,
                vectorErrorMessage = null,
                contractResult = null,
                translationResult = null,
                statusMessage = note,
                processingLogs = listOf("${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())} • $note"),
              )
            }
          }
          is ImportedDocument.WordText -> {
            val wordNote = "Đã mở file ${imported.fileName} (${imported.extractedText.length} ký tự)."
            _uiState.update { state ->
              state.copy(
                pages = emptyList(),
                importedTextDoc = ImportedTextDocument(imported.fileName, imported.extractedText),
                selectedPageIndex = 0,
                isProcessingImage = false,
                aiResult = null,
                vectorResult = null,
                vectorErrorMessage = null,
                contractResult = null,
                translationResult = null,
                statusMessage = wordNote,
                processingLogs = listOf("${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())} • $wordNote"),
              )
            }
          }
        }
      } catch (e: Exception) {
        _uiState.update {
          it.copy(isProcessingImage = false, errorMessage = e.message ?: "Không thể mở tài liệu")
        }
      }
    }
  }

  private fun applyLinkImportedImages(
    imagePaths: List<String>,
    sourceLabel: String,
    skippedCount: Int = 0,
    partialHint: String? = null,
  ) {
    val newPages =
      imagePaths.map { path ->
        ScannedPage(
          id = UUID.randomUUID().toString(),
          originalPath = path,
          processedPath = path,
          filterMode = ScanFilterMode.ORIGINAL,
          rotationDegrees = 0,
          straightenSummary = "Ảnh nạp từ $sourceLabel",
        )
      }
    sessionFilterMode = ScanFilterMode.ORIGINAL
    val skipNote = if (skippedCount > 0) " (bỏ qua $skippedCount ảnh nhỏ/lỗi)" else ""
    val note = "Đã nạp ${newPages.size} ảnh từ $sourceLabel$skipNote! Chọn Lưu PDF, Word ảnh hoặc Chuyển Word nhanh."
    val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
    val logs = buildList {
      add("$ts • ✅ $note")
      if (!partialHint.isNullOrBlank()) {
        add("$ts • 💡 $partialHint")
      }
    }
    _uiState.update { state ->
      state.copy(
        currentTab = AppBottomTab.SCAN,
        pages = newPages,
        importedTextDoc = null,
        selectedPageIndex = 0,
        isProcessingImage = false,
        aiResult = null,
        vectorResult = null,
        vectorErrorMessage = null,
        contractResult = null,
        translationResult = null,
        statusMessage = partialHint ?: note,
        errorMessage = null,
        processingLogs = logs,
      )
    }
  }

  fun importFromLinkUrl(
    rawInput: String,
    onCompleted: () -> Unit = {},
    onSuggestBrowserFallback: (String) -> Unit = {},
  ) {
    val ctx = getApplication<Application>()
    viewModelScope.launch {
      _uiState.update {
        it.copy(
          currentTab = AppBottomTab.SCAN,
          isProcessingImage = true,
          errorMessage = null,
          statusMessage = "Đang phân tích đường dẫn...",
        )
      }
      try {
        when (
          val result =
            LinkImageImportHelper.importFromInput(
              context = ctx,
              rawInput = rawInput,
              onProgress = { msg ->
                _uiState.update { it.copy(statusMessage = msg) }
              },
            )
        ) {
          is LinkImportResult.Images -> {
            applyLinkImportedImages(
              imagePaths = result.imagePaths,
              sourceLabel = result.sourceLabel,
              skippedCount = result.skippedCount,
              partialHint = result.partialHint,
            )
            onCompleted()
          }
          is LinkImportResult.PdfFile -> {
            val imported =
              DocumentImportHelper.importDocument(
                context = ctx,
                uri = Uri.fromFile(result.pdfFile),
                onProgress = { cur, total ->
                  _uiState.update { it.copy(statusMessage = "Đang mở PDF từ link: trang $cur/$total...") }
                },
              )
            when (imported) {
              is ImportedDocument.PdfPages -> {
                applyLinkImportedImages(
                  imagePaths = imported.imagePaths,
                  sourceLabel = "PDF từ link (${result.fileName})",
                )
                onCompleted()
              }
              is ImportedDocument.WordText -> {
                val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
                val wordNote = "Đã mở tài liệu từ link (${imported.extractedText.length} ký tự)."
                _uiState.update { state ->
                  state.copy(
                    pages = emptyList(),
                    importedTextDoc = ImportedTextDocument(result.fileName, imported.extractedText),
                    selectedPageIndex = 0,
                    isProcessingImage = false,
                    aiResult = null,
                    vectorResult = null,
                    vectorErrorMessage = null,
                    contractResult = null,
                    translationResult = null,
                    statusMessage = wordNote,
                    processingLogs = listOf("$ts • ✅ $wordNote"),
                  )
                }
                onCompleted()
              }
            }
          }
        }
      } catch (e: Exception) {
        val msg = e.message ?: "Không thể tải ảnh từ đường dẫn này."
        _uiState.update { it.copy(isProcessingImage = false, errorMessage = msg) }
        val firstUrl = LinkImageImportHelper.extractUrlsFromText(rawInput).firstOrNull()
        if (!firstUrl.isNullOrBlank()) {
          onSuggestBrowserFallback(firstUrl)
        }
      }
    }
  }

  fun importImageUrlsFromWebView(
    urls: List<String>,
    sourceLabel: String = "Trình duyệt",
    cookieHeader: String? = null,
  ) {
    val ctx = getApplication<Application>()
    viewModelScope.launch {
      _uiState.update {
        it.copy(
          currentTab = AppBottomTab.SCAN,
          isProcessingImage = true,
          errorMessage = null,
          statusMessage = "Đang tải ${urls.size} ảnh từ $sourceLabel...",
        )
      }
      try {
        val res =
          LinkImageImportHelper.downloadImageUrls(
            context = ctx,
            urls = urls,
            sourceLabel = sourceLabel,
            onProgress = { msg -> _uiState.update { it.copy(statusMessage = msg) } },
            cookieHeader = cookieHeader,
          )
        applyLinkImportedImages(
          imagePaths = res.imagePaths,
          sourceLabel = res.sourceLabel,
          skippedCount = res.skippedCount,
        )
      } catch (e: Exception) {
        _uiState.update {
          it.copy(
            isProcessingImage = false,
            errorMessage = e.message ?: "Không thể tải ảnh đã chọn từ trình duyệt.",
          )
        }
      }
    }
  }

  fun addScannedUris(
    uris: List<Uri>,
    defaultFilter: ScanFilterMode? = null,
    skipAutoCrop: Boolean = false,
  ) {
    if (uris.isEmpty()) return
    val ctx = getApplication<Application>()
    val effectiveFilter =
      defaultFilter
        ?: if (_uiState.value.pages.isNotEmpty()) sessionFilterMode
        else ScanFilterMode.BLACK_AND_WHITE
    sessionFilterMode = effectiveFilter
    viewModelScope.launch {
      activeImageTasks.incrementAndGet()
      _uiState.update { it.copy(isProcessingImage = true, errorMessage = null) }
      try {
        val origPaths = uris.map { uri -> ImageProcessor.saveUriToCache(ctx, uri) }
        val batchResults =
          ImageProcessor.autoDetectAndProcessBatch(
            context = ctx,
            originalPaths = origPaths,
            filterMode = effectiveFilter,
            dewarpEnabled = effectiveFilter != ScanFilterMode.ORIGINAL,
            strongDewarpEnabled = false,
            removeShadowEnabled = effectiveFilter != ScanFilterMode.ORIGINAL,
            removeFingersEnabled = true,
            sharpenTextEnabled = effectiveFilter != ScanFilterMode.ORIGINAL,
            skipAutoCrop = skipAutoCrop,
          )
        val newPages =
          origPaths.zip(batchResults).map { (orig, res) ->
            val ocrAnalysis = DuplicatePageDetector.analyzePageOcr(res.processedPath)
            ScannedPage(
              id = UUID.randomUUID().toString(),
              originalPath = orig,
              processedPath = res.processedPath,
              corners = res.detectedCorners,
              filterMode = effectiveFilter,
              rotationDegrees = 0,
              dewarpEnabled = effectiveFilter != ScanFilterMode.ORIGINAL,
              strongDewarpEnabled = false,
              removeShadowEnabled = effectiveFilter != ScanFilterMode.ORIGINAL,
              removeFingersEnabled = true,
              sharpenTextEnabled = effectiveFilter != ScanFilterMode.ORIGINAL,
              straightenSummary = res.straightenSummary,
              ocrFingerprint = ocrAnalysis.fingerprint,
              orientationFixDegrees = ocrAnalysis.orientationFixDegrees,
            )
          }
        val remaining = activeImageTasks.decrementAndGet().coerceAtLeast(0)
        _uiState.update { state ->
          val combined = recomputeDuplicateFlags(state.pages + newPages)
          val newStartIdx = state.pages.size
          val newlyFlaggedDups =
            combined.mapIndexedNotNull { idx, page ->
              val dupOf = page.duplicateOfPageNumber
              if (idx >= newStartIdx && dupOf != null && !page.duplicateWarningDismissed) {
                "Trang ${idx + 1} giống Trang $dupOf"
              } else {
                null
              }
            }
          val newlyFlaggedOrient =
            combined.mapIndexedNotNull { idx, page ->
              if (idx >= newStartIdx && page.orientationFixDegrees != 0 && !page.orientationWarningDismissed) {
                if (page.orientationFixDegrees == 180) "Trang ${idx + 1} bị ngược đầu"
                else "Trang ${idx + 1} bị xoay ngang"
              } else {
                null
              }
            }
          val firstIssueIdx =
            combined.indices.firstOrNull { idx ->
              idx >= newStartIdx &&
                ((combined[idx].duplicateOfPageNumber != null && !combined[idx].duplicateWarningDismissed) ||
                  (combined[idx].orientationFixDegrees != 0 && !combined[idx].orientationWarningDismissed))
            }
          val alerts = buildList {
            if (newlyFlaggedDups.isNotEmpty()) add("Trùng nội dung: ${newlyFlaggedDups.joinToString(", ")}")
            if (newlyFlaggedOrient.isNotEmpty()) add("Ngược mặt giấy: ${newlyFlaggedOrient.joinToString(", ")}")
          }
          val msg =
            if (alerts.isNotEmpty()) {
              "⚠️ Cảnh báo: ${alerts.joinToString(" • ")}!"
            } else {
              "Đã thêm ${newPages.size} trang scan (Tổng: ${combined.size} trang)."
            }
          val tsNow = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
          val nextLogs =
            if (state.pages.isEmpty()) listOf("$tsNow • $msg")
            else (state.processingLogs + "$tsNow • $msg").takeLast(30)
          state.copy(
            pages = combined,
            importedTextDoc = null,
            selectedPageIndex = firstIssueIdx ?: combined.lastIndex.coerceAtLeast(0),
            isProcessingImage = remaining > 0,
            aiResult = null,
            vectorResult = null,
            vectorErrorMessage = null,
            contractResult = null,
            translationResult = null,
            statusMessage = msg,
            processingLogs = nextLogs,
          )
        }
      } catch (e: Exception) {
        val remaining = activeImageTasks.decrementAndGet().coerceAtLeast(0)
        _uiState.update {
          it.copy(
            isProcessingImage = remaining > 0,
            errorMessage = e.message ?: "Lỗi xử lý ảnh",
          )
        }
      }
    }
  }

  fun selectPage(index: Int) {
    _uiState.update { state ->
      if (index in state.pages.indices) state.copy(selectedPageIndex = index) else state
    }
  }

  fun removeCurrentPage() {
    _uiState.update { state ->
      if (state.pages.isEmpty()) return@update state
      val mutable = state.pages.toMutableList()
      mutable.removeAt(state.selectedPageIndex)
      val recomputed = recomputeDuplicateFlags(mutable)
      val nextIdx =
        when {
          recomputed.isEmpty() -> 0
          state.selectedPageIndex >= recomputed.size -> recomputed.lastIndex
          else -> state.selectedPageIndex
        }
      state.copy(
        pages = recomputed,
        selectedPageIndex = nextIdx,
        aiResult = null,
        vectorResult = null,
        vectorErrorMessage = null,
        contractResult = null,
        translationResult = null,
        processingLogs = if (recomputed.isEmpty()) emptyList() else state.processingLogs,
      )
    }
  }

  fun dismissDuplicateWarningForCurrentPage() {
    _uiState.update { state ->
      val idx = state.selectedPageIndex
      if (idx !in state.pages.indices) return@update state
      val updated =
        state.pages.mapIndexed { i, p ->
          if (i == idx) p.copy(duplicateWarningDismissed = true) else p
        }
      state.copy(pages = updated)
    }
  }

  fun dismissOrientationWarningForCurrentPage() {
    _uiState.update { state ->
      val idx = state.selectedPageIndex
      if (idx !in state.pages.indices) return@update state
      val updated =
        state.pages.mapIndexed { i, p ->
          if (i == idx) p.copy(orientationWarningDismissed = true) else p
        }
      state.copy(pages = updated)
    }
  }

  fun fixOrientationCurrentPage() {
    val state = _uiState.value
    val page = state.pages.getOrNull(state.selectedPageIndex) ?: return
    val fixDeg = page.orientationFixDegrees.takeIf { it != 0 } ?: 180
    reprocessCurrentPage(
      page.copy(
        rotationDegrees = (page.rotationDegrees + fixDeg) % 360,
        orientationFixDegrees = 0,
        orientationWarningDismissed = true,
      )
    )
  }

  fun fixOrientationAllPages() {
    val state = _uiState.value
    val targetIndices =
      state.pages.indices.filter { idx ->
        val p = state.pages[idx]
        p.orientationFixDegrees != 0 && !p.orientationWarningDismissed
      }
    if (targetIndices.isEmpty()) return

    val currentIdx = state.selectedPageIndex.coerceIn(0, state.pages.lastIndex)
    val orderedIndices = buildList {
      if (currentIdx in targetIndices) add(currentIdx)
      for (idx in targetIndices) if (idx != currentIdx) add(idx)
    }
    val ctx = getApplication<Application>()

    viewModelScope.launch {
      activeImageTasks.incrementAndGet()
      _uiState.update {
        it.copy(
          isProcessingImage = true,
          errorMessage = null,
          statusMessage = "Đang xoay đúng chiều ${orderedIndices.size} trang bị ngược/ngang...",
        )
      }
      var rotatedCount = 0
      try {
        for (idx in orderedIndices) {
          val page = _uiState.value.pages.getOrNull(idx) ?: continue
          val fixDeg = page.orientationFixDegrees
          if (fixDeg == 0) continue
          val newRot = (page.rotationDegrees + fixDeg) % 360
          val res =
            ImageProcessor.processPage(
              context = ctx,
              originalPath = page.originalPath,
              corners = page.corners,
              filterMode = page.filterMode,
              rotationDegrees = newRot,
              dewarpEnabled = page.dewarpEnabled,
              strongDewarpEnabled = page.strongDewarpEnabled,
              removeShadowEnabled = page.removeShadowEnabled,
              removeFingersEnabled = page.removeFingersEnabled,
              sharpenTextEnabled = page.sharpenTextEnabled,
              manualDeg = page.manualDeg,
              manualArch = page.manualArch,
              manualTiltTop = page.manualTiltTop,
            )
          val updatedPage =
            page.copy(
              processedPath = res.processedPath,
              rotationDegrees = newRot,
              orientationFixDegrees = 0,
              orientationWarningDismissed = true,
              straightenSummary = res.straightenSummary,
            )
          _uiState.update { s ->
            val mutable = s.pages.toMutableList()
            if (idx in mutable.indices && mutable[idx].id == page.id) {
              mutable[idx] = updatedPage
            }
            s.copy(pages = mutable)
          }
          rotatedCount++
        }
        val remaining = activeImageTasks.decrementAndGet().coerceAtLeast(0)
        _uiState.update {
          it.copy(
            isProcessingImage = remaining > 0,
            statusMessage =
              if (rotatedCount > 1) "Đã xoay đúng chiều tất cả $rotatedCount trang bị ngược/ngang."
              else "Đã xoay đúng chiều trang bị ngược/ngang.",
          )
        }
      } catch (e: Exception) {
        val remaining = activeImageTasks.decrementAndGet().coerceAtLeast(0)
        _uiState.update {
          it.copy(
            isProcessingImage = remaining > 0,
            errorMessage = "Lỗi xoay trang hàng loạt: ${e.message}",
          )
        }
      }
    }
  }

  private fun recomputeDuplicateFlags(pages: List<ScannedPage>): List<ScannedPage> {
    if (pages.size < 2) {
      return pages.map { it.copy(duplicateOfPageNumber = null, duplicateSimilarity = 0f) }
    }
    val earlierFps = ArrayList<com.scanai.app.scanner.PageContentFingerprint?>(pages.size)
    return pages.map { page ->
      val match = DuplicatePageDetector.findDuplicateOfEarlierPage(page.ocrFingerprint, earlierFps)
      earlierFps.add(page.ocrFingerprint)
      if (match != null) {
        page.copy(
          duplicateOfPageNumber = match.first + 1,
          duplicateSimilarity = match.second,
        )
      } else {
        page.copy(
          duplicateOfPageNumber = null,
          duplicateSimilarity = 0f,
          duplicateWarningDismissed = false,
        )
      }
    }
  }

  fun applyFilterToCurrentPage(mode: ScanFilterMode) {
    val state = _uiState.value
    if (state.pages.isEmpty()) return
    sessionFilterMode = mode
    val currentIdx = state.selectedPageIndex.coerceIn(0, state.pages.lastIndex)
    val snapshotPages = state.pages
    val ctx = getApplication<Application>()

    viewModelScope.launch {
      activeImageTasks.incrementAndGet()
      _uiState.update { it.copy(isProcessingImage = true, errorMessage = null) }
      try {
        // Process currently visible page first for instant UI feedback, then apply to all other pages!
        val order = buildList {
          add(currentIdx)
          for (i in snapshotPages.indices) if (i != currentIdx) add(i)
        }
        for (idx in order) {
          val page = _uiState.value.pages.getOrNull(idx) ?: continue
          val removeShadow = if (mode == ScanFilterMode.ORIGINAL) false else true
          val sharpen = if (mode == ScanFilterMode.ORIGINAL) false else page.sharpenTextEnabled
          val res =
            ImageProcessor.processPage(
              context = ctx,
              originalPath = page.originalPath,
              corners = page.corners,
              filterMode = mode,
              rotationDegrees = page.rotationDegrees,
              dewarpEnabled = page.dewarpEnabled,
              strongDewarpEnabled = page.strongDewarpEnabled,
              removeShadowEnabled = removeShadow,
              removeFingersEnabled = page.removeFingersEnabled,
              sharpenTextEnabled = sharpen,
              manualDeg = page.manualDeg,
              manualArch = page.manualArch,
              manualTiltTop = page.manualTiltTop,
            )
          val updatedPage =
            page.copy(
              processedPath = res.processedPath,
              filterMode = mode,
              removeShadowEnabled = removeShadow,
              removeFingersEnabled = page.removeFingersEnabled,
              sharpenTextEnabled = sharpen,
              straightenSummary = res.straightenSummary,
            )
          _uiState.update { s ->
            val mutable = s.pages.toMutableList()
            if (idx in mutable.indices && mutable[idx].id == page.id) {
              mutable[idx] = updatedPage
            }
            s.copy(pages = mutable)
          }
        }
        val remaining = activeImageTasks.decrementAndGet().coerceAtLeast(0)
        val total = _uiState.value.pages.size
        _uiState.update {
          it.copy(
            isProcessingImage = remaining > 0,
            statusMessage =
              if (total > 1) "Đã áp dụng '${mode.labelVi}' cho tất cả $total trang."
              else "Đã áp dụng '${mode.labelVi}'.",
          )
        }
      } catch (e: Exception) {
        val remaining = activeImageTasks.decrementAndGet().coerceAtLeast(0)
        _uiState.update {
          it.copy(
            isProcessingImage = remaining > 0,
            errorMessage = "Lỗi đổi bộ lọc: ${e.message}",
          )
        }
      }
    }
  }

  fun rotateCurrentPage() {
    val state = _uiState.value
    val page = state.pages.getOrNull(state.selectedPageIndex) ?: return
    reprocessCurrentPage(
      page.copy(
        rotationDegrees = (page.rotationDegrees + 90) % 360,
        orientationFixDegrees = 0,
        orientationWarningDismissed = true,
      )
    )
  }

  fun toggleStrongDewarpCurrentPage() {
    val state = _uiState.value
    val page = state.pages.getOrNull(state.selectedPageIndex) ?: return
    reprocessCurrentPage(
      page.copy(
        dewarpEnabled = true,
        strongDewarpEnabled = !page.strongDewarpEnabled,
      )
    )
  }

  fun toggleRemoveShadowCurrentPage() {
    val state = _uiState.value
    val page = state.pages.getOrNull(state.selectedPageIndex) ?: return
    reprocessCurrentPage(page.copy(removeShadowEnabled = !page.removeShadowEnabled))
  }

  fun toggleRemoveFingersCurrentPage() {
    val state = _uiState.value
    val page = state.pages.getOrNull(state.selectedPageIndex) ?: return
    reprocessCurrentPage(page.copy(removeFingersEnabled = !page.removeFingersEnabled))
  }

  fun toggleSharpenCurrentPage() {
    val state = _uiState.value
    val page = state.pages.getOrNull(state.selectedPageIndex) ?: return
    reprocessCurrentPage(page.copy(sharpenTextEnabled = !page.sharpenTextEnabled))
  }

  fun updateCurrentPageCorners(newCorners: List<NormPoint>) {
    val state = _uiState.value
    val page = state.pages.getOrNull(state.selectedPageIndex) ?: return
    if (newCorners.size != 4) return
    reprocessCurrentPage(page.copy(corners = newCorners))
  }

  fun updateManualStraighten(manualDeg: Float, manualArch: Float, manualTiltTop: Float) {
    val state = _uiState.value
    val page = state.pages.getOrNull(state.selectedPageIndex) ?: return
    reprocessCurrentPage(
      page.copy(
        manualDeg = manualDeg,
        manualArch = manualArch,
        manualTiltTop = manualTiltTop,
      )
    )
  }

  private fun reprocessCurrentPage(targetPage: ScannedPage) {
    val ctx = getApplication<Application>()
    viewModelScope.launch {
      _uiState.update { it.copy(isProcessingImage = true, errorMessage = null) }
      try {
        val res =
          ImageProcessor.processPage(
            context = ctx,
            originalPath = targetPage.originalPath,
            corners = targetPage.corners,
            filterMode = targetPage.filterMode,
            rotationDegrees = targetPage.rotationDegrees,
            dewarpEnabled = targetPage.dewarpEnabled,
            strongDewarpEnabled = targetPage.strongDewarpEnabled,
            removeShadowEnabled = targetPage.removeShadowEnabled,
            removeFingersEnabled = targetPage.removeFingersEnabled,
            sharpenTextEnabled = targetPage.sharpenTextEnabled,
            manualDeg = targetPage.manualDeg,
            manualArch = targetPage.manualArch,
            manualTiltTop = targetPage.manualTiltTop,
          )
        _uiState.update { s ->
          val updated =
            s.pages.mapIndexed { idx, p ->
              if (idx == s.selectedPageIndex) {
                targetPage.copy(
                  processedPath = res.processedPath,
                  straightenSummary = res.straightenSummary,
                )
              } else p
            }
          s.copy(pages = updated, isProcessingImage = false)
        }
      } catch (e: Exception) {
        _uiState.update {
          it.copy(isProcessingImage = false, errorMessage = e.message ?: "Lỗi xử lý ảnh")
        }
      }
    }
  }

  fun applyOneTapOppoScanToCurrentPage() {
    val state = _uiState.value
    val page = state.pages.getOrNull(state.selectedPageIndex) ?: return
    val ctx = getApplication<Application>()
    _uiState.update { it.copy(activeMode = AiWorkspaceMode.AUDIT, isProcessingImage = true, errorMessage = null) }
    viewModelScope.launch {
      try {
        // Preserve existing valid corners (never double-crop an ML Kit or user-adjusted page!)
        val res =
          ImageProcessor.processPage(
            context = ctx,
            originalPath = page.originalPath,
            corners = page.corners,
            filterMode = ScanFilterMode.COLOR_ENHANCED,
            rotationDegrees = page.rotationDegrees,
            dewarpEnabled = true,
            strongDewarpEnabled = false,
            removeShadowEnabled = true,
            removeFingersEnabled = page.removeFingersEnabled,
            sharpenTextEnabled = true,
            manualDeg = 0f,
            manualArch = 0f,
            manualTiltTop = 0f,
          )
        val restoredPage =
          page.copy(
            processedPath = res.processedPath,
            filterMode = ScanFilterMode.COLOR_ENHANCED,
            dewarpEnabled = true,
            strongDewarpEnabled = false,
            removeShadowEnabled = true,
            sharpenTextEnabled = true,
            manualDeg = 0f,
            manualArch = 0f,
            manualTiltTop = 0f,
            straightenSummary =
              (if (BuildConfig.IS_PLAY_STORE_BUILD) {
                "Chuẩn Scan AI Pro (Nền trắng sạch, giữ nguyên dấu mộc & chữ ký)"
              } else {
                "Chuẩn OPPO Scan AI (Nền trắng sạch, giữ nguyên dấu mộc & chữ ký)"
              }) +
                if (res.straightenSummary.contains("Đã xóa ngón tay")) " • Đã xóa ngón tay" else "",
          )
        _uiState.update { s ->
          val updated = s.pages.mapIndexed { idx, p -> if (idx == s.selectedPageIndex) restoredPage else p }
          s.copy(
            pages = updated,
            isProcessingImage = false,
            statusMessage =
              if (BuildConfig.IS_PLAY_STORE_BUILD) {
                "Đã làm sạch nền trắng & tăng nét chuẩn máy Scan!"
              } else {
                "Đã làm sạch nền trắng & tăng nét chuẩn OPPO Find X9!"
              },
          )
        }
      } catch (e: Exception) {
        _uiState.update {
          it.copy(isProcessingImage = false, errorMessage = e.message ?: "Lỗi xử lý Scan AI")
        }
      }
    }
  }

  fun runActiveAiAction() {
    val state = _uiState.value
    if (!state.hasAnyDocument) {
      _uiState.update {
        it.copy(errorMessage = "Vui lòng chụp ảnh scan hoặc mở file PDF / Word trước.")
      }
      return
    }
    val ctx = getApplication<Application>()
    val docText = state.importedTextDoc?.content

    viewModelScope.launch {
      _uiState.update { it.copy(isAnalyzingAi = true, errorMessage = null, statusMessage = null) }
      try {
        // In Scan AI (Chính) mode: ensure current page is first restored to OPPO Find X9 snow-white standard
        // while preserving its exact corners (no double-crop!)
        var workingPages = state.pages
        if (state.activeMode == AiWorkspaceMode.AUDIT && workingPages.isNotEmpty()) {
          val curIdx = state.selectedPageIndex.coerceIn(0, workingPages.lastIndex)
          val curPage = workingPages[curIdx]
          val targetFilter =
            if (curPage.filterMode == ScanFilterMode.ORIGINAL) ScanFilterMode.BLACK_AND_WHITE
            else curPage.filterMode
          if (curPage.filterMode == ScanFilterMode.ORIGINAL || !curPage.removeShadowEnabled || curPage.strongDewarpEnabled) {
            val res =
              ImageProcessor.processPage(
                context = ctx,
                originalPath = curPage.originalPath,
                corners = curPage.corners,
                filterMode = targetFilter,
                rotationDegrees = curPage.rotationDegrees,
                dewarpEnabled = true,
                strongDewarpEnabled = false,
                removeShadowEnabled = true,
                removeFingersEnabled = curPage.removeFingersEnabled,
                sharpenTextEnabled = true,
                manualDeg = 0f,
                manualArch = 0f,
                manualTiltTop = 0f,
              )
            val updatedCur =
              curPage.copy(
                processedPath = res.processedPath,
                filterMode = targetFilter,
                dewarpEnabled = true,
                strongDewarpEnabled = false,
                removeShadowEnabled = true,
                sharpenTextEnabled = true,
                manualDeg = 0f,
                manualArch = 0f,
                manualTiltTop = 0f,
                straightenSummary =
                  (if (BuildConfig.IS_PLAY_STORE_BUILD) {
                    "Chuẩn Scan AI Pro (Nền trắng sạch, giữ nguyên dấu mộc & chữ ký)"
                  } else {
                    "Chuẩn OPPO Scan AI (Nền trắng sạch, giữ nguyên dấu mộc & chữ ký)"
                  }) +
                    if (res.straightenSummary.contains("Đã xóa ngón tay")) " • Đã xóa ngón tay" else "",
              )
            workingPages = workingPages.mapIndexed { idx, p -> if (idx == curIdx) updatedCur else p }
            _uiState.update { it.copy(pages = workingPages) }
          }
        }
        val imagePaths = workingPages.map { it.processedPath }

        when (state.activeMode) {
          AiWorkspaceMode.AUDIT -> {
            appendProcessingLog("Bắt đầu Scan AI (Chính) — ${workingPages.size.coerceAtLeast(1)} trang...")
            val result =
              ScanAiApiClient.analyzePages(
                endpoint = state.endpointConfig,
                imagePaths = imagePaths,
                documentText = docText,
                onProgress = { msg ->
                  _uiState.update { it.copy(statusMessage = msg) }
                  appendProcessingLog(msg)
                },
              )
            val doneMsg =
              if (BuildConfig.IS_PLAY_STORE_BUILD) {
                "✅ Scan AI hoàn tất: đã làm sạch nền trắng & kiểm lỗi xong!"
              } else {
                "✅ Scan AI hoàn tất: ảnh chuẩn OPPO & đã kiểm lỗi xong!"
              }
            _uiState.update {
              it.copy(
                isAnalyzingAi = false,
                aiResult = result,
                useCorrectedText = false,
                editableText = result.extractedText.ifBlank { result.correctedText },
                statusMessage = doneMsg,
              )
            }
            appendProcessingLog(doneMsg)
          }
          AiWorkspaceMode.FAST_WORD -> {
            val pageCount = workingPages.size.coerceAtLeast(1)
            appendProcessingLog("Bắt đầu Chuyển Word nhanh ($pageCount trang, không kiểm lỗi)...")
            val result =
              ScanAiApiClient.extractForFastWord(
                endpoint = state.endpointConfig,
                imagePaths = imagePaths,
                documentText = docText,
                onProgress = { msg ->
                  _uiState.update { it.copy(statusMessage = msg) }
                  appendProcessingLog(msg)
                },
              )
            _uiState.update {
              it.copy(
                aiResult = result,
                useCorrectedText = false,
                editableText = result.extractedText,
                statusMessage = "Đang đóng gói file Word (.docx) chỉnh sửa được...",
              )
            }
            appendProcessingLog("Đang đóng gói file Word (.docx) chỉnh sửa được...")
            val docxFile =
              DocumentExporter.export(
                context = ctx,
                format = ExportFormat.WORD,
                mode = AiWorkspaceMode.FAST_WORD,
                pages = workingPages,
                aiResult = result,
                contractResult = null,
                translationResult = null,
                useCorrectedText = false,
              )
            val doneMsg = "✅ Chuyển Word nhanh hoàn tất ($pageCount trang): ${docxFile.name}"
            _uiState.update {
              it.copy(
                isAnalyzingAi = false,
                lastExportedFile = docxFile,
                statusMessage = doneMsg,
              )
            }
            appendProcessingLog(doneMsg)
            DocumentExporter.shareOrOpenFile(ctx, docxFile, ExportFormat.WORD.mimeType)
          }
          AiWorkspaceMode.VECTOR_PDF -> {
            _uiState.update {
              it.copy(
                vectorErrorMessage = null,
                vectorProgressStage = "Đang đọc tài liệu...",
              )
            }
            val vectorDoc =
              ScanAiApiClient.reconstructVectorDocument(
                endpoint = state.endpointConfig,
                imagePaths = imagePaths,
                documentText = docText,
                onStageChange = { stage ->
                  _uiState.update { it.copy(vectorProgressStage = stage) }
                },
              )
            _uiState.update {
              it.copy(
                isAnalyzingAi = false,
                vectorResult = vectorDoc,
                vectorProgressStage = null,
                vectorErrorMessage = null,
                statusMessage = "Đã tái tạo tài liệu PDF Vector sắc nét! Bạn có thể bấm 'Sửa chữ nhanh' trước khi lưu.",
              )
            }
          }
          AiWorkspaceMode.CONTRACT -> {
            val review =
              ScanAiApiClient.reviewContract(
                endpoint = state.endpointConfig,
                imagePaths = imagePaths,
                documentText = docText,
              )
            _uiState.update {
              it.copy(
                isAnalyzingAi = false,
                contractResult = review,
                statusMessage = "Đã soi xong hợp đồng — Phát hiện ${review.riskAlerts.size} lưu ý/rủi ro.",
              )
            }
          }
          AiWorkspaceMode.TRANSLATE -> {
            val translation =
              ScanAiApiClient.translateBilingual(
                endpoint = state.endpointConfig,
                imagePaths = imagePaths,
                documentText = docText,
                direction = state.translationDirection,
              )
            _uiState.update {
              it.copy(
                isAnalyzingAi = false,
                translationResult = translation,
                editableTranslationText = translation.fullTranslatedText,
                statusMessage = "Đã dịch song ngữ ${translation.detectedSourceLanguage} → ${translation.targetLanguage}!",
              )
            }
          }
        }
      } catch (e: Exception) {
        val err = e.message ?: "Lỗi kết nối mạng hoặc quá thời gian phản hồi (timeout)."
        appendProcessingLog("❌ Lỗi xử lý: $err")
        _uiState.update {
          it.copy(
            isAnalyzingAi = false,
            vectorProgressStage = null,
            vectorErrorMessage = if (state.activeMode == AiWorkspaceMode.VECTOR_PDF) err else it.vectorErrorMessage,
            errorMessage = "Lỗi kết nối Gemini Server: $err",
          )
        }
      }
    }
  }

  fun toggleCorrectedText(useCorrected: Boolean) {
    val result = _uiState.value.aiResult ?: return
    _uiState.update {
      it.copy(
        useCorrectedText = useCorrected,
        editableText =
          if (useCorrected) result.correctedText.ifBlank { result.extractedText }
          else result.extractedText,
      )
    }
  }

  fun updateEditableText(newText: String) {
    _uiState.update { it.copy(editableText = newText) }
  }

  fun updateEditableTranslationText(newText: String) {
    _uiState.update { it.copy(editableTranslationText = newText) }
  }

  fun exportDocument(format: ExportFormat) {
    val state = _uiState.value
    if ((format == ExportFormat.PDF || format == ExportFormat.WORD) && !state.hasAnyDocument) {
      _uiState.update { it.copy(errorMessage = "Chưa có tài liệu nào để xuất ${format.label}.") }
      return
    }
    // If user is in FAST_WORD mode and clicks Word before running AI, run FAST_WORD AI directly
    // so they ALWAYS get a 100% editable .docx instead of uneditable images!
    if (format == ExportFormat.WORD && state.activeMode == AiWorkspaceMode.FAST_WORD && !state.hasResultForActiveMode) {
      runActiveAiAction()
      return
    }
    // Allow direct Image-to-Word (.docx) export ONLY when AI has NOT run yet (e.g. CCCD/ID cards
    // before running AI). Once AI has produced editable text (Scan AI or Chuyển Word nhanh),
    // ALWAYS export the editable text .docx even if the scan filter is Nguyên gốc!
    val directImageWord =
      format == ExportFormat.WORD &&
        state.pages.isNotEmpty() &&
        !state.hasResultForActiveMode
    if (directImageWord) {
      exportSelectedPagesWord(state.pages.indices.toList())
      return
    }
    if (format != ExportFormat.PDF && !state.hasResultForActiveMode) {
      _uiState.update {
        it.copy(
          errorMessage = "Hãy chạy Gemini AI ở mục '${state.activeMode.labelVi}' trước khi xuất ${format.label}."
        )
      }
      return
    }

    val ctx = getApplication<Application>()
    viewModelScope.launch {
      _uiState.update { it.copy(isExporting = true, errorMessage = null) }
      try {
        val effectiveAiResult =
          state.aiResult?.let { res ->
            if (state.useCorrectedText) res.copy(correctedText = state.editableText)
            else res.copy(extractedText = state.editableText)
          }
        val effectiveTranslation =
          state.translationResult?.copy(fullTranslatedText = state.editableTranslationText)

        val file =
          DocumentExporter.export(
            context = ctx,
            format = format,
            mode = state.activeMode,
            pages = state.pages,
            aiResult = effectiveAiResult,
            contractResult = state.contractResult,
            translationResult = effectiveTranslation,
            useCorrectedText = state.useCorrectedText,
          )
        val exportMsg = "✅ Đã xuất ${format.label}: ${file.name}"
        _uiState.update {
          it.copy(
            isExporting = false,
            lastExportedFile = file,
            statusMessage = exportMsg,
          )
        }
        appendProcessingLog(exportMsg)
        DocumentExporter.shareOrOpenFile(ctx, file, format.mimeType)
      } catch (e: Exception) {
        _uiState.update {
          it.copy(isExporting = false, errorMessage = "Lỗi xuất file: ${e.message}")
        }
      }
    }
  }

  fun exportSelectedPagesPdf(
    selectedPageIndices: List<Int>,
    customFileName: String? = null,
  ) {
    val state = _uiState.value
    val validIndices =
      selectedPageIndices.distinct().filter { it in state.pages.indices }.sorted()
    if (validIndices.isEmpty()) {
      _uiState.update { it.copy(errorMessage = "Hãy chọn ít nhất 1 trang để lưu PDF.") }
      return
    }
    val selectedPages = validIndices.map { state.pages[it] }
    val summary = DocumentExporter.formatPageSelectionSummary(validIndices)
    val isSubset = validIndices.size < state.pages.size
    val autoPrefix =
      if (isSubset) {
        val compact = summary.replace(", ", "_").replace(" ", "")
        "ScanAI_PDF_Scan_p$compact"
      } else {
        "ScanAI_PDF_Scan"
      }

    val ctx = getApplication<Application>()
    viewModelScope.launch {
      _uiState.update { it.copy(isExporting = true, errorMessage = null) }
      try {
        val file =
          DocumentExporter.export(
            context = ctx,
            format = ExportFormat.PDF,
            mode = AiWorkspaceMode.AUDIT,
            pages = selectedPages,
            aiResult = null,
            contractResult = null,
            translationResult = null,
            useCorrectedText = state.useCorrectedText,
            customPdfFileName = customFileName,
            pdfFilePrefix = autoPrefix,
          )
        _uiState.update {
          it.copy(
            isExporting = false,
            lastExportedFile = file,
            statusMessage = "Đã lưu PDF (${selectedPages.size} trang: $summary): ${file.name}",
          )
        }
        DocumentExporter.shareOrOpenFile(ctx, file, ExportFormat.PDF.mimeType)
      } catch (e: Exception) {
        _uiState.update {
          it.copy(isExporting = false, errorMessage = "Lỗi xuất PDF: ${e.message}")
        }
      }
    }
  }

  fun exportSelectedPagesWord(
    selectedPageIndices: List<Int>,
    customFileName: String? = null,
  ) {
    val state = _uiState.value
    val validIndices =
      selectedPageIndices.distinct().filter { it in state.pages.indices }.sorted()
    if (validIndices.isEmpty()) {
      _uiState.update { it.copy(errorMessage = "Hãy chọn ít nhất 1 trang để lưu Word.") }
      return
    }
    val selectedPages = validIndices.map { state.pages[it] }
    val summary = DocumentExporter.formatPageSelectionSummary(validIndices)
    val isSubset = validIndices.size < state.pages.size
    val autoPrefix =
      if (isSubset) {
        val compact = summary.replace(", ", "_").replace(" ", "")
        "ScanAI_Word_Anh_p$compact"
      } else {
        "ScanAI_Word_Anh"
      }

    val ctx = getApplication<Application>()
    viewModelScope.launch {
      _uiState.update { it.copy(isExporting = true, errorMessage = null) }
      try {
        val file =
          DocumentExporter.exportImageDocx(
            context = ctx,
            pages = selectedPages,
            customFileName = customFileName,
            filePrefix = autoPrefix,
          )
        _uiState.update {
          it.copy(
            isExporting = false,
            lastExportedFile = file,
            statusMessage = "Đã lưu Word (${selectedPages.size} trang: $summary): ${file.name}",
          )
        }
        DocumentExporter.shareOrOpenFile(ctx, file, ExportFormat.WORD.mimeType)
      } catch (e: Exception) {
        _uiState.update {
          it.copy(isExporting = false, errorMessage = "Lỗi xuất Word: ${e.message}")
        }
      }
    }
  }

  // ==================== TAB 2: MEETING RECORDER & MIND MAP ====================
  fun startMeetingRecording() {
    try {
      audioRecorder.startRecording()
      recordingTimerJob?.cancel()
      _uiState.update {
        it.copy(
          isRecordingMeeting = true,
          recordingSeconds = 0,
          recordedAudioPath = null,
          recordedAudioDisplayName = null,
          errorMessage = null,
          statusMessage = "Đang ghi âm cuộc họp... Màn hình sẽ tự giữ sáng.",
        )
      }
      recordingTimerJob =
        viewModelScope.launch {
          while (true) {
            delay(1000L)
            val nextSec = _uiState.value.recordingSeconds + 1
            if (nextSec >= MeetingAudioHelper.MAX_RECORDING_SECONDS) {
              stopMeetingRecording()
              break
            }
            _uiState.update { it.copy(recordingSeconds = nextSec) }
          }
        }
    } catch (e: Exception) {
      _uiState.update {
        it.copy(isRecordingMeeting = false, errorMessage = "Không thể bắt đầu ghi âm: ${e.message}")
      }
    }
  }

  fun stopMeetingRecording() {
    recordingTimerJob?.cancel()
    val file = audioRecorder.stopRecording()
    _uiState.update {
      it.copy(
        isRecordingMeeting = false,
        recordedAudioPath = file?.absolutePath,
        recordedAudioDisplayName = file?.name,
        recordedAudioMime = "audio/mp4",
        errorMessage =
          if (file == null) "Bản ghi quá ngắn (< 1 giây) hoặc không thu được âm thanh. Vui lòng thử ghi lại."
          else null,
        statusMessage =
          if (file != null) {
            "Đã lưu bản ghi (${PdfToolkit.formatSize(file.length())}). Nghe thử hoặc bấm 'Chuyển Văn bản & Tạo Sơ đồ Cuộc họp'."
          } else {
            null
          },
      )
    }
  }

  fun clearRecordedMeetingAudio() {
    if (_uiState.value.isRecordingMeeting) return
    _uiState.update {
      it.copy(
        recordedAudioPath = null,
        recordedAudioDisplayName = null,
        recordingSeconds = 0,
        statusMessage = "Đã xóa file ghi âm đang chọn.",
      )
    }
  }

  fun importMeetingAudioUri(uri: Uri) {
    val ctx = getApplication<Application>()
    viewModelScope.launch {
      try {
        var displayName = "audio_cuoc_hop.m4a"
        var queriedSize = -1L
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
          if (c.moveToFirst()) {
            val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
            if (nameIdx >= 0) {
              c.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
            }
            if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
              queriedSize = c.getLong(sizeIdx)
            }
          }
        }
        if (queriedSize > MeetingAudioHelper.MAX_UPLOAD_AUDIO_BYTES) {
          val err = MeetingAudioHelper.validateAudioFileSize(queriedSize)
          _uiState.update { it.copy(errorMessage = err) }
          return@launch
        }

        val rawMime = ctx.contentResolver.getType(uri)
        val normalizedMime = MeetingAudioHelper.normalizeGeminiAudioMime(rawMime, displayName)
        val ext = MeetingAudioHelper.extensionForAudioMime(normalizedMime)

        val (outFile, durationSec) =
          withContext(Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "meetings").apply { mkdirs() }
            val f = File(dir, "imported_${UUID.randomUUID()}.$ext")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
              FileOutputStream(f).use { output -> input.copyTo(output) }
            } ?: error("Không thể đọc file âm thanh.")

            val sizeErr = MeetingAudioHelper.validateAudioFileSize(f.length())
            if (sizeErr != null) {
              runCatching { f.delete() }
              error(sizeErr)
            }

            val durSec =
              runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                  retriever.setDataSource(f.absolutePath)
                  val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                  (ms / 1000L).toInt().coerceAtLeast(0)
                } finally {
                  runCatching { retriever.release() }
                }
              }.getOrDefault(0)
            f to durSec
          }

        _uiState.update {
          it.copy(
            recordedAudioPath = outFile.absolutePath,
            recordedAudioDisplayName = displayName,
            recordedAudioMime = normalizedMime,
            recordingSeconds = durationSec,
            errorMessage = null,
            statusMessage = "Đã nạp $displayName (${PdfToolkit.formatSize(outFile.length())}).",
          )
        }
      } catch (e: Exception) {
        _uiState.update { it.copy(errorMessage = e.message ?: "Lỗi mở file âm thanh.") }
      }
    }
  }

  fun updateMeetingNotesInput(text: String) {
    _uiState.update { it.copy(meetingNotesInput = text) }
  }

  fun analyzeMeetingWithAi() {
    val state = _uiState.value
    if (state.recordedAudioPath == null && state.meetingNotesInput.isBlank()) {
      _uiState.update {
        it.copy(errorMessage = "Hãy ghi âm cuộc họp, chọn file âm thanh hoặc nhập ghi chú trước.")
      }
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isAnalyzingMeeting = true, errorMessage = null) }
      try {
        val result =
          ScanAiApiClient.analyzeMeeting(
            endpoint = state.endpointConfig,
            audioFilePath = state.recordedAudioPath,
            audioMimeType = state.recordedAudioMime,
            notesText = state.meetingNotesInput,
          )
        _uiState.update {
          it.copy(
            isAnalyzingMeeting = false,
            meetingResult = result,
            statusMessage = "AI đã chuyển cuộc họp thành văn bản & sơ đồ cấu trúc!",
          )
        }
      } catch (e: Exception) {
        _uiState.update {
          it.copy(isAnalyzingMeeting = false, errorMessage = "Lỗi phân tích cuộc họp: ${e.message}")
        }
      }
    }
  }

  fun exportMeetingDocument(format: ExportFormat) {
    val meeting = _uiState.value.meetingResult ?: return
    val ctx = getApplication<Application>()
    viewModelScope.launch {
      _uiState.update { it.copy(isExporting = true, errorMessage = null) }
      try {
        val file = DocumentExporter.exportMeeting(ctx, format, meeting)
        _uiState.update {
          it.copy(isExporting = false, statusMessage = "Đã xuất biên bản họp: ${file.name}")
        }
        DocumentExporter.shareOrOpenFile(ctx, file, format.mimeType)
      } catch (e: Exception) {
        _uiState.update { it.copy(isExporting = false, errorMessage = "Lỗi xuất biên bản: ${e.message}") }
      }
    }
  }

  // ==================== TAB 3: BUSINESS CARD -> CONTACTS ====================
  fun scanBusinessCardUri(uri: Uri) {
    val ctx = getApplication<Application>()
    viewModelScope.launch {
      _uiState.update { it.copy(isScanningCard = true, errorMessage = null) }
      try {
        val orig = ImageProcessor.saveUriToCache(ctx, uri)
        val res = ImageProcessor.autoDetectAndProcessPage(ctx, orig, ScanFilterMode.COLOR_ENHANCED)
        _uiState.update { it.copy(businessCardImagePath = res.processedPath) }
        val card =
          ScanAiApiClient.extractBusinessCard(
            endpoint = _uiState.value.endpointConfig,
            imagePaths = listOf(res.processedPath),
          )
        _uiState.update {
          it.copy(
            isScanningCard = false,
            businessCardResult = card,
            statusMessage = "AI đã đọc xong danh thiếp! Kiểm tra và bấm lưu vào Danh bạ.",
          )
        }
      } catch (e: Exception) {
        _uiState.update {
          it.copy(isScanningCard = false, errorMessage = "Lỗi đọc danh thiếp: ${e.message}")
        }
      }
    }
  }

  fun updateBusinessCard(updated: BusinessCardResult) {
    _uiState.update { it.copy(businessCardResult = updated) }
  }

  fun saveBusinessCardToContacts() {
    val card = _uiState.value.businessCardResult ?: return
    try {
      DeviceActionHelper.openInsertContact(getApplication(), card)
    } catch (e: Exception) {
      _uiState.update { it.copy(errorMessage = "Không thể mở ứng dụng Danh bạ: ${e.message}") }
    }
  }

  // ==================== TAB 4: PDF TOOLS & 1-TAP QUICK EMAIL ====================
  fun mergeSelectedPdfs(uris: List<Uri>) {
    val ctx = getApplication<Application>()
    viewModelScope.launch {
      _uiState.update { it.copy(isRunningPdfTool = true, errorMessage = null) }
      try {
        val outcome = PdfToolkit.mergePdfs(ctx, uris)
        _uiState.update {
          it.copy(
            isRunningPdfTool = false,
            lastPdfToolOutcome = outcome,
            statusMessage = outcome.summary,
          )
        }
      } catch (e: Exception) {
        _uiState.update { it.copy(isRunningPdfTool = false, errorMessage = e.message ?: "Lỗi ghép PDF") }
      }
    }
  }

  fun selectPdfForSplit(uri: Uri) {
    val ctx = getApplication<Application>()
    viewModelScope.launch {
      try {
        val (name, count) =
          withContext(Dispatchers.IO) {
            PdfToolkit.getUriDisplayName(ctx, uri) to PdfToolkit.getPdfPageCount(ctx, uri)
          }
        _uiState.update {
          it.copy(
            splitPdfUri = uri,
            splitPdfName = name,
            splitPdfTotalPages = count,
            splitPageRange = if (count >= 2) "1-2" else "1",
            statusMessage = "Đã chọn $name ($count trang). Nhập khoảng trang cần tách.",
          )
        }
      } catch (e: Exception) {
        _uiState.update { it.copy(errorMessage = "Không đọc được file PDF: ${e.message}") }
      }
    }
  }

  fun updateSplitPageRange(range: String) {
    _uiState.update { it.copy(splitPageRange = range) }
  }

  fun executeSplitPdf() {
    val state = _uiState.value
    val uri = state.splitPdfUri ?: run {
      _uiState.update { it.copy(errorMessage = "Hãy chọn file PDF cần tách trước.") }
      return
    }
    val ctx = getApplication<Application>()
    viewModelScope.launch {
      _uiState.update { it.copy(isRunningPdfTool = true, errorMessage = null) }
      try {
        val outcome = PdfToolkit.splitPdf(ctx, uri, state.splitPageRange)
        _uiState.update {
          it.copy(
            isRunningPdfTool = false,
            lastPdfToolOutcome = outcome,
            statusMessage = outcome.summary,
          )
        }
      } catch (e: Exception) {
        _uiState.update { it.copy(isRunningPdfTool = false, errorMessage = e.message ?: "Lỗi tách PDF") }
      }
    }
  }

  fun selectCompressLevel(level: PdfCompressionLevel) {
    _uiState.update { it.copy(compressLevel = level) }
  }

  fun compressSelectedPdf(uri: Uri) {
    val ctx = getApplication<Application>()
    val level = _uiState.value.compressLevel
    viewModelScope.launch {
      _uiState.update { it.copy(isRunningPdfTool = true, errorMessage = null) }
      try {
        val outcome = PdfToolkit.compressPdf(ctx, uri, level)
        _uiState.update {
          it.copy(
            isRunningPdfTool = false,
            lastPdfToolOutcome = outcome,
            statusMessage = outcome.summary,
          )
        }
      } catch (e: Exception) {
        _uiState.update { it.copy(isRunningPdfTool = false, errorMessage = e.message ?: "Lỗi nén PDF") }
      }
    }
  }

  fun shareLastPdfOutcome() {
    val file = _uiState.value.lastPdfToolOutcome?.outputFile ?: return
    DocumentExporter.shareOrOpenFile(getApplication(), file, ExportFormat.PDF.mimeType)
  }

  // ---- 1-Tap Quick Email ----
  fun selectEmailAudience(audience: EmailAudience) {
    _uiState.update { it.copy(emailAudience = audience) }
  }

  fun updateEmailSourceContent(content: String) {
    _uiState.update { it.copy(emailSourceContent = content) }
  }

  fun updateEmailExtraInstruction(extra: String) {
    _uiState.update { it.copy(emailExtraInstruction = extra) }
  }

  fun updateDraftSubject(subject: String) {
    _uiState.update { s -> s.copy(emailDraft = s.emailDraft?.copy(subject = subject)) }
  }

  fun updateDraftBody(body: String) {
    _uiState.update { s -> s.copy(emailDraft = s.emailDraft?.copy(body = body)) }
  }

  /**
   * 1-tap jump from Scan AI / Contract / Translate / Meeting directly into Quick Email composer and draft immediately.
   */
  fun jumpToQuickEmailFromCurrentContext(sourceText: String, audience: EmailAudience = _uiState.value.emailAudience) {
    _uiState.update {
      it.copy(
        currentTab = AppBottomTab.TOOLS,
        emailSourceContent = sourceText,
        emailAudience = audience,
      )
    }
    draftQuickEmailWithAi(sourceOverride = sourceText, audienceOverride = audience)
  }

  fun fillEmailSourceFromLatestWork() {
    val s = _uiState.value
    val autoText =
      when {
        s.meetingResult != null -> buildString {
          appendLine("Biên bản cuộc họp: ${s.meetingResult.meetingTitle}")
          appendLine("Tóm tắt: ${s.meetingResult.summary}")
          if (s.meetingResult.keyDecisions.isNotEmpty()) {
            appendLine("Quyết định chính:\n- ${s.meetingResult.keyDecisions.joinToString("\n- ")}")
          }
          if (s.meetingResult.actionItems.isNotEmpty()) {
            appendLine(
              "Đầu việc:\n" +
                s.meetingResult.actionItems.joinToString("\n") {
                  "- ${it.task} (Phụ trách: ${it.owner}, Hạn: ${it.deadline})"
                }
            )
          }
        }
        s.contractResult != null -> buildString {
          appendLine("Hợp đồng: ${s.contractResult.contractTitle} (Rủi ro: ${s.contractResult.overallRiskLevel})")
          appendLine("Tóm tắt: ${s.contractResult.executiveSummary}")
          if (s.contractResult.riskAlerts.isNotEmpty()) {
            appendLine(
              "Điểm lưu ý/rủi ro:\n" +
                s.contractResult.riskAlerts.joinToString("\n") {
                  "- [${it.severity}] ${it.category}: ${it.riskExplanation} -> Đề xuất: ${it.suggestedRevision}"
                }
            )
          }
        }
        s.aiResult != null -> buildString {
          appendLine("Tài liệu: ${s.aiResult.documentType}")
          appendLine("Kiểm tra AI (${s.aiResult.auditReport.overallStatus}): ${s.aiResult.auditReport.summary}")
          appendLine(s.editableText.ifBlank { s.aiResult.correctedText.ifBlank { s.aiResult.extractedText } })
        }
        s.translationResult != null -> s.editableTranslationText.ifBlank { s.translationResult.fullTranslatedText }
        s.importedTextDoc != null -> s.importedTextDoc.content
        else -> ""
      }
    if (autoText.isBlank()) {
      _uiState.update { it.copy(errorMessage = "Chưa có tài liệu scan hoặc biên bản họp nào để nạp.") }
    } else {
      _uiState.update { it.copy(emailSourceContent = autoText, statusMessage = "Đã nạp nội dung từ tài liệu/cuộc họp gần nhất.") }
    }
  }

  fun draftQuickEmailWithAi(
    sourceOverride: String? = null,
    audienceOverride: EmailAudience? = null,
  ) {
    val state = _uiState.value
    val content = (sourceOverride ?: state.emailSourceContent).trim()
    val audience = audienceOverride ?: state.emailAudience
    if (content.isBlank()) {
      _uiState.update {
        it.copy(errorMessage = "Hãy nạp nội dung từ tài liệu/cuộc họp hoặc nhập tóm tắt trước khi soạn Email.")
      }
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isDraftingEmail = true, errorMessage = null) }
      try {
        val draft =
          ScanAiApiClient.draftQuickEmail(
            endpoint = state.endpointConfig,
            sourceContent = content,
            audience = audience,
            extraInstruction = state.emailExtraInstruction,
          )
        _uiState.update {
          it.copy(
            isDraftingEmail = false,
            emailDraft = draft,
            statusMessage = "AI đã soạn xong Email (${audience.labelVi})!",
          )
        }
      } catch (e: Exception) {
        _uiState.update {
          it.copy(isDraftingEmail = false, errorMessage = "Lỗi soạn Email AI: ${e.message}")
        }
      }
    }
  }

  fun openDraftInEmailApp() {
    val draft = _uiState.value.emailDraft ?: return
    DeviceActionHelper.openEmailClient(getApplication(), draft.subject, draft.body)
  }

  fun copyDraftEmail() {
    val draft = _uiState.value.emailDraft ?: return
    DeviceActionHelper.copyToClipboard(
      getApplication(),
      "Email AI",
      "Tiêu đề: ${draft.subject}\n\n${draft.body}",
    )
    _uiState.update { it.copy(statusMessage = "Đã sao chép nội dung Email vào bộ nhớ tạm.") }
  }

  // ==================== GEMINI AI CHAT TAB (HIỂU ĐƠN STYLE) ====================
  fun selectChatContextPin(pin: ChatContextPin) {
    _uiState.update { it.copy(chatContextPin = pin) }
  }

  private fun resolvePinnedChatContext(state: ScanAiUiState): String? {
    return when (state.chatContextPin) {
      ChatContextPin.AUTO_NONE -> null
      ChatContextPin.CURRENT_SCAN -> {
        state.editableText.ifBlank {
          state.aiResult?.correctedText?.ifBlank { state.aiResult.extractedText }
            ?: state.importedTextDoc?.content
        }
      }
      ChatContextPin.CONTRACT_REVIEW -> {
        state.contractResult?.let { c ->
          buildString {
            appendLine("Hợp đồng: ${c.contractTitle} (Mức rủi ro: ${c.overallRiskLevel})")
            appendLine("Tóm tắt: ${c.executiveSummary}")
            c.keyClauses.forEach { appendLine("- [${it.sectionRef}] ${it.title}: ${it.summary}") }
            c.riskAlerts.forEach {
              appendLine("CẢNH BÁO [${it.severity}] ${it.category}: ${it.riskExplanation} -> Đề xuất: ${it.suggestedRevision}")
            }
          }
        }
      }
      ChatContextPin.MEETING_MINUTES -> {
        state.meetingResult?.let { m ->
          buildString {
            appendLine("Cuộc họp: ${m.meetingTitle}")
            appendLine("Tóm tắt: ${m.summary}")
            if (m.keyDecisions.isNotEmpty()) appendLine("Quyết định: ${m.keyDecisions.joinToString("; ")}")
            m.actionItems.forEach { appendLine("- Việc: ${it.task} (${it.owner}, hạn ${it.deadline})") }
            appendLine("Transcript:\n${m.transcript}")
          }
        }
      }
    }
  }

  fun sendGeminiChatMessage(question: String, imageUri: Uri? = null) {
    val trimmed = question.trim()
    if (trimmed.isEmpty() && imageUri == null) return

    val ctx = getApplication<Application>()
    viewModelScope.launch {
      _uiState.update { it.copy(isChatReplying = true, errorMessage = null) }
      try {
        val savedImgPath =
          if (imageUri != null) {
            val orig = ImageProcessor.saveUriToCache(ctx, imageUri)
            ImageProcessor.processPage(
              context = ctx,
              originalPath = orig,
              corners = LichAmDocScannerEngine.DEFAULT_FULL_CORNERS,
              filterMode = ScanFilterMode.ORIGINAL,
              dewarpEnabled = false,
              removeShadowEnabled = false,
              removeFingersEnabled = false,
              sharpenTextEnabled = false,
            ).processedPath
          } else null

        val userMsg =
          ChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            text = trimmed.ifEmpty { "Phân tích hình ảnh này giúp tôi" },
            imagePath = savedImgPath,
          )
        val historyBefore = _uiState.value.chatMessages
        _uiState.update { it.copy(chatMessages = it.chatMessages + userMsg) }

        val state = _uiState.value
        val pinnedContext = resolvePinnedChatContext(state)
        val response =
          ScanAiApiClient.sendChatMessage(
            endpoint = state.endpointConfig,
            message = userMsg.text,
            history = historyBefore,
            contextText = pinnedContext,
            imagePath = savedImgPath,
          )
        val aiMsg =
          ChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = false,
            text = response.reply,
          )
        _uiState.update {
          it.copy(
            isChatReplying = false,
            geminiModelName = response.model.ifBlank { it.geminiModelName },
            chatMessages = it.chatMessages + aiMsg,
          )
        }
      } catch (e: Exception) {
        _uiState.update {
          it.copy(
            isChatReplying = false,
            errorMessage = "Lỗi hỏi đáp Gemini AI: ${e.message}",
          )
        }
      }
    }
  }

  fun transcribeVoiceForChat(audioFile: File, onResult: (String) -> Unit) {
    val state = _uiState.value
    viewModelScope.launch {
      try {
        val resp =
          ScanAiApiClient.transcribeVoice(
            endpoint = state.endpointConfig,
            audioFilePath = audioFile.absolutePath,
            mimeType = "audio/mp4",
          )
        onResult(resp.transcript)
      } catch (e: Exception) {
        _uiState.update { it.copy(errorMessage = "Không thể nhận dạng giọng nói: ${e.message}") }
        onResult("")
      }
    }
  }

  fun saveCurrentChatSession(title: String) {
    val state = _uiState.value
    if (state.chatMessages.isEmpty()) return
    val cleanTitle =
      title.trim().ifEmpty {
        state.chatMessages.firstOrNull { it.isUser }?.text?.take(48) ?: "Hội thoại Gemini AI"
      }
    val session =
      SavedChatSession(
        id = UUID.randomUUID().toString(),
        title = cleanTitle,
        contextLabel = state.chatContextPin.labelVi,
        messages = state.chatMessages,
      )
    val updated = listOf(session) + state.savedChatSessions
    chatHistoryStore.saveSessions(updated)
    _uiState.update {
      it.copy(
        savedChatSessions = updated,
        statusMessage = "Đã lưu lịch sử trò chuyện \"$cleanTitle\".",
      )
    }
  }

  fun loadSavedChatSession(session: SavedChatSession) {
    _uiState.update {
      it.copy(
        chatMessages = session.messages,
        statusMessage = "Đã mở lại hội thoại \"${session.title}\".",
      )
    }
  }

  fun deleteSavedChatSession(sessionId: String) {
    val updated = _uiState.value.savedChatSessions.filterNot { it.id == sessionId }
    chatHistoryStore.saveSessions(updated)
    _uiState.update {
      it.copy(savedChatSessions = updated, statusMessage = "Đã xóa hội thoại khỏi lịch sử.")
    }
  }

  fun clearCurrentChat() {
    _uiState.update {
      it.copy(chatMessages = emptyList(), statusMessage = "Đã bắt đầu cuộc trò chuyện mới.")
    }
  }

  fun showInfoMessage(message: String) {
    _uiState.update { it.copy(statusMessage = message) }
  }

  fun showErrorMessage(message: String) {
    _uiState.update { it.copy(errorMessage = message) }
  }

  // ==================== OTA UPDATE (GITHUB RELEASES + OTA-MANIFEST.JSON) ====================
  fun updateOtaConfig(source: String, token: String, autoCheck: Boolean) {
    configStore.otaSource = source
    configStore.otaToken = token
    configStore.autoCheckOta = autoCheck
    _uiState.update {
      it.copy(
        otaSource = configStore.otaSource,
        otaToken = configStore.otaToken,
        autoCheckOta = configStore.autoCheckOta,
        statusMessage = "Đã lưu cấu hình cập nhật OTA.",
      )
    }
  }

  fun dismissOtaStartupPrompt() {
    _uiState.update { it.copy(showOtaStartupPrompt = false) }
  }

  fun checkOtaUpdateManual(sourceOverride: String? = null, tokenOverride: String? = null) {
    val src = (sourceOverride ?: _uiState.value.otaSource).trim()
    val tok = (tokenOverride ?: _uiState.value.otaToken).trim()
    viewModelScope.launch {
      otaUpdater.checkForUpdate(
        source = src,
        currentVersion = BuildConfig.VERSION_NAME,
        githubToken = tok,
        silentOnError = false,
      )
    }
  }

  fun downloadAndInstallOta(release: OtaReleaseInfo) {
    val token = _uiState.value.otaToken
    otaDownloadJob?.cancel()
    otaDownloadJob =
      viewModelScope.launch {
        val result = otaUpdater.downloadApk(release, token)
        result.onSuccess { apkFile -> installDownloadedApk(apkFile) }
      }
  }

  fun cancelOtaDownload(release: OtaReleaseInfo? = null) {
    otaUpdater.cancelDownload(release)
    otaDownloadJob?.cancel()
    otaDownloadJob = null
  }

  fun openOtaInBrowser(release: OtaReleaseInfo) {
    cancelOtaDownload(release)
    val intent = otaUpdater.createOpenBrowserDownloadIntent(release)
    if (intent != null) {
      runCatching { getApplication<Application>().startActivity(intent) }
        .onFailure { e ->
          _uiState.update { it.copy(errorMessage = "Không thể mở trình duyệt: ${e.message}") }
        }
    }
  }

  fun installDownloadedApk(apkFile: File) {
    val app = getApplication<Application>()
    try {
      if (!otaUpdater.canRequestPackageInstalls()) {
        _uiState.update {
          it.copy(
            statusMessage = "Hãy bật quyền 'Cài đặt ứng dụng không rõ nguồn gốc' cho ScanAI Pro rồi bấm Cài đặt lại."
          )
        }
        app.startActivity(otaUpdater.createUnknownSourcesSettingsIntent())
        return
      }
      app.startActivity(otaUpdater.createInstallApkIntent(apkFile))
    } catch (e: Exception) {
      _uiState.update { it.copy(errorMessage = "Không thể mở trình cài đặt APK: ${e.message}") }
    }
  }
}
