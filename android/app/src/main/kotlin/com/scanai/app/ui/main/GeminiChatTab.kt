package com.scanai.app.ui.main

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.scanai.app.data.model.ChatContextPin
import com.scanai.app.data.model.ChatMessage
import com.scanai.app.data.model.SavedChatSession
import com.scanai.app.meeting.MeetingAudioRecorder
import com.scanai.app.util.DeviceActionHelper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun GeminiChatTabContent(
  uiState: ScanAiUiState,
  viewModel: ScanAiViewModel,
  onOpenSettings: () -> Unit,
) {
  val context = LocalContext.current
  val keyboardController = LocalSoftwareKeyboardController.current

  var inputText by remember { mutableStateOf("") }
  var pendingImageUri by remember { mutableStateOf<Uri?>(null) }
  var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
  var showImageMenu by remember { mutableStateOf(false) }
  var contextMenuExpanded by remember { mutableStateOf(false) }
  var showSaveDialog by remember { mutableStateOf(false) }
  var showHistoryDialog by remember { mutableStateOf(false) }
  var reportingMessage by remember { mutableStateOf<ChatMessage?>(null) }

  // In-app voice dictation into chat box (identical philosophy to Hiểu Đơn: never auto-sends)
  val voiceRecorder = remember(context) { MeetingAudioRecorder(context) }
  var isRecordingVoice by remember { mutableStateOf(false) }
  var isTranscribingVoice by remember { mutableStateOf(false) }
  var voiceSeconds by remember { mutableIntStateOf(0) }

  val listState = rememberLazyListState()

  DisposableEffect(Unit) {
    onDispose { voiceRecorder.release() }
  }

  LaunchedEffect(isRecordingVoice) {
    if (isRecordingVoice) {
      voiceSeconds = 0
      while (isRecordingVoice) {
        delay(1000L)
        voiceSeconds++
        if (voiceSeconds >= 60) {
          isRecordingVoice = false
          val f = voiceRecorder.stopRecording()
          if (f != null) {
            isTranscribingVoice = true
            viewModel.transcribeVoiceForChat(f) { text ->
              isTranscribingVoice = false
              if (text.isNotBlank()) {
                inputText = if (inputText.isBlank()) text else "${inputText.trimEnd()} $text"
              }
            }
          }
        }
      }
    }
  }

  LaunchedEffect(uiState.chatMessages.size, uiState.isChatReplying) {
    if (uiState.chatMessages.isNotEmpty()) {
      listState.animateScrollToItem(uiState.chatMessages.size)
    }
  }

  val galleryLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
      if (uri != null) pendingImageUri = uri
    }

  val takePhotoLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
      val uri = pendingCameraUri
      if (success && uri != null) pendingImageUri = uri
    }

  fun launchChatCamera() {
    val dir = File(context.cacheDir, "chat_captures").apply { mkdirs() }
    val photoFile = File(dir, "chat_${System.currentTimeMillis()}.jpg")
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photoFile)
    pendingCameraUri = uri
    takePhotoLauncher.launch(uri)
  }

  val micPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        runCatching { voiceRecorder.startRecording() }
          .onSuccess { isRecordingVoice = true }
          .onFailure { viewModel.showInfoMessage("Không mở được micro: ${it.message}") }
      } else {
        viewModel.showInfoMessage("Cần cấp quyền Micro để nhập giọng nói vào ô chat.")
      }
    }

  fun toggleVoiceInput() {
    if (isRecordingVoice) {
      isRecordingVoice = false
      val f = voiceRecorder.stopRecording()
      if (f != null) {
        isTranscribingVoice = true
        viewModel.transcribeVoiceForChat(f) { transcript ->
          isTranscribingVoice = false
          if (transcript.isNotBlank()) {
            inputText = if (inputText.isBlank()) transcript else "${inputText.trimEnd()} $transcript"
          } else {
            viewModel.showInfoMessage("Chưa nghe rõ giọng nói, bạn thử nói lại nhé.")
          }
        }
      }
    } else {
      val granted =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
          PackageManager.PERMISSION_GRANTED
      if (granted) {
        runCatching { voiceRecorder.startRecording() }
          .onSuccess { isRecordingVoice = true }
          .onFailure { viewModel.showInfoMessage("Không mở được micro: ${it.message}") }
      } else {
        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
      }
    }
  }

  val quickSuggestions =
    remember(uiState.chatContextPin) {
      when (uiState.chatContextPin) {
        ChatContextPin.CURRENT_SCAN ->
          listOf(
            "Tóm tắt ngắn gọn tài liệu đang scan",
            "Kiểm tra lại các con số và phép tính",
            "Viết lại đoạn văn bản cho chuyên nghiệp hơn",
            "Trích xuất danh sách thông tin quan trọng",
          )
        ChatContextPin.CONTRACT_REVIEW ->
          listOf(
            "Điều khoản nào rủi ro nhất cần sửa ngay?",
            "Viết đoạn đề xuất sửa điều khoản phạt vi phạm",
            "Giải thích điều khoản thanh toán bằng ngôn ngữ dễ hiểu",
          )
        ChatContextPin.MEETING_MINUTES ->
          listOf(
            "Liệt kê việc cần làm gấp nhất tuần này",
            "Tóm tắt cuộc họp trong 3 gạch đầu dòng",
            "Những điểm nào còn chưa thống nhất?",
          )
        ChatContextPin.AUTO_NONE ->
          listOf(
            "Kiểm tra giúp tôi phép tính & dấu câu đoạn này",
            "Dịch đoạn văn sang tiếng Anh thương mại",
            "Gợi ý mẫu email báo cáo tiến độ cho sếp",
            "Cách tính VAT 8% và 10% trên hóa đơn",
          )
      }
    }

  fun submitCurrentInput() {
    if (uiState.isChatReplying) return
    val text = inputText.trim()
    val img = pendingImageUri
    if (text.isEmpty() && img == null) return
    keyboardController?.hide()
    inputText = ""
    pendingImageUri = null
    viewModel.sendGeminiChatMessage(text, img)
  }

  Column(modifier = Modifier.fillMaxSize().imePadding()) {
    // 1. Compact Header Bar (Hiểu Đơn style)
    Surface(
      color = MaterialTheme.colorScheme.surface,
      tonalElevation = 2.dp,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
          Box(
            modifier =
              Modifier.size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              Icons.Default.AutoAwesome,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(20.dp),
            )
          }
          Spacer(Modifier.width(10.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) "Trợ lý Hỏi đáp AI" else "Hỏi đáp Gemini AI",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
            )
            Box {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { contextMenuExpanded = true },
              ) {
                Text(
                  text = "${uiState.chatContextPin.labelVi} • ${uiState.geminiModelName}",
                  style = MaterialTheme.typography.bodySmall,
                  color =
                    if (uiState.chatContextPin != ChatContextPin.AUTO_NONE)
                      MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                  Icons.Default.ArrowDropDown,
                  contentDescription = "Chọn ngữ cảnh",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(18.dp),
                )
              }
              DropdownMenu(
                expanded = contextMenuExpanded,
                onDismissRequest = { contextMenuExpanded = false },
              ) {
                ChatContextPin.entries.forEach { pin ->
                  DropdownMenuItem(
                    text = {
                      Text(
                        pin.labelVi,
                        fontWeight =
                          if (pin == uiState.chatContextPin) FontWeight.Bold else FontWeight.Normal,
                      )
                    },
                    onClick = {
                      viewModel.selectChatContextPin(pin)
                      contextMenuExpanded = false
                    },
                  )
                }
              }
            }
          }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
          if (uiState.chatMessages.isNotEmpty()) {
            IconButton(onClick = { showSaveDialog = true }) {
              Icon(
                Icons.Default.BookmarkAdd,
                contentDescription = "Lưu lịch sử chat",
                tint = MaterialTheme.colorScheme.primary,
              )
            }
          }
          IconButton(onClick = { showHistoryDialog = true }) {
            Icon(
              Icons.Default.History,
              contentDescription = "Lịch sử đã lưu",
              tint =
                if (uiState.savedChatSessions.isNotEmpty()) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (uiState.chatMessages.isNotEmpty()) {
            IconButton(onClick = { viewModel.clearCurrentChat() }) {
              Icon(
                Icons.Default.DeleteSweep,
                contentDescription = "Cuộc trò chuyện mới",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          FilledTonalIconButton(onClick = onOpenSettings) {
            Icon(
              Icons.Default.Settings,
              contentDescription = "Cài đặt Server",
              tint = MaterialTheme.colorScheme.primary,
            )
          }
        }
      }
    }

    HorizontalDivider()

    // 2. Scrollable Chat History Feed
    LazyColumn(
      state = listState,
      modifier = Modifier.weight(1f).fillMaxWidth(),
      contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (uiState.chatMessages.isEmpty()) {
        item {
          Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors =
              CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
              ),
          ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Text(
                text = if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) "Trợ lý AI — ScanAI Pro" else "Trợ lý Gemini AI — Scan AI",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
              )
              Text(
                text = "Hỏi đáp trực tiếp mọi vấn đề về tài liệu scan, hóa đơn, phép tính, hợp đồng, dịch Anh–Việt hay biên bản cuộc họp bằng cách gõ chữ, gửi ảnh chụp hoặc bấm Micro nói trực tiếp!",
                style = MaterialTheme.typography.bodyMedium,
              )
              if (uiState.savedChatSessions.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                FilledTonalButton(
                  onClick = { showHistoryDialog = true },
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                  Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(17.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("Xem lịch sử đã lưu (${uiState.savedChatSessions.size})")
                }
              }
            }
          }
        }
      } else {
        items(uiState.chatMessages, key = { it.id }) { msg ->
          GeminiChatBubble(
            msg = msg,
            onCopy = {
              DeviceActionHelper.copyToClipboard(context, "Gemini AI", msg.text)
              viewModel.showInfoMessage("Đã sao chép câu trả lời.")
            },
            onReport = { reportingMessage = msg },
          )
        }
        item(key = "save_chat_row") {
          Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.Center,
          ) {
            OutlinedButton(
              onClick = { showSaveDialog = true },
              contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
              Icon(
                Icons.Default.BookmarkAdd,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(17.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text("Lưu lịch sử cuộc trò chuyện này")
            }
          }
        }
      }

      if (uiState.isChatReplying) {
        item {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(vertical = 4.dp),
          ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text(
              if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
                "Trợ lý AI đang trả lời..."
              } else {
                "Gemini AI (${uiState.geminiModelName}) đang trả lời..."
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    // 3. Bottom Dock: Quick Suggestions + Voice Status + Pending Image + Input Box
    Surface(
      color = MaterialTheme.colorScheme.surface,
      tonalElevation = 2.dp,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column {
        HorizontalDivider()

        AnimatedVisibility(visible = !isRecordingVoice && !isTranscribingVoice) {
          LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(quickSuggestions) { suggestion ->
              AssistChip(
                onClick = {
                  if (!uiState.isChatReplying) {
                    keyboardController?.hide()
                    viewModel.sendGeminiChatMessage(suggestion)
                  }
                },
                label = {
                  Text(suggestion, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                },
              )
            }
          }
        }

        AnimatedVisibility(visible = isRecordingVoice || isTranscribingVoice) {
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .background(Color(0xFFDC2626).copy(alpha = 0.08f))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              if (isTranscribingVoice) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Đang chuyển giọng nói thành chữ...", style = MaterialTheme.typography.bodySmall)
              } else {
                Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFDC2626)))
                Spacer(Modifier.width(8.dp))
                Text(
                  "Đang nghe giọng nói (${voiceSeconds}s)... Bấm Dừng để chèn vào ô chat",
                  style = MaterialTheme.typography.bodySmall,
                  color = Color(0xFFDC2626),
                  fontWeight = FontWeight.Medium,
                )
              }
            }
          }
        }

        // Pending image thumbnail
        pendingImageUri?.let { uri ->
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Box {
              AsyncImage(
                model = uri,
                contentDescription = "Ảnh đính kèm",
                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)),
                contentScale = ContentScale.Crop,
              )
              IconButton(
                onClick = { pendingImageUri = null },
                modifier =
                  Modifier.align(Alignment.TopEnd)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f)),
              ) {
                Icon(
                  Icons.Default.Close,
                  contentDescription = "Bỏ ảnh",
                  tint = Color.White,
                  modifier = Modifier.size(14.dp),
                )
              }
            }
            Spacer(Modifier.width(10.dp))
            Text(
              "Đã đính kèm ảnh • Nhập câu hỏi hoặc bấm Gửi ngay",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        // Main Chat Input Row
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Box {
            IconButton(onClick = { showImageMenu = true }) {
              Icon(
                Icons.Default.AddPhotoAlternate,
                contentDescription = "Đính kèm ảnh",
                tint = MaterialTheme.colorScheme.primary,
              )
            }
            DropdownMenu(expanded = showImageMenu, onDismissRequest = { showImageMenu = false }) {
              DropdownMenuItem(
                leadingIcon = { Icon(Icons.Default.CameraAlt, contentDescription = null) },
                text = { Text("Chụp ảnh ngay") },
                onClick = {
                  showImageMenu = false
                  launchChatCamera()
                },
              )
              DropdownMenuItem(
                leadingIcon = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                text = { Text("Chọn ảnh từ Thư viện") },
                onClick = {
                  showImageMenu = false
                  galleryLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                  )
                },
              )
            }
          }

          IconButton(onClick = { toggleVoiceInput() }, enabled = !isTranscribingVoice) {
            Icon(
              imageVector = if (isRecordingVoice) Icons.Default.Stop else Icons.Default.Mic,
              contentDescription = "Nhập giọng nói",
              tint = if (isRecordingVoice) Color(0xFFDC2626) else MaterialTheme.colorScheme.primary,
            )
          }

          OutlinedTextField(
            value = inputText,
            onValueChange = { inputText = it },
            modifier = Modifier.weight(1f),
            placeholder = {
              Text(if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) "Hỏi Trợ lý AI..." else "Hỏi Gemini AI...")
            },
            maxLines = 4,
            shape = RoundedCornerShape(22.dp),
          )

          FilledIconButton(
            onClick = { submitCurrentInput() },
            enabled = !uiState.isChatReplying && (inputText.isNotBlank() || pendingImageUri != null),
          ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Gửi")
          }
        }
      }
    }
  }

  if (showSaveDialog) {
    var sessionTitle by remember {
      mutableStateOf(
        uiState.chatMessages.firstOrNull { it.isUser }?.text?.take(42)
          ?: if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) "Hội thoại Trợ lý AI" else "Hội thoại Gemini AI"
      )
    }
    AlertDialog(
      onDismissRequest = { showSaveDialog = false },
      title = { Text("Lưu lịch sử trò chuyện") },
      text = {
        OutlinedTextField(
          value = sessionTitle,
          onValueChange = { sessionTitle = it },
          label = { Text("Tên cuộc trò chuyện") },
          singleLine = true,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            viewModel.saveCurrentChatSession(sessionTitle)
            showSaveDialog = false
          }
        ) { Text("Lưu") }
      },
      dismissButton = { TextButton(onClick = { showSaveDialog = false }) { Text("Hủy") } },
    )
  }

  if (showHistoryDialog) {
    SavedChatHistoryDialog(
      sessions = uiState.savedChatSessions,
      onDismiss = { showHistoryDialog = false },
      onLoad = { session ->
        viewModel.loadSavedChatSession(session)
        showHistoryDialog = false
      },
      onDelete = { id -> viewModel.deleteSavedChatSession(id) },
    )
  }
  reportingMessage?.let { targetMsg ->
    val reasons =
      listOf(
        "Thông tin sai lệch / không chính xác",
        "Nội dung không phù hợp / nhạy cảm",
        "Lỗi hiển thị / định dạng",
      )
    AlertDialog(
      onDismissRequest = { reportingMessage = null },
      title = { Text("Báo cáo nội dung AI", fontWeight = FontWeight.Bold) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Chọn lý do báo cáo câu trả lời AI này:",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          reasons.forEach { reason ->
            OutlinedButton(
              onClick = {
                viewModel.reportAiMessage(targetMsg.id, reason)
                reportingMessage = null
              },
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text(reason)
            }
          }
        }
      },
      confirmButton = {},
      dismissButton = {
        TextButton(onClick = { reportingMessage = null }) { Text("Đóng") }
      },
    )
  }
}

