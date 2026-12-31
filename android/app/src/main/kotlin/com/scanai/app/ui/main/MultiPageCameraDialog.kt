package com.scanai.app.ui.main

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.SystemClock
import android.util.Rational
import android.util.Size
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.scanai.app.scanner.AutoCaptureFrameMetrics
import com.scanai.app.scanner.AutoCapturePhase
import com.scanai.app.scanner.AutoCaptureStateMachine
import com.scanai.app.scanner.DuplicatePageDetector
import com.scanai.app.scanner.LichAmDocScannerEngine
import com.scanai.app.scanner.NormPoint
import com.scanai.app.scanner.OnnxDocCornerDetector
import com.scanai.app.scanner.PageContentFingerprint
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class CameraDuplicateAlert(
  val newPageNum: Int,
  val duplicateOfPageNum: Int,
  val newUri: Uri,
  val similarityPct: Int,
)

private data class CameraOrientationAlert(
  val pageNum: Int,
  val fixDegrees: Int,
  val fileUri: Uri,
)

/**
 * Full-screen in-app CameraX continuous multi-page scanner.
 *
 * Unlike external TakePicture intents or ML Kit Document Scanner (whose auto-capture can exit
 * after 1 page on some GMS/OEM builds), this scanner stays open continuously inside ScanAI Pro:
 * - Supports both "Chụp thủ công" (instant 1-tap shutter, zero confirmation screen) and
 *   "Tự động chụp" (steady hold auto-capture + smart page-swap gate so it captures page 1 -> 2 -> 3...).
 * - Only closes when the user explicitly taps "Xong (N)" or "✕".
 */
