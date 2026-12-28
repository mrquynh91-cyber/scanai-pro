package com.scanai.app.ui.main

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.ContactPage
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.Spellcheck
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.scanai.app.data.model.AiAnalysisResult
import com.scanai.app.data.model.AiWorkspaceMode
import com.scanai.app.data.model.AppBottomTab
import com.scanai.app.data.model.BilingualSegment
import com.scanai.app.data.model.BilingualTranslationResult
import com.scanai.app.data.model.ContractReviewResult
import com.scanai.app.data.model.ContractRiskAlert
import com.scanai.app.data.model.EmailAudience
import com.scanai.app.data.model.ExportFormat
import com.scanai.app.data.model.ImportedTextDocument
import com.scanai.app.data.model.MathCheck
import com.scanai.app.data.model.ScanFilterMode
import com.scanai.app.data.model.TextIssue
import com.scanai.app.data.model.TranslationDirection
import java.io.File

private tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
  viewModel: ScanAiViewModel = viewModel(),
  sharedLinkText: String? = null,
  onSharedLinkConsumed: () -> Unit = {},
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val snackbarHostState = remember { SnackbarHostState() }
  var showSettingsDialog by remember { mutableStateOf(false) }
  var showScanSourceSheet by remember { mutableStateOf(false) }
  var showMoreToolsMenu by remember { mutableStateOf(false) }
  var smartPdfEditorUri by remember { mutableStateOf<android.net.Uri?>(null) }
  var smartPdfEditorFile by remember { mutableStateOf<File?>(null) }
  var showImportLinkDialog by remember { mutableStateOf(false) }
  var importLinkInitialText by remember { mutableStateOf("") }
  var browserFallbackHintUrl by remember { mutableStateOf<String?>(null) }
  var webViewExtractUrl by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(sharedLinkText) {
    if (!sharedLinkText.isNullOrBlank()) {
      if (!com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
        viewModel.selectTab(AppBottomTab.SCAN)
        importLinkInitialText = sharedLinkText
        browserFallbackHintUrl = null
        showImportLinkDialog = true
      }
      onSharedLinkConsumed()
    }
  }

  val quickEditPdfLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        smartPdfEditorFile = null
        smartPdfEditorUri = uri
      }
    }

  LaunchedEffect(uiState.statusMessage, uiState.errorMessage) {
    val msg = uiState.errorMessage ?: uiState.statusMessage
    if (!msg.isNullOrBlank()) {
      snackbarHostState.showSnackbar(msg)
      viewModel.clearMessages()
    }
  }

  // Direct Camera capture (single-page OR fallback system-camera batch loop!)
  // Using rememberSaveable ensures camera state survives ColorOS/Android activity recreation.
  var pendingDirectCameraUriStr by rememberSaveable { mutableStateOf<String?>(null) }
  var isBatchCaptureActive by rememberSaveable { mutableStateOf(false) }
  var batchCapturedCount by rememberSaveable { mutableStateOf(0) }
  // Monotonic token (never mutated inside LaunchedEffect!) so LaunchedEffect never cancels itself during delay()
  var batchShotToken by rememberSaveable { mutableStateOf(0) }
  var showMultiPageCamera by remember { mutableStateOf(false) }

  val directCameraLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
      val uriStr = pendingDirectCameraUriStr
      pendingDirectCameraUriStr = null
      if (success && !uriStr.isNullOrBlank()) {
        viewModel.addScannedUris(listOf(android.net.Uri.parse(uriStr)))
        if (isBatchCaptureActive) {
          batchCapturedCount += 1
          viewModel.showInfoMessage("Đã chụp trang $batchCapturedCount • Tiếp tục chụp trang ${batchCapturedCount + 1}...")
          // Increment monotonic token so LaunchedEffect safely waits 260ms and re-opens camera
          batchShotToken += 1
        }
      } else {
        if (isBatchCaptureActive && batchCapturedCount > 0) {
          viewModel.showInfoMessage("Đã hoàn tất chụp liên tiếp $batchCapturedCount trang!")
        }
        isBatchCaptureActive = false
        batchCapturedCount = 0
      }
    }

  fun launchDirectCameraScan(batchMode: Boolean = false, resetCount: Boolean = true) {
    isBatchCaptureActive = batchMode
    if (!batchMode || resetCount) batchCapturedCount = 0
    val dir = File(context.cacheDir, "direct_scans").apply { mkdirs() }
    val photoFile = File(dir, "scan_${System.currentTimeMillis()}_${batchCapturedCount}.jpg")
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photoFile)
    pendingDirectCameraUriStr = uri.toString()
    directCameraLauncher.launch(uri)
  }

  LaunchedEffect(batchShotToken) {
    if (batchShotToken > 0 && isBatchCaptureActive) {
      // Brief pause lets OEM Camera HAL (ColorOS/Oppo) release the sensor cleanly before reopening
      kotlinx.coroutines.delay(260)
      if (isBatchCaptureActive) {
        launchDirectCameraScan(batchMode = true, resetCount = false)
      }
    }
  }

  val cameraPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        showMultiPageCamera = true
      } else {
        // Fallback to continuous system-camera loop if runtime CAMERA permission is denied
        launchDirectCameraScan(batchMode = true)
      }
    }

  fun openMultiPageScanner() {
    val hasCameraPerm =
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    if (hasCameraPerm) {
      showMultiPageCamera = true
    } else {
      cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }
  }

  // Google ML Kit Deep-Learning Document & ID Card Scanner (CamScanner-grade live 4-corner AI)
  val idCardAiScannerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
      if (result.resultCode == Activity.RESULT_OK) {
        val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
        val uris = scanResult?.pages?.map { it.imageUri }.orEmpty()
        if (uris.isNotEmpty()) {
          viewModel.addScannedUris(
            uris = uris,
            defaultFilter = ScanFilterMode.ORIGINAL,
            skipAutoCrop = true,
          )
        }
      }
    }

  fun launchGoogleAiDocScanner() {
    val activity = context.findActivity() ?: return
    val options =
      GmsDocumentScannerOptions.Builder()
        .setGalleryImportAllowed(true)
        .setPageLimit(20)
        .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
        .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
        .build()

    GmsDocumentScanning.getClient(options)
      .getStartScanIntent(activity)
      .addOnSuccessListener { intentSender ->
        idCardAiScannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
      }
      .addOnFailureListener {
        launchDirectCameraScan(batchMode = false)
      }
  }

  val galleryLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
      if (uris.isNotEmpty()) {
        viewModel.addScannedUris(uris)
      }
    }

  val documentFileLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        viewModel.importPdfOrWordUri(uri)
      }
    }

  // Business Card Scanner launcher (1 page)
  val cardScannerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
      if (result.resultCode == Activity.RESULT_OK) {
        val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
        val uri = scanResult?.pages?.firstOrNull()?.imageUri
        if (uri != null) {
          viewModel.scanBusinessCardUri(uri)
        }
      }
    }

  val cardGalleryLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
      if (uri != null) {
        viewModel.scanBusinessCardUri(uri)
      }
    }

  fun launchDocumentFilePicker() {
    documentFileLauncher.launch(
      arrayOf(
        "application/pdf",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "text/plain",
      )
    )
  }

  fun launchBusinessCardScanner() {
    val activity = context.findActivity() ?: return
    val options =
      GmsDocumentScannerOptions.Builder()
        .setGalleryImportAllowed(true)
        .setPageLimit(1)
        .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
        .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
        .build()

    GmsDocumentScanning.getClient(options)
      .getStartScanIntent(activity)
      .addOnSuccessListener { intentSender ->
        cardScannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
      }
      .addOnFailureListener {
        cardGalleryLauncher.launch(
          PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
      }
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      if (uiState.currentTab != AppBottomTab.GEMINI) {
        TopAppBar(
          title = {
            Column {
              Text(
                "ScanAI Pro",
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                when (uiState.currentTab) {
                  AppBottomTab.SCAN ->
                    if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
                      "Quét phẳng tài liệu & Hỗ trợ AI"
                    } else {
                      "Quét phẳng tài liệu & Kiểm lỗi Gemini AI"
                    }
                  AppBottomTab.GEMINI ->
                    if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
                      "Trợ lý Hỏi đáp AI"
                    } else {
                      "Hỏi đáp Gemini AI"
                    }
                  AppBottomTab.MEETING -> "Ghi âm Cuộc họp & Sơ đồ cấu trúc AI"
                  AppBottomTab.CARD -> "Quét Danh thiếp → 1 chạm Lưu Danh bạ"
                  AppBottomTab.TOOLS -> "Công cụ PDF & 1 chạm Soạn Email AI"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          },
          colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
          actions = {
            if (uiState.currentTab == AppBottomTab.SCAN && uiState.hasAnyDocument) {
              IconButton(onClick = { launchGoogleAiDocScanner() }) {
                Icon(Icons.Default.AddAPhoto, contentDescription = "Quét thêm trang bằng AI")
              }
              Box {
                IconButton(onClick = { showMoreToolsMenu = true }) {
                  Icon(Icons.Default.MoreVert, contentDescription = "Thêm công cụ")
                }
                DropdownMenu(
                  expanded = showMoreToolsMenu,
                  onDismissRequest = { showMoreToolsMenu = false },
                ) {
                  if (!com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
                    DropdownMenuItem(
                      text = { Text("Nhập ảnh từ Link (FB / Drive / Photos)") },
                      leadingIcon = { Icon(Icons.Default.Link, contentDescription = null) },
                      onClick = {
                        showMoreToolsMenu = false
                        importLinkInitialText = ""
                        browserFallbackHintUrl = null
                        showImportLinkDialog = true
                      },
                    )
                  }
                  DropdownMenuItem(
                    text = { Text("Mở file PDF / Word") },
                    leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                    onClick = {
                      showMoreToolsMenu = false
                      launchDocumentFilePicker()
                    },
                  )
                  DropdownMenuItem(
                    text = { Text("Sửa PDF") },
                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                    onClick = {
                      showMoreToolsMenu = false
                      quickEditPdfLauncher.launch(arrayOf("application/pdf"))
                    },
                  )
                }
              }
            } else {
              IconButton(onClick = { quickEditPdfLauncher.launch(arrayOf("application/pdf")) }) {
                Icon(Icons.Default.Edit, contentDescription = "Sửa PDF")
              }
              if (!com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD && uiState.currentTab == AppBottomTab.SCAN) {
                IconButton(
                  onClick = {
                    importLinkInitialText = ""
                    browserFallbackHintUrl = null
                    showImportLinkDialog = true
                  }
                ) {
                  Icon(Icons.Default.Link, contentDescription = "Nhập ảnh từ Link (FB / Drive / Photos)")
                }
              }
            }
            IconButton(onClick = { showSettingsDialog = true }) {
              Icon(Icons.Default.Settings, contentDescription = "Cài đặt Server")
            }
          },
        )
      }
    },
    bottomBar = {
      NavigationBar {
        AppBottomTab.entries.forEach { tab ->
          val icon =
            when (tab) {
              AppBottomTab.SCAN -> Icons.Default.DocumentScanner
              AppBottomTab.GEMINI -> Icons.Default.AutoAwesome
              AppBottomTab.MEETING -> Icons.Default.Mic
              AppBottomTab.CARD -> Icons.Default.ContactPage
              AppBottomTab.TOOLS -> Icons.Default.Build
            }
          val tabLabel =
            when {
              tab == AppBottomTab.GEMINI && com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD -> "Trợ lý AI"
              tab == AppBottomTab.TOOLS -> "Công cụ"
              else -> tab.labelVi
            }
          NavigationBarItem(
            selected = uiState.currentTab == tab,
            onClick = { viewModel.selectTab(tab) },
            icon = { Icon(icon, contentDescription = tabLabel) },
            label = { Text(tabLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
          )
        }
      }
    },
  ) { innerPadding ->
    if (uiState.currentTab == AppBottomTab.GEMINI) {
      Box(modifier = Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding)) {
        GeminiChatTabContent(
          uiState = uiState,
          viewModel = viewModel,
          onOpenSettings = { showSettingsDialog = true },
        )
      }
    } else {
      Column(
        modifier =
          Modifier.fillMaxSize()
            .padding(innerPadding)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        when (uiState.currentTab) {
          AppBottomTab.SCAN -> {
            ScanTabContent(
              uiState = uiState,
              viewModel = viewModel,
              onDirectCameraClick = { showScanSourceSheet = true },
              onGoogleAiScanClick = { launchGoogleAiDocScanner() },
              onMlKitScanClick = { openMultiPageScanner() },
              onOpenFileClick = { launchDocumentFilePicker() },
              onImportLinkClick = {
                importLinkInitialText = ""
                browserFallbackHintUrl = null
                showImportLinkDialog = true
              },
              onGalleryClick = {
                galleryLauncher.launch(
                  PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
              },
            )
          }
          AppBottomTab.GEMINI -> Unit
          AppBottomTab.MEETING -> {
            MeetingTabContent(uiState = uiState, viewModel = viewModel)
          }
          AppBottomTab.CARD -> {
            BusinessCardTabContent(
              uiState = uiState,
              viewModel = viewModel,
              onScanCardCamera = { launchBusinessCardScanner() },
              onPickCardGallery = {
                cardGalleryLauncher.launch(
                  PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
              },
            )
          }
          AppBottomTab.TOOLS -> {
            PdfAndEmailTabContent(
              uiState = uiState,
              viewModel = viewModel,
              onOpenSmartPdfEditorUri = { uri ->
                smartPdfEditorFile = null
                smartPdfEditorUri = uri
              },
              onOpenSmartPdfEditorFile = { file ->
                smartPdfEditorUri = null
                smartPdfEditorFile = file
              },
            )
          }
        }
      }
    }
  }

  if (showSettingsDialog) {
    BackendSettingsDialog(
      currentModel = uiState.geminiModelName,
      currentUrl = uiState.backendUrl,
      currentToken = uiState.appToken,
      currentPersonalKey = uiState.personalApiKey,
      isCheckingHealth = uiState.isCheckingProxyHealth,
      healthResult = uiState.proxyHealthResult,
      otaSource = uiState.otaSource,
      otaToken = uiState.otaToken,
      autoCheckOta = uiState.autoCheckOta,
      otaState = uiState.otaState,
      onCheckHealth = { url -> viewModel.checkCloudflareProxyHealth(url) },
      onSaveOtaConfig = { src, tok, auto -> viewModel.updateOtaConfig(src, tok, auto) },
      onCheckOtaNow = { src, tok -> viewModel.checkOtaUpdateManual(src, tok) },
      onDownloadOta = { rel -> viewModel.downloadAndInstallOta(rel) },
      onCancelOtaDownload = { rel -> viewModel.cancelOtaDownload(rel) },
      onOpenOtaInBrowser = { rel -> viewModel.openOtaInBrowser(rel) },
      onInstallOtaApk = { file -> viewModel.installDownloadedApk(file) },
      onClearAllLocalData = { viewModel.clearAllLocalData() },
      onDismiss = { showSettingsDialog = false },
      onSave = { model, url, token, personalKey ->
        viewModel.updateBackendConfig(model, url, token, personalKey)
        showSettingsDialog = false
      },
    )
  }

  if (showScanSourceSheet) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = { showScanSourceSheet = false },
      sheetState = sheetState,
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = "Chọn cách quét tài liệu",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
        Text(
          text = "Tất cả chế độ đều tự bắt 4 góc giấy, làm sạch bóng mờ & xuất PDF / Word sắc nét.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(2.dp))
        Surface(
          onClick = {
            showScanSourceSheet = false
            launchGoogleAiDocScanner()
          },
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Icon(
              Icons.Default.DocumentScanner,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(28.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                "Quét AI tự bắt 4 góc",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
              )
              Text(
                "Tự nhận diện mép giấy, căn phẳng & hỗ trợ đến 20 trang",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
        Surface(
          onClick = {
            showScanSourceSheet = false
            openMultiPageScanner()
          },
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Icon(
              Icons.Default.AddAPhoto,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(28.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                "Chụp nhiều trang liên tiếp",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
              )
              Text(
                "Chụp tay / tự động chụp • Cảnh báo trùng trang & ngược giấy",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
        Surface(
          onClick = {
            showScanSourceSheet = false
            galleryLauncher.launch(
              PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
          },
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Icon(
              Icons.Default.PhotoLibrary,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(28.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                "Chọn ảnh từ Thư viện",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
              )
              Text(
                "Chọn nhiều ảnh có sẵn trong máy (tối đa 30 ảnh)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }

  if (showMultiPageCamera) {
    MultiPageCameraDialog(
      initialAutoCapture = false,
      onDone = { uris ->
        showMultiPageCamera = false
        if (uris.isNotEmpty()) {
          viewModel.addScannedUris(uris)
        }
      },
      onDismiss = { showMultiPageCamera = false },
      onFallbackSystemCamera = {
        showMultiPageCamera = false
        launchDirectCameraScan(batchMode = true)
      },
      onPickFromGallery = {
        showMultiPageCamera = false
        galleryLauncher.launch(
          PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
      },
      onSwitchToAiDocScanner = {
        showMultiPageCamera = false
        launchGoogleAiDocScanner()
      },
    )
  }

  if (smartPdfEditorUri != null || smartPdfEditorFile != null) {
    SmartPdfEditorDialog(
      sourceUri = smartPdfEditorUri,
      sourceFile = smartPdfEditorFile,
      onDismiss = {
        smartPdfEditorUri = null
        smartPdfEditorFile = null
      },
      onShowStatus = { viewModel.showInfoMessage(it) },
    )
  }

  if (!com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD && uiState.showOtaStartupPrompt) {
    OtaStartupUpdateDialog(
      otaState = uiState.otaState,
      onDismiss = { viewModel.dismissOtaStartupPrompt() },
      onDownload = { rel -> viewModel.downloadAndInstallOta(rel) },
      onCancelDownload = { rel -> viewModel.cancelOtaDownload(rel) },
      onOpenInBrowser = { rel -> viewModel.openOtaInBrowser(rel) },
      onInstall = { file -> viewModel.installDownloadedApk(file) },
    )
  }

  if (!com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD && showImportLinkDialog) {
    ImportFromLinkDialog(
      initialText = importLinkInitialText,
      isBusy = uiState.isProcessingImage,
      progressMessage = uiState.statusMessage,
      browserFallbackHintUrl = browserFallbackHintUrl,
      onDismiss = {
        showImportLinkDialog = false
        browserFallbackHintUrl = null
      },
      onImportDirect = { rawInput ->
        browserFallbackHintUrl = null
        viewModel.importFromLinkUrl(
          rawInput = rawInput,
          onCompleted = {
            showImportLinkDialog = false
            browserFallbackHintUrl = null
          },
          onSuggestBrowserFallback = { fallbackUrl ->
            browserFallbackHintUrl = fallbackUrl
          },
        )
      },
      onOpenWebView = { url ->
        showImportLinkDialog = false
        browserFallbackHintUrl = null
        webViewExtractUrl = url
      },
    )
  }

  if (!com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
    webViewExtractUrl?.let { targetUrl ->
      WebViewLinkImageExtractorDialog(
        initialUrl = targetUrl,
        onDismiss = { webViewExtractUrl = null },
        onImagesExtracted = { urls, sourceLabel, cookies ->
          webViewExtractUrl = null
          viewModel.importImageUrlsFromWebView(
            urls = urls,
            sourceLabel = sourceLabel,
            cookieHeader = cookies,
          )
        },
      )
    }
  }
}

@Composable
private fun ScanTabContent(
  uiState: ScanAiUiState,
  viewModel: ScanAiViewModel,
  onDirectCameraClick: () -> Unit,
  onGoogleAiScanClick: () -> Unit,
  onMlKitScanClick: () -> Unit,
  onOpenFileClick: () -> Unit,
  onImportLinkClick: () -> Unit,
  onGalleryClick: () -> Unit,
) {
  if (!uiState.hasAnyDocument) {
    EmptyScanHero(
      onDirectCameraClick = onDirectCameraClick,
      onGoogleAiScanClick = onGoogleAiScanClick,
      onMlKitScanClick = onMlKitScanClick,
      onOpenFileClick = onOpenFileClick,
      onImportLinkClick = onImportLinkClick,
      onGalleryClick = onGalleryClick,
    )
  } else {
    val currentPage = uiState.pages.getOrNull(uiState.selectedPageIndex)
    if (currentPage != null) {
      var showOriginalPreview by remember(currentPage.id) { mutableStateOf(false) }
      var showCornerDialog by remember { mutableStateOf(false) }
      var showStraightenDialog by remember { mutableStateOf(false) }
      var saveDialogFormat by remember { mutableStateOf<ExportFormat?>(null) }

      val otherDupIdx =
        uiState.pages.indices.firstOrNull { idx ->
          idx != uiState.selectedPageIndex &&
            uiState.pages[idx].duplicateOfPageNumber != null &&
            !uiState.pages[idx].duplicateWarningDismissed
        }
      val otherOrientIdx =
        uiState.pages.indices.firstOrNull { idx ->
          idx != uiState.selectedPageIndex &&
            uiState.pages[idx].orientationFixDegrees != 0 &&
            !uiState.pages[idx].orientationWarningDismissed
        }

      PagePreviewCard(
        imagePath = if (showOriginalPreview) currentPage.originalPath else currentPage.processedPath,
        showingOriginal = showOriginalPreview,
        straightenSummary = currentPage.straightenSummary,
        currentIndex = uiState.selectedPageIndex,
        totalPages = uiState.pages.size,
        isProcessing = uiState.isProcessingImage,
        isExporting = uiState.isExporting,
        duplicateOfPageNumber =
          if (currentPage.duplicateWarningDismissed) null else currentPage.duplicateOfPageNumber,
        duplicateSimilarity = currentPage.duplicateSimilarity,
        otherDuplicatePageIndex = otherDupIdx,
        otherDuplicateOfPageNumber = otherDupIdx?.let { uiState.pages[it].duplicateOfPageNumber },
        orientationFixDegrees =
          if (currentPage.orientationWarningDismissed) 0 else currentPage.orientationFixDegrees,
        otherOrientationPageIndex = otherOrientIdx,
        otherOrientationFixDegrees = otherOrientIdx?.let { uiState.pages[it].orientationFixDegrees } ?: 0,
        onToggleCompare = { showOriginalPreview = !showOriginalPreview },
        onAddMorePages = onGoogleAiScanClick,
        onQuickSavePdf = {
          if (uiState.pages.size <= 1) {
            viewModel.exportDocument(ExportFormat.PDF)
          } else {
            saveDialogFormat = ExportFormat.PDF
          }
        },
        onQuickSaveWord = {
          if (uiState.pages.size <= 1) {
            viewModel.exportDocument(ExportFormat.WORD)
          } else {
            saveDialogFormat = ExportFormat.WORD
          }
        },
        onPrev = { viewModel.selectPage(uiState.selectedPageIndex - 1) },
        onNext = { viewModel.selectPage(uiState.selectedPageIndex + 1) },
        onDelete = { viewModel.removeCurrentPage() },
        onDismissDuplicateWarning = { viewModel.dismissDuplicateWarningForCurrentPage() },
        onFixOrientation = { viewModel.fixOrientationCurrentPage() },
        onDismissOrientationWarning = { viewModel.dismissOrientationWarningForCurrentPage() },
        onJumpToPage = { viewModel.selectPage(it) },
      )

      FilterAndRotateBar(
        selectedMode = currentPage.filterMode,
        strongDewarpEnabled = currentPage.strongDewarpEnabled,
        removeShadowEnabled = currentPage.removeShadowEnabled,
        removeFingersEnabled = currentPage.removeFingersEnabled,
        sharpenTextEnabled = currentPage.sharpenTextEnabled,
        onSelectMode = { viewModel.applyFilterToCurrentPage(it) },
        onRotate = { viewModel.rotateCurrentPage() },
        onOpenCornerCrop = { showCornerDialog = true },
        onOpenManualStraighten = { showStraightenDialog = true },
        onToggleStrongDewarp = { viewModel.toggleStrongDewarpCurrentPage() },
        onToggleRemoveShadow = { viewModel.toggleRemoveShadowCurrentPage() },
        onToggleRemoveFingers = { viewModel.toggleRemoveFingersCurrentPage() },
        onToggleSharpen = { viewModel.toggleSharpenCurrentPage() },
      )

      if (showCornerDialog) {
        CornerCropDialog(
          originalImagePath = currentPage.originalPath,
          initialCorners = currentPage.corners,
          onDismiss = { showCornerDialog = false },
          onConfirm = { newCorners ->
            viewModel.updateCurrentPageCorners(newCorners)
            showCornerDialog = false
          },
        )
      }

      if (showStraightenDialog) {
        ManualStraightenDialog(
          initialDeg = currentPage.manualDeg,
          initialArch = currentPage.manualArch,
          initialTiltTop = currentPage.manualTiltTop,
          onDismiss = { showStraightenDialog = false },
          onApply = { deg, arch, tilt ->
            viewModel.updateManualStraighten(deg, arch, tilt)
            showStraightenDialog = false
          },
        )
      }

      saveDialogFormat?.let { fmt ->
        PdfSaveOptionsDialog(
          format = fmt,
          totalPages = uiState.pages.size,
          currentPageIndex = uiState.selectedPageIndex,
          onDismiss = { saveDialogFormat = null },
          onConfirmSave = { selectedIndices, customFileName ->
            saveDialogFormat = null
            if (fmt == ExportFormat.WORD) {
              if (uiState.aiResult != null) {
                viewModel.exportDocument(ExportFormat.WORD)
              } else {
                viewModel.exportSelectedPagesWord(selectedIndices, customFileName)
              }
            } else {
              viewModel.exportSelectedPagesPdf(selectedIndices, customFileName)
            }
          },
        )
      }
    } else {
      uiState.importedTextDoc?.let { doc ->
        ImportedWordPreviewCard(
          doc = doc,
          onRemove = { viewModel.clearImportedTextDocument() },
        )
      }
    }

    Text(
      "Chế độ xử lý AI",
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    AiModeSelectorRow(
      activeMode = uiState.activeMode,
      onSelectMode = { mode ->
        if (mode == AiWorkspaceMode.AUDIT && uiState.pages.isNotEmpty()) {
          // 1-tap Scan AI: immediately produces OPPO Find X9 snow-white scan result!
          viewModel.applyOneTapOppoScanToCurrentPage()
        } else {
          viewModel.selectMode(mode)
        }
      },
    )

    if (uiState.activeMode == AiWorkspaceMode.TRANSLATE) {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        TranslationDirection.entries.forEach { dir ->
          FilterChip(
            selected = dir == uiState.translationDirection,
            onClick = { viewModel.selectTranslationDirection(dir) },
            label = { Text(dir.labelVi) },
          )
        }
      }
    }

    val isPlay = com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD
    val actionLabel =
      when (uiState.activeMode) {
        AiWorkspaceMode.AUDIT ->
          if (isPlay) "Scan AI 1 chạm (Nền trắng nét + Kiểm lỗi)" else "Scan AI 1 chạm (Chuẩn OPPO + Kiểm lỗi)"
        AiWorkspaceMode.FAST_WORD -> "Chuyển Word nhanh (Sửa được chữ • Không kiểm lỗi)"
        AiWorkspaceMode.VECTOR_PDF ->
          if (isPlay) "Tái tạo PDF Vector bằng AI" else "Tái tạo PDF Vector bằng Gemini AI"
        AiWorkspaceMode.CONTRACT -> "Soi Hợp đồng & Cảnh báo Rủi ro"
        AiWorkspaceMode.TRANSLATE -> "Dịch Song ngữ (${uiState.translationDirection.labelVi})"
      }
    val actionIcon =
      when (uiState.activeMode) {
        AiWorkspaceMode.AUDIT -> Icons.Default.AutoAwesome
        AiWorkspaceMode.FAST_WORD -> Icons.Default.Description
        AiWorkspaceMode.VECTOR_PDF -> Icons.Default.AutoFixHigh
        AiWorkspaceMode.CONTRACT -> Icons.Default.Gavel
        AiWorkspaceMode.TRANSLATE -> Icons.Default.Translate
      }
    val aiBrand = if (isPlay) "Trợ lý AI" else "Gemini AI"
    val loadingLabel =
      when (uiState.activeMode) {
        AiWorkspaceMode.AUDIT -> uiState.statusMessage?.takeIf { it.isNotBlank() } ?: "$aiBrand đang đọc & kiểm lỗi..."
        AiWorkspaceMode.FAST_WORD -> uiState.statusMessage?.takeIf { it.isNotBlank() } ?: "$aiBrand đang chuyển sang Word nhanh..."
        AiWorkspaceMode.VECTOR_PDF -> uiState.vectorProgressStage ?: "Đang đọc tài liệu & dựng bảng biểu..."
        AiWorkspaceMode.CONTRACT -> "$aiBrand đang soi điều khoản hợp đồng..."
        AiWorkspaceMode.TRANSLATE -> "$aiBrand đang dịch song ngữ..."
      }

    Button(
      onClick = { viewModel.runActiveAiAction() },
      enabled = !uiState.isAnalyzingAi && !uiState.isProcessingImage,
      modifier = Modifier.fillMaxWidth().height(54.dp),
      shape = RoundedCornerShape(14.dp),
    ) {
      if (uiState.isAnalyzingAi) {
        CircularProgressIndicator(
          modifier = Modifier.size(20.dp),
          strokeWidth = 2.dp,
          color = MaterialTheme.colorScheme.onPrimary,
        )
        Spacer(Modifier.width(10.dp))
        Text(loadingLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
      } else {
        Icon(actionIcon, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(actionLabel, fontWeight = FontWeight.SemiBold)
      }
    }

    if (uiState.activeMode == AiWorkspaceMode.FAST_WORD) {
      Text(
        text = "Chạy song song cực nhanh sang Word (.docx) chỉnh sửa được chữ — bỏ qua bước kiểm lỗi chính tả & phép tính.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    if (uiState.activeMode == AiWorkspaceMode.VECTOR_PDF) {
      Text(
        text = "Vẽ lại văn bản sắc nét tuyệt đối (không giữ chữ ký tay & dấu mộc gốc)",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      uiState.vectorErrorMessage?.let { err ->
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(12.dp),
          color = Color(0xFFDC2626).copy(alpha = 0.08f),
          border = BorderStroke(1.dp, Color(0xFFDC2626).copy(alpha = 0.35f)),
        ) {
          Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "Không thể tái tạo: $err",
              color = Color(0xFFDC2626),
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { viewModel.runActiveAiAction() }) {
              Text("Thử lại")
            }
          }
        }
      }
    }

    if (uiState.activeMode != AiWorkspaceMode.VECTOR_PDF) {
      ExportFormatsSection(
        activeMode = uiState.activeMode,
        isExporting = uiState.isExporting,
        hasAiResult = uiState.hasResultForActiveMode,
        onExport = { viewModel.exportDocument(it) },
      )
    }

    // 1-tap Write Email shortcut from current AI result
    if (uiState.hasResultForActiveMode && uiState.activeMode != AiWorkspaceMode.VECTOR_PDF) {
      val emailContextText =
        when (uiState.activeMode) {
          AiWorkspaceMode.AUDIT, AiWorkspaceMode.FAST_WORD ->
            uiState.editableText.ifBlank { uiState.aiResult?.extractedText.orEmpty() }
          AiWorkspaceMode.VECTOR_PDF -> ""
          AiWorkspaceMode.CONTRACT ->
            uiState.contractResult?.let { c ->
              "Hợp đồng: ${c.contractTitle} (Rủi ro: ${c.overallRiskLevel})\n${c.executiveSummary}\n" +
                c.riskAlerts.joinToString("\n") { "- [${it.severity}] ${it.category}: ${it.riskExplanation}" }
            }.orEmpty()
          AiWorkspaceMode.TRANSLATE ->
            uiState.editableTranslationText.ifBlank { uiState.translationResult?.fullTranslatedText.orEmpty() }
        }
      OutlinedButton(
        onClick = { viewModel.jumpToQuickEmailFromCurrentContext(emailContextText, EmailAudience.BOSS) },
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(12.dp),
      ) {
        Icon(Icons.Default.Email, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text("1 chạm viết Email báo cáo / gửi khách hàng")
      }
    }

    when (uiState.activeMode) {
      AiWorkspaceMode.AUDIT, AiWorkspaceMode.FAST_WORD -> {
        uiState.aiResult?.let { result ->
          AiAuditResultSection(
            result = result,
            useCorrectedText = uiState.useCorrectedText,
            editableText = uiState.editableText,
            onToggleCorrected = { viewModel.toggleCorrectedText(it) },
            onEditableTextChange = { viewModel.updateEditableText(it) },
          )
        }
      }
      AiWorkspaceMode.VECTOR_PDF -> {
        uiState.vectorResult?.let { vectorDoc ->
          VectorPdfPreviewSection(
            vectorResult = vectorDoc,
            onRetry = { viewModel.runActiveAiAction() },
            onShowStatus = { viewModel.showInfoMessage(it) },
            onShowError = { viewModel.showErrorMessage(it) },
          )
        }
      }
      AiWorkspaceMode.CONTRACT -> {
        uiState.contractResult?.let { review ->
          ContractReviewResultSection(review = review)
        }
      }
      AiWorkspaceMode.TRANSLATE -> {
        uiState.translationResult?.let { translation ->
          BilingualTranslationResultSection(
            translation = translation,
            editableFullText = uiState.editableTranslationText,
            onEditableTextChange = { viewModel.updateEditableTranslationText(it) },
          )
        }
      }
    }

    if (uiState.processingLogs.isNotEmpty()) {
      ProcessingLogCard(
        logs = uiState.processingLogs,
        isBusy = uiState.isAnalyzingAi || uiState.isExporting || uiState.isProcessingImage,
      )
    }
  }
}

@Composable
private fun ProcessingLogCard(
  logs: List<String>,
  isBusy: Boolean,
) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(14.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (isBusy) {
          CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
        } else {
          Icon(
            Icons.Default.CheckCircle,
            contentDescription = null,
            tint = Color(0xFF16A34A),
            modifier = Modifier.size(16.dp),
          )
        }
        Text(
          text = if (isBusy) "Tiến trình đang xử lý..." else "Nhật ký tiến trình xử lý (giữ đến khi mở file mới)",
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
      logs.forEachIndexed { idx, line ->
        val isLatest = idx == logs.lastIndex
        Text(
          text = line,
          style = MaterialTheme.typography.bodySmall,
          fontWeight = if (isLatest) FontWeight.SemiBold else FontWeight.Normal,
          color =
            when {
              line.contains("❌") -> Color(0xFFDC2626)
              line.contains("✅") -> Color(0xFF16A34A)
              isLatest -> MaterialTheme.colorScheme.onSurface
              else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
      }
    }
  }
}

@Composable
private fun EmptyScanHero(
  onDirectCameraClick: () -> Unit,
  onGoogleAiScanClick: () -> Unit,
  onMlKitScanClick: () -> Unit,
  onOpenFileClick: () -> Unit,
  onImportLinkClick: () -> Unit,
  onGalleryClick: () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Card(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(20.dp),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
      Column(
        modifier = Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Icon(
          imageVector = Icons.Default.DocumentScanner,
          contentDescription = null,
          modifier = Modifier.size(64.dp),
          tint = MaterialTheme.colorScheme.primary,
        )
        Text(
          "Quét tài liệu chuẩn máy Scan",
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
        )
        Text(
          if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
            "Tự bắt 4 góc giấy, xóa sạch nếp gấp & bóng mờ nền trắng tinh, giữ nguyên chữ ký tay & dấu mộc đỏ, kèm kiểm lỗi chính tả & phép tính bằng AI."
          } else {
            "Tự bắt 4 góc giấy, xóa sạch nếp gấp & bóng mờ nền trắng tinh, giữ nguyên chữ ký tay & dấu mộc đỏ như Oppo Find X9, kèm kiểm lỗi chính tả & phép tính bằng Gemini AI."
          },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
          onClick = onDirectCameraClick,
          modifier = Modifier.fillMaxWidth().height(54.dp),
          shape = RoundedCornerShape(14.dp),
        ) {
          Icon(Icons.Default.DocumentScanner, contentDescription = null)
          Spacer(Modifier.width(8.dp))
          Text("SCAN ẢNH AI (Tự bắt 4 góc)", fontWeight = FontWeight.Bold)
        }
        if (!com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
          OutlinedButton(
            onClick = onImportLinkClick,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
          ) {
            Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
              text = "Nhập từ Link (FB / Drive / Photos)",
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Text(
            text = "Mẹo: Dán link bài viết Facebook, Google Drive, Google Photos để tự nạp ảnh văn bản và xuất PDF / Word.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    Card(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(16.dp),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          "Tính năng mở rộng: Soi Hợp đồng & Dịch Song ngữ",
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
        )
        Text(
          "Mở nhanh file PDF / Word có sẵn để AI tóm tắt điều khoản chính, cảnh báo điều khoản bất lợi (phạt vi phạm, thanh toán) hoặc dịch Anh – Việt giữ nguyên ý.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
          onClick = onOpenFileClick,
          modifier = Modifier.fillMaxWidth().height(46.dp),
          shape = RoundedCornerShape(12.dp),
        ) {
          Icon(Icons.Default.FolderOpen, contentDescription = null)
          Spacer(Modifier.width(8.dp))
          Text("Mở file PDF / Word (.docx)")
        }
      }
    }
  }
}

@Composable
private fun ImportedWordPreviewCard(doc: ImportedTextDocument, onRemove: () -> Unit) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
          Icon(
            Icons.Default.Description,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
          )
          Spacer(Modifier.width(8.dp))
          Column {
            Text(
              doc.fileName,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              "${doc.content.length} ký tự • Sẵn sàng phân tích AI",
              style = MaterialTheme.typography.labelSmall,
            )
          }
        }
        IconButton(onClick = onRemove) {
          Icon(Icons.Default.Delete, contentDescription = "Đóng tài liệu")
        }
      }
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
      ) {
        Text(
          text = doc.content.take(450) + if (doc.content.length > 450) "..." else "",
          modifier = Modifier.padding(10.dp),
          style = MaterialTheme.typography.bodySmall,
          maxLines = 8,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun AiModeSelectorRow(
  activeMode: AiWorkspaceMode,
  onSelectMode: (AiWorkspaceMode) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    AiWorkspaceMode.entries.forEach { mode ->
      val icon =
        when (mode) {
          AiWorkspaceMode.AUDIT -> Icons.Default.Spellcheck
          AiWorkspaceMode.FAST_WORD -> Icons.Default.Description
          AiWorkspaceMode.VECTOR_PDF -> Icons.Default.AutoFixHigh
          AiWorkspaceMode.CONTRACT -> Icons.Default.Gavel
          AiWorkspaceMode.TRANSLATE -> Icons.Default.Translate
        }
      FilterChip(
        selected = mode == activeMode,
        onClick = { onSelectMode(mode) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
        label = { Text(mode.labelVi, fontWeight = FontWeight.Medium) },
      )
    }
  }
}

@Composable
private fun PagePreviewCard(
  imagePath: String,
  showingOriginal: Boolean,
  straightenSummary: String,
  currentIndex: Int,
  totalPages: Int,
  isProcessing: Boolean,
  isExporting: Boolean,
  duplicateOfPageNumber: Int? = null,
  duplicateSimilarity: Float = 0f,
  otherDuplicatePageIndex: Int? = null,
  otherDuplicateOfPageNumber: Int? = null,
  orientationFixDegrees: Int = 0,
  otherOrientationPageIndex: Int? = null,
  otherOrientationFixDegrees: Int = 0,
  onToggleCompare: () -> Unit,
  onAddMorePages: () -> Unit,
  onQuickSavePdf: () -> Unit,
  onQuickSaveWord: () -> Unit = {},
  onPrev: () -> Unit,
  onNext: () -> Unit,
  onDelete: () -> Unit,
  onDismissDuplicateWarning: () -> Unit = {},
  onFixOrientation: () -> Unit = {},
  onDismissOrientationWarning: () -> Unit = {},
  onJumpToPage: (Int) -> Unit = {},
) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(18.dp),
    colors = CardDefaults.cardColors(containerColor = Color(0xFF141414)),
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      // Row 1: Page navigator (< 15 / 16 >) + Compare + Prominent Red Delete button (never clips even at 99/99!)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onPrev, enabled = currentIndex > 0, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.ChevronLeft, contentDescription = "Trang trước", tint = Color.White)
          }
          Text(
            "${currentIndex + 1} / $totalPages" + if (showingOriginal) " (Gốc)" else "",
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
          )
          IconButton(onClick = onNext, enabled = currentIndex < totalPages - 1, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.ChevronRight, contentDescription = "Trang sau", tint = Color.White)
          }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          IconButton(onClick = onToggleCompare, modifier = Modifier.size(34.dp)) {
            Icon(
              Icons.Default.Compare,
              contentDescription = "So sánh ảnh gốc",
              tint = if (showingOriginal) Color(0xFF60A5FA) else Color.White,
            )
          }
          OutlinedButton(
            onClick = onDelete,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color(0xFFDC2626).copy(alpha = 0.65f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF6B6B)),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier.height(32.dp),
          ) {
            Icon(Icons.Default.Delete, contentDescription = "Xóa trang", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(
              text = "Xóa",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
            )
          }
        }
      }

      Spacer(Modifier.height(6.dp))

      // Row 2: Direct action buttons (+ Chụp, Lưu PDF, Lưu Word — no AI needed!)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        OutlinedButton(
          onClick = onAddMorePages,
          enabled = !isExporting,
          shape = RoundedCornerShape(18.dp),
          border = BorderStroke(1.dp, Color(0xFF475569)),
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
          modifier = Modifier.weight(0.95f).height(36.dp),
        ) {
          Text(
            text = "+ Chụp thêm",
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        }
        Button(
          onClick = onQuickSavePdf,
          enabled = !isProcessing && !isExporting,
          shape = RoundedCornerShape(18.dp),
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
          colors =
            ButtonDefaults.buttonColors(
              containerColor = Color(0xFF2563EB),
              contentColor = Color.White,
            ),
          modifier = Modifier.weight(1.05f).height(36.dp),
        ) {
          Text(
            text = if (isExporting) "Đang lưu..." else "Lưu PDF ($totalPages)",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
          )
        }
        Button(
          onClick = onQuickSaveWord,
          enabled = !isProcessing && !isExporting,
          shape = RoundedCornerShape(18.dp),
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
          colors =
            ButtonDefaults.buttonColors(
              containerColor = Color(0xFF0F766E),
              contentColor = Color.White,
            ),
          modifier = Modifier.weight(1.05f).height(36.dp),
        ) {
          Text(
            text = if (isExporting) "..." else "Word ảnh ($totalPages)",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
          )
        }
      }

      Spacer(Modifier.height(8.dp))

      val glowTransition = rememberInfiniteTransition(label = "oppoGlow")
      val glowPhase by
        glowTransition.animateFloat(
          initialValue = 0f,
          targetValue = 1f,
          animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Reverse),
          label = "glowPhase",
        )
      val oppoGlowBrush =
        Brush.linearGradient(
          colors =
            listOf(
              Color(0xFF38BDF8).copy(alpha = 0.65f + 0.35f * glowPhase),
              Color(0xFFA855F7).copy(alpha = 0.70f + 0.30f * (1f - glowPhase)),
              Color(0xFFFB923C).copy(alpha = 0.65f + 0.35f * glowPhase),
              Color(0xFF34D399).copy(alpha = 0.70f + 0.30f * (1f - glowPhase)),
            )
        )

      Box(
        modifier =
          Modifier.fillMaxWidth()
            .height(340.dp)
            .clip(RoundedCornerShape(14.dp))
            .then(
              if (isProcessing) Modifier.border(3.dp, oppoGlowBrush, RoundedCornerShape(14.dp))
              else Modifier
            )
            .background(Color.Black),
        contentAlignment = Alignment.Center,
      ) {
        AsyncImage(
          model = File(imagePath),
          contentDescription = "Ảnh tài liệu đã xử lý",
          modifier = Modifier.fillMaxSize(),
          contentScale = ContentScale.Fit,
        )
        if (isProcessing) {
          Box(
            modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)),
            contentAlignment = Alignment.Center,
          ) {
            Surface(
              shape = RoundedCornerShape(20.dp),
              color = Color(0xCC0F172A),
              border = BorderStroke(1.dp, oppoGlowBrush),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                CircularProgressIndicator(
                  modifier = Modifier.size(16.dp),
                  strokeWidth = 2.dp,
                  color = Color(0xFF38BDF8),
                )
                Text(
                  text = "✨ Tăng cường hình ảnh & văn bản...",
                  color = Color.White,
                  style = MaterialTheme.typography.labelMedium,
                  fontWeight = FontWeight.SemiBold,
                )
              }
            }
          }
        }
      }
      if (straightenSummary.isNotBlank() && !showingOriginal) {
        Spacer(Modifier.height(6.dp))
        Text(
          text = "✨ $straightenSummary",
          color = Color(0xFF93C5FD),
          style = MaterialTheme.typography.labelSmall,
        )
      }
      if (duplicateOfPageNumber != null) {
        val simPct = (duplicateSimilarity * 100f).toInt().coerceIn(70, 99)
        Spacer(Modifier.height(8.dp))
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(12.dp),
          color = Color(0xFF451A03),
          border = BorderStroke(1.dp, Color(0xFFF59E0B)),
        ) {
          Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
              text = "⚠️ Cảnh báo: Trang ${currentIndex + 1} có nội dung giống Trang $duplicateOfPageNumber (~$simPct%)",
              color = Color(0xFFFDE68A),
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(
                onClick = onDelete,
                shape = RoundedCornerShape(10.dp),
                colors =
                  ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFDC2626),
                    contentColor = Color.White,
                  ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
              ) {
                Text("Xóa trang trùng", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
              }
              OutlinedButton(
                onClick = onDismissDuplicateWarning,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Color(0xFFF59E0B)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
              ) {
                Text("Giữ lại", color = Color(0xFFFDE68A), style = MaterialTheme.typography.labelSmall)
              }
            }
          }
        }
      } else if (otherDuplicatePageIndex != null && otherDuplicateOfPageNumber != null) {
        Spacer(Modifier.height(8.dp))
        Surface(
          modifier = Modifier.fillMaxWidth().clickable { onJumpToPage(otherDuplicatePageIndex) },
          shape = RoundedCornerShape(10.dp),
          color = Color(0xFF451A03),
          border = BorderStroke(1.dp, Color(0xFFD97706)),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "⚠️ Trang ${otherDuplicatePageIndex + 1} trùng nội dung với Trang $otherDuplicateOfPageNumber",
              color = Color(0xFFFDE68A),
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
              text = "Xem ngay →",
              color = Color(0xFFFBBF24),
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
            )
          }
        }
      }
      if (orientationFixDegrees != 0) {
        val orientDesc =
          if (orientationFixDegrees == 180) "đang bị ngược mặt giấy (180°)"
          else "đang bị xoay ngang (${orientationFixDegrees}°)"
        Spacer(Modifier.height(8.dp))
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(12.dp),
          color = Color(0xFF0C2D48),
          border = BorderStroke(1.dp, Color(0xFF38BDF8)),
        ) {
          Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
              text = "🔄 Cảnh báo: Trang ${currentIndex + 1} $orientDesc",
              color = Color(0xFFBAE6FD),
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(
                onClick = onFixOrientation,
                enabled = !isProcessing,
                shape = RoundedCornerShape(10.dp),
                colors =
                  ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF0284C7),
                    contentColor = Color.White,
                  ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
              ) {
                Text("Xoay đúng chiều", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
              }
              OutlinedButton(
                onClick = onDismissOrientationWarning,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
              ) {
                Text("Bỏ qua", color = Color(0xFFBAE6FD), style = MaterialTheme.typography.labelSmall)
              }
            }
          }
        }
      } else if (otherOrientationPageIndex != null && otherOrientationFixDegrees != 0) {
        val shortDesc = if (otherOrientationFixDegrees == 180) "bị ngược mặt giấy" else "bị xoay ngang"
        Spacer(Modifier.height(8.dp))
        Surface(
          modifier = Modifier.fillMaxWidth().clickable { onJumpToPage(otherOrientationPageIndex) },
          shape = RoundedCornerShape(10.dp),
          color = Color(0xFF0C2D48),
          border = BorderStroke(1.dp, Color(0xFF0284C7)),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "🔄 Trang ${otherOrientationPageIndex + 1} $shortDesc",
              color = Color(0xFFBAE6FD),
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
              text = "Xem & xoay →",
              color = Color(0xFF38BDF8),
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun FilterAndRotateBar(
  selectedMode: ScanFilterMode,
  strongDewarpEnabled: Boolean,
  removeShadowEnabled: Boolean,
  removeFingersEnabled: Boolean,
  sharpenTextEnabled: Boolean,
  onSelectMode: (ScanFilterMode) -> Unit,
  onRotate: () -> Unit,
  onOpenCornerCrop: () -> Unit,
  onOpenManualStraighten: () -> Unit,
  onToggleStrongDewarp: () -> Unit,
  onToggleRemoveShadow: () -> Unit,
  onToggleRemoveFingers: () -> Unit,
  onToggleSharpen: () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    // Row 1: 5 Scan Modes (Màu AI, Đen trắng, Độ xám, Tiết kiệm mực, Nguyên gốc)
    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      ScanFilterMode.entries.forEach { mode ->
        FilterChip(
          selected = mode == selectedMode,
          onClick = { onSelectMode(mode) },
          label = { Text(mode.labelVi) },
        )
      }
    }

    // Row 2: Lịch Âm VN / OPPO Find X9 Tools
    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OutlinedButton(
        onClick = onOpenCornerCrop,
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
      ) {
        Icon(Icons.Default.Crop, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text("Chỉnh 4 góc")
      }

      OutlinedButton(
        onClick = onOpenManualStraighten,
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
      ) {
        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text("Tinh chỉnh")
      }

      OutlinedButton(
        onClick = onRotate,
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
      ) {
        Icon(
          Icons.AutoMirrored.Filled.RotateRight,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text("Xoay 90°")
      }

      FilterChip(
        selected = strongDewarpEnabled,
        onClick = onToggleStrongDewarp,
        leadingIcon = { Icon(Icons.Default.CropFree, contentDescription = null, modifier = Modifier.size(17.dp)) },
        label = { Text("Làm phẳng mạnh") },
      )

      FilterChip(
        selected = removeShadowEnabled,
        onClick = onToggleRemoveShadow,
        leadingIcon = { Icon(Icons.Default.WbSunny, contentDescription = null, modifier = Modifier.size(17.dp)) },
        label = { Text("Xóa bóng") },
      )

      FilterChip(
        selected = removeFingersEnabled,
        onClick = onToggleRemoveFingers,
        leadingIcon = { Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(17.dp)) },
        label = { Text("Xóa ngón tay") },
      )

      FilterChip(
        selected = sharpenTextEnabled,
        onClick = onToggleSharpen,
        leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(17.dp)) },
        label = { Text("Tăng nét chữ") },
      )
    }
  }
}

