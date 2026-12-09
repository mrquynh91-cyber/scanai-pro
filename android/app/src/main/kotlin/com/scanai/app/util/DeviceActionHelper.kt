package com.scanai.app.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import com.scanai.app.data.model.BusinessCardResult

object DeviceActionHelper {

  /**
   * 1-tap Save Business Card directly into Android Contacts app (no WRITE_CONTACTS permission needed).
   */
  fun openInsertContact(context: Context, card: BusinessCardResult) {
    val intent =
      Intent(ContactsContract.Intents.Insert.ACTION).apply {
        type = ContactsContract.RawContacts.CONTENT_TYPE
        if (card.fullName.isNotBlank()) {
          putExtra(ContactsContract.Intents.Insert.NAME, card.fullName)
        }
        if (card.company.isNotBlank()) {
          putExtra(ContactsContract.Intents.Insert.COMPANY, card.company)
        }
        if (card.jobTitle.isNotBlank()) {
          putExtra(ContactsContract.Intents.Insert.JOB_TITLE, card.jobTitle)
        }
        card.phones.firstOrNull()?.takeIf { it.isNotBlank() }?.let { phone1 ->
          putExtra(ContactsContract.Intents.Insert.PHONE, phone1)
          putExtra(
            ContactsContract.Intents.Insert.PHONE_TYPE,
            ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
          )
        }
        card.phones.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { phone2 ->
          putExtra(ContactsContract.Intents.Insert.SECONDARY_PHONE, phone2)
          putExtra(
            ContactsContract.Intents.Insert.SECONDARY_PHONE_TYPE,
            ContactsContract.CommonDataKinds.Phone.TYPE_WORK,
          )
        }
        card.emails.firstOrNull()?.takeIf { it.isNotBlank() }?.let { email1 ->
          putExtra(ContactsContract.Intents.Insert.EMAIL, email1)
          putExtra(
            ContactsContract.Intents.Insert.EMAIL_TYPE,
            ContactsContract.CommonDataKinds.Email.TYPE_WORK,
          )
        }
        card.emails.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { email2 ->
          putExtra(ContactsContract.Intents.Insert.SECONDARY_EMAIL, email2)
        }
        if (card.address.isNotBlank()) {
          putExtra(ContactsContract.Intents.Insert.POSTAL, card.address)
        }
        val combinedNotes =
          listOfNotNull(
              card.website.takeIf { it.isNotBlank() }?.let { "Website: $it" },
              card.notes.takeIf { it.isNotBlank() },
            )
            .joinToString("\n")
        if (combinedNotes.isNotBlank()) {
          putExtra(ContactsContract.Intents.Insert.NOTES, combinedNotes)
        }
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    context.startActivity(intent)
  }

  /**
   * Opens user's email client (Gmail, Outlook, etc.) with AI-drafted subject & body pre-filled.
   */
  fun openEmailClient(context: Context, subject: String, body: String, recipient: String = "") {
    val mailtoIntent =
      Intent(Intent.ACTION_SENDTO).apply {
        data = Uri.parse("mailto:${Uri.encode(recipient)}")
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, body)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    val fallbackIntent =
      Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, "$subject\n\n$body")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    runCatching {
        context.startActivity(
          Intent.createChooser(mailtoIntent, "Mở ứng dụng Email").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
      }
      .onFailure {
        context.startActivity(
          Intent.createChooser(fallbackIntent, "Chia sẻ Email").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
      }
  }

  fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
  }
}
