package com.goldrift.librora.data.download

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri

/** Fires intents to open or share a library file. False means no app handles the intent. */
interface LibraryFileActions {
    fun open(uri: String, mimeType: String): Boolean
    fun share(uri: String, mimeType: String, title: String): Boolean
}

class AndroidLibraryFileActions(context: Context) : LibraryFileActions {
    private val appContext: Context = context.applicationContext

    override fun open(uri: String, mimeType: String): Boolean {
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(uri), mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (viewIntent.resolveActivity(appContext.packageManager) == null) return false
        return try {
            appContext.startActivity(
                Intent.createChooser(viewIntent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }

    override fun share(uri: String, mimeType: String, title: String): Boolean {
        val parsedUri = Uri.parse(uri)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            setDataAndType(parsedUri, mimeType)
            putExtra(Intent.EXTRA_STREAM, parsedUri)
            clipData = ClipData.newUri(appContext.contentResolver, title, parsedUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (sendIntent.resolveActivity(appContext.packageManager) == null) return false
        return try {
            appContext.startActivity(sendIntent)
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }
}