@Composable
private fun ExportFormatsSection(
  activeMode: AiWorkspaceMode,
  isExporting: Boolean,
  hasAiResult: Boolean,
  onExport: (ExportFormat) -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(
        "Xuất tài liệu (${activeMode.labelVi})",
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.titleMedium,
      )
      if (isExporting) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
          Spacer(Modifier.width(8.dp))
          Text("Đang tạo file...", style = MaterialTheme.typography.bodySmall)
        }
      }
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExportChipButton(
          modifier = Modifier.weight(1f),
          icon = Icons.Default.PictureAsPdf,
          label = "PDF",
          enabled = !isExporting,
          onClick = { onExport(ExportFormat.PDF) },
        )
        ExportChipButton(
          modifier = Modifier.weight(1f),
          icon = Icons.Default.TableChart,
          label = "Excel",
          enabled = !isExporting && hasAiResult,
          onClick = { onExport(ExportFormat.EXCEL) },
        )
        ExportChipButton(
          modifier = Modifier.weight(1f),
          icon = Icons.Default.Description,
          label = "Word",
          enabled = !isExporting,
          onClick = { onExport(ExportFormat.WORD) },
        )
        ExportChipButton(
          modifier = Modifier.weight(1f),
          icon = Icons.Default.Slideshow,
          label = "PPT",
          enabled = !isExporting && hasAiResult,
          onClick = { onExport(ExportFormat.POWERPOINT) },
        )
      }
      if (!hasAiResult) {
        Text(
          if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
            "Có thể xuất thẳng PDF & Word từ ảnh scan ngay; bấm Scan AI để mở khóa Excel, PowerPoint & kiểm lỗi."
          } else {
            "Có thể xuất thẳng PDF & Word từ ảnh scan ngay; bấm Gemini AI để mở khóa Excel, PowerPoint & kiểm lỗi."
          },
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun ExportChipButton(
  modifier: Modifier = Modifier,
  icon: ImageVector,
  label: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Surface(
    modifier = modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick),
    shape = RoundedCornerShape(12.dp),
    color =
      if (enabled) MaterialTheme.colorScheme.surface
      else MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(
      modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Icon(
        icon,
        contentDescription = label,
        tint =
          if (enabled) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun AiAuditResultSection(
  result: AiAnalysisResult,
  useCorrectedText: Boolean,
  editableText: String,
  onToggleCorrected: (Boolean) -> Unit,
  onEditableTextChange: (String) -> Unit,
) {
  val statusColor =
    when (result.auditReport.overallStatus) {
      "PASS" -> Color(0xFF1B8E3E)
      "WARNING" -> Color(0xFFD97706)
      else -> Color(0xFFDC2626)
    }
  val statusIcon =
    when (result.auditReport.overallStatus) {
      "PASS" -> Icons.Default.CheckCircle
      "WARNING" -> Icons.Default.Warning
      else -> Icons.Default.Error
    }

  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.4f)),
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(statusIcon, contentDescription = null, tint = statusColor)
        Spacer(Modifier.width(8.dp))
        Column {
          Text(
            "Kiểm toán AI: ${result.auditReport.overallStatus} • ${result.documentType}",
            fontWeight = FontWeight.Bold,
            color = statusColor,
          )
          Text(result.auditReport.summary, style = MaterialTheme.typography.bodySmall)
        }
      }

      if (result.auditReport.mathChecks.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.Calculate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
          Spacer(Modifier.width(6.dp))
          Text("Kiểm tra phép tính (${result.auditReport.mathChecks.size})", fontWeight = FontWeight.Bold)
        }
        result.auditReport.mathChecks.forEach { MathCheckItem(it) }
      }

      if (result.auditReport.punctuationAndSpellingIssues.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.Spellcheck, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
          Spacer(Modifier.width(6.dp))
          Text(
            "Dấu câu & Chính tả (${result.auditReport.punctuationAndSpellingIssues.size})",
            fontWeight = FontWeight.Bold,
          )
        }
        result.auditReport.punctuationAndSpellingIssues.forEach { TextIssueItem(it) }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
          selected = useCorrectedText,
          onClick = { onToggleCorrected(true) },
          label = { Text("Bản chuẩn AI (đã sửa)") },
        )
        FilterChip(
          selected = !useCorrectedText,
          onClick = { onToggleCorrected(false) },
          label = { Text("Bản gốc OCR") },
        )
      }

      OutlinedTextField(
        value = editableText,
        onValueChange = onEditableTextChange,
        modifier = Modifier.fillMaxWidth().height(220.dp),
        label = { Text("Nội dung văn bản (có thể chỉnh sửa trước khi xuất)") },
      )
    }
  }
}

