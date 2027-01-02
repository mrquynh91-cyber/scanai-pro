package com.scanai.app.ui.main

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.scanai.app.data.model.EmailAudience
import com.scanai.app.data.model.ExportFormat
import com.scanai.app.data.model.MeetingAnalysisResult
import com.scanai.app.data.model.MeetingStructureBranch
import com.scanai.app.export.PdfToolkit
import com.scanai.app.meeting.MeetingAudioHelper
import java.io.File

@Composable
fun MeetingTabContent(uiState: ScanAiUiState, viewModel: ScanAiViewModel) {
  val context = LocalContext.current
  val view = LocalView.current

  // Keep screen awake while recording so Android / ColorOS never suspends the mic mid-meeting
  DisposableEffect(uiState.isRecordingMeeting) {
    view.keepScreenOn = uiState.isRecordingMeeting
    onDispose {
      view.keepScreenOn = false
    }
  }

  var isPlayingPreview by remember { mutableStateOf(false) }
  var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }

  fun stopPreviewPlayback() {
    mediaPlayerRef?.let { mp ->
      runCatching { if (mp.isPlaying) mp.stop() }
      runCatching { mp.release() }
    }
    mediaPlayerRef = null
    isPlayingPreview = false
  }

  // Stop & release preview player whenever audio changes, a new recording starts, or tab leaves
  DisposableEffect(uiState.recordedAudioPath, uiState.isRecordingMeeting) {
    stopPreviewPlayback()
    onDispose {
      stopPreviewPlayback()
    }
  }

  fun togglePreviewPlayback(audioPath: String) {
    if (isPlayingPreview) {
      stopPreviewPlayback()
      return
    }
    try {
      stopPreviewPlayback()
      val mp =
        MediaPlayer().apply {
          setDataSource(audioPath)
          setOnCompletionListener {
            runCatching { release() }
            mediaPlayerRef = null
            isPlayingPreview = false
          }
          setOnErrorListener { _, _, _ ->
            stopPreviewPlayback()
            true
          }
          prepare()
          start()
        }
      mediaPlayerRef = mp
      isPlayingPreview = true
    } catch (e: Exception) {
      stopPreviewPlayback()
      viewModel.showErrorMessage("Không thể phát thử file âm thanh: ${e.message}")
    }
  }

  val micPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        viewModel.startMeetingRecording()
      } else {
        viewModel.showErrorMessage(
          "Bạn chưa cấp quyền Micro. Vui lòng bật quyền Micro trong Cài đặt ứng dụng để ghi âm cuộc họp."
        )
      }
    }

  val audioPickerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        viewModel.importMeetingAudioUri(uri)
      }
    }

  fun toggleRecording() {
    stopPreviewPlayback()
    if (uiState.isRecordingMeeting) {
      viewModel.stopMeetingRecording()
    } else {
      val hasPerm =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
          PackageManager.PERMISSION_GRANTED
      if (hasPerm) {
        viewModel.startMeetingRecording()
      } else {
        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
      }
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    // Recorder Hero Card
    Card(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(18.dp),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
      Column(
        modifier = Modifier.padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          "Ghi âm Cuộc họp & Sơ đồ cấu trúc AI",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
        Text(
          "Bật ghi âm AI để nghe cuộc họp, tự động chuyển thành văn bản, liệt kê đầu việc và vẽ Sơ đồ cấu trúc cuộc họp.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Recording Timer & Live Badge
        val timeText = MeetingAudioHelper.formatDurationMmSs(uiState.recordingSeconds)

        Surface(
          shape = RoundedCornerShape(24.dp),
          color =
            if (uiState.isRecordingMeeting) Color(0xFFDC2626).copy(alpha = 0.12f)
            else MaterialTheme.colorScheme.surface,
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Box(
              modifier =
                Modifier.size(10.dp)
                  .clip(CircleShape)
                  .background(if (uiState.isRecordingMeeting) Color(0xFFDC2626) else Color.Gray)
            )
            Text(
              text =
                if (uiState.isRecordingMeeting) "ĐANG GHI ÂM • $timeText"
                else if (uiState.recordedAudioPath != null && uiState.recordingSeconds > 0) "Đã sẵn sàng file ghi âm ($timeText)"
                else if (uiState.recordedAudioPath != null) "Đã sẵn sàng file ghi âm"
                else "Sẵn sàng ghi âm • 00:00",
              fontWeight = FontWeight.SemiBold,
              color = if (uiState.isRecordingMeeting) Color(0xFFDC2626) else MaterialTheme.colorScheme.onSurface,
            )
          }
        }

        if (uiState.isRecordingMeeting) {
          Text(
            "Màn hình tự giữ sáng để micro không bị ngắt (hỗ trợ tối đa ~60 phút).",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Button(
            onClick = { toggleRecording() },
            modifier = Modifier.weight(1f).height(50.dp),
            shape = RoundedCornerShape(14.dp),
            colors =
              ButtonDefaults.buttonColors(
                containerColor =
                  if (uiState.isRecordingMeeting) Color(0xFFDC2626)
                  else MaterialTheme.colorScheme.primary
              ),
          ) {
            Icon(
              if (uiState.isRecordingMeeting) Icons.Default.Stop else Icons.Default.Mic,
              contentDescription = null,
            )
            Spacer(Modifier.width(6.dp))
            Text(
              if (uiState.isRecordingMeeting) "Dừng ghi âm" else "Bật ghi âm AI",
              fontWeight = FontWeight.SemiBold,
            )
          }

          OutlinedButton(
            onClick = { audioPickerLauncher.launch(arrayOf("audio/*", "application/ogg")) },
            enabled = !uiState.isRecordingMeeting,
            modifier = Modifier.height(50.dp),
            shape = RoundedCornerShape(14.dp),
          ) {
            Icon(Icons.Default.AudioFile, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Chọn file")
          }
        }

        uiState.recordedAudioPath?.let { path ->
          val audioFile = File(path)
          val displayName = uiState.recordedAudioDisplayName?.takeIf { it.isNotBlank() } ?: audioFile.name
          val sizeLabel = if (audioFile.exists()) PdfToolkit.formatSize(audioFile.length()) else ""
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              IconButton(
                onClick = { togglePreviewPlayback(path) },
                enabled = !uiState.isRecordingMeeting,
                modifier = Modifier.size(36.dp),
              ) {
                Icon(
                  if (isPlayingPreview) Icons.Default.Pause else Icons.Default.PlayArrow,
                  contentDescription = if (isPlayingPreview) "Tạm dừng" else "Nghe thử",
                  tint = MaterialTheme.colorScheme.primary,
                )
              }
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = displayName,
                  style = MaterialTheme.typography.bodySmall,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text =
                    if (isPlayingPreview) "Đang phát thử..."
                    else listOfNotNull(sizeLabel.takeIf { it.isNotBlank() }, "Bấm ▶ để nghe thử").joinToString(" • "),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              IconButton(
                onClick = {
                  stopPreviewPlayback()
                  viewModel.clearRecordedMeetingAudio()
                },
                enabled = !uiState.isRecordingMeeting && !uiState.isAnalyzingMeeting,
                modifier = Modifier.size(32.dp),
              ) {
                Icon(
                  Icons.Default.Close,
                  contentDescription = "Bỏ file ghi âm",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }

        OutlinedTextField(
          value = uiState.meetingNotesInput,
          onValueChange = { viewModel.updateMeetingNotesInput(it) },
          modifier = Modifier.fillMaxWidth(),
          label = { Text("Ghi chú bổ sung (tên dự án, người tham dự - tùy chọn)") },
          minLines = 2,
          maxLines = 4,
        )

        Button(
          onClick = { viewModel.analyzeMeetingWithAi() },
          enabled = !uiState.isRecordingMeeting && !uiState.isAnalyzingMeeting,
          modifier = Modifier.fillMaxWidth().height(52.dp),
          shape = RoundedCornerShape(14.dp),
        ) {
          if (uiState.isAnalyzingMeeting) {
            CircularProgressIndicator(
              modifier = Modifier.size(20.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(Modifier.width(10.dp))
            Text("AI đang nghe & vẽ sơ đồ cuộc họp...")
          } else {
            Icon(Icons.Default.AutoAwesome, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Chuyển Văn bản & Tạo Sơ đồ Cuộc họp", fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }

    // Meeting Result Display
    uiState.meetingResult?.let { result ->
      MeetingResultView(
        result = result,
        isExporting = uiState.isExporting,
        onExport = { viewModel.exportMeetingDocument(it) },
        onDraftEmail = { audience ->
          val summaryText = buildString {
            appendLine("Cuộc họp: ${result.meetingTitle}")
            appendLine("Tóm tắt: ${result.summary}")
            if (result.keyDecisions.isNotEmpty()) {
              appendLine("Quyết định chính:\n- ${result.keyDecisions.joinToString("\n- ")}")
            }
            if (result.actionItems.isNotEmpty()) {
              appendLine(
                "Đầu việc:\n" +
                  result.actionItems.joinToString("\n") {
                    "- ${it.task} (Phụ trách: ${it.owner}, Hạn: ${it.deadline})"
                  }
              )
            }
          }
          viewModel.jumpToQuickEmailFromCurrentContext(summaryText, audience)
        },
      )
    }
  }
}

@Composable
private fun MeetingResultView(
  result: MeetingAnalysisResult,
  isExporting: Boolean,
  onExport: (ExportFormat) -> Unit,
  onDraftEmail: (EmailAudience) -> Unit,
) {
  val branchColors =
    listOf(
      Color(0xFF2563EB),
      Color(0xFF059669),
      Color(0xFFD97706),
      Color(0xFF7C3AED),
      Color(0xFFDB2777),
      Color(0xFF0891B2),
    )

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    // 1. Visual Meeting Mind Map / Structure Diagram Card
    Card(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(16.dp),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
    ) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.AccountTree, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
          Spacer(Modifier.width(8.dp))
          Text(
            "Sơ đồ cấu trúc cuộc họp",
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleMedium,
          )
        }

        // Root Node
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.primary,
        ) {
          Column(modifier = Modifier.padding(12.dp)) {
            Text(
              result.structureMap.centralTopic.ifBlank { result.meetingTitle },
              color = MaterialTheme.colorScheme.onPrimary,
              fontWeight = FontWeight.Bold,
              style = MaterialTheme.typography.titleSmall,
            )
            if (result.summary.isNotBlank()) {
              Spacer(Modifier.height(4.dp))
              Text(
                result.summary,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f),
                style = MaterialTheme.typography.bodySmall,
              )
            }
          }
        }

        // Branch Nodes with vertical connector line
        result.structureMap.branches.forEachIndexed { idx, branch ->
          val accent = branchColors[idx % branchColors.size]
          StructureBranchNode(branch = branch, index = idx + 1, accentColor = accent)
        }

        Text(
          text = "Nội dung tóm tắt do AI tạo tự động, vui lòng kiểm tra lại trước khi sử dụng.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    // 2. Quick 1-Tap Email Report & Export Row
    Card(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(16.dp),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
      Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Hành động nhanh từ biên bản họp", fontWeight = FontWeight.Bold)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = { onDraftEmail(EmailAudience.BOSS) },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Email báo Sếp")
          }
          OutlinedButton(
            onClick = { onDraftEmail(EmailAudience.CLIENT) },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Gửi Khách")
          }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = { onExport(ExportFormat.PDF) },
            enabled = !isExporting,
            modifier = Modifier.weight(1f),
          ) {
            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("PDF")
          }
          OutlinedButton(
            onClick = { onExport(ExportFormat.WORD) },
            enabled = !isExporting,
            modifier = Modifier.weight(1f),
          ) {
            Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Word")
          }
          OutlinedButton(
            onClick = { onExport(ExportFormat.EXCEL) },
            enabled = !isExporting,
            modifier = Modifier.weight(1f),
          ) {
            Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Excel")
          }
          OutlinedButton(
            onClick = { onExport(ExportFormat.POWERPOINT) },
            enabled = !isExporting,
            modifier = Modifier.weight(1f),
          ) {
            Icon(Icons.Default.Slideshow, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("PPT")
          }
        }
      }
    }

    // 3. Decisions & Action Items
    if (result.keyDecisions.isNotEmpty() || result.actionItems.isNotEmpty()) {
      Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          if (result.keyDecisions.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color(0xFF1B8E3E))
              Spacer(Modifier.width(6.dp))
              Text("Quyết định đã chốt", fontWeight = FontWeight.Bold)
            }
            result.keyDecisions.forEach { dec ->
              Text("• $dec", style = MaterialTheme.typography.bodySmall)
            }
          }
          if (result.actionItems.isNotEmpty()) {
            if (result.keyDecisions.isNotEmpty()) HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Default.TaskAlt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
              Spacer(Modifier.width(6.dp))
              Text("Đầu việc cần làm (${result.actionItems.size})", fontWeight = FontWeight.Bold)
            }
            result.actionItems.forEach { item ->
              Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
              ) {
                Column(modifier = Modifier.padding(10.dp)) {
                  Text(item.task, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                  Text(
                    "Phụ trách: ${item.owner} • Hạn: ${item.deadline}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }
        }
      }
    }

    // 4. Full Transcript
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Nội dung cuộc họp (Văn bản AI chuyển đổi)", fontWeight = FontWeight.Bold)
        Text(result.transcript, style = MaterialTheme.typography.bodySmall)
      }
    }
  }
}

@Composable
private fun StructureBranchNode(
  branch: MeetingStructureBranch,
  index: Int,
  accentColor: Color,
) {
  Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
    // Vertical colored tree rail
    Box(
      modifier =
        Modifier.width(4.dp)
          .fillMaxHeight()
          .clip(RoundedCornerShape(2.dp))
          .background(accentColor)
    )
    Spacer(Modifier.width(10.dp))
    Surface(
      modifier = Modifier.weight(1f),
      shape = RoundedCornerShape(12.dp),
      color = accentColor.copy(alpha = 0.08f),
      border = BorderStroke(1.dp, accentColor.copy(alpha = 0.3f)),
    ) {
      Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            "$index. ${branch.topic}",
            fontWeight = FontWeight.Bold,
            color = accentColor,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
          )
          if (branch.owner.isNotBlank()) {
            Surface(
              shape = RoundedCornerShape(8.dp),
              color = accentColor.copy(alpha = 0.16f),
            ) {
              Text(
                branch.owner,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = accentColor,
                fontWeight = FontWeight.Medium,
              )
            }
          }
        }
        branch.subPoints.forEach { point ->
          Text("  ├─ $point", style = MaterialTheme.typography.bodySmall)
        }
      }
    }
  }
}
