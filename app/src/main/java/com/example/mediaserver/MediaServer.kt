package com.example.mediaserver

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileInputStream
import java.io.InputStream

data class MediaItem(
    val name: String,
    val uri: Uri,
    val size: Long,
    val mime: String,
    val isVideo: Boolean
)

fun loadMedia(resolver: ContentResolver): List<MediaItem> {
    val out = mutableListOf<MediaItem>()
    val proj = arrayOf(
        MediaStore.MediaColumns._ID,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.MIME_TYPE
    )

    fun query(collection: Uri, isVideo: Boolean) {
        resolver.query(collection, proj, null, null,
            "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out.add(
                    MediaItem(
                        name = c.getString(1) ?: "file",
                        uri = ContentUris.withAppendedId(collection, id),
                        size = c.getLong(2),
                        mime = c.getString(3) ?: "application/octet-stream",
                        isVideo = isVideo
                    )
                )
            }
        }
    }

    query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false)
    query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
    return out
}

// Stream يقرأ عدد بايتات محدد بس (عشان الـ Range)
class LimitedStream(
    private val pfd: ParcelFileDescriptor,
    private var remaining: Long
) : InputStream() {
    private val src = FileInputStream(pfd.fileDescriptor)

    override fun read(): Int {
        if (remaining <= 0) return -1
        val b = src.read()
        if (b >= 0) remaining--
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (remaining <= 0) return -1
        val n = src.read(b, off, minOf(len.toLong(), remaining).toInt())
        if (n > 0) remaining -= n
        return n
    }

    override fun close() {
        pfd.close()
    }
}

class MediaServer(
    port: Int,
    private val resolver: ContentResolver,
    private val items: List<MediaItem>
) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        val response = when {
            session.uri == "/api/list" -> {
                val arr = JSONArray()
                items.forEachIndexed { i, item ->
                    arr.put(
                        JSONObject()
                            .put("id", i)
                            .put("name", item.name)
                            .put("type", if (item.isVideo) "video" else "image")
                            .put("mime", item.mime)
                            .put("url", "/media/$i")
                    )
                }
                newFixedLengthResponse(Response.Status.OK, "application/json", arr.toString())
            }
            session.uri.startsWith("/media/") -> serveFile(session)
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not found")
        }
        response.addHeader("Access-Control-Allow-Origin", "*")
        return response
    }

    private fun serveFile(session: IHTTPSession): Response {
        val index = session.uri.removePrefix("/media/").toIntOrNull()
        val item = index?.let { items.getOrNull(it) }
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "No file")

        val pfd = resolver.openFileDescriptor(item.uri, "r")
            ?: return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Cannot open")

        val size = item.size
        val range = session.headers["range"]
        var start = 0L
        var end = size - 1

        if (range != null && range.startsWith("bytes=")) {
            val parts = range.removePrefix("bytes=").split("-")
            start = parts[0].toLongOrNull() ?: 0L
            end = parts.getOrNull(1)?.toLongOrNull() ?: (size - 1)
        }
        end = minOf(end, size - 1)
        val length = end - start + 1

        FileInputStream(pfd.fileDescriptor).channel.position(start)

        val status = if (range != null) Response.Status.PARTIAL_CONTENT else Response.Status.OK
        val res = newFixedLengthResponse(status, item.mime, LimitedStream(pfd, length), length)
        res.addHeader("Accept-Ranges", "bytes")
        if (range != null) res.addHeader("Content-Range", "bytes $start-$end/$size")
        return res
    }
}