@Composable
private fun MathCheckItem(check: MathCheck) {
  val bg =
    if (check.isCorrect) Color(0xFF1B8E3E).copy(alpha = 0.08f)
    else Color(0xFFDC2626).copy(alpha = 0.10f)
  val tint = if (check.isCorrect) Color(0xFF1B8E3E) else Color(0xFFDC2626)

  Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), color = bg) {
    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        "${if (check.isCorrect) "✓ ĐÚNG" else "✗ SAI"}: ${check.expression}",
        fontWeight = FontWeight.SemiBold,
        color = tint,
        style = MaterialTheme.typography.bodyMedium,
      )
      Text(
        "Trên giấy: ${check.foundResult} | Kết quả chuẩn: ${check.expectedResult}",
        style = MaterialTheme.typography.bodySmall,
      )
      if (check.explanation.isNotBlank()) {
        Text(
          check.explanation,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun TextIssueItem(issue: TextIssue) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(10.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
  ) {
    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        "[${issue.severity}] ${issue.location}",
        fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.labelMedium,
      )
      Text("Gốc: \"${issue.original}\" → Sửa: \"${issue.suggested}\"", style = MaterialTheme.typography.bodySmall)
      Text(
        issue.reason,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun ContractReviewResultSection(review: ContractReviewResult) {
  val riskColor =
    when (review.overallRiskLevel) {
      "LOW" -> Color(0xFF1B8E3E)
      "MEDIUM" -> Color(0xFFD97706)
      else -> Color(0xFFDC2626)
    }

  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, riskColor.copy(alpha = 0.45f)),
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Gavel, contentDescription = null, tint = riskColor)
        Spacer(Modifier.width(8.dp))
        Column {
          Text(review.contractTitle, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
          Text(
            "Mức độ rủi ro tổng thể: ${review.overallRiskLevel}",
            fontWeight = FontWeight.SemiBold,
            color = riskColor,
            style = MaterialTheme.typography.labelMedium,
          )
        }
      }

      if (review.parties.isNotEmpty()) {
        Text(
          "Các bên tham gia: ${review.parties.joinToString(" • ")}",
          style = MaterialTheme.typography.bodySmall,
          fontWeight = FontWeight.Medium,
        )
      }

      Text(review.executiveSummary, style = MaterialTheme.typography.bodyMedium)

      if (review.riskAlerts.isNotEmpty()) {
        HorizontalDivider()
        Text(
          "Cảnh báo điều khoản bất lợi (${review.riskAlerts.size})",
          fontWeight = FontWeight.Bold,
          color = Color(0xFFDC2626),
        )
        review.riskAlerts.forEach { alert -> ContractRiskAlertCard(alert) }
      }

      if (review.keyClauses.isNotEmpty()) {
        HorizontalDivider()
        Text("Tóm tắt điều khoản chính (${review.keyClauses.size})", fontWeight = FontWeight.Bold)
        review.keyClauses.forEach { clause ->
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
          ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                "[${clause.sectionRef}] ${clause.title}",
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyMedium,
              )
              Text(clause.summary, style = MaterialTheme.typography.bodySmall)
            }
          }
        }
      }

      if (review.negotiationTips.isNotEmpty()) {
        HorizontalDivider()
        Text("Gợi ý thương lượng trước khi ký", fontWeight = FontWeight.Bold)
        review.negotiationTips.forEach { tip ->
          Text("• $tip", style = MaterialTheme.typography.bodySmall)
        }
      }
    }
  }
}