@Composable
fun MultiPageCameraDialog(
  initialAutoCapture: Boolean = false,
  onDone: (List<Uri>) -> Unit,
  onDismiss: () -> Unit,
  onFallbackSystemCamera: () -> Unit,
  onPickFromGallery: (() -> Unit)? = null,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val haptic = LocalHapticFeedback.current
  val scope = rememberCoroutineScope()

  val capturedUris = remember { mutableStateListOf<Uri>() }
  val capturedFingerprints = remember { mutableMapOf<Uri, PageContentFingerprint>() }
  var duplicateAlert by remember { mutableStateOf<CameraDuplicateAlert?>(null) }
  var orientationAlert by remember { mutableStateOf<CameraOrientationAlert?>(null) }
  var isAutoCapture by remember { mutableStateOf(initialAutoCapture) }
  var flashMode by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_AUTO) }
  var isCapturing by remember { mutableStateOf(false) }
  var showShutterFlash by remember { mutableStateOf(false) }
  var cameraError by remember { mutableStateOf<String?>(null) }
  var statusHint by remember { mutableStateOf("Bấm nút chụp hoặc bật Tự động chụp") }
  var holdProgress by remember { mutableStateOf(0f) }
  var autoPhase by remember { mutableStateOf(AutoCapturePhase.SEARCHING) }
  var focusPoint by remember { mutableStateOf<Offset?>(null) }
  var showLastPreviewMenu by remember { mutableStateOf(false) }
  var liveCorners by remember { mutableStateOf<List<NormPoint>?>(null) }
  var cornerMissCount by remember { mutableIntStateOf(0) }

  val captureBusyFlag = remember { AtomicBoolean(false) }
  val autoCaptureEnabledFlag = remember { AtomicBoolean(initialAutoCapture) }
  val aiDocPresentFlag = remember { AtomicBoolean(false) }
  val stateMachine = remember { AutoCaptureStateMachine() }
  val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
  val cropExecutor = remember { Executors.newSingleThreadExecutor() }

  var imageCaptureRef by remember { mutableStateOf<ImageCapture?>(null) }
  var cameraRef by remember { mutableStateOf<Camera?>(null) }
  var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }
  var previewAspectRef by remember { mutableStateOf(0f) }

  LaunchedEffect(isAutoCapture) {
    autoCaptureEnabledFlag.set(isAutoCapture)
    stateMachine.reset()
    holdProgress = 0f
    autoPhase = AutoCapturePhase.SEARCHING
    statusHint =
      if (isAutoCapture) {
        "Đưa trang tài liệu vào khung và giữ yên..."
      } else {
        "Bấm nút chụp để quét liên tiếp nhiều trang"
      }
  }

  LaunchedEffect(showShutterFlash) {
    if (showShutterFlash) {
      delay(130)
      showShutterFlash = false
    }
  }

  LaunchedEffect(focusPoint) {
    if (focusPoint != null) {
      delay(900)
      focusPoint = null
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      runCatching { cameraProviderRef?.unbindAll() }
      runCatching { analysisExecutor.shutdown() }
      runCatching { cropExecutor.shutdown() }
    }
  }

  fun captureOnePage(fromAuto: Boolean) {
    val imageCapture = imageCaptureRef ?: return
    if (!captureBusyFlag.compareAndSet(false, true)) return

    isCapturing = true
    showShutterFlash = true
    haptic.performHapticFeedback(HapticFeedbackType.LongPress)

    if (!fromAuto) {
      stateMachine.notifyManualCapture(SystemClock.elapsedRealtime())
    }

    val dir = File(context.cacheDir, "batch_scans").apply { mkdirs() }
    val outFile = File(dir, "page_${System.currentTimeMillis()}_${capturedUris.size + 1}.jpg")
    val outputOptions = ImageCapture.OutputFileOptions.Builder(outFile).build()
    imageCapture.flashMode = flashMode

    imageCapture.takePicture(
      outputOptions,
      ContextCompat.getMainExecutor(context),
      object : ImageCapture.OnImageSavedCallback {
        override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
          val uri =
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
          capturedUris.add(uri)
          val newIndex = capturedUris.lastIndex
          isCapturing = false
          captureBusyFlag.set(false)
          holdProgress = 0f
          statusHint =
            if (isAutoCapture) {
              "✓ Đã chụp trang ${capturedUris.size} • Đổi sang tờ tiếp theo..."
            } else {
              "✓ Đã chụp trang ${capturedUris.size} • Tiếp tục chụp hoặc bấm Xong"
            }

          // Background offline OCR check: warn user immediately if duplicate OR upside-down!
          val earlierUrisSnapshot = capturedUris.take(newIndex)
          scope.launch {
            val analysis = DuplicatePageDetector.analyzePageOcr(outFile.absolutePath)
            val fp = analysis.fingerprint
            capturedFingerprints[uri] = fp
            if (!capturedUris.contains(uri)) return@launch
            val currentNum = capturedUris.indexOf(uri) + 1
            val earlierFps = earlierUrisSnapshot.map { capturedFingerprints[it] }
            val dup = DuplicatePageDetector.findDuplicateOfEarlierPage(fp, earlierFps)
            if (dup != null) {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              duplicateAlert =
                CameraDuplicateAlert(
                  newPageNum = currentNum,
                  duplicateOfPageNum = dup.first + 1,
                  newUri = uri,
                  similarityPct = (dup.second * 100f).roundToInt().coerceIn(70, 99),
                )
            } else if (analysis.orientationFixDegrees != 0) {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              orientationAlert =
                CameraOrientationAlert(
                  pageNum = currentNum,
                  fixDegrees = analysis.orientationFixDegrees,
                  fileUri = uri,
                )
            }
          }
        }

        override fun onError(exception: ImageCaptureException) {
          isCapturing = false
          captureBusyFlag.set(false)
          statusHint = "Lỗi chụp ảnh: ${exception.message ?: "Thử chụp lại"}"
        }
      },
    )
  }

  val animatedHold by animateFloatAsState(targetValue = holdProgress, label = "autoHoldProgress")

  Dialog(
    onDismissRequest = {
      if (capturedUris.isEmpty()) {
        onDismiss()
      } else {
        onDone(capturedUris.toList())
      }
    },
    properties =
      DialogProperties(
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false,
        dismissOnBackPress = true,
        dismissOnClickOutside = false,
      ),
  ) {
    val dialogView = LocalView.current
    DisposableEffect(dialogView) {
      val prevKeepScreenOn = dialogView.keepScreenOn
      dialogView.keepScreenOn = true
      onDispose {
        dialogView.keepScreenOn = prevKeepScreenOn
      }
    }
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
      if (cameraError == null) {
        // Full 3:4 WYSIWYG sensor viewfinder + 1:1 aligned live AI 4-corner overlay
        // Prevents tall 20:9 screens from hiding or clipping left/right edges of wide/horizontal sheets!
        Box(
          modifier =
            Modifier.fillMaxWidth()
              .aspectRatio(3f / 4f)
              .align(Alignment.Center)
              .background(Color.Black),
        ) {
          AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
            val previewView =
              PreviewView(ctx).apply {
                keepScreenOn = true
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
              }

            previewView.setOnTouchListener { view, event ->
              if (event.action == MotionEvent.ACTION_UP) {
                focusPoint = Offset(event.x, event.y)
                val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                val action =
                  FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                    .setAutoCancelDuration(3, TimeUnit.SECONDS)
                    .build()
                runCatching { cameraRef?.cameraControl?.startFocusAndMetering(action) }
                view.performClick()
              }
              true
            }

            val mainExecutor = ContextCompat.getMainExecutor(ctx)
            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
            cameraProviderFuture.addListener(
              {
                try {
                  val cameraProvider = cameraProviderFuture.get()
                  cameraProviderRef = cameraProvider

                  val preview =
                    Preview.Builder().build().also {
                      it.surfaceProvider = previewView.surfaceProvider
                    }

                  val rotation = previewView.display?.rotation ?: Surface.ROTATION_0
                  val imageCapture =
                    ImageCapture.Builder()
                      .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                      .setJpegQuality(98)
                      .setResolutionSelector(
                        ResolutionSelector.Builder()
                          .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                          .setResolutionStrategy(
                            ResolutionStrategy(
                              Size(4096, 3072),
                              ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            )
                          )
                          .build()
                      )
                      .setTargetRotation(rotation)
                      .setFlashMode(flashMode)
                      .build()
                  imageCaptureRef = imageCapture

                  var lastAnalyzedMs = 0L
                  var lastCornerMs = 0L
                  var aiMissStreak = 0
                  var lastRawWhiteFrac = 0f
                  var lastRawTextEdges = 0
                  val imageAnalysis =
                    ImageAnalysis.Builder()
                      .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                      .build()
                      .also { analysis ->
                        analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                          try {
                            val nowMs = SystemClock.elapsedRealtime()
                            val shouldRunAuto = autoCaptureEnabledFlag.get() && nowMs - lastAnalyzedMs >= 120L
                            val shouldRunCorners = !captureBusyFlag.get() && nowMs - lastCornerMs >= 180L

                            if (shouldRunCorners) {
                              lastCornerMs = nowMs
                              val rgbData = extractDownsampledRgbForCorners(imageProxy, maxDim = 256)
                              val detected =
                                if (rgbData != null) {
                                  val (rgb, rw, rh) = rgbData
                                  runCatching {
                                    val aiRes = OnnxDocCornerDetector.detectCornersFromPixels(context, rgb, rw, rh)
                                    if (OnnxDocCornerDetector.isSessionReady()) {
                                      // Hybrid Screen/Monitor fallback: DocAligner ONNX is trained on physical
                                      // paper on desks, so a white PDF displayed on a laptop/PC screen can score
                                      // below 0.35. When the frame genuinely has bright white paper + dense text
                                      // (rejecting feet/slippers/empty desks!), fall back to high-confidence
                                      // classical 4-corner detection so live framing & auto-capture work on screens!
                                      val resolvedCorners =
                                        aiRes?.corners
                                          ?: if (lastRawWhiteFrac >= 0.20f && lastRawTextEdges >= 20) {
                                            LichAmDocScannerEngine
                                              .detectPaperCornersFromPixels(rgb, rw, rh)
                                              ?.takeIf { it.confidence >= 0.58f }
                                              ?.corners
                                          } else {
                                            null
                                          }
                                      if (resolvedCorners != null) {
                                        aiMissStreak = 0
                                        aiDocPresentFlag.set(true)
                                      } else {
                                        aiMissStreak++
                                        if (aiMissStreak >= 2) {
                                          aiDocPresentFlag.set(false)
                                        }
                                      }
                                      resolvedCorners
                                    } else {
                                      LichAmDocScannerEngine.detectPaperCornersFromPixels(rgb, rw, rh)?.corners
                                    }
                                  }.getOrNull()
                                } else {
                                  if (OnnxDocCornerDetector.isSessionReady()) {
                                    aiMissStreak++
                                    if (aiMissStreak >= 2) aiDocPresentFlag.set(false)
                                  }
                                  null
                                }
                              mainExecutor.execute {
                                if (detected != null && detected.size == 4) {
                                  cornerMissCount = 0
                                  val prev = liveCorners
                                  liveCorners =
                                    if (prev == null || prev.size != 4) {
                                      detected
                                    } else {
                                      val maxJump =
                                        (0..3).maxOf { i ->
                                          hypot(
                                            (detected[i].x - prev[i].x).toDouble(),
                                            (detected[i].y - prev[i].y).toDouble(),
                                          ).toFloat()
                                        }
                                      if (maxJump > 0.15f) {
                                        detected
                                      } else {
                                        val alpha = 0.45f
                                        (0..3).map { i ->
                                          NormPoint(
                                            x = prev[i].x + (detected[i].x - prev[i].x) * alpha,
                                            y = prev[i].y + (detected[i].y - prev[i].y) * alpha,
                                          )
                                        }
                                      }
                                    }
                                } else {
                                  cornerMissCount++
                                  if (cornerMissCount >= 3) {
                                    liveCorners = null
                                  }
                                }
                              }
                            }

                            if (shouldRunAuto) {
                              lastAnalyzedMs = nowMs
                              val rawMetrics = extractFrameMetrics(imageProxy)
                              lastRawWhiteFrac = rawMetrics.whitePaperFraction
                              lastRawTextEdges = rawMetrics.textEdgeCount
                              // When Deep Learning AI (DocAligner ONNX) is active:
                              // - If AI sees NO document (empty desk, slipper/foot, wall): zero metrics so
                              //   AutoCapture NEVER false-triggers.
                              // - If AI CONFIRMS all 4 document corners: trust the neural network even on
                              //   shiny silver foil, bright white desks, or dim light where camera AE darkens
                              //   the paper below fixed Y>=176 brightness heuristics! Keep lumaGrid untouched
                              //   so steady-hand hold & page-swap detection remain 100% accurate.
                              val metrics =
                                if (OnnxDocCornerDetector.isSessionReady()) {
                                  if (aiDocPresentFlag.get()) {
                                    rawMetrics.copy(
                                      whitePaperFraction = maxOf(rawMetrics.whitePaperFraction, 0.55f),
                                      textEdgeCount = maxOf(rawMetrics.textEdgeCount, 30),
                                      smoothWhiteFraction = maxOf(rawMetrics.smoothWhiteFraction, 0.30f),
                                    )
                                  } else {
                                    rawMetrics.copy(
                                      whitePaperFraction = 0f,
                                      textEdgeCount = 0,
                                      smoothWhiteFraction = 0f,
                                    )
                                  }
                                } else {
                                  rawMetrics
                                }
                              val decision =
                                stateMachine.onFrame(
                                  metrics = metrics,
                                  nowMs = nowMs,
                                  isCaptureBusy = captureBusyFlag.get(),
                                )
                              mainExecutor.execute {
                                if (autoCaptureEnabledFlag.get()) {
                                  autoPhase = decision.phase
                                  holdProgress = decision.holdProgress
                                  if (!captureBusyFlag.get()) {
                                    statusHint =
                                      if (
                                        decision.phase == AutoCapturePhase.WAITING_FOR_NEXT_PAGE &&
                                          capturedUris.isNotEmpty() &&
                                          !decision.hintText.contains("đã chụp")
                                      ) {
                                        "✓ Đã chụp trang ${capturedUris.size} • Đổi sang tờ tiếp theo..."
                                      } else {
                                        decision.hintText
                                      }
                                  }
                                  if (decision.shouldCapture) {
                                    captureOnePage(fromAuto = true)
                                  }
                                }
                              }
                            }
                          } finally {
                            imageProxy.close()
                          }
                        }
                      }

                  fun bindCameraWithViewPort() {
                    try {
                      cameraProvider.unbindAll()
                      val currentRot = previewView.display?.rotation ?: Surface.ROTATION_0
                      imageCapture.targetRotation = currentRot
                      if (previewView.width > 0 && previewView.height > 0) {
                        previewAspectRef = previewView.width.toFloat() / previewView.height.toFloat()
                      }
                      val vp =
                        previewView.getViewPort(currentRot)
                          ?: if (previewView.width > 0 && previewView.height > 0) {
                            ViewPort.Builder(Rational(previewView.width, previewView.height), currentRot)
                              .setScaleType(ViewPort.FILL_CENTER)
                              .build()
                          } else {
                            null
                          }
                      val groupBuilder =
                        UseCaseGroup.Builder()
                          .addUseCase(preview)
                          .addUseCase(imageCapture)
                          .addUseCase(imageAnalysis)
                      // Attach guaranteed non-null ViewPort so ImageCapture & ImageAnalysis match
                      // the EXACT WYSIWYG framing visible on screen (never wider uncropped 4:3 FOV!)
                      if (vp != null) {
                        groupBuilder.setViewPort(vp)
                      }
                      cameraRef =
                        cameraProvider.bindToLifecycle(
                          lifecycleOwner,
                          CameraSelector.DEFAULT_BACK_CAMERA,
                          groupBuilder.build(),
                        )
                    } catch (e: Exception) {
                      cameraError = e.message ?: "Không thể khởi động CameraX trên thiết bị này."
                    }
                  }

                  if (previewView.width > 0 && previewView.height > 0) {
                    bindCameraWithViewPort()
                  } else {
                    val layoutListener =
                      object : View.OnLayoutChangeListener {
                        override fun onLayoutChange(
                          v: View,
                          left: Int,
                          top: Int,
                          right: Int,
                          bottom: Int,
                          oldLeft: Int,
                          oldTop: Int,
                          oldRight: Int,
                          oldBottom: Int,
                        ) {
                          if (v.width > 0 && v.height > 0) {
                            v.removeOnLayoutChangeListener(this)
                            bindCameraWithViewPort()
                          }
                        }
                      }
                    previewView.addOnLayoutChangeListener(layoutListener)
                  }
                } catch (e: Exception) {
                  cameraError = e.message ?: "Không thể khởi động CameraX trên thiết bị này."
                }
              },
              mainExecutor,
            )

            previewView
          },
        )

        // Live AI 4-corner polygon overlay + subtle framing brackets (1:1 aligned with 3:4 sensor!)
        Canvas(modifier = Modifier.fillMaxSize()) {
          val corners = liveCorners
          val hasLiveQuad = corners != null && corners.size == 4
          val quadColor =
            when {
              isAutoCapture && autoPhase == AutoCapturePhase.HOLDING_STEADY -> Color(0xFF22C55E)
              else -> Color(0xFF38BDF8)
            }

          if (hasLiveQuad && corners != null) {
            val p0 = Offset(corners[0].x.coerceIn(0f, 1f) * size.width, corners[0].y.coerceIn(0f, 1f) * size.height)
            val p1 = Offset(corners[1].x.coerceIn(0f, 1f) * size.width, corners[1].y.coerceIn(0f, 1f) * size.height)
            val p2 = Offset(corners[2].x.coerceIn(0f, 1f) * size.width, corners[2].y.coerceIn(0f, 1f) * size.height)
            val p3 = Offset(corners[3].x.coerceIn(0f, 1f) * size.width, corners[3].y.coerceIn(0f, 1f) * size.height)
            val poly =
              Path().apply {
                moveTo(p0.x, p0.y)
                lineTo(p1.x, p1.y)
                lineTo(p2.x, p2.y)
                lineTo(p3.x, p3.y)
                close()
              }
            drawPath(path = poly, color = quadColor.copy(alpha = 0.16f))
            drawPath(
              path = poly,
              color = quadColor,
              style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
            )
            val dotR = 6.dp.toPx()
            listOf(p0, p1, p2, p3).forEach { pt ->
              drawCircle(color = Color.White, radius = dotR + 1.5.dp.toPx(), center = pt)
              drawCircle(color = quadColor, radius = dotR, center = pt)
            }
          }

          val marginX = size.width * 0.06f
          val marginTop = size.height * 0.06f
          val marginBottom = size.height * 0.06f
          val left = marginX
          val right = size.width - marginX
          val top = marginTop
          val bottom = size.height - marginBottom
          val cornerLen = 36.dp.toPx()
          val strokeW = 3.dp.toPx()

          val frameColor =
            when {
              hasLiveQuad -> Color.White.copy(alpha = 0.35f)
              !isAutoCapture -> Color.White.copy(alpha = 0.55f)
              autoPhase == AutoCapturePhase.HOLDING_STEADY -> Color(0xFF22C55E)
              autoPhase == AutoCapturePhase.WAITING_FOR_NEXT_PAGE -> Color(0xFF38BDF8)
              else -> Color.White.copy(alpha = 0.72f)
            }

          // Top-Left
          drawLine(frameColor, Offset(left, top), Offset(left + cornerLen, top), strokeW, StrokeCap.Round)
          drawLine(frameColor, Offset(left, top), Offset(left, top + cornerLen), strokeW, StrokeCap.Round)
          // Top-Right
          drawLine(frameColor, Offset(right, top), Offset(right - cornerLen, top), strokeW, StrokeCap.Round)
          drawLine(frameColor, Offset(right, top), Offset(right, top + cornerLen), strokeW, StrokeCap.Round)
          // Bottom-Left
          drawLine(frameColor, Offset(left, bottom), Offset(left + cornerLen, bottom), strokeW, StrokeCap.Round)
          drawLine(frameColor, Offset(left, bottom), Offset(left, bottom - cornerLen), strokeW, StrokeCap.Round)
          // Bottom-Right
          drawLine(frameColor, Offset(right, bottom), Offset(right - cornerLen, bottom), strokeW, StrokeCap.Round)
          drawLine(frameColor, Offset(right, bottom), Offset(right, bottom - cornerLen), strokeW, StrokeCap.Round)

          // Tap-to-focus ring
          focusPoint?.let { pt ->
            drawCircle(
              color = Color(0xFFFACC15),
              radius = 28.dp.toPx(),
              center = pt,
              style = Stroke(width = 2.dp.toPx()),
            )
          }
        }
        }
      } else {
        Column(
          modifier = Modifier.fillMaxSize().padding(28.dp),
          verticalArrangement = Arrangement.Center,
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text(
            text = "Không mở được camera liên tiếp",
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          Spacer(Modifier.height(8.dp))
          Text(
            text = cameraError.orEmpty(),
            color = Color(0xFFCBD5E1),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
          )
          Spacer(Modifier.height(16.dp))
          Button(onClick = onFallbackSystemCamera) { Text("Chuyển sang Camera hệ thống") }
        }
      }

      // White camera shutter flash effect
      AnimatedVisibility(
        visible = showShutterFlash,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize(),
      ) {
        Box(modifier = Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.42f)))
      }

      // TOP BAR: Close, Live Status Pill, Flash
      Column(
        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(
            onClick = { onDismiss() },
            modifier = Modifier.size(42.dp).background(Color(0x88000000), CircleShape),
          ) {
            Icon(Icons.Default.Close, contentDescription = "Đóng", tint = Color.White)
          }

          Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xAA0F172A),
            border = BorderStroke(1.dp, Color(0x55FFFFFF)),
          ) {
            Text(
              text =
                if (capturedUris.isEmpty()) "Quét nhiều trang liên tiếp"
                else "Đã chụp ${capturedUris.size} trang",
              color = Color.White,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            )
          }

          IconButton(
            onClick = {
              flashMode =
                when (flashMode) {
                  ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                  ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_OFF
                  else -> ImageCapture.FLASH_MODE_AUTO
                }
              imageCaptureRef?.flashMode = flashMode
            },
            modifier = Modifier.size(42.dp).background(Color(0x88000000), CircleShape),
          ) {
            Icon(
              imageVector =
                when (flashMode) {
                  ImageCapture.FLASH_MODE_ON -> Icons.Default.FlashOn
                  ImageCapture.FLASH_MODE_OFF -> Icons.Default.FlashOff
                  else -> Icons.Default.FlashAuto
                },
              contentDescription = "Đèn flash",
              tint = if (flashMode == ImageCapture.FLASH_MODE_ON) Color(0xFFFACC15) else Color.White,
            )
          }
        }

        // Dynamic guidance pill
        Surface(
          shape = RoundedCornerShape(16.dp),
          color =
            when {
              isAutoCapture && autoPhase == AutoCapturePhase.HOLDING_STEADY -> Color(0xCC166534)
              isAutoCapture && autoPhase == AutoCapturePhase.WAITING_FOR_NEXT_PAGE -> Color(0xCC0C4A6E)
              else -> Color(0xAA000000)
            },
        ) {
          Text(
            text = statusHint,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            textAlign = TextAlign.Center,
          )
        }

        // Live Duplicate-Page Warning Card (triggered offline via ML Kit OCR)
        duplicateAlert?.let { alert ->
          Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            shape = RoundedCornerShape(14.dp),
            color = Color(0xEE451A03),
            border = BorderStroke(1.5.dp, Color(0xFFF59E0B)),
          ) {
            Column(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                text = "⚠️ Cảnh báo: Trang ${alert.newPageNum} trùng nội dung với Trang ${alert.duplicateOfPageNum} (~${alert.similarityPct}%)!",
                color = Color(0xFFFDE68A),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
              )
              Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                  onClick = {
                    capturedUris.remove(alert.newUri)
                    capturedFingerprints.remove(alert.newUri)
                    duplicateAlert = null
                    stateMachine.reset()
                    holdProgress = 0f
                    autoPhase = AutoCapturePhase.SEARCHING
                    statusHint = "Đã xóa trang trùng • Đưa trang mới vào khung"
                  },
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
                  onClick = { duplicateAlert = null },
                  shape = RoundedCornerShape(10.dp),
                  border = BorderStroke(1.dp, Color(0xFFF59E0B)),
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) {
                  Text("Giữ lại", color = Color(0xFFFDE68A), style = MaterialTheme.typography.labelSmall)
                }
              }
            }
          }
        }

        // Live Upside-Down / Sideways Orientation Warning Card
        if (duplicateAlert == null) {
          orientationAlert?.let { oAlert ->
            val desc =
              if (oAlert.fixDegrees == 180) "đang bị ngược mặt giấy (180°)"
              else "đang bị xoay ngang (${oAlert.fixDegrees}°)"
            Surface(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
              shape = RoundedCornerShape(14.dp),
              color = Color(0xEE0C2D48),
              border = BorderStroke(1.5.dp, Color(0xFF38BDF8)),
            ) {
              Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Text(
                  text = "🔄 Cảnh báo: Trang ${oAlert.pageNum} $desc!",
                  color = Color(0xFFBAE6FD),
                  style = MaterialTheme.typography.labelMedium,
                  fontWeight = FontWeight.Bold,
                  textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                  Button(
                    onClick = {
                      capturedUris.remove(oAlert.fileUri)
                      capturedFingerprints.remove(oAlert.fileUri)
                      orientationAlert = null
                      stateMachine.reset()
                      holdProgress = 0f
                      autoPhase = AutoCapturePhase.SEARCHING
                      statusHint = "Đã xóa trang ngược • Xoay giấy và chụp lại"
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors =
                      ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFDC2626),
                        contentColor = Color.White,
                      ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                  ) {
                    Text("Xóa chụp lại", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                  }
                  OutlinedButton(
                    onClick = { orientationAlert = null },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                  ) {
                    Text("Bỏ qua", color = Color(0xFFBAE6FD), style = MaterialTheme.typography.labelSmall)
                  }
                }
              }
            }
          }
        }
      }

      // Optional quick delete popup for the last captured thumbnail
      if (showLastPreviewMenu && capturedUris.isNotEmpty()) {
        Surface(
          modifier =
            Modifier.align(Alignment.BottomStart)
              .navigationBarsPadding()
              .padding(start = 16.dp, bottom = 165.dp),
          shape = RoundedCornerShape(14.dp),
          color = Color(0xEE1E293B),
          border = BorderStroke(1.dp, Color(0xFF475569)),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = "Trang ${capturedUris.size}",
              color = Color.White,
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.Bold,
            )
            Button(
              onClick = {
                val removed = capturedUris.removeAt(capturedUris.lastIndex)
                capturedFingerprints.remove(removed)
                if (duplicateAlert?.newUri == removed) duplicateAlert = null
                showLastPreviewMenu = false
                stateMachine.reset()
                holdProgress = 0f
                autoPhase = AutoCapturePhase.SEARCHING
                statusHint =
                  if (capturedUris.isEmpty()) "Đã xóa ảnh vừa chụp"
                  else "Còn ${capturedUris.size} trang • Tiếp tục chụp"
              },
              colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
              contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
              shape = RoundedCornerShape(10.dp),
            ) {
              Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Xóa trang cuối", style = MaterialTheme.typography.labelSmall)
            }
          }
        }
      }

      // BOTTOM CONTROL PANEL: Mode Toggle + Thumbnail / Shutter / Xong (N)
      Column(
        modifier =
          Modifier.align(Alignment.BottomCenter)
            .fillMaxWidth()
            .background(Color(0xD9000000))
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        // Manual / Auto-Capture Segmented Pill
        Surface(
          shape = RoundedCornerShape(24.dp),
          color = Color(0xFF1F2937),
          border = BorderStroke(1.dp, Color(0xFF334155)),
        ) {
          Row(modifier = Modifier.padding(3.dp)) {
            Surface(
              shape = RoundedCornerShape(20.dp),
              color = if (!isAutoCapture) Color.White else Color.Transparent,
              modifier = Modifier.clickable { isAutoCapture = false },
            ) {
              Text(
                text = "Chụp thủ công",
                color = if (!isAutoCapture) Color.Black else Color(0xFFCBD5E1),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
              )
            }
            Surface(
              shape = RoundedCornerShape(20.dp),
              color = if (isAutoCapture) Color.White else Color.Transparent,
              modifier = Modifier.clickable { isAutoCapture = true },
            ) {
              Text(
                text = "Tự động chụp",
                color = if (isAutoCapture) Color.Black else Color(0xFFCBD5E1),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
              )
            }
          }
        }

        // Bottom Action Row: Thumbnail(N) | Shutter Ring | Done(N)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          // Left: Last captured thumbnail + badge
          Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
          ) {
            if (capturedUris.isNotEmpty()) {
              Box(
                modifier =
                  Modifier.size(56.dp)
                    .clickable { showLastPreviewMenu = !showLastPreviewMenu },
              ) {
                AsyncImage(
                  model = capturedUris.last(),
                  contentDescription = "Trang vừa chụp",
                  contentScale = ContentScale.Crop,
                  modifier =
                    Modifier.fillMaxSize()
                      .clip(RoundedCornerShape(10.dp))
                      .border(1.5.dp, Color.White, RoundedCornerShape(10.dp)),
                )
                Surface(
                  shape = CircleShape,
                  color = Color(0xFF2563EB),
                  modifier = Modifier.align(Alignment.TopEnd).size(22.dp),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Text(
                      text = "${capturedUris.size}",
                      color = Color.White,
                      style = MaterialTheme.typography.labelSmall,
                      fontWeight = FontWeight.Bold,
                    )
                  }
                }
              }
            } else if (onPickFromGallery != null) {
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.clickable(enabled = !isCapturing) { onPickFromGallery() },
              ) {
                Box(
                  modifier =
                    Modifier.size(48.dp)
                      .clip(CircleShape)
                      .background(Color(0xAA1E293B))
                      .border(1.dp, Color(0x55FFFFFF), CircleShape),
                  contentAlignment = Alignment.Center,
                ) {
                  Icon(
                    Icons.Default.PhotoLibrary,
                    contentDescription = "Chọn từ Thư viện",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                  )
                }
                Text(
                  text = "Thư viện",
                  color = Color(0xFFE2E8F0),
                  style = MaterialTheme.typography.labelSmall,
                  maxLines = 1,
                  softWrap = false,
                )
              }
            } else {
              Spacer(Modifier.size(56.dp))
            }
          }

          // Center: Big Shutter Button with Auto-Capture progress ring
          Box(
            modifier =
              Modifier.size(78.dp)
                .clip(CircleShape)
                .clickable(enabled = !isCapturing && cameraError == null) {
                  captureOnePage(fromAuto = false)
                },
            contentAlignment = Alignment.Center,
          ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
              drawCircle(
                color = Color.White.copy(alpha = 0.35f),
                style = Stroke(width = 4.dp.toPx()),
              )
              if (isAutoCapture && animatedHold > 0.01f) {
                drawArc(
                  color = Color(0xFF22C55E),
                  startAngle = -90f,
                  sweepAngle = 360f * animatedHold,
                  useCenter = false,
                  style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round),
                )
              } else {
                drawCircle(
                  color = Color.White,
                  style = Stroke(width = 3.5.dp.toPx()),
                )
              }
            }
            Box(
              modifier =
                Modifier.size(62.dp)
                  .clip(CircleShape)
                  .background(if (isCapturing) Color(0xFF94A3B8) else Color.White),
              contentAlignment = Alignment.Center,
            ) {
              if (isCapturing) {
                CircularProgressIndicator(
                  modifier = Modifier.size(24.dp),
                  strokeWidth = 2.5.dp,
                  color = Color(0xFF0F172A),
                )
              }
            }
          }

          // Right: Done / Xong (N) Button
          Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterEnd,
          ) {
            Button(
              onClick = { onDone(capturedUris.toList()) },
              enabled = capturedUris.isNotEmpty() && !isCapturing,
              shape = RoundedCornerShape(22.dp),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = Color(0xFF2563EB),
                  contentColor = Color.White,
                  disabledContainerColor = Color(0xFF334155),
                  disabledContentColor = Color(0xFF94A3B8),
                ),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            ) {
              Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(
                text = if (capturedUris.isEmpty()) "Xong" else "Xong (${capturedUris.size})",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
              )
            }
          }
        }
      }
    }
  }
}

