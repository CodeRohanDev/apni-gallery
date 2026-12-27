package com.apnigallery.app

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import android.provider.MediaStore.MediaColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

/** Photos and videos stored on this phone, through Android's MediaStore. */
object Local {
    suspend fun load(context: Context, trashed: Boolean = false): List<Item> = withContext(Dispatchers.IO) {
        val cols = arrayOf(
            FileColumns._ID, FileColumns.MEDIA_TYPE, MediaColumns.DISPLAY_NAME, MediaColumns.MIME_TYPE, MediaColumns.SIZE,
            MediaColumns.WIDTH, MediaColumns.HEIGHT, MediaColumns.DURATION, MediaColumns.DATE_TAKEN, MediaColumns.DATE_MODIFIED,
            MediaColumns.BUCKET_ID, MediaColumns.BUCKET_DISPLAY_NAME, MediaColumns.IS_FAVORITE, MediaColumns.ORIENTATION, MediaColumns.DATE_ADDED,
        )
        val query = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${FileColumns.MEDIA_TYPE} IN (1,3)")
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, if (trashed) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE)
        }
        val out = mutableListOf<Item>()
        context.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), cols, query, null)?.use { c ->
            while (c.moveToNext()) {
                val video = c.getInt(1) == FileColumns.MEDIA_TYPE_VIDEO
                val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val uri = ContentUris.withAppendedId(base, c.getLong(0))
                // WhatsApp images often have no DATE_TAKEN
                val taken = c.getLong(8).takeIf { it > 0 } ?: (c.getLong(9) * 1000)
                val turned = c.getInt(13) % 180 != 0 // stored sideways, shown upright
                out += Item(
                    c.getString(0), uri, LocalThumb(uri, c.getLong(9)), c.getString(2) ?: "photo",
                    c.getString(3) ?: if (video) "video/mp4" else "image/jpeg", c.getLong(4), c.getInt(if (turned) 6 else 5), c.getInt(if (turned) 5 else 6), c.getLong(7),
                    taken, c.getString(10), c.getString(11) ?: "Phone", favourite = c.getInt(12) == 1, added = c.getLong(14),
                )
            }
        }
        out.sortByDescending { it.taken }
        out
    }

    /** Copies something shared from another app; our permission to read it ends when that share closes. */
    suspend fun import(context: Context, uri: Uri): Item? = withContext(Dispatchers.IO) {
        // Only other apps' content: never let a caller point us at our own private files.
        if (uri.scheme != "content" || uri.authority.orEmpty().startsWith(context.packageName)) return@withContext null
        val r = context.contentResolver
        val mime = r.getType(uri)?.takeIf { it.startsWith("image/") || it.startsWith("video/") } ?: return@withContext null
        var name = "shared"
        var taken = System.currentTimeMillis()
        runCatching {
            r.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(MediaColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) ?: name }
                    c.getColumnIndex(MediaColumns.DATE_TAKEN).takeIf { it >= 0 }?.let { i -> c.getLong(i).takeIf { it > 0 }?.let { taken = it } }
                }
            }
        }
        val file = File(incoming(context), "${UUID.randomUUID()}.${MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"}")
        try {
            (r.openInputStream(uri) ?: return@withContext null).use { i -> file.outputStream().use { i.copyTo(it) } }
        } catch (e: Exception) {
            file.delete()
            return@withContext null
        }
        val (w, h, long) = measure(file, mime)
        Item(file.name, Uri.fromFile(file), file, name.take(200), mime, file.length(), w, h, long, taken, null)
    }

    /** Upright width and height, and length for videos; zeros when unreadable. */
    private fun measure(file: File, mime: String): Triple<Int, Int, Long> = runCatching {
        if (mime.startsWith("video/")) android.media.MediaMetadataRetriever().use { r ->
            r.setDataSource(file.path)
            fun n(k: Int) = r.extractMetadata(k)?.toLongOrNull() ?: 0
            val w = n(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt(); val h = n(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            val turned = n(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
            Triple(if (turned) h else w, if (turned) w else h, n(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION))
        } else {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.path, o)
            val turned = android.media.ExifInterface(file.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) >= 5
            Triple(maxOf(0, if (turned) o.outHeight else o.outWidth), maxOf(0, if (turned) o.outWidth else o.outHeight), 0L)
        }
    }.getOrDefault(Triple(0, 0, 0L))

    fun incoming(context: Context) = File(context.filesDir, "incoming").apply { mkdirs() }

    private fun download(item: Item, out: OutputStream) {
        Api.client.newCall(Request.Builder().url(item.uri.toString()).build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiException(r.code, tr("Download failed", "डाउनलोड नहीं हुआ"))
            r.body.byteStream().copyTo(out)
        }
    }

    /** Family photo -> phone storage, in its own "Apni Gallery" folder. */
    suspend fun save(context: Context, item: Item): Unit = withContext(Dispatchers.IO) {
        val r = context.contentResolver
        val dir = if (item.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        val base = if (item.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, item.name)
            put(MediaColumns.MIME_TYPE, item.mime)
            put(MediaColumns.DATE_TAKEN, item.taken)
            put(MediaColumns.RELATIVE_PATH, "$dir/Apni Gallery")
            put(MediaColumns.IS_PENDING, 1)
        }
        val uri = r.insert(base, values) ?: throw IOException("insert")
        try {
            (r.openOutputStream(uri) ?: throw IOException("open")).use { download(item, it) }
            r.update(uri, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            r.delete(uri, null, null)
            throw e
        }
    }

    /** A uri other apps can read. Family items are downloaded to the cache first. */
    suspend fun shareable(context: Context, item: Item): Uri = withContext(Dispatchers.IO) {
        if (!item.isFamily) return@withContext item.uri
        val dir = File(context.cacheDir, "shared/${item.id}").apply { mkdirs() }
        val file = File(dir, item.name.replace(Regex("[/\\\\]"), "_"))
        if (file.length() != item.size) file.outputStream().use { download(item, it) }
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }
}