@Composable
private fun ContractRiskAlertCard(alert: ContractRiskAlert) {
  val color =
    when (alert.severity) {
      "HIGH" -> Color(0xFFDC2626)
      "MEDIUM" -> Color(0xFFD97706)
      else -> Color(0xFF2563EB)
    }

  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(12.dp),
    color = color.copy(alpha = 0.08f),
    border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(
        "[${alert.severity}] ${alert.category}",
        fontWeight = FontWeight.Bold,
        color = color,
        style = MaterialTheme.typography.bodyMedium,
      )
      if (alert.clauseQuote.isNotBlank()) {
        Text(
          "\"${alert.clauseQuote}\"",
          style = MaterialTheme.typography.bodySmall,
          fontStyle = FontStyle.Italic,
        )
      }
      Text("Rủi ro: ${alert.riskExplanation}", style = MaterialTheme.typography.bodySmall)
      Text(
        "Đề xuất sửa: ${alert.suggestedRevision}",
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Medium,
        color = Color(0xFF1B8E3E),
      )
    }
  }
}

@Composable
private fun BilingualTranslationResultSection(
  translation: BilingualTranslationResult,
  editableFullText: String,
  onEditableTextChange: (String) -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Translate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Column {
          Text(translation.documentTitle, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
          Text(
            "${translation.detectedSourceLanguage} → ${translation.targetLanguage}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      if (translation.summary.isNotBlank()) {
        Text(translation.summary, style = MaterialTheme.typography.bodySmall)
      }

      if (translation.segments.isNotEmpty()) {
        Text("Đối chiếu song ngữ (${translation.segments.size} đoạn)", fontWeight = FontWeight.Bold)
        translation.segments.forEach { seg -> BilingualSegmentCard(seg) }
      }

      HorizontalDivider()
      OutlinedTextField(
        value = editableFullText,
        onValueChange = onEditableTextChange,
        modifier = Modifier.fillMaxWidth().height(220.dp),
        label = { Text("Toàn văn bản dịch (có thể chỉnh sửa trước khi xuất Word/PDF)") },
      )
    }
  }
}