@Composable
private fun GeminiChatBubble(
  msg: ChatMessage,
  onCopy: () -> Unit,
  onReport: () -> Unit = {},
) {
  val alignment = if (msg.isUser) Alignment.CenterEnd else Alignment.CenterStart
  val bubbleColor =
    if (msg.isUser) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.surfaceVariant
  val textColor =
    if (msg.isUser) MaterialTheme.colorScheme.onPrimary
    else MaterialTheme.colorScheme.onSurface

  Box(modifier = Modifier.fillMaxWidth(), contentAlignment = alignment) {
    Surface(
      shape =
        RoundedCornerShape(
          topStart = 16.dp,
          topEnd = 16.dp,
          bottomStart = if (msg.isUser) 16.dp else 4.dp,
          bottomEnd = if (msg.isUser) 4.dp else 16.dp,
        ),
      color = bubbleColor,
      modifier = Modifier.fillMaxWidth(if (msg.isUser) 0.84f else 0.92f),
    ) {
      Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        msg.imagePath?.let { path ->
          AsyncImage(
            model = File(path),
            contentDescription = "Ảnh đã gửi",
            modifier = Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Crop,
          )
        }
        Text(
          text = parseSimpleMarkdownBold(msg.text),
          color = textColor,
          style = MaterialTheme.typography.bodyMedium,
        )
        if (!msg.isUser) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "AI chỉ mang tính tham khảo",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
              IconButton(onClick = onReport, modifier = Modifier.size(26.dp)) {
                Icon(
                  Icons.Default.Flag,
                  contentDescription = "Báo cáo nội dung AI",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(15.dp),
                )
              }
              IconButton(onClick = onCopy, modifier = Modifier.size(26.dp)) {
                Icon(
                  Icons.Default.ContentCopy,
                  contentDescription = "Sao chép",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(15.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}

private fun parseSimpleMarkdownBold(text: String): AnnotatedString {
  return buildAnnotatedString {
    var idx = 0
    while (idx < text.length) {
      val start = text.indexOf("**", idx)
      if (start == -1) {
        append(text.substring(idx))
        break
      }
      if (start > idx) append(text.substring(idx, start))
      val end = text.indexOf("**", start + 2)
      if (end == -1) {
        append(text.substring(start))
        break
      }
      withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
        append(text.substring(start + 2, end))
      }
      idx = end + 2
    }
  }
}

@Composable
private fun SavedChatHistoryDialog(
  sessions: List<SavedChatSession>,
  onDismiss: () -> Unit,
  onLoad: (SavedChatSession) -> Unit,
  onDelete: (String) -> Unit,
) {
  val dateFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
          "Lịch sử Trợ lý AI đã lưu (${sessions.size})"
        } else {
          "Lịch sử Gemini AI đã lưu (${sessions.size})"
        }
      )
    },
    text = {
      if (sessions.isEmpty()) {
        Text("Chưa có cuộc trò chuyện nào được lưu.")
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          sessions.take(10).forEach { session ->
            Surface(
              modifier = Modifier.fillMaxWidth().clickable { onLoad(session) },
              shape = RoundedCornerShape(10.dp),
              color = MaterialTheme.colorScheme.surfaceVariant,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
              Row(
                modifier = Modifier.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    session.title,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    "${dateFmt.format(Date(session.savedAtMs))} • ${session.messages.size} tin nhắn",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                IconButton(onClick = { onDelete(session.id) }) {
                  Icon(
                    Icons.Default.Delete,
                    contentDescription = "Xóa",
                    tint = Color(0xFFDC2626),
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
  )
}
