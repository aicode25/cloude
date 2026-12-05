package com.max.builder.app.util

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

object FileUtils {

    private const val SUBFOLDER = "Max builder"

    /** App-private folder that always works, no permissions required. */
    fun appApkDir(context: Context): File {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), SUBFOLDER)
        dir.mkdirs()
        return dir
    }

    /**
     * On Android 10+ also copies the APK into the shared Documents collection via
     * MediaStore, so it shows up for the user outside the app's private sandbox,
     * without needing storage permissions.
     */
    fun copyToPublicDocuments(context: Context, sourceFile: File): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null

        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, sourceFile.name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$SUBFOLDER")
        }
        val collection = MediaStore.Files.getContentUri("external")
        val itemUri = resolver.insert(collection, values) ?: return null
        resolver.openOutputStream(itemUri)?.use { out ->
            sourceFile.inputStream().use { input -> input.copyTo(out) }
        }
        return itemUri
    }

    fun apkContentUri(context: Context, apkFile: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)

    fun installIntent(context: Context, apkFile: File): Intent {
        val uri = apkContentUri(context, apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun shareIntent(context: Context, apkFile: File): Intent {
        val uri = apkContentUri(context, apkFile)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Share APK")
    }

    /** Best-effort "open containing folder" — supported by most file manager apps. */
    fun openLocationIntent(context: Context, apkFile: File): Intent {
        val uri = apkContentUri(context, apkFile.parentFile ?: apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "resource/folder")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "kB", "MB", "GB")
        var value = bytes.toDouble()
        var unitIndex = 0
        while (value >= 1024 && unitIndex < units.lastIndex) {
            value /= 1024
            unitIndex++
        }
        return if (unitIndex == 0) "${bytes} B" else String.format("%.1f %s", value, units[unitIndex])
    }
}
