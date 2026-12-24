package com.scanai.app.ui.main

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixOff
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.scanai.app.pdfeditor.DetectedTextLine
import com.scanai.app.pdfeditor.PdfEditExportResult
import com.scanai.app.pdfeditor.PdfEditorSession
import com.scanai.app.pdfeditor.PdfFontFamily
import com.scanai.app.pdfeditor.PdfTextColorPreset
import com.scanai.app.pdfeditor.PdfTextOverlay
import com.scanai.app.pdfeditor.RenderedPdfPage
import com.scanai.app.pdfeditor.SmartPdfEditorEngine
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Full-screen Offline Smart PDF Editor ("Sửa PDF"):
 * - High-res PdfRenderer + offline ML Kit Text Recognition dashed boxes
 * - Tap any line -> Smart Whiteout background sampling + inline text replacement
 * - Freehand region draw ("Khoanh vùng sửa"), Add new text, Pure Whiteout, Undo, Delete
 * - 1-finger overlay drag + 2-finger Pinch-to-Zoom (1x–4.5x) with 100% synced coordinates
 * - Vector PDF export preserving 100% of stamps, signatures & layout -> Share / View immediately
 */
@Composable
fun SmartPdfEditorDialog(
  sourceUri: Uri? = null,
  sourceFile: File? = null,
  onDismiss: () -> Unit,
  onShowStatus: (String) -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var session by remember { mutableStateOf<PdfEditorSession?>(null) }
  var currentPageIndex by remember { mutableIntStateOf(0) }
  var renderedPage by remember { mutableStateOf<RenderedPdfPage?>(null) }
  var isLoadingPage by remember { mutableStateOf(true) }
  var loadError by remember { mutableStateOf<String?>(null) }

  // Edits per page + full Undo history stack
  var overlaysByPage by remember { mutableStateOf<Map<Int, List<PdfTextOverlay>>>(emptyMap()) }
  val undoStack = remember { mutableStateListOf<Map<Int, List<PdfTextOverlay>>>() }
  var selectedOverlayId by remember { mutableStateOf<String?>(null) }

  // Editor tools & viewport state
  var showOcrBoxes by remember { mutableStateOf(true) }
  var isDrawRegionMode by remember { mutableStateOf(false) }
  var drawWhiteoutOnlyOnRegion by remember { mutableStateOf(false) }
  var zoomScale by remember { mutableFloatStateOf(1f) }
  var panOffset by remember { mutableStateOf(Offset.Zero) }
  var viewportSize by remember { mutableStateOf(IntSize.Zero) }

  // Live freehand rectangle preview in normalized page coordinates (left, top, right, bottom)
  var draftRegionNorm by remember { mutableStateOf<FloatArray?>(null) }

  // Export state
  var isExporting by remember { mutableStateOf(false) }
  var exportResult by remember { mutableStateOf<PdfEditExportResult?>(null) }
  var exportError by remember { mutableStateOf<String?>(null) }

  val currentPageOverlays = overlaysByPage[currentPageIndex].orEmpty()
  val selectedOverlay = currentPageOverlays.firstOrNull { it.id == selectedOverlayId }
  val totalEditCount = overlaysByPage.values.sumOf { it.size }

  fun pushUndoSnapshot() {
    if (undoStack.size >= 40) undoStack.removeAt(0)
    undoStack.add(overlaysByPage.mapValues { it.value.toList() })
  }

  fun performUndo() {
    if (undoStack.isEmpty()) return
    val prev = undoStack.removeAt(undoStack.lastIndex)
    overlaysByPage = prev
    if (prev[currentPageIndex].orEmpty().none { it.id == selectedOverlayId }) {
      selectedOverlayId = null
    }
  }

  fun updateOverlay(updated: PdfTextOverlay, recordUndo: Boolean = false) {
    if (recordUndo) pushUndoSnapshot()
    val list = overlaysByPage[updated.pageIndex].orEmpty()
    val next =
      if (list.any { it.id == updated.id }) {
        list.map { if (it.id == updated.id) updated else it }
      } else {
        list + updated
      }
    overlaysByPage = overlaysByPage + (updated.pageIndex to next)
  }

  fun deleteOverlay(overlay: PdfTextOverlay) {
    pushUndoSnapshot()
    val next = overlaysByPage[overlay.pageIndex].orEmpty().filterNot { it.id == overlay.id }
    overlaysByPage = overlaysByPage + (overlay.pageIndex to next)
    if (selectedOverlayId == overlay.id) selectedOverlayId = null
  }

  // Open PDF session once + preload bundled Be Vietnam Pro fonts for crisp Vietnamese rendering
  LaunchedEffect(sourceUri, sourceFile) {
    SmartPdfEditorEngine.ensureFontsLoaded(context)
    isLoadingPage = true
    loadError = null
    try {
      session =
        when {
          sourceUri != null -> SmartPdfEditorEngine.openPdfSession(context, sourceUri)
          sourceFile != null -> SmartPdfEditorEngine.openPdfSessionFromFile(sourceFile)
          else -> error("Không có file PDF để mở.")
        }
      currentPageIndex = 0
    } catch (e: Exception) {
      loadError = e.message ?: "Không thể mở file PDF."
      isLoadingPage = false
    }
  }

  // Render & OCR each page when pageIndex changes
  LaunchedEffect(session, currentPageIndex) {
    val activeSession = session ?: return@LaunchedEffect
    isLoadingPage = true
    loadError = null
    selectedOverlayId = null
    zoomScale = 1f
    panOffset = Offset.Zero
    draftRegionNorm = null
    val oldBmp = renderedPage?.bitmap
    try {
      val nextPage = SmartPdfEditorEngine.renderAndAnalyzePage(activeSession.cachedPdfFile, currentPageIndex)
      renderedPage = nextPage
      oldBmp?.recycle()
    } catch (e: Exception) {
      loadError = e.message ?: "Lỗi đọc trang PDF."
    } finally {
      isLoadingPage = false
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      renderedPage?.bitmap?.recycle()
    }
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties =
      DialogProperties(
        usePlatformDefaultWidth = false,
        dismissOnBackPress = true,
        dismissOnClickOutside = false,
      ),
  ) {
    Surface(
      modifier = Modifier.fillMaxSize(),
      color = Color(0xFF0E1117),
    ) {
      Column(
        modifier =
          Modifier.fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
      ) {
        // ==================== TOP STUDIO BAR ====================
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .background(Color(0xFF161B22))
              .padding(horizontal = 8.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            IconButton(onClick = onDismiss) {
              Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Đóng",
                tint = Color.White,
              )
            }
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = session?.displayName ?: "Sửa PDF thông minh",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              val lineCount = renderedPage?.detectedLines?.size ?: 0
              Text(
                text =
                  if (isLoadingPage) "Đang quét OCR vùng chữ..."
                  else "$lineCount vùng chữ • $totalEditCount mục đã sửa",
                color = Color(0xFF94A3B8),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
              )
            }
          }

          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconButton(
              onClick = { showOcrBoxes = !showOcrBoxes },
            ) {
              Icon(
                if (showOcrBoxes) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                contentDescription = "Hiện/ẩn khung chữ OCR",
                tint = if (showOcrBoxes) Color(0xFF38BDF8) else Color(0xFF64748B),
              )
            }
            IconButton(
              onClick = { performUndo() },
              enabled = undoStack.isNotEmpty(),
            ) {
              Icon(
                Icons.AutoMirrored.Filled.Undo,
                contentDescription = "Hoàn tác",
                tint = if (undoStack.isNotEmpty()) Color.White else Color(0xFF475569),
              )
            }
            Button(
              onClick = {
                val activeSession = session ?: return@Button
                scope.launch {
                  isExporting = true
                  exportError = null
                  try {
                    val res =
                      SmartPdfEditorEngine.exportEditedPdf(
                        context = context,
                        session = activeSession,
                        overlaysByPage = overlaysByPage,
                      )
                    exportResult = res
                    onShowStatus("Đã lưu ${res.outputFile.name} (${res.totalEditsApplied} mục chỉnh sửa)")
                  } catch (e: Exception) {
                    exportError = e.message ?: "Không thể xuất file PDF."
                  } finally {
                    isExporting = false
                  }
                }
              },
              enabled = session != null && !isLoadingPage && !isExporting,
              shape = RoundedCornerShape(10.dp),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = Color(0xFF2563EB),
                  contentColor = Color.White,
                ),
            ) {
              if (isExporting) {
                CircularProgressIndicator(
                  modifier = Modifier.size(16.dp),
                  strokeWidth = 2.dp,
                  color = Color.White,
                )
              } else {
                Text("Lưu PDF", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
              }
            }
          }
        }

        // ==================== PAGE NAVIGATOR & MODE BANNER ====================
        val pageCount = session?.pageCount ?: 0
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .background(Color(0xFF12161D))
              .padding(horizontal = 12.dp, vertical = 4.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            if (pageCount > 1) {
              IconButton(
                onClick = { if (currentPageIndex > 0) currentPageIndex-- },
                enabled = currentPageIndex > 0 && !isLoadingPage,
                modifier = Modifier.size(32.dp),
              ) {
                Icon(Icons.Default.ChevronLeft, contentDescription = "Trang trước", tint = Color.White)
              }
              Text(
                text = "Trang ${currentPageIndex + 1} / $pageCount",
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
              )
              IconButton(
                onClick = { if (currentPageIndex < pageCount - 1) currentPageIndex++ },
                enabled = currentPageIndex < pageCount - 1 && !isLoadingPage,
                modifier = Modifier.size(32.dp),
              ) {
                Icon(Icons.Default.ChevronRight, contentDescription = "Trang sau", tint = Color.White)
              }
            } else {
              Text(
                text =
                  when {
                    isDrawRegionMode -> "Kéo 1 ngón tay vẽ khung hình chữ nhật cần sửa/tẩy"
                    selectedOverlay != null -> "Kéo ô chữ để căn vị trí • Chụm 2 ngón để phóng to"
                    else -> "Chạm trực tiếp vào bất kỳ dòng chữ nào để sửa"
                  },
                color = if (isDrawRegionMode) Color(0xFFFBBF24) else Color(0xFF93C5FD),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }

          if (zoomScale > 1.05f) {
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = Color(0xFF1E293B),
              modifier =
                Modifier.clickable {
                  zoomScale = 1f
                  panOffset = Offset.Zero
                },
            ) {
              Text(
                text = "${(zoomScale * 100).roundToInt()}% • Đặt lại",
                color = Color(0xFF38BDF8),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }
          }
        }

        // ==================== INTERACTIVE ZOOMABLE PDF CANVAS ====================
        Box(
          modifier =
            Modifier.weight(1f)
              .fillMaxWidth()
              .background(Color(0xFF0A0D12))
              .clipToBounds()
              .onSizeChanged { viewportSize = it },
          contentAlignment = Alignment.Center,
        ) {
          when {
            loadError != null -> {
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(24.dp),
              ) {
                Text(
                  text = loadError ?: "Lỗi mở PDF",
                  color = Color(0xFFF87171),
                  style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(onClick = onDismiss) { Text("Đóng", color = Color.White) }
              }
            }
            renderedPage != null -> {
              val page = renderedPage!!
              val imgBmp = remember(page.pageIndex, page.bitmap) { page.bitmap.asImageBitmap() }
              val latestDrawRegionMode by rememberUpdatedState(isDrawRegionMode)
              val latestWhiteoutOnRegion by rememberUpdatedState(drawWhiteoutOnlyOnRegion)
              val latestSelectedId by rememberUpdatedState(selectedOverlayId)
              val latestOverlaysByPage by rememberUpdatedState(overlaysByPage)

              Box(
                modifier =
                  Modifier.fillMaxSize()
                    .pointerInput(page.pageIndex) {
                      awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val fit = computePdfFitRect(viewportSize, imgBmp.width, imgBmp.height)
                        val startTouch = firstDown.position
                        var movedDist = 0f
                        var wasMultiTouch = false
                        var isDraggingSelectedOverlay = false
                        var recordedDragUndo = false
                        var activeDragOverlay: PdfTextOverlay? = null

                        // Check if initial 1-finger touch landed inside the currently selected overlay
                        if (!latestDrawRegionMode && latestSelectedId != null) {
                          val (nx, ny) =
                            SmartPdfEditorEngine.screenTouchToPageNorm(
                              touchX = startTouch.x,
                              touchY = startTouch.y,
                              viewW = viewportSize.width.toFloat(),
                              viewH = viewportSize.height.toFloat(),
                              scale = zoomScale,
                              panX = panOffset.x,
                              panY = panOffset.y,
                              fitOffX = fit.offX,
                              fitOffY = fit.offY,
                              fitDrawW = fit.drawW,
                              fitDrawH = fit.drawH,
                            )
                          val curSel =
                            latestOverlaysByPage[page.pageIndex]
                              .orEmpty()
                              .firstOrNull { it.id == latestSelectedId }
                          if (curSel != null && isPointInBox(nx, ny, curSel.leftNorm, curSel.topNorm, curSel.widthNorm, curSel.heightNorm, pad = 0.015f)) {
                            isDraggingSelectedOverlay = true
                            activeDragOverlay = curSel
                          }
                        }

                        var regionStartNorm: Pair<Float, Float>? = null
                        if (latestDrawRegionMode) {
                          regionStartNorm =
                            SmartPdfEditorEngine.screenTouchToPageNorm(
                              touchX = startTouch.x,
                              touchY = startTouch.y,
                              viewW = viewportSize.width.toFloat(),
                              viewH = viewportSize.height.toFloat(),
                              scale = zoomScale,
                              panX = panOffset.x,
                              panY = panOffset.y,
                              fitOffX = fit.offX,
                              fitOffY = fit.offY,
                              fitDrawW = fit.drawW,
                              fitDrawH = fit.drawH,
                            )
                        }

                        var prevSinglePos = startTouch

                        while (true) {
                          val event = awaitPointerEvent()
                          val activeChanges = event.changes.filter { it.pressed }
                          if (activeChanges.isEmpty()) break

                          if (activeChanges.size >= 2) {
                            wasMultiTouch = true
                            draftRegionNorm = null
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = false)
                            val oldScale = zoomScale
                            val newScale = (oldScale * zoomChange).coerceIn(1f, 4.5f)
                            val cx = viewportSize.width * 0.5f
                            val cy = viewportSize.height * 0.5f
                            // Keep pinch focal point stable under fingers
                            val focalShift =
                              Offset(
                                (centroid.x - cx - panOffset.x) * (1f - newScale / oldScale),
                                (centroid.y - cy - panOffset.y) * (1f - newScale / oldScale),
                              )
                            val rawPan = panOffset + panChange + focalShift
                            zoomScale = newScale
                            panOffset = clampPan(rawPan, viewportSize, newScale)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                          } else if (!wasMultiTouch) {
                            val ch = activeChanges.first()
                            val delta = ch.position - prevSinglePos
                            prevSinglePos = ch.position
                            movedDist += hypot(delta.x, delta.y)

                            if (latestDrawRegionMode && regionStartNorm != null) {
                              val (curNx, curNy) =
                                SmartPdfEditorEngine.screenTouchToPageNorm(
                                  touchX = ch.position.x,
                                  touchY = ch.position.y,
                                  viewW = viewportSize.width.toFloat(),
                                  viewH = viewportSize.height.toFloat(),
                                  scale = zoomScale,
                                  panX = panOffset.x,
                                  panY = panOffset.y,
                                  fitOffX = fit.offX,
                                  fitOffY = fit.offY,
                                  fitDrawW = fit.drawW,
                                  fitDrawH = fit.drawH,
                                )
                              val l = min(regionStartNorm.first, curNx).coerceIn(0f, 0.99f)
                              val t = min(regionStartNorm.second, curNy).coerceIn(0f, 0.99f)
                              val r = max(regionStartNorm.first, curNx).coerceIn(l + 0.005f, 1f)
                              val b = max(regionStartNorm.second, curNy).coerceIn(t + 0.005f, 1f)
                              draftRegionNorm = floatArrayOf(l, t, r, b)
                              ch.consume()
                            } else if (isDraggingSelectedOverlay && activeDragOverlay != null && movedDist > 8f) {
                              if (!recordedDragUndo) {
                                pushUndoSnapshot()
                                recordedDragUndo = true
                              }
                              val dNx = delta.x / (fit.drawW.coerceAtLeast(1f) * zoomScale)
                              val dNy = delta.y / (fit.drawH.coerceAtLeast(1f) * zoomScale)
                              val cur = activeDragOverlay
                              val moved =
                                cur.copy(
                                  leftNorm = (cur.leftNorm + dNx).coerceIn(0f, (1f - cur.widthNorm).coerceAtLeast(0f)),
                                  topNorm = (cur.topNorm + dNy).coerceIn(0f, (1f - cur.heightNorm).coerceAtLeast(0f)),
                                  wasMoved = true,
                                )
                              activeDragOverlay = moved
                              updateOverlay(moved, recordUndo = false)
                              ch.consume()
                            } else if (zoomScale > 1.03f && movedDist > 8f) {
                              panOffset = clampPan(panOffset + delta, viewportSize, zoomScale)
                              ch.consume()
                            }
                          }
                        }

                        // Gesture release handling
                        if (!wasMultiTouch) {
                          val region = draftRegionNorm
                          if (latestDrawRegionMode && region != null) {
                            draftRegionNorm = null
                            val rw = region[2] - region[0]
                            val rh = region[3] - region[1]
                            if (rw >= 0.015f && rh >= 0.008f) {
                              val sampledBg =
                                SmartPdfEditorEngine.sampleSmartBackgroundColor(
                                  page.bitmap,
                                  region[0],
                                  region[1],
                                  rw,
                                  rh,
                                )
                              val newOverlay =
                                PdfTextOverlay(
                                  pageIndex = page.pageIndex,
                                  text = "",
                                  leftNorm = region[0],
                                  topNorm = region[1],
                                  widthNorm = rw,
                                  heightNorm = rh,
                                  fontSizeRatio = SmartPdfEditorEngine.estimateFontSizeRatio(rh),
                                  fontFamily = session?.defaultFontFamily ?: PdfFontFamily.SANS_CLASSIC,
                                  fillBackground = true,
                                  bgColorArgb = sampledBg,
                                  isWhiteoutOnly = latestWhiteoutOnRegion,
                                )
                              updateOverlay(newOverlay, recordUndo = true)
                              selectedOverlayId = newOverlay.id
                              isDrawRegionMode = false
                              drawWhiteoutOnlyOnRegion = false
                            }
                          } else if (movedDist < 14f) {
                            // Clean single TAP -> select existing overlay OR tap OCR text line!
                            val (nx, ny) =
                              SmartPdfEditorEngine.screenTouchToPageNorm(
                                touchX = startTouch.x,
                                touchY = startTouch.y,
                                viewW = viewportSize.width.toFloat(),
                                viewH = viewportSize.height.toFloat(),
                                scale = zoomScale,
                                panX = panOffset.x,
                                panY = panOffset.y,
                                fitOffX = fit.offX,
                                fitOffY = fit.offY,
                                fitDrawW = fit.drawW,
                                fitDrawH = fit.drawH,
                              )
                            val pageEdits = latestOverlaysByPage[page.pageIndex].orEmpty()
                            val hitOverlay =
                              pageEdits.lastOrNull { ov ->
                                isPointInBox(nx, ny, ov.leftNorm, ov.topNorm, ov.widthNorm, ov.heightNorm, pad = 0.012f)
                              }
                            if (hitOverlay != null) {
                              selectedOverlayId = hitOverlay.id
                            } else {
                              val hitLine = findBestOcrLineHit(page.detectedLines, nx, ny)
                              if (hitLine != null) {
                                val existing = pageEdits.firstOrNull { it.sourceOcrLineId == hitLine.id }
                                if (existing != null) {
                                  selectedOverlayId = existing.id
                                } else {
                                  val sampledStyle =
                                    SmartPdfEditorEngine.sampleOriginalTextStyle(
                                      bitmap = page.bitmap,
                                      line = hitLine,
                                      defaultFontFamily = session?.defaultFontFamily ?: PdfFontFamily.SANS_CLASSIC,
                                    )
                                  val created =
                                    PdfTextOverlay(
                                      pageIndex = page.pageIndex,
                                      text = hitLine.text,
                                      originalText = hitLine.text,
                                      leftNorm = hitLine.leftNorm,
                                      topNorm = hitLine.topNorm,
                                      widthNorm = hitLine.widthNorm,
                                      heightNorm = hitLine.heightNorm,
                                      fontSizeRatio = sampledStyle.fontSizeRatio,
                                      matchedScaleX = sampledStyle.matchedScaleX,
                                      isBold = sampledStyle.isBold,
                                      isItalic = sampledStyle.isItalic,
                                      fontFamily = sampledStyle.fontFamily,
                                      baselineOffsetNorm = sampledStyle.baselineOffsetNorm,
                                      maxRightNorm = sampledStyle.maxRightNorm,
                                      inkRightNorm = sampledStyle.inkRightNorm,
                                      wordBoxes = hitLine.wordBoxes,
                                      textColorArgb = sampledStyle.textColorArgb,
                                      sampledInkColorArgb = sampledStyle.textColorArgb,
                                      fillBackground = true,
                                      bgColorArgb = sampledStyle.bgColorArgb,
                                      sourceOcrLineId = hitLine.id,
                                    )
                                  updateOverlay(created, recordUndo = true)
                                  selectedOverlayId = created.id
                                }
                              } else {
                                selectedOverlayId = null
                              }
                            }
                          }
                        }
                      }
                    },
              ) {
                Canvas(
                  modifier =
                    Modifier.fillMaxSize()
                      .graphicsLayer {
                        scaleX = zoomScale
                        scaleY = zoomScale
                        translationX = panOffset.x
                        translationY = panOffset.y
                      },
                ) {
                  val fit =
                    computePdfFitRect(
                      IntSize(size.width.toInt(), size.height.toInt()),
                      imgBmp.width,
                      imgBmp.height,
                    )

                  // 1. High-resolution original PDF page (100% stamps, signatures, layout)
                  drawImage(
                    image = imgBmp,
                    dstOffset = IntOffset(fit.offX.roundToInt(), fit.offY.roundToInt()),
                    dstSize = IntSize(fit.drawW.roundToInt(), fit.drawH.roundToInt()),
                  )

                  // 2. Toggleable dashed OCR boxes showing every tappable line
                  if (showOcrBoxes) {
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f / zoomScale, 6f / zoomScale), 0f)
                    val editedSourceIds = currentPageOverlays.mapNotNull { it.sourceOcrLineId }.toSet()
                    page.detectedLines.forEach { line ->
                      if (line.id !in editedSourceIds) {
                        drawRect(
                          color = Color(0xFF0284C7).copy(alpha = 0.55f),
                          topLeft = Offset(fit.offX + line.leftNorm * fit.drawW, fit.offY + line.topNorm * fit.drawH),
                          size = Size(line.widthNorm * fit.drawW, line.heightNorm * fit.drawH),
                          style = Stroke(width = 1.5f / zoomScale, pathEffect = dashEffect),
                        )
                      }
                    }
                  }

                  // 3. Render every user overlay using the EXACT same native Canvas Paint used for PDF export!
                  drawIntoCanvas { composeCanvas ->
                    currentPageOverlays.forEach { overlay ->
                      SmartPdfEditorEngine.drawOverlayOnCanvas(
                        canvas = composeCanvas.nativeCanvas,
                        overlay = overlay,
                        pageLeftPx = fit.offX,
                        pageTopPx = fit.offY,
                        pageWidthPx = fit.drawW,
                        pageHeightPx = fit.drawH,
                      )
                    }
                  }

                  // 4. Selection highlight border around active overlay
                  currentPageOverlays.forEach { overlay ->
                    val isSel = overlay.id == selectedOverlayId
                    if (isSel || showOcrBoxes) {
                      drawRect(
                        color = if (isSel) Color(0xFF2563EB) else Color(0xFF16A34A).copy(alpha = 0.45f),
                        topLeft = Offset(fit.offX + overlay.leftNorm * fit.drawW, fit.offY + overlay.topNorm * fit.drawH),
                        size = Size(overlay.widthNorm * fit.drawW, overlay.heightNorm * fit.drawH),
                        style = Stroke(width = (if (isSel) 2.5f else 1.2f) / zoomScale),
                      )
                    }
                  }

                  // 5. Live amber freehand selection rectangle
                  draftRegionNorm?.let { r ->
                    val dash = PathEffect.dashPathEffect(floatArrayOf(10f / zoomScale, 6f / zoomScale), 0f)
                    drawRect(
                      color = Color(0xFFF59E0B).copy(alpha = 0.22f),
                      topLeft = Offset(fit.offX + r[0] * fit.drawW, fit.offY + r[1] * fit.drawH),
                      size = Size((r[2] - r[0]) * fit.drawW, (r[3] - r[1]) * fit.drawH),
                    )
                    drawRect(
                      color = Color(0xFFF59E0B),
                      topLeft = Offset(fit.offX + r[0] * fit.drawW, fit.offY + r[1] * fit.drawH),
                      size = Size((r[2] - r[0]) * fit.drawW, (r[3] - r[1]) * fit.drawH),
                      style = Stroke(width = 2.2f / zoomScale, pathEffect = dash),
                    )
                  }
                }
              }
            }
          }

          if (isLoadingPage) {
            Box(
              modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)),
              contentAlignment = Alignment.Center,
            ) {
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                CircularProgressIndicator(color = Color(0xFF38BDF8))
                Text(
                  text = "Đang render độ phân giải cao & nhận diện chữ...",
                  color = Color.White,
                  style = MaterialTheme.typography.bodySmall,
                )
              }
            }
          }
        }

        // ==================== BOTTOM OVERLAY EDITOR & TOOL STRIP ====================
        Surface(
          color = Color(0xFF161B22),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (exportError != null) {
              Text(
                text = "Lỗi lưu PDF: $exportError",
                color = Color(0xFFF87171),
                style = MaterialTheme.typography.labelSmall,
              )
            }

            // Inline Text Editor & Formatting Controls when an overlay is selected
            if (selectedOverlay != null) {
              val sel = selectedOverlay
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                OutlinedTextField(
                  value = if (sel.isWhiteoutOnly) "" else sel.text,
                  onValueChange = { newText ->
                    updateOverlay(sel.copy(text = newText, isWhiteoutOnly = false), recordUndo = false)
                  },
                  enabled = !sel.isWhiteoutOnly,
                  modifier = Modifier.weight(1f),
                  singleLine = false,
                  maxLines = 2,
                  placeholder = {
                    Text(
                      if (sel.isWhiteoutOnly) "Đang ở chế độ Chỉ tẩy xóa nền"
                      else "Nhập nội dung chữ mới...",
                      color = Color(0xFF94A3B8),
                    )
                  },
                  colors =
                    OutlinedTextFieldDefaults.colors(
                      focusedTextColor = Color.White,
                      unfocusedTextColor = Color.White,
                      disabledTextColor = Color(0xFF94A3B8),
                      focusedBorderColor = Color(0xFF38BDF8),
                      unfocusedBorderColor = Color(0xFF334155),
                    ),
                )
                IconButton(
                  onClick = { selectedOverlayId = null },
                  modifier =
                    Modifier.size(44.dp)
                      .clip(RoundedCornerShape(10.dp))
                      .background(Color(0xFF16A34A)),
                ) {
                  Icon(Icons.Default.Check, contentDescription = "Xong", tint = Color.White)
                }
              }

              // Formatting Toolbar: A- / A+, Bold, 4 Colors, Smart Whiteout toggle, Whiteout-only, Delete
              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                SmallEditorActionBtn(
                  icon = null,
                  label = "A-",
                  onClick = {
                    val nextRatio = (sel.fontSizeRatio * 0.92f).coerceIn(0.006f, 0.14f)
                    updateOverlay(sel.copy(fontSizeRatio = nextRatio, autoFitWidth = false), recordUndo = true)
                  },
                )
                SmallEditorActionBtn(
                  icon = null,
                  label = "A+",
                  onClick = {
                    val nextRatio = (sel.fontSizeRatio * 1.09f).coerceIn(0.006f, 0.14f)
                    updateOverlay(sel.copy(fontSizeRatio = nextRatio, autoFitWidth = false), recordUndo = true)
                  },
                )
                SmallEditorActionBtn(
                  icon = Icons.Default.FormatBold,
                  label = "Đậm",
                  selected = sel.isBold,
                  onClick = { updateOverlay(sel.copy(isBold = !sel.isBold), recordUndo = true) },
                )
                SmallEditorActionBtn(
                  icon = Icons.Default.FormatItalic,
                  label = "Nghiêng",
                  selected = sel.isItalic,
                  onClick = { updateOverlay(sel.copy(isItalic = !sel.isItalic), recordUndo = true) },
                )
                SmallEditorActionBtn(
                  icon = null,
                  label = "Font: ${sel.fontFamily.labelVi}",
                  selected = sel.fontFamily != (session?.defaultFontFamily ?: PdfFontFamily.SANS_CLASSIC),
                  onClick = {
                    updateOverlay(sel.copy(fontFamily = sel.fontFamily.next()), recordUndo = true)
                  },
                )

                // Auto-sampled original ink color swatch (if distinct from presets) + 4 standard ink presets
                val sampledOrigInk = sel.sampledInkColorArgb
                if (sampledOrigInk != null && PdfTextColorPreset.entries.none { it.argb == sampledOrigInk }) {
                  val isOrigSelected = sel.textColorArgb == sampledOrigInk
                  Box(
                    modifier =
                      Modifier.size(30.dp)
                        .clip(CircleShape)
                        .background(Color(sampledOrigInk))
                        .border(
                          width = if (isOrigSelected) 2.5.dp else 1.dp,
                          color = if (isOrigSelected) Color(0xFF38BDF8) else Color(0xFF94A3B8),
                          shape = CircleShape,
                        )
                        .clickable {
                          updateOverlay(sel.copy(textColorArgb = sampledOrigInk), recordUndo = true)
                        },
                  )
                }
                PdfTextColorPreset.entries.forEach { preset ->
                  val isColorSelected = sel.textColorArgb == preset.argb
                  Box(
                    modifier =
                      Modifier.size(30.dp)
                        .clip(CircleShape)
                        .background(Color(preset.argb))
                        .border(
                          width = if (isColorSelected) 2.5.dp else 1.dp,
                          color = if (isColorSelected) Color(0xFF38BDF8) else Color(0xFF94A3B8),
                          shape = CircleShape,
                        )
                        .clickable {
                          updateOverlay(sel.copy(textColorArgb = preset.argb), recordUndo = true)
                        },
                  )
                }

                SmallEditorActionBtn(
                  icon = Icons.Default.AutoFixOff,
                  label = if (sel.isWhiteoutOnly) "Chỉ tẩy ✓" else "Chỉ tẩy xóa",
                  selected = sel.isWhiteoutOnly,
                  onClick = {
                    updateOverlay(
                      sel.copy(isWhiteoutOnly = !sel.isWhiteoutOnly, fillBackground = true),
                      recordUndo = true,
                    )
                  },
                )

                SmallEditorActionBtn(
                  icon = Icons.Default.Delete,
                  label = "Xóa ô sửa",
                  danger = true,
                  onClick = { deleteOverlay(sel) },
                )
              }
            } else {
              // Main Creation Tools Row when no overlay is currently selected
              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                FilterChip(
                  selected = isDrawRegionMode && !drawWhiteoutOnlyOnRegion,
                  onClick = {
                    val next = !(isDrawRegionMode && !drawWhiteoutOnlyOnRegion)
                    isDrawRegionMode = next
                    drawWhiteoutOnlyOnRegion = false
                  },
                  leadingIcon = { Icon(Icons.Default.CropFree, contentDescription = null, modifier = Modifier.size(17.dp)) },
                  label = { Text("Khoanh vùng sửa") },
                )

                FilterChip(
                  selected = false,
                  onClick = {
                    isDrawRegionMode = false
                    val newOverlay =
                      PdfTextOverlay(
                        pageIndex = currentPageIndex,
                        text = "Nội dung mới",
                        leftNorm = 0.25f,
                        topNorm = 0.45f,
                        widthNorm = 0.42f,
                        heightNorm = 0.030f,
                        fontSizeRatio = 0.018f,
                        fontFamily = session?.defaultFontFamily ?: PdfFontFamily.SANS_CLASSIC,
                        autoFitWidth = false,
                        fillBackground = false,
                        bgColorArgb = AndroidColor.WHITE,
                        textColorArgb = PdfTextColorPreset.SCAN_INK.argb,
                      )
                    updateOverlay(newOverlay, recordUndo = true)
                    selectedOverlayId = newOverlay.id
                  },
                  leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp)) },
                  label = { Text("Thêm chữ mới") },
                )

                FilterChip(
                  selected = isDrawRegionMode && drawWhiteoutOnlyOnRegion,
                  onClick = {
                    val next = !(isDrawRegionMode && drawWhiteoutOnlyOnRegion)
                    isDrawRegionMode = next
                    drawWhiteoutOnlyOnRegion = next
                  },
                  leadingIcon = { Icon(Icons.Default.AutoFixOff, contentDescription = null, modifier = Modifier.size(17.dp)) },
                  label = { Text("Chỉ tẩy xóa") },
                )
              }
            }
          }
        }
      }
    }
  }

  // ==================== EXPORT SUCCESS DIALOG (SHARE ZALO/GMAIL OR VIEW) ====================
  exportResult?.let { saved ->
    val kb = max(1L, saved.outputFile.length() / 1024L)
    AlertDialog(
      onDismissRequest = { exportResult = null },
      title = { Text("Đã xuất file PDF thành công!") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = saved.outputFile.name,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyMedium,
          )
          Text(
            text = "${saved.pageCount} trang • ${saved.totalEditsApplied} mục chỉnh sửa • $kb KB\nGiữ nguyên 100% chữ ký tay, con dấu và bố cục gốc.",
            style = MaterialTheme.typography.bodySmall,
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            sharePdfFileFromEditor(context, saved.outputFile)
          },
        ) {
          Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Chia sẻ (Zalo/Gmail)")
        }
      },
      dismissButton = {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          OutlinedButton(
            onClick = {
              openPdfFileFromEditor(context, saved.outputFile)
            },
          ) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(4.dp))
            Text("Mở xem")
          }
          TextButton(onClick = { exportResult = null }) { Text("Đóng") }
        }
      },
    )
  }
}

