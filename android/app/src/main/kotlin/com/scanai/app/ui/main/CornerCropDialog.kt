package com.scanai.app.ui.main

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.scanai.app.scanner.ImageProcessor
import com.scanai.app.scanner.LichAmDocScannerEngine
import com.scanai.app.scanner.NormPoint
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Interactive 4-Corner Draggable Quad Cropper (matching Lịch Âm VN's manual corner fine-tuning).
 */
@Composable
fun CornerCropDialog(
  originalImagePath: String,
  initialCorners: List<NormPoint>,
  onDismiss: () -> Unit,
  onConfirm: (List<NormPoint>) -> Unit,
) {
  val bitmap =
    remember(originalImagePath) {
      ImageProcessor.decodeDisplayBitmap(originalImagePath, maxDim = 1400)
        ?: BitmapFactory.decodeFile(originalImagePath)
    }
  val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }

  val corners =
    remember(initialCorners) {
      val base =
        if (initialCorners.size == 4) {
          initialCorners.map { NormPoint(it.x.coerceIn(0.002f, 0.998f), it.y.coerceIn(0.002f, 0.998f)) }
        } else {
          LichAmDocScannerEngine.DEFAULT_FULL_CORNERS
        }
      mutableStateListOf(base[0], base[1], base[2], base[3])
    }
  var activeHandleIdx by remember { mutableIntStateOf(-1) }
  var canvasSize by remember { mutableStateOf(IntSize.Zero) }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      modifier = Modifier.fillMaxSize().padding(12.dp),
      shape = RoundedCornerShape(18.dp),
      color = Color(0xFF101318),
    ) {
      Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column {
            Text(
              "Chỉnh 4 góc giấy (Cắt phẳng)",
              color = Color.White,
              fontWeight = FontWeight.Bold,
              style = MaterialTheme.typography.titleMedium,
            )
            Text(
              "Kéo 4 chấm tròn xanh về đúng 4 góc tờ giấy",
              color = Color(0xFF9CA3AF),
              style = MaterialTheme.typography.labelSmall,
            )
          }
          TextButton(
            onClick = {
              val full = LichAmDocScannerEngine.DEFAULT_FULL_CORNERS
              for (i in 0..3) corners[i] = full[i]
            }
          ) { Text("Toàn ảnh", color = Color(0xFF60A5FA)) }
        }

        Spacer(Modifier.height(10.dp))

        Box(
          modifier =
            Modifier.weight(1f)
              .fillMaxWidth()
              .background(Color.Black, RoundedCornerShape(12.dp))
              .onSizeChanged { canvasSize = it }
              .pointerInput(imageBitmap) {
                detectDragGestures(
                  onDragStart = { touch ->
                    val bmp = imageBitmap ?: return@detectDragGestures
                    val (offX, offY, drawW, drawH) = computeFitRect(canvasSize, bmp.width, bmp.height)
                    var bestIdx = -1
                    var bestDist = 90f
                    for (i in 0..3) {
                      val hx = offX + corners[i].x * drawW
                      val hy = offY + corners[i].y * drawH
                      val d = hypot(touch.x - hx, touch.y - hy)
                      if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                      }
                    }
                    activeHandleIdx = bestIdx
                  },
                  onDragEnd = { activeHandleIdx = -1 },
                  onDragCancel = { activeHandleIdx = -1 },
                  onDrag = { change, dragAmount ->
                    val idx = activeHandleIdx
                    val bmp = imageBitmap ?: return@detectDragGestures
                    if (idx !in 0..3) return@detectDragGestures
                    change.consume()
                    val (_, _, drawW, drawH) = computeFitRect(canvasSize, bmp.width, bmp.height)
                    if (drawW <= 1f || drawH <= 1f) return@detectDragGestures
                    val cur = corners[idx]
                    val nx = (cur.x + dragAmount.x / drawW).coerceIn(0.002f, 0.998f)
                    val ny = (cur.y + dragAmount.y / drawH).coerceIn(0.002f, 0.998f)
                    corners[idx] = NormPoint(nx, ny)
                  },
                )
              },
        ) {
          Canvas(modifier = Modifier.fillMaxSize()) {
            val bmp = imageBitmap ?: return@Canvas
            val (offX, offY, drawW, drawH) =
              computeFitRect(IntSize(size.width.toInt(), size.height.toInt()), bmp.width, bmp.height)

            drawImage(
              image = bmp,
              dstOffset = IntOffset(offX.roundToInt(), offY.roundToInt()),
              dstSize = IntSize(drawW.roundToInt(), drawH.roundToInt()),
            )

            val pts = corners.map { Offset(offX + it.x * drawW, offY + it.y * drawH) }
            val path =
              Path().apply {
                moveTo(pts[0].x, pts[0].y)
                lineTo(pts[1].x, pts[1].y)
                lineTo(pts[2].x, pts[2].y)
                lineTo(pts[3].x, pts[3].y)
                close()
              }
            drawPath(path = path, color = Color(0x3338BDF8))
            drawPath(path = path, color = Color(0xFF38BDF8), style = Stroke(width = 5f))

            pts.forEachIndexed { idx, p ->
              val isSel = idx == activeHandleIdx
              drawCircle(
                color = if (isSel) Color(0xFFF59E0B) else Color(0xFF0EA5E9),
                radius = if (isSel) 28f else 22f,
                center = p,
              )
              drawCircle(
                color = Color.White,
                radius = if (isSel) 11f else 9f,
                center = p,
              )
            }
          }
        }

        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
            Text("Hủy", color = Color.White)
          }
          Button(
            onClick = { onConfirm(corners.toList()) },
            modifier = Modifier.weight(1f),
          ) {
            Text("Áp dụng làm phẳng")
          }
        }
      }
    }
  }
}

