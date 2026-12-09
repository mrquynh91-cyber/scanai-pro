package com.scanai.app.ui.main

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.ContactPage
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import java.io.File

@Composable
fun BusinessCardTabContent(
  uiState: ScanAiUiState,
  viewModel: ScanAiViewModel,
  onScanCardCamera: () -> Unit,
  onPickCardGallery: () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
        Icon(
          Icons.Default.ContactPage,
          contentDescription = null,
          modifier = Modifier.size(54.dp),
          tint = MaterialTheme.colorScheme.primary,
        )
        Text(
          "Quét Danh thiếp → Lưu Danh bạ",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
        Text(
          "Chụp danh thiếp đối tác, AI tự động tách Tên, Chức vụ, Công ty, SĐT, Email và cho phép bấm 1 chạm lưu thẳng vào Danh bạ điện thoại.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Button(
            onClick = onScanCardCamera,
            enabled = !uiState.isScanningCard,
            modifier = Modifier.weight(1f).height(50.dp),
            shape = RoundedCornerShape(14.dp),
          ) {
            Icon(Icons.Default.AddAPhoto, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Chụp Danh thiếp")
          }
          OutlinedButton(
            onClick = onPickCardGallery,
            enabled = !uiState.isScanningCard,
            modifier = Modifier.height(50.dp),
            shape = RoundedCornerShape(14.dp),
          ) {
            Icon(Icons.Default.PhotoLibrary, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Thư viện")
          }
        }
      }
    }

    uiState.businessCardImagePath?.let { imgPath ->
      Box(
        modifier =
          Modifier.fillMaxWidth()
            .height(210.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF141414)),
        contentAlignment = Alignment.Center,
      ) {
        AsyncImage(
          model = File(imgPath),
          contentDescription = "Ảnh danh thiếp",
          modifier = Modifier.fillMaxWidth().height(210.dp),
          contentScale = ContentScale.Fit,
        )
        if (uiState.isScanningCard) {
          Box(
            modifier = Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center,
          ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              CircularProgressIndicator(color = Color.White)
              Spacer(Modifier.height(8.dp))
              Text("AI đang đọc thông tin danh thiếp...", color = Color.White)
            }
          }
        }
      }
    }

    uiState.businessCardResult?.let { card ->
      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            "Thông tin đối tác (có thể chỉnh sửa trước khi lưu)",
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleSmall,
          )

          OutlinedTextField(
            value = card.fullName,
            onValueChange = { viewModel.updateBusinessCard(card.copy(fullName = it)) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Họ và tên") },
            singleLine = true,
          )
          OutlinedTextField(
            value = card.jobTitle,
            onValueChange = { viewModel.updateBusinessCard(card.copy(jobTitle = it)) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Chức vụ") },
            singleLine = true,
          )
          OutlinedTextField(
            value = card.company,
            onValueChange = { viewModel.updateBusinessCard(card.copy(company = it)) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Công ty / Tổ chức") },
            singleLine = true,
          )
          OutlinedTextField(
            value = card.phones.joinToString(", "),
            onValueChange = { text ->
              val list = text.split(",").map { it.trim() }.filter { it.isNotEmpty() }
              viewModel.updateBusinessCard(card.copy(phones = list))
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Số điện thoại (cách nhau dấu phẩy)") },
            singleLine = true,
          )
          OutlinedTextField(
            value = card.emails.joinToString(", "),
            onValueChange = { text ->
              val list = text.split(",").map { it.trim() }.filter { it.isNotEmpty() }
              viewModel.updateBusinessCard(card.copy(emails = list))
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Email") },
            singleLine = true,
          )
          OutlinedTextField(
            value = card.address,
            onValueChange = { viewModel.updateBusinessCard(card.copy(address = it)) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Địa chỉ") },
            maxLines = 2,
          )
          OutlinedTextField(
            value = card.website,
            onValueChange = { viewModel.updateBusinessCard(card.copy(website = it)) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Website") },
            singleLine = true,
          )

          Button(
            onClick = { viewModel.saveBusinessCardToContacts() },
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(14.dp),
          ) {
            Icon(Icons.Default.PersonAdd, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("1 chạm Lưu vào Danh bạ điện thoại", fontWeight = FontWeight.Bold)
          }
        }
      }
    }
  }
}
