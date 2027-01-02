package com.scanai.app.meeting

import com.scanai.app.data.model.MeetingActionItem
import com.scanai.app.data.model.MeetingAnalysisResult
import com.scanai.app.data.model.MeetingStructureBranch
import com.scanai.app.data.model.MeetingStructureMap
import com.scanai.app.export.DocumentExporter
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeetingFeatureTest {

  @Test
  fun normalizeGeminiAudioMimeHandlesAndroidAndOemMimes() {
    // ColorOS / OPPO / Android often return audio/x-m4a or audio/mp4a-latm which Gemini rejects
    assertEquals("audio/mp4", MeetingAudioHelper.normalizeGeminiAudioMime("audio/x-m4a", "hop_tuan.m4a"))
    assertEquals("audio/mp4", MeetingAudioHelper.normalizeGeminiAudioMime("audio/mp4a-latm", "rec.m4a"))
    assertEquals("audio/mp4", MeetingAudioHelper.normalizeGeminiAudioMime("application/octet-stream", "zalo_voice.m4a"))
    assertEquals("audio/mpeg", MeetingAudioHelper.normalizeGeminiAudioMime("audio/mp3", "meeting.mp3"))
    assertEquals("audio/mpeg", MeetingAudioHelper.normalizeGeminiAudioMime(null, "GHI_AM.MP3"))
    assertEquals("audio/wav", MeetingAudioHelper.normalizeGeminiAudioMime("audio/x-wav", "call.wav"))
    assertEquals("audio/ogg", MeetingAudioHelper.normalizeGeminiAudioMime("application/ogg", "note.ogg"))
    assertEquals("audio/ogg", MeetingAudioHelper.normalizeGeminiAudioMime("audio/opus", "voice.opus"))
    assertEquals("audio/aac", MeetingAudioHelper.normalizeGeminiAudioMime("audio/aac-adts", "clip.aac"))
    assertEquals("audio/flac", MeetingAudioHelper.normalizeGeminiAudioMime("audio/x-flac", "hi_res.flac"))
    assertEquals("audio/webm", MeetingAudioHelper.normalizeGeminiAudioMime("audio/webm; codecs=opus", "meet.webm"))
  }

  @Test
  fun validateAudioFileSizeGuardsTinyAndOversizedUploads() {
    assertNotNull("0-byte file must be rejected", MeetingAudioHelper.validateAudioFileSize(0L))
    assertNotNull("Corrupt < 1KB file must be rejected", MeetingAudioHelper.validateAudioFileSize(512L))
    assertNull("Normal 5 MB meeting recording must pass", MeetingAudioHelper.validateAudioFileSize(5_000_000L))
    assertNull("Exact 14.5 MB ceiling must pass", MeetingAudioHelper.validateAudioFileSize(MeetingAudioHelper.MAX_UPLOAD_AUDIO_BYTES))
    val overErr = MeetingAudioHelper.validateAudioFileSize(16_000_000L)
    assertNotNull("16 MB file (exceeds 20 MB base64 proxy ceiling) must be rejected early", overErr)
    assertTrue("Error should mention 14.5 MB limit", overErr!!.contains("14.5 MB"))
  }

  @Test
  fun formatDurationMmSsHandlesZeroAndLongMeetings() {
    assertEquals("00:00", MeetingAudioHelper.formatDurationMmSs(0))
    assertEquals("00:00", MeetingAudioHelper.formatDurationMmSs(-5))
    assertEquals("05:09", MeetingAudioHelper.formatDurationMmSs(309))
    assertEquals("60:00", MeetingAudioHelper.formatDurationMmSs(3600))
  }

  @Test
  fun meetingDocxRendersNativeActionItemsTableAndValidArchive() {
    val meeting =
      MeetingAnalysisResult(
        meetingTitle = "Họp kế hoạch Quý 1/2027",
        summary = "Thống nhất tiến độ phát hành ScanAI Pro lên Google Play.",
        transcript = "Quỳnh: Chốt lịch test tuần này.\nNam: Sẽ kiểm thử xuất Word và Cuộc họp.",
        keyDecisions = listOf("Phát hành bản Google Play trong tháng 1", "Giữ nguyên bản nội bộ"),
        actionItems =
          listOf(
            MeetingActionItem(task = "Hoàn thiện kiểm thử ghi âm cuộc họp", owner = "Anh Quỳnh", deadline = "05/01/2027"),
            MeetingActionItem(task = "Đóng gói file AAB chuẩn Play", owner = "Team Android", deadline = "08/01/2027"),
          ),
        structureMap =
          MeetingStructureMap(
            centralTopic = "Kế hoạch phát hành Q1/2027",
            branches =
              listOf(
                MeetingStructureBranch(
                  topic = "Kiểm thử chất lượng",
                  owner = "QA",
                  subPoints = listOf("Test ghi âm 30 phút", "Test xuất Word bảng đầu việc"),
                )
              ),
          ),
      )

    val bodyXml = DocumentExporter.buildMeetingDocxBodyXml(meeting)
    assertTrue("Action items must render as native Word <w:tbl>", bodyXml.contains("<w:tbl>") && bodyXml.contains("Đầu việc cần làm"))
    assertTrue("Header fill color 1D4ED8 must be applied", bodyXml.contains("w:fill=\"1D4ED8\""))
    assertTrue("Transcript content must be included", bodyXml.contains("Chốt lịch test tuần này."))

    val out = ByteArrayOutputStream()
    DocumentExporter.writeDocxToStream(out, bodyXml, landscape = false, fontFamily = "Times New Roman")
    val entries = mutableSetOf<String>()
    ZipInputStream(out.toByteArray().inputStream()).use { zis ->
      var e = zis.nextEntry
      while (e != null) {
        entries.add(e.name)
        e = zis.nextEntry
      }
    }
    assertTrue("Generated meeting DOCX must contain word/document.xml", entries.contains("word/document.xml"))
  }
}