@Composable
private fun BilingualSegmentCard(segment: BilingualSegment) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      if (segment.section.isNotBlank()) {
        Text(
          segment.section,
          fontWeight = FontWeight.Bold,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
        )
      }
      Text(
        "Gốc: ${segment.sourceText}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      HorizontalDivider()
      Text(
        "Dịch: ${segment.translatedText}",
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
      )
      if (segment.terminologyNotes.isNotBlank()) {
        Text(
          "Ghi chú thuật ngữ: ${segment.terminologyNotes}",
          style = MaterialTheme.typography.labelSmall,
          fontStyle = FontStyle.Italic,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PdfSaveOptionsDialog(
  format: ExportFormat = ExportFormat.PDF,
  totalPages: Int,
  currentPageIndex: Int,
  onDismiss: () -> Unit,
  onConfirmSave: (selectedIndices: List<Int>, customFileName: String?) -> Unit,
) {
  val formatLabel = if (format == ExportFormat.WORD) "Word (.docx)" else "PDF"
  var selectedSet by remember(totalPages) { mutableStateOf((0 until totalPages).toSet()) }
  var rangeInput by remember(totalPages) { mutableStateOf("1-$totalPages") }
  var customName by remember { mutableStateOf("") }

  fun syncSelection(newSet: Set<Int>) {
    val clean = newSet.filter { it in 0 until totalPages }.toSortedSet()
    selectedSet = clean
    rangeInput = com.scanai.app.export.DocumentExporter.formatPageSelectionSummary(clean.toList())
  }

  val sortedSelected = selectedSet.toList().sorted()
  val summaryText =
    if (sortedSelected.isEmpty()) "Chưa chọn trang nào"
    else com.scanai.app.export.DocumentExporter.formatPageSelectionSummary(sortedSelected)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Tùy chọn lưu $formatLabel", fontWeight = FontWeight.Bold)
        Text(
          text = "Đã chọn ${sortedSelected.size} / $totalPages trang ($summaryText)",
          style = MaterialTheme.typography.bodySmall,
          color = Color(0xFF64748B),
        )
      }
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        // Quick 1-tap presets
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          FilterChip(
            selected = sortedSelected.size == totalPages,
            onClick = { syncSelection((0 until totalPages).toSet()) },
            label = { Text("Tất cả ($totalPages)", style = MaterialTheme.typography.labelSmall) },
          )
          FilterChip(
            selected = sortedSelected.size == 1 && sortedSelected[0] == currentPageIndex,
            onClick = { syncSelection(setOf(currentPageIndex.coerceIn(0, totalPages - 1))) },
            label = {
              Text(
                "Trang hiện tại (${currentPageIndex + 1})",
                style = MaterialTheme.typography.labelSmall,
              )
            },
          )
          FilterChip(
            selected = sortedSelected.isEmpty(),
            onClick = { syncSelection(emptySet()) },
            label = { Text("Bỏ chọn", style = MaterialTheme.typography.labelSmall) },
          )
        }

        // Visual tappable page number chips
        Text(
          text = "Chạm số trang để bật/tắt:",
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.SemiBold,
        )
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          for (i in 0 until totalPages) {
            val isSelected = i in selectedSet
            Surface(
              modifier =
                Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                  val next = if (isSelected) selectedSet - i else selectedSet + i
                  syncSelection(next)
                },
              shape = RoundedCornerShape(10.dp),
              color = if (isSelected) Color(0xFF2563EB) else Color(0xFF1E293B),
              border =
                BorderStroke(
                  1.dp,
                  if (isSelected) Color(0xFF60A5FA) else Color(0xFF475569),
                ),
            ) {
              Text(
                text = "Trang ${i + 1}",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) Color.White else Color(0xFFCBD5E1),
              )
            }
          }
        }

        // Range text field (supports 1-2, 1_2, 1, 3-4)
        OutlinedTextField(
          value = rangeInput,
          onValueChange = { text ->
            rangeInput = text
            val parsed =
              com.scanai.app.export.DocumentExporter.parsePageSelectionSpec(text, totalPages)
            selectedSet = parsed.toSet()
          },
          label = { Text("Chọn nhanh theo khoảng (VD: 1-2, 1_2, 1,3-4)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )

        // Optional custom file name
        OutlinedTextField(
          value = customName,
          onValueChange = { customName = it },
          label = { Text("Tên file $formatLabel (tùy chọn)") },
          placeholder = {
            Text(
              if (sortedSelected.size < totalPages && sortedSelected.isNotEmpty()) {
                "ScanAI_p${summaryText.replace(", ", "_")}"
              } else {
                "ScanAI_..."
              }
            )
          },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirmSave(sortedSelected, customName.trim().ifBlank { null }) },
        enabled = sortedSelected.isNotEmpty(),
      ) {
        Text("Lưu ${if (format == ExportFormat.WORD) "Word" else "PDF"} (${sortedSelected.size} trang)")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Hủy") }
    },
  )
}

