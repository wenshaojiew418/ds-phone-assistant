package com.deepseek.android.harness.files

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Android SAF implementation backed by DocumentsContract / ContentResolver. */
class AndroidSafBackend(private val resolver: ContentResolver) : SafeFileBackend {
    override suspend fun listChildren(treeUri: String, parentUri: String?): Result<List<FileEntry>> = runCatching {
        val tree = Uri.parse(treeUri)
        val parentDocUri = if (parentUri == null) {
            DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        } else {
            Uri.parse(parentUri)
        }
        val parentDocId = DocumentsContract.getDocumentId(parentDocUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val out = mutableListOf<FileEntry>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val docId = cursor.getString(0) ?: continue
                val name = cursor.getString(1).orEmpty().ifBlank { "(未命名)" }
                val mime = cursor.getString(2).orEmpty()
                val size = if (cursor.isNull(3)) null else cursor.getLong(3)
                val childUri = DocumentsContract.buildDocumentUriUsingTree(tree, docId).toString()
                out += FileEntry(
                    name = name,
                    uri = childUri,
                    isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                    size = size,
                )
            }
        }
        out
    }

    override suspend fun readBytes(uri: String, maxBytes: Int): Result<ByteArray> = runCatching {
        val input = resolver.openInputStream(Uri.parse(uri)) ?: throw IOException("无法打开文件")
        input.use { stream ->
            val out = ByteArrayOutputStream(minOf(maxBytes, 8192))
            val buf = ByteArray(8192)
            var remaining = maxBytes
            while (remaining > 0) {
                val n = stream.read(buf, 0, minOf(buf.size, remaining))
                if (n < 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
            out.toByteArray()
        }
    }

    override suspend fun writeBytes(uri: String, bytes: ByteArray): Result<Unit> = runCatching {
        val output = resolver.openOutputStream(Uri.parse(uri), "wt") ?: throw IOException("无法写入文件")
        output.use {
            it.write(bytes)
            it.flush()
        }
    }

    override suspend fun createDocument(
        treeUri: String,
        parentUri: String?,
        name: String,
        mime: String,
        bytes: ByteArray,
    ): Result<String> = runCatching {
        val tree = Uri.parse(treeUri)
        val parentDocUri = if (parentUri == null) {
            DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        } else {
            Uri.parse(parentUri)
        }
        val created = DocumentsContract.createDocument(resolver, parentDocUri, mime, name)
            ?: throw IOException("系统未能创建文件")
        val newUri = created.toString()
        writeBytes(newUri, bytes).getOrThrow()
        newUri
    }
}

/** Query the provider's display name for an authorized URI, falling back to a pure parsed label. */
fun queryDisplayName(context: Context, rawUri: String): String {
    val uri = runCatching { Uri.parse(rawUri) }.getOrNull()
    if (uri != null) {
        val queryUri = runCatching {
            if (DocumentsContract.isTreeUri(uri)) {
                DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
            } else uri
        }.getOrDefault(uri)
        val fromProvider = runCatching {
            context.contentResolver.query(
                queryUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        if (!fromProvider.isNullOrBlank()) return fromProvider
    }
    return FileAccessPolicy.displayNameFor(rawUri)
}
