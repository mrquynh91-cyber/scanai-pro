package com.scanai.app.meeting

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object MeetingAudioHelper {
  /**
   * Cloudflare Worker proxy caps request body at 20 MB.
   * Base64 inflates raw binary by ~33.3%, leaving ~14.5 MB safe ceiling for raw audio
   * (~60 minutes of 32 kbps mono AAC voice recording).
   */
  const val MAX_UPLOAD_AUDIO_BYTES: Long = 14_500_000L
  const val MIN_VALID_AUDIO_BYTES: Long = 1_024L
  const val MAX_RECORDING_SECONDS: Int = 3_600

  /**
   * Maps Android/OEM MIME types (e.g. ColorOS `audio/x-m4a`, `audio/mp4a-latm`, `application/octet-stream`)
   * and filename extensions into canonical MIME types accepted by Gemini `inlineData`.
   */
  fun normalizeGeminiAudioMime(rawMime: String?, fileName: String? = null): String {
    val mime = rawMime?.trim()?.lowercase(Locale.US)?.substringBefore(';').orEmpty()
    val ext = fileName?.trim()?.lowercase(Locale.US)?.substringAfterLast('.', "").orEmpty()

    return when {
      mime in setOf("audio/mp4", "audio/m4a", "audio/x-m4a", "audio/mp4a-latm", "video/mp4") -> "audio/mp4"
      mime in setOf("audio/mpeg", "audio/mp3", "audio/x-mp3", "audio/mpeg3") -> "audio/mpeg"
      mime in setOf("audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave") -> "audio/wav"
      mime in setOf("audio/aac", "audio/x-aac", "audio/aac-adts") -> "audio/aac"
      mime in setOf("audio/ogg", "audio/opus", "application/ogg") -> "audio/ogg"
      mime in setOf("audio/flac", "audio/x-flac") -> "audio/flac"
      mime in setOf("audio/webm", "video/webm") -> "audio/webm"
      mime in setOf("audio/aiff", "audio/x-aiff") -> "audio/aiff"
      ext in setOf("m4a", "mp4") -> "audio/mp4"
      ext == "mp3" -> "audio/mpeg"
      ext == "wav" -> "audio/wav"
      ext == "aac" -> "audio/aac"
      ext in setOf("ogg", "oga", "opus") -> "audio/ogg"
      ext == "flac" -> "audio/flac"
      ext == "webm" -> "audio/webm"
      ext in setOf("aif", "aiff") -> "audio/aiff"
      else -> "audio/mp4"
    }
  }

  fun extensionForAudioMime(normalizedMime: String): String =
    when (normalizedMime.lowercase(Locale.US)) {
      "audio/mpeg", "audio/mp3" -> "mp3"
      "audio/wav" -> "wav"
      "audio/aac" -> "aac"
      "audio/ogg" -> "ogg"
      "audio/flac" -> "flac"
      "audio/webm" -> "webm"
      "audio/aiff" -> "aiff"
      else -> "m4a"
    }

  fun validateAudioFileSize(sizeBytes: Long): String? {
    if (sizeBytes < MIN_VALID_AUDIO_BYTES) {
      return "File ghi âm quá ngắn hoặc không có dữ liệu âm thanh. Vui lòng ghi lại lâu hơn 1 giây."
    }
    if (sizeBytes > MAX_UPLOAD_AUDIO_BYTES) {
      val mb = String.format(Locale.US, "%.1f", sizeBytes / (1024.0 * 1024.0))
      return "File âm thanh quá lớn ($mb MB). Giới hạn tối đa là 14.5 MB (~60 phút ghi âm chuẩn app). Hãy cắt nhỏ hoặc chọn file nhẹ hơn."
    }
    return null
  }

  fun formatDurationMmSs(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
  }
}

class MeetingAudioRecorder(private val context: Context) {
  private var recorder: MediaRecorder? = null
  private var currentFile: File? = null

  fun startRecording(): File {
    stopRecording()
    val audioDir = File(context.cacheDir, "meetings").apply { mkdirs() }
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val outFile = File(audioDir, "meeting_$stamp.m4a")

    val mr =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        MediaRecorder(context)
      } else {
        @Suppress("DEPRECATION")
        MediaRecorder()
      }

    try {
      mr.apply {
        setAudioSource(MediaRecorder.AudioSource.MIC)
        setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        setAudioChannels(1)
        // 16 kHz / 32 kbps mono AAC: crystal-clear speech for Gemini AI while fitting ~60 min in 14 MB
        setAudioSamplingRate(16_000)
        setAudioEncodingBitRate(32_000)
        setMaxFileSize(MeetingAudioHelper.MAX_UPLOAD_AUDIO_BYTES - 250_000L)
        setOutputFile(outFile.absolutePath)
        prepare()
        start()
      }
      recorder = mr
      currentFile = outFile
      return outFile
    } catch (t: Throwable) {
      runCatching { mr.reset() }
      runCatching { mr.release() }
      runCatching { outFile.delete() }
      recorder = null
      currentFile = null
      throw t
    }
  }

  fun stopRecording(): File? {
    val file = currentFile
    val mr = recorder
    recorder = null
    currentFile = null
    if (mr == null) return null

    val stoppedCleanly = runCatching { mr.stop() }.isSuccess
    runCatching { mr.reset() }
    runCatching { mr.release() }

    if (!stoppedCleanly) {
      // Stopping < 1s or hardware abort leaves a corrupt MP4 without moov atom — discard cleanly
      runCatching { file?.delete() }
      return null
    }
    return file?.takeIf { it.exists() && it.length() >= MeetingAudioHelper.MIN_VALID_AUDIO_BYTES }
  }

  fun release() {
    stopRecording()
  }
}
