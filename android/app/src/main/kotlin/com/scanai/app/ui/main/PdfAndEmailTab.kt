package com.scanai.app.ui.main

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.scanai.app.data.model.EmailAudience
import com.scanai.app.export.PdfCompressionLevel
import java.io.File

@Composable
fun PdfAndEmailTabContent(
  uiState: ScanAiUiState,
  viewModel: ScanAiViewModel,
  onOpenSmartPdfEditorUri: (android.net.Uri) -> Unit = {},
  onOpenSmartPdfEditorFile: (File) -> Unit = {},
) {
  val editPdfPickLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) onOpenSmartPdfEditorUri(uri)
    }

  val mergeLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      if (uris.isNotEmpty()) viewModel.mergeSelectedPdfs(uris)
    }

  val splitPickLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.selectPdfForSplit(uri)
    }

  val compressLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.compressSelectedPdf(uri)
    }

  Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    // ==================== 0. SMART PDF EDITOR (SỬA CHỮ TRỰC TIẾP TRÊN PDF SCAN) ====================
    Card(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(18.dp),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
    ) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
          Spacer(Modifier.width(8.dp))
          Text("Sửa PDF (Chạm sửa chữ trực tiếp)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        }
        Text(
          text = "Mở bất kỳ file PDF scan nào, chạm vào dòng chữ/số liệu để sửa nhanh (tự tẩy nền khớp màu giấy, giữ nguyên 100% con dấu & chữ ký gốc) — chạy offline 100%.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
          onClick = { editPdfPickLauncher.launch(arrayOf("application/pdf")) },
          modifier = Modifier.fillMaxWidth().height(48.dp),
          shape = RoundedCornerShape(12.dp),
        ) {
          Icon(Icons.Default.Edit, contentDescription = null)
          Spacer(Modifier.width(8.dp))
          Text("Mở file PDF để sửa chữ", fontWeight = FontWeight.SemiBold)
        }

        val recentPdf =
          uiState.lastPdfToolOutcome?.outputFile?.takeIf { it.exists() && it.extension.equals("pdf", true) }
            ?: uiState.lastExportedFile?.takeIf { it.exists() && it.extension.equals("pdf", true) }
        if (recentPdf != null) {
          OutlinedButton(
            onClick = { onOpenSmartPdfEditorFile(recentPdf) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Sửa nhanh: ${recentPdf.name}", maxLines = 1)
          }
        }
      }
    }

    // ==================== 1. PDF TOOLKIT ====================
    Card(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(18.dp),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.PictureAsPdf, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
          Spacer(Modifier.width(8.dp))
          Text("Công cụ PDF (Ghép • Tách • Nén gửi Zalo)", fontWeight = FontWeight.Bold)
        }

        if (uiState.isRunningPdfTool) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text("Đang xử lý file PDF...", style = MaterialTheme.typography.bodySmall)
          }
        }

        // Merge PDFs
        Button(
          onClick = { mergeLauncher.launch(arrayOf("application/pdf")) },
          enabled = !uiState.isRunningPdfTool,
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(12.dp),
        ) {
          Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = null)
          Spacer(Modifier.width(8.dp))
          Text("Ghép nhiều file PDF thành 1 file")
        }

        HorizontalDivider()

        // Split PDF
        Text("Tách trang PDF", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = { splitPickLauncher.launch(arrayOf("application/pdf")) },
            enabled = !uiState.isRunningPdfTool,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(Icons.AutoMirrored.Filled.CallSplit, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
              if (uiState.splitPdfName.isNotBlank()) "${uiState.splitPdfName} (${uiState.splitPdfTotalPages} tr)"
              else "Chọn PDF cần tách",
              maxLines = 1,
            )
          }
        }
        if (uiState.splitPdfUri != null) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            OutlinedTextField(
              value = uiState.splitPageRange,
              onValueChange = { viewModel.updateSplitPageRange(it) },
              modifier = Modifier.weight(1f),
              label = { Text("Trang cần tách (vd: 1-3, 5)") },
              singleLine = true,
            )
            Button(
              onClick = { viewModel.executeSplitPdf() },
              enabled = !uiState.isRunningPdfTool,
              shape = RoundedCornerShape(12.dp),
            ) {
              Text("Tách")
            }
          }
        }

        HorizontalDivider()

        // Compress PDF for Zalo / Email
        Text("Nén nhẹ file PDF để gửi Zalo / Email", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          PdfCompressionLevel.entries.forEach { level ->
            FilterChip(
              selected = level == uiState.compressLevel,
              onClick = { viewModel.selectCompressLevel(level) },
              label = { Text(level.labelVi) },
            )
          }
        }
        OutlinedButton(
          onClick = { compressLauncher.launch(arrayOf("application/pdf")) },
          enabled = !uiState.isRunningPdfTool,
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(12.dp),
        ) {
          Icon(Icons.Default.Compress, contentDescription = null)
          Spacer(Modifier.width(8.dp))
          Text("Chọn PDF để nén nhẹ ngay")
        }

        // Result banner with 1-tap Share to Zalo/Email
        uiState.lastPdfToolOutcome?.let { outcome ->
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF1B8E3E).copy(alpha = 0.10f),
            border = BorderStroke(1.dp, Color(0xFF1B8E3E).copy(alpha = 0.35f)),
          ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Text(outcome.summary, fontWeight = FontWeight.SemiBold, color = Color(0xFF1B8E3E), style = MaterialTheme.typography.bodySmall)
              Button(
                onClick = { viewModel.shareLastPdfOutcome() },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
              ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Gửi ngay qua Zalo / Email")
              }
            }
          }
        }
      }
    }

    // ==================== 2. 1-TAP QUICK EMAIL AI ====================
    Card(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(18.dp),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
    ) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Email, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text("1 chạm viết Email AI", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
          }
          OutlinedButton(
            onClick = { viewModel.fillEmailSourceFromLatestWork() },
            shape = RoundedCornerShape(10.dp),
          ) {
            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Lấy từ Scan/Họp", style = MaterialTheme.typography.labelMedium)
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          EmailAudience.entries.forEach { aud ->
            FilterChip(
              selected = aud == uiState.emailAudience,
              onClick = { viewModel.selectEmailAudience(aud) },
              label = { Text(aud.labelVi) },
            )
          }
        }

        OutlinedTextField(
          value = uiState.emailSourceContent,
          onValueChange = { viewModel.updateEmailSourceContent(it) },
          modifier = Modifier.fillMaxWidth().height(120.dp),
          label = { Text("Nội dung nguồn (từ biên bản họp / tài liệu scan)") },
        )

        OutlinedTextField(
          value = uiState.emailExtraInstruction,
          onValueChange = { viewModel.updateEmailExtraInstruction(it) },
          modifier = Modifier.fillMaxWidth(),
          label = { Text("Yêu cầu thêm (vd: xin duyệt ngân sách trước thứ 6)") },
          singleLine = true,
        )

        Button(
          onClick = { viewModel.draftQuickEmailWithAi() },
          enabled = !uiState.isDraftingEmail,
          modifier = Modifier.fillMaxWidth().height(50.dp),
          shape = RoundedCornerShape(14.dp),
        ) {
          if (uiState.isDraftingEmail) {
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(Modifier.width(8.dp))
            Text("AI đang soạn Email...")
          } else {
            Icon(Icons.Default.AutoAwesome, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("1 chạm soạn Email (${uiState.emailAudience.labelVi})", fontWeight = FontWeight.SemiBold)
          }
        }

        uiState.emailDraft?.let { draft ->
          HorizontalDivider()
          Text("Bản nháp Email (${draft.toneSummary})", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
          OutlinedTextField(
            value = draft.subject,
            onValueChange = { viewModel.updateDraftSubject(it) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Tiêu đề (Subject)") },
            singleLine = true,
          )
          OutlinedTextField(
            value = draft.body,
            onValueChange = { viewModel.updateDraftBody(it) },
            modifier = Modifier.fillMaxWidth().height(210.dp),
            label = { Text("Nội dung Email") },
          )
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = { viewModel.openDraftInEmailApp() },
              modifier = Modifier.weight(1f),
              shape = RoundedCornerShape(12.dp),
            ) {
              Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Mở app Email")
            }
            OutlinedButton(
              onClick = { viewModel.copyDraftEmail() },
              modifier = Modifier.weight(1f),
              shape = RoundedCornerShape(12.dp),
            ) {
              Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Sao chép")
            }
          }
        }
      }
    }
  }
}