private data class FitRect(val offX: Float, val offY: Float, val drawW: Float, val drawH: Float)

private fun computeFitRect(container: IntSize, imgW: Int, imgH: Int): FitRect {
  if (container.width <= 0 || container.height <= 0 || imgW <= 0 || imgH <= 0) {
    return FitRect(0f, 0f, 1f, 1f)
  }
  val scale = min(container.width.toFloat() / imgW, container.height.toFloat() / imgH)
  val drawW = imgW * scale
  val drawH = imgH * scale
  val offX = (container.width - drawW) / 2f
  val offY = (container.height - drawH) / 2f
  return FitRect(offX, offY, drawW, drawH)
}

/**
 * Manual Fine-Straightening Sliders (ported from Lịch Âm VN: Xoay °, Uốn cong giấy, Nghiêng trên/dưới).
 */
@Composable
fun ManualStraightenDialog(
  initialDeg: Float,
  initialArch: Float,
  initialTiltTop: Float,
  onDismiss: () -> Unit,
  onApply: (deg: Float, arch: Float, tiltTop: Float) -> Unit,
) {
  var deg by remember { mutableFloatStateOf(initialDeg) }
  var arch by remember { mutableFloatStateOf(initialArch) }
  var tiltTop by remember { mutableFloatStateOf(initialTiltTop) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Tinh chỉnh Làm thẳng (Chuẩn Lịch Âm)") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          "Xoay tinh chỉnh: ${String.format(Locale.US, "%.1f°", deg)}",
          fontWeight = FontWeight.Medium,
          style = MaterialTheme.typography.bodySmall,
        )
        Slider(value = deg, onValueChange = { deg = it }, valueRange = -8f..8f)

        Text(
          "Duỗi uốn cong giấy (Arch): ${arch.roundToInt()} px",
          fontWeight = FontWeight.Medium,
          style = MaterialTheme.typography.bodySmall,
        )
        Slider(value = arch, onValueChange = { arch = it }, valueRange = -25f..25f)

        Text(
          "Chỉnh nghiêng mép trên/dưới: ${tiltTop.roundToInt()} px",
          fontWeight = FontWeight.Medium,
          style = MaterialTheme.typography.bodySmall,
        )
        Slider(value = tiltTop, onValueChange = { tiltTop = it }, valueRange = -25f..25f)

        TextButton(
          onClick = {
            deg = 0f
            arch = 0f
            tiltTop = 0f
          }
        ) { Text("Đặt lại về 0") }
      }
    },
    confirmButton = {
      Button(onClick = { onApply(deg, arch, tiltTop) }) { Text("Áp dụng") }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Hủy") }
    },
  )
}
