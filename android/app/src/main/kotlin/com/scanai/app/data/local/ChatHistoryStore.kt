package com.scanai.app.data.local

import android.content.Context
import com.scanai.app.data.model.SavedChatSession
import kotlinx.serialization.json.Json

class ChatHistoryStore(context: Context) {
  private val prefs = context.getSharedPreferences("scan_ai_chat_history", Context.MODE_PRIVATE)
  private val json = Json { ignoreUnknownKeys = true }

  fun loadSessions(): List<SavedChatSession> {
    val raw = prefs.getString("sessions_json", null) ?: return emptyList()
    return runCatching { json.decodeFromString<List<SavedChatSession>>(raw) }.getOrDefault(emptyList())
  }

  fun saveSessions(sessions: List<SavedChatSession>) {
    val encoded = json.encodeToString(sessions.take(30))
    prefs.edit().putString("sessions_json", encoded).apply()
  }
}