@Composable
private fun SmallEditorActionBtn(
  icon: androidx.compose.ui.graphics.vector.ImageVector?,
  label: String,
  selected: Boolean = false,
  danger: Boolean = false,
  onClick: () -> Unit,
) {
  val bg =
    when {
      danger -> Color(0xFFDC2626).copy(alpha = 0.20f)
      selected -> Color(0xFF2563EB)
      else -> Color(0xFF1E293B)
    }
  val fg =
    when {
      danger -> Color(0xFFF87171)
      else -> Color.White
    }
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = bg,
    border = if (danger) BorderStroke(1.dp, Color(0xFFDC2626).copy(alpha = 0.45f)) else null,
    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      if (icon != null) {
        Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(16.dp))
      }
      Text(label, color = fg, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
    }
  }
}

private data class PdfFitRect(val offX: Float, val offY: Float, val drawW: Float, val drawH: Float)

private fun computePdfFitRect(container: IntSize, imgW: Int, imgH: Int): PdfFitRect {
  if (container.width <= 0 || container.height <= 0 || imgW <= 0 || imgH <= 0) {
    return PdfFitRect(0f, 0f, 1f, 1f)
  }
  val scale = min(container.width.toFloat() / imgW, container.height.toFloat() / imgH)
  val drawW = imgW * scale
  val drawH = imgH * scale
  val offX = (container.width - drawW) / 2f
  val offY = (container.height - drawH) / 2f
  return PdfFitRect(offX, offY, drawW, drawH)
}