@Composable
private fun BackendSettingsDialog(
  currentModel: String,
  currentUrl: String,
  currentToken: String,
  currentPersonalKey: String,
  isCheckingHealth: Boolean,
  healthResult: String?,
  otaSource: String,
  otaToken: String,
  autoCheckOta: Boolean,
  otaState: com.scanai.app.ota.OtaUpdateState,
  onCheckHealth: (String) -> Unit,
  onSaveOtaConfig: (String, String, Boolean) -> Unit,
  onCheckOtaNow: (String, String) -> Unit,
  onDownloadOta: (com.scanai.app.ota.OtaReleaseInfo) -> Unit,
  onCancelOtaDownload: (com.scanai.app.ota.OtaReleaseInfo) -> Unit,
  onOpenOtaInBrowser: (com.scanai.app.ota.OtaReleaseInfo) -> Unit,
  onInstallOtaApk: (File) -> Unit,
  onClearAllLocalData: () -> Unit,
  onDismiss: () -> Unit,
  onSave: (String, String, String, String) -> Unit,
) {
  val context = LocalContext.current
  var showConfirmClearData by remember { mutableStateOf(false) }
  var selectedModel by remember { mutableStateOf(currentModel) }
  var apiKeyInput by remember { mutableStateOf(currentPersonalKey) }
  var proxyUrlInput by remember {
    mutableStateOf(
      if (currentUrl == com.scanai.app.BuildConfig.GEMINI_PROXY_URL) "" else currentUrl
    )
  }
  var proxyTokenInput by remember {
    mutableStateOf(
      if (currentToken == com.scanai.app.BuildConfig.GEMINI_PROXY_TOKEN) "" else currentToken
    )
  }
  var showAdvancedProxy by remember { mutableStateOf(false) }
  var showApiKey by remember { mutableStateOf(false) }

  val isUsingProxy = apiKeyInput.isBlank()
  val tealPrimary = Color(0xFF0E6E6E)
  val tealBg = Color(0xFFE6F4F4)
  val chipSelectedBg = Color(0xFFDFE8FF)
  val chipSelectedText = Color(0xFF1D4ED8)

  Dialog(onDismissRequest = onDismiss) {
    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(22.dp),
      color = Color.White,
      border = BorderStroke(1.dp, Color(0xFFCBD5E1)),
    ) {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        // Header matching Hiểu Đơn "Tích hợp AI Gemini" card
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Box(
              modifier =
                Modifier.size(44.dp)
                  .clip(RoundedCornerShape(12.dp))
                  .background(tealBg),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = tealPrimary,
                modifier = Modifier.size(22.dp),
              )
            }
            Spacer(Modifier.width(12.dp))
            Column {
              Text(
                text = "Tích hợp AI Gemini",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF0F172A),
              )
              Text(
                text =
                  if (isUsingProxy) "Máy chủ AI tích hợp sẵn • $selectedModel"
                  else "Khóa API cá nhân • $selectedModel",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF15803D),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
          TextButton(onClick = onDismiss) { Text("Đóng", color = Color(0xFF64748B)) }
        }

        if (isUsingProxy) {
          Surface(
            color = Color(0xFFECFDF5),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = "✅ Đang kết nối máy chủ AI Cloudflare Proxy (không lộ khóa API, mọi người tải app là dùng ngay).",
              color = Color(0xFF15803D),
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.padding(10.dp),
            )
          }
        }

        Text(
          text = "Chọn model Gemini (mặc định gemini-3.5-flash-lite phản hồi nhanh ~1–3 giây)",
          style = MaterialTheme.typography.bodySmall,
          color = Color(0xFF475569),
        )

        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          com.scanai.app.data.remote.ScanAiApiClient.SUPPORTED_MODELS.forEach { model ->
            val selected = selectedModel == model
            Surface(
              modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { selectedModel = model },
              shape = RoundedCornerShape(10.dp),
              color = if (selected) chipSelectedBg else Color.White,
              border =
                BorderStroke(
                  1.dp,
                  if (selected) Color(0xFF93C5FD) else Color(0xFFE2E8F0),
                ),
            ) {
              Text(
                text = model,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) chipSelectedText else Color(0xFF334155),
              )
            }
          }
        }

        TextButton(
          onClick = { showAdvancedProxy = !showAdvancedProxy },
          contentPadding = PaddingValues(0.dp),
        ) {
          Text(
            text =
              if (showAdvancedProxy) "Ẩn cấu hình nâng cao ▲"
              else "Dùng API Key / Proxy riêng (tuỳ chọn) ▼",
            color = tealPrimary,
            fontWeight = FontWeight.SemiBold,
          )
        }

        AnimatedVisibility(visible = showAdvancedProxy) {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = apiKeyInput,
              onValueChange = { apiKeyInput = it },
              label = { Text("Gemini API Key cá nhân (để trống = dùng Cloudflare)") },
              placeholder = { Text("AIzaSy...") },
              singleLine = true,
              visualTransformation =
                if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
              trailingIcon = {
                IconButton(onClick = { showApiKey = !showApiKey }) {
                  Icon(
                    if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = "Hiện/ẩn key",
                  )
                }
              },
              modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
              value = proxyUrlInput,
              onValueChange = { proxyUrlInput = it },
              label = { Text("Proxy URL riêng (để trống = mặc định Cloudflare)") },
              placeholder = { Text("https://scanai-gemini-proxy.<ten>.workers.dev") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
              value = proxyTokenInput,
              onValueChange = { proxyTokenInput = it },
              label = { Text("Proxy Token riêng (để trống = mặc định)") },
              singleLine = true,
              visualTransformation = PasswordVisualTransformation(),
              modifier = Modifier.fillMaxWidth(),
            )

            val urlToCheck =
              proxyUrlInput.trim().ifBlank { com.scanai.app.BuildConfig.GEMINI_PROXY_URL }
            OutlinedButton(
              onClick = { onCheckHealth(urlToCheck) },
              enabled = !isCheckingHealth && urlToCheck.isNotBlank(),
              modifier = Modifier.fillMaxWidth(),
              shape = RoundedCornerShape(10.dp),
            ) {
              if (isCheckingHealth) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Đang kiểm tra Cloudflare...")
              } else {
                Text("Kiểm tra kết nối Cloudflare (/health)")
              }
            }
            if (!healthResult.isNullOrBlank()) {
              Text(
                text = healthResult,
                style = MaterialTheme.typography.labelSmall,
                color =
                  if (healthResult.startsWith("Kết nối thành công")) Color(0xFF15803D)
                  else Color(0xFFDC2626),
                fontWeight = FontWeight.Medium,
              )
            }
          }
        }

        // Full-width pill CTA button matching Hiểu Đơn
        Button(
          onClick = {
            onSave(
              selectedModel,
              proxyUrlInput.trim().ifBlank { com.scanai.app.BuildConfig.GEMINI_PROXY_URL },
              proxyTokenInput.trim().ifBlank { com.scanai.app.BuildConfig.GEMINI_PROXY_TOKEN },
              apiKeyInput.trim(),
            )
          },
          modifier = Modifier.fillMaxWidth().height(50.dp),
          shape = RoundedCornerShape(25.dp),
          colors = ButtonDefaults.buttonColors(containerColor = tealPrimary, contentColor = Color.White),
        ) {
          Text("Lưu cấu hình Gemini", fontWeight = FontWeight.SemiBold)
        }

        if (!com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
          HorizontalDivider(color = Color(0xFFE2E8F0))

          // OTA Updater Section (GitHub Releases — disabled on Google Play flavor)
          OtaSettingsSection(
            currentSource = otaSource,
            currentToken = otaToken,
            autoCheck = autoCheckOta,
            otaState = otaState,
            onSaveOtaConfig = onSaveOtaConfig,
            onCheckNow = onCheckOtaNow,
            onDownloadRelease = onDownloadOta,
            onCancelDownload = onCancelOtaDownload,
            onOpenInBrowser = onOpenOtaInBrowser,
            onInstallApk = onInstallOtaApk,
          )
        }

        HorizontalDivider(color = Color(0xFFE2E8F0))

        // Privacy Policy, AI Disclaimer & Local Data Control (Google Play compliance)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Quyền riêng tư & An toàn AI",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF0F172A),
          )
          Text(
            text =
              "Kết quả từ các tính năng AI (Soi hợp đồng, Kiểm tra phép tính, Dịch thuật, Biên bản họp, Hỏi đáp) chỉ mang tính tham khảo, không thay thế tư vấn pháp lý hay chuyên môn.",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF475569),
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
              onClick = {
                runCatching {
                  val intent =
                    android.content.Intent(
                      android.content.Intent.ACTION_VIEW,
                      android.net.Uri.parse(com.scanai.app.BuildConfig.PRIVACY_POLICY_URL),
                    )
                  context.startActivity(intent)
                }
              },
              modifier = Modifier.weight(1f),
              shape = RoundedCornerShape(12.dp),
            ) {
              Text("Chính sách riêng tư", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
              onClick = { showConfirmClearData = true },
              modifier = Modifier.weight(1f),
              shape = RoundedCornerShape(12.dp),
              colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFDC2626)),
            ) {
              Text("Xóa dữ liệu máy", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
    }
  }

  if (showConfirmClearData) {
    AlertDialog(
      onDismissRequest = { showConfirmClearData = false },
      title = { Text("Xóa toàn bộ dữ liệu trên máy?", fontWeight = FontWeight.Bold) },
      text = {
        Text("Toàn bộ ảnh scan tạm và lịch sử trò chuyện AI đã lưu cục bộ sẽ bị xóa khỏi thiết bị.")
      },
      confirmButton = {
        Button(
          onClick = {
            showConfirmClearData = false
            onClearAllLocalData()
          },
          colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
        ) {
          Text("Xóa tất cả")
        }
      },
      dismissButton = {
        TextButton(onClick = { showConfirmClearData = false }) { Text("Hủy") }
      },
    )
  }
}
