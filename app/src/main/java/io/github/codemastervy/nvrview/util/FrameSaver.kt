package io.github.codemastervy.nvrview.util

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import io.github.codemastervy.nvrview.data.AppLog
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saves a camera frame to Pictures/Cameras (gallery) and keeps a copy for the phone page / sharing. */
object FrameSaver {
    fun latestFile(ctx: Context) = File(ctx.cacheDir, "share/latest-snapshot.jpg")

    fun save(ctx: Context, bmp: Bitmap, cameraName: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val safe = cameraName.replace(Regex("[^A-Za-z0-9_-]+"), "_").take(40)
        val name = "${safe}_$stamp.jpg"
        val latest = latestFile(ctx).apply { parentFile?.mkdirs() }
        try {
            FileOutputStream(latest).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        } catch (e: java.io.IOException) {
            AppLog.e("Snapshot", "Couldn't write the picture", e)
            return "Couldn't save the picture. The TV's storage may be full."
        }
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Cameras")
                }
                val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
                ctx.contentResolver.openOutputStream(uri)!!.use { out -> latest.inputStream().use { it.copyTo(out) } }
                "Saved to Pictures/Cameras/$name"
            } else {
                val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Cameras").apply { mkdirs() }
                latest.copyTo(File(dir, name), overwrite = true)
                "Saved to ${dir.absolutePath}/$name"
            }
        } catch (e: Exception) {
            AppLog.e("Snapshot", "Couldn't save to gallery", e)
            "Snapshot kept in the app (gallery not available)."
        }.also { AppLog.i("Snapshot", it) }
    }

    fun shareIntent(ctx: Context): Intent? {
        val f = latestFile(ctx)
        if (!f.exists()) return null
        val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Share snapshot",
        )
    }
}