private fun clampPan(pan: Offset, viewport: IntSize, scale: Float): Offset {
  if (scale <= 1f || viewport.width <= 0 || viewport.height <= 0) return Offset.Zero
  val maxX = viewport.width * (scale - 1f) * 0.52f
  val maxY = viewport.height * (scale - 1f) * 0.52f
  return Offset(pan.x.coerceIn(-maxX, maxX), pan.y.coerceIn(-maxY, maxY))
}

private fun isPointInBox(
  px: Float,
  py: Float,
  left: Float,
  top: Float,
  width: Float,
  height: Float,
  pad: Float = 0.008f,
): Boolean {
  return px >= left - pad && px <= left + width + pad && py >= top - pad && py <= top + height + pad
}

private fun findBestOcrLineHit(
  lines: List<DetectedTextLine>,
  nx: Float,
  ny: Float,
): DetectedTextLine? {
  // First exact hit (with small touch tolerance for thin lines)
  val exact =
    lines.filter { isPointInBox(nx, ny, it.leftNorm, it.topNorm, it.widthNorm, it.heightNorm, pad = 0.009f) }
  if (exact.isNotEmpty()) {
    return exact.minByOrNull { line ->
      val cx = line.leftNorm + line.widthNorm * 0.5f
      val cy = line.topNorm + line.heightNorm * 0.5f
      abs(nx - cx) + abs(ny - cy) * 2f
    }
  }
  return null
}

private fun sharePdfFileFromEditor(context: Context, file: File) {
  val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
  val intent =
    Intent(Intent.ACTION_SEND).apply {
      type = "application/pdf"
      putExtra(Intent.EXTRA_STREAM, uri)
      putExtra(Intent.EXTRA_SUBJECT, file.name)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
  context.startActivity(
    Intent.createChooser(intent, "Chia sẻ PDF đã sửa").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  )
}

private fun openPdfFileFromEditor(context: Context, file: File) {
  val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
  val intent =
    Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(uri, "application/pdf")
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  runCatching { context.startActivity(intent) }
    .onFailure { sharePdfFileFromEditor(context, file) }
}