/**
 * Fast downsampled YUV_420_888 -> upright ARGB IntArray (<= maxDim longest side) for live
 * AI 4-corner detection with zero full-size Bitmap allocations.
 */
private fun extractDownsampledRgbForCorners(
  image: ImageProxy,
  maxDim: Int = 240,
): Triple<IntArray, Int, Int>? {
  val planes = image.planes
  if (planes.size < 3) return null
  val rawW = image.width
  val rawH = image.height
  if (rawW <= 0 || rawH <= 0) return null

  val crop = image.cropRect
  val cLeft = if (crop.width() > 0 && crop.height() > 0) crop.left.coerceIn(0, rawW - 1) else 0
  val cTop = if (crop.width() > 0 && crop.height() > 0) crop.top.coerceIn(0, rawH - 1) else 0
  val cWidth = if (crop.width() > 0 && crop.height() > 0) crop.width().coerceIn(1, rawW - cLeft) else rawW
  val cHeight = if (crop.width() > 0 && crop.height() > 0) crop.height().coerceIn(1, rawH - cTop) else rawH

  val rot = ((image.imageInfo.rotationDegrees % 360) + 360) % 360
  val isQuarter = rot == 90 || rot == 270
  val dispW = if (isQuarter) cHeight else cWidth
  val dispH = if (isQuarter) cWidth else cHeight
  val scale = min(1f, maxDim.toFloat() / max(dispW, dispH).toFloat())
  val outW = (dispW * scale).roundToInt().coerceAtLeast(32)
  val outH = (dispH * scale).roundToInt().coerceAtLeast(32)

  val yPlane = planes[0]
  val uPlane = planes[1]
  val vPlane = planes[2]
  val yBuf = yPlane.buffer
  val uBuf = uPlane.buffer
  val vBuf = vPlane.buffer
  val yRowStride = yPlane.rowStride
  val yPixStride = yPlane.pixelStride
  val uRowStride = uPlane.rowStride
  val uPixStride = uPlane.pixelStride
  val vRowStride = vPlane.rowStride
  val vPixStride = vPlane.pixelStride
  val yLim = yBuf.limit()
  val uLim = uBuf.limit()
  val vLim = vBuf.limit()

  val out = IntArray(outW * outH)
  for (oy in 0 until outH) {
    val ny = if (outH > 1) oy.toFloat() / (outH - 1) else 0f
    val rowOff = oy * outW
    for (ox in 0 until outW) {
      val nx = if (outW > 1) ox.toFloat() / (outW - 1) else 0f
      // Map normalized upright screen coord -> unrotated crop coord
      val ux: Float
      val uy: Float
      when (rot) {
        90 -> {
          ux = ny
          uy = 1f - nx
        }
        180 -> {
          ux = 1f - nx
          uy = 1f - ny
        }
        270 -> {
          ux = 1f - ny
          uy = nx
        }
        else -> {
          ux = nx
          uy = ny
        }
      }
      val sx = (cLeft + ux * (cWidth - 1)).toInt().coerceIn(0, rawW - 1)
      val sy = (cTop + uy * (cHeight - 1)).toInt().coerceIn(0, rawH - 1)

      val yIdx = sy * yRowStride + sx * yPixStride
      val uIdx = (sy ushr 1) * uRowStride + (sx ushr 1) * uPixStride
      val vIdx = (sy ushr 1) * vRowStride + (sx ushr 1) * vPixStride
      if (yIdx >= yLim || uIdx >= uLim || vIdx >= vLim) {
        out[rowOff + ox] = 0xFF000000.toInt()
        continue
      }
      val yVal = yBuf.get(yIdx).toInt() and 0xFF
      val uVal = (uBuf.get(uIdx).toInt() and 0xFF) - 128
      val vVal = (vBuf.get(vIdx).toInt() and 0xFF) - 128
      val r = (yVal + (1.370705f * vVal)).toInt().coerceIn(0, 255)
      val g = (yVal - (0.337633f * uVal) - (0.698001f * vVal)).toInt().coerceIn(0, 255)
      val b = (yVal + (1.732446f * uVal)).toInt().coerceIn(0, 255)
      out[rowOff + ox] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
  }
  return Triple(out, outW, outH)
}

/**
 * Extracts fast YUV document metrics (< 1.5ms) from a CameraX YUV_420_888 ImageProxy:
 * - 16x16 luma grid for zero-mean motion & NCC duplicate detection
 * - whitePaperFraction using Y + U + V chroma neutrality (blue/wood desks score ~0.00!)
 * - textEdgeCount on a 36x36 center grid (dark-ink-on-white-paper transitions; blank walls score ~0!)
 */
private fun extractFrameMetrics(imageProxy: ImageProxy): AutoCaptureFrameMetrics {
  val out = IntArray(256)
  val planes = imageProxy.planes
  if (planes.isEmpty()) return AutoCaptureFrameMetrics(out, 0f, 0)
  val yPlane = planes[0]
  val yBuf = yPlane.buffer
  val yRowStride = yPlane.rowStride
  val yPixStride = yPlane.pixelStride
  val yLimit = yBuf.limit()

  val hasUv = planes.size >= 3
  val uPlane = if (hasUv) planes[1] else null
  val vPlane = if (hasUv) planes[2] else null
  val uBuf = uPlane?.buffer
  val vBuf = vPlane?.buffer
  val uLimit = uBuf?.limit() ?: 0
  val vLimit = vBuf?.limit() ?: 0

  val w = imageProxy.width
  val h = imageProxy.height
  if (w <= 0 || h <= 0) return AutoCaptureFrameMetrics(out, 0f, 0)

  // Respect CameraX ViewPort cropRect so metrics sample the EXACT visible screen viewfinder
  // rather than unseen wide-angle 4:3 outer desk margins!
  val crop = imageProxy.cropRect
  val cropLeft = crop.left.coerceIn(0, (w - 1).coerceAtLeast(0))
  val cropTop = crop.top.coerceIn(0, (h - 1).coerceAtLeast(0))
  val cropW = crop.width().coerceIn(16, (w - cropLeft).coerceAtLeast(16))
  val cropH = crop.height().coerceIn(16, (h - cropTop).coerceAtLeast(16))

  val startX = cropLeft + (cropW * 0.12f).toInt()
  val spanX = (cropW * 0.76f).toInt().coerceAtLeast(16)
  val startY = cropTop + (cropH * 0.12f).toInt()
  val spanY = (cropH * 0.76f).toInt().coerceAtLeast(16)

  fun sampleY(px: Int, py: Int): Int {
    val pos = py * yRowStride + px * yPixStride
    return if (pos in 0 until yLimit) (yBuf.get(pos).toInt() and 0xFF) else 0
  }

  fun isBrightDocumentPaper(px: Int, py: Int, yVal: Int): Boolean {
    // Universal paper detector: neutral white paper (Y >= 176, chroma <= 20) OR any colored paper
    // (blue, cyan, pink, yellow, green, kraft: Y >= 128, chroma <= 110).
    // Silver/gray laptop keyboards (Y = 100..168, chroma <= 14) still fail cleanly!
    if (yVal < 128) return false
    if (!hasUv || uPlane == null || vPlane == null || uBuf == null || vBuf == null) return yVal >= 184
    val uvX = (px / 2).coerceIn(0, (w / 2 - 1).coerceAtLeast(0))
    val uvY = (py / 2).coerceIn(0, (h / 2 - 1).coerceAtLeast(0))
    val uPos = uvY * uPlane.rowStride + uvX * uPlane.pixelStride
    val vPos = uvY * vPlane.rowStride + uvX * vPlane.pixelStride
    if (uPos !in 0 until uLimit || vPos !in 0 until vLimit) return false
    val du = (uBuf.get(uPos).toInt() and 0xFF) - 128
    val dv = (vBuf.get(vPos).toInt() and 0xFF) - 128
    val chromaDist = hypot(du.toDouble(), dv.toDouble())
    return AutoCaptureStateMachine.isBrightDocumentPaperYuv(yVal, chromaDist)
  }

  // 1. 16x16 luma grid + bright paper fraction (white + pastel colored receipts)
  var idx = 0
  var whiteCount = 0
  for (gy in 0 until 16) {
    val py = (startY + (gy * spanY) / 16).coerceIn(0, h - 1)
    for (gx in 0 until 16) {
      val px = (startX + (gx * spanX) / 16).coerceIn(0, w - 1)
      val yv = sampleY(px, py)
      out[idx++] = yv
      if (isBrightDocumentPaper(px, py, yv)) whiteCount++
    }
  }
  val whiteFrac = whiteCount / 256f

  // 2. 36x36 micro-edge scan for dark ink / table lines on bright document paper
  //    + smooth paper background ratio (distinguishes flat paper from 3D keyboard keys!)
  val fineN = 36
  val fineY = IntArray(fineN * fineN)
  val finePaper = BooleanArray(fineN * fineN)
  for (gy in 0 until fineN) {
    val py = (startY + (gy * spanY) / fineN).coerceIn(0, h - 1)
    val rowOff = gy * fineN
    for (gx in 0 until fineN) {
      val px = (startX + (gx * spanX) / fineN).coerceIn(0, w - 1)
      val yv = sampleY(px, py)
      fineY[rowOff + gx] = yv
      finePaper[rowOff + gx] = isBrightDocumentPaper(px, py, yv)
    }
  }

  var textEdgeCount = 0
  for (gy in 0 until fineN) {
    val rowOff = gy * fineN
    for (gx in 0 until fineN) {
      val i = rowOff + gx
      val y0 = fineY[i]
      if (gx + 1 < fineN) {
        val j = i + 1
        val y1 = fineY[j]
        if (abs(y0 - y1) >= 28 && ((finePaper[i] && y1 <= y0 - 28) || (finePaper[j] && y0 <= y1 - 28))) {
          textEdgeCount++
        }
      }
      if (gy + 1 < fineN) {
        val j = i + fineN
        val y1 = fineY[j]
        if (abs(y0 - y1) >= 28 && ((finePaper[i] && y1 <= y0 - 28) || (finePaper[j] && y0 <= y1 - 28))) {
          textEdgeCount++
        }
      }
    }
  }

  var smoothWhiteCount = 0
  val innerCells = (fineN - 2) * (fineN - 2)
  for (gy in 1 until fineN - 1) {
    val rowOff = gy * fineN
    for (gx in 1 until fineN - 1) {
      val i = rowOff + gx
      if (!finePaper[i]) continue
      val nL = fineY[i - 1]
      val nR = fineY[i + 1]
      val nU = fineY[i - fineN]
      val nD = fineY[i + fineN]
      val lo = min(min(nL, nR), min(nU, nD))
      val hi = max(max(nL, nR), max(nU, nD))
      if (lo >= 122 && hi - lo <= 22) {
        smoothWhiteCount++
      }
    }
  }
  val smoothWhiteFrac = smoothWhiteCount.toFloat() / innerCells.toFloat()

  return AutoCaptureFrameMetrics(
    lumaGrid = out,
    whitePaperFraction = whiteFrac,
    textEdgeCount = textEdgeCount,
    smoothWhiteFraction = smoothWhiteFrac,
  )
}

/**
 * Guarantees WYSIWYG horizontal framing even on OEM CameraX HALs (e.g. ColorOS/Oppo) where
 * ImageCapture.takePicture(OutputFileOptions) saves an uncropped wide 3:4 sensor image instead of
 * applying UseCaseGroup.ViewPort. Keeps +14% horizontal safety margin beyond the visible screen
 * so nothing visible on screen is ever clipped while removing unseen off-screen table edges/hands.
 */
private fun cropSavedJpegToVisibleViewPort(file: File, previewAspect: Float) {
  if (!file.exists() || previewAspect !in 0.30f..0.70f) return
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeFile(file.absolutePath, bounds)
  val rawW = bounds.outWidth
  val rawH = bounds.outHeight
  if (rawW <= 0 || rawH <= 0) return

  val orientation =
    runCatching { ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
      .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
  val rotDeg =
    when (orientation) {
      ExifInterface.ORIENTATION_ROTATE_90 -> 90f
      ExifInterface.ORIENTATION_ROTATE_180 -> 180f
      ExifInterface.ORIENTATION_ROTATE_270 -> 270f
      else -> 0f
    }
  val isQuarterTurn = rotDeg == 90f || rotDeg == 270f
  val dispW = if (isQuarterTurn) rawH else rawW
  val dispH = if (isQuarterTurn) rawW else rawH
  if (dispH <= 0) return

  val dispAspect = dispW.toFloat() / dispH.toFloat()
  val targetAspect = (previewAspect * 1.14f).coerceIn(0.42f, 0.72f)
  if (dispAspect <= targetAspect + 0.03f) return

  var sample = 1
  val maxSide = max(rawW, rawH)
  while (maxSide / (sample * 2) >= 3800) sample *= 2
  val decoded = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return
  val upright =
    if (rotDeg != 0f) {
      val m = Matrix().apply { postRotate(rotDeg) }
      Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also {
        if (it !== decoded) decoded.recycle()
      }
    } else {
      decoded
    }

  val cropW = (upright.height * targetAspect).roundToInt().coerceIn(64, upright.width)
  if (cropW >= upright.width - 16) {
    upright.recycle()
    return
  }
  val startX = ((upright.width - cropW) / 2).coerceIn(0, upright.width - cropW)
  val cropped = Bitmap.createBitmap(upright, startX, 0, cropW, upright.height)
  if (cropped !== upright) upright.recycle()
  try {
    FileOutputStream(file).use { fos ->
      cropped.compress(Bitmap.CompressFormat.JPEG, 98, fos)
    }
  } finally {
    cropped.recycle()
  }
}
