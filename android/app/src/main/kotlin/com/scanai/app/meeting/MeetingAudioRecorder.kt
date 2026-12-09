package com.scanai.app.meeting

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

    mr.apply {
      setAudioSource(MediaRecorder.AudioSource.MIC)
      setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
      setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
      setAudioSamplingRate(24_000)
      setAudioEncodingBitRate(64_000)
      setOutputFile(outFile.absolutePath)
      prepare()
      start()
    }
    recorder = mr
    currentFile = outFile
    return outFile
  }

  fun stopRecording(): File? {
    val file = currentFile
    recorder?.let { mr ->
      runCatching { mr.stop() }
      runCatching { mr.reset() }
      runCatching { mr.release() }
    }
    recorder = null
    currentFile = null
    return file?.takeIf { it.exists() && it.length() > 0L }
  }

  fun release() {
    stopRecording()
  }
}
