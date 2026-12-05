package com.newoether.agora.data.sync

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One file inside a sync subfolder. [identity] detects a remote rewrite without downloading it. */
internal data class RemoteSyncEntry(
    val name: String,
    val identity: String,
    val uri: Uri,
)

/**
 * The user-picked Storage Access Framework tree that holds the shared sync folder.
 *
 * Layout under the picked directory:
 *
 * ```
 * devices/<deviceId>.agora      one full archive per device
 * deleted/<hexConversationId>.json  conversation deletion tombstones
 * ```
 *
 * SAF has no rename and no atomic replace: [write] removes the previous document and creates a
 * fresh one, so a concurrent reader may briefly see no file. Readers treat that as "no update"
 * and retry on the next sync, which is why every write here is create-and-stream with the
 * partial document deleted on failure.
 */
internal class ChatSyncTarget(
    private val context: Context,
    private val treeUri: Uri,
) {
    private val resolver get() = context.contentResolver
    private val rootDocument: Uri = DocumentsContract.buildDocumentUriUsingTree(
        treeUri,
        DocumentsContract.getTreeDocumentId(treeUri),
    )
    private val folderUris = mutableMapOf<String, Uri>()

    /** Resolves the tree and creates both subfolders; false when the provider refuses access. */
    fun prepare(): Boolean = runCatching {
        FOLDERS.all { folderDocument(it) != null }
    }.getOrDefault(false)

    fun entries(folder: String): List<RemoteSyncEntry>? {
        val parent = folderDocument(folder) ?: return null
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            parent,
            DocumentsContract.getDocumentId(parent),
        )
        val entries = mutableListOf<RemoteSyncEntry>()
        resolver.query(children, PROJECTION, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.stringOrNull(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    ?: continue
                val documentId = cursor.stringOrNull(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    ?: continue
                val lastModified =
                    cursor.longOrNull(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val size = cursor.longOrNull(DocumentsContract.Document.COLUMN_SIZE)
                entries += RemoteSyncEntry(
                    name = name,
                    identity = listOfNotNull(lastModified, size).joinToString(":"),
                    uri = DocumentsContract.buildDocumentUriUsingTree(parent, documentId),
                )
            }
        }
        return entries.sortedBy { it.name }
    }

    fun openInput(entry: RemoteSyncEntry): InputStream? = resolver.openInputStream(entry.uri)

    /**
     * Replaces [name] in [folder]. The previous document is removed first because SAF offers no
     * atomic replace; a failure deletes the partial document so readers never import half a file.
     */
    suspend fun write(
        folder: String,
        name: String,
        write: suspend (OutputStream) -> Unit,
    ): Boolean {
        val parent = folderDocument(folder) ?: return false
        entries(folder)?.filter { it.name == name }?.forEach { delete(it) }
        val created = runCatching {
            DocumentsContract.createDocument(resolver, parent, MIME_TYPE, name)
        }.getOrNull() ?: return false
        return try {
            resolver.openOutputStream(created, "wt")?.use { output -> write(output) }
                ?: throw IOException("Sync folder is not writable")
            true
        } catch (error: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, created) }
            throw error
        }
    }

    fun delete(entry: RemoteSyncEntry) {
        runCatching { DocumentsContract.deleteDocument(resolver, entry.uri) }
    }

    private fun folderDocument(name: String): Uri? {
        folderUris[name]?.let { return it }
        val existing = rootEntries().firstOrNull {
            it.first == name && it.second == DocumentsContract.Document.MIME_TYPE_DIR
        }?.third
        val created = existing ?: runCatching {
            DocumentsContract.createDocument(
                resolver,
                rootDocument,
                DocumentsContract.Document.MIME_TYPE_DIR,
                name,
            )
        }.getOrNull()
        return created?.also { folderUris[name] = it }
    }

    private fun rootEntries(): List<Triple<String, String, Uri>> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            rootDocument,
            DocumentsContract.getDocumentId(rootDocument),
        )
        val result = mutableListOf<Triple<String, String, Uri>>()
        resolver.query(children, ROOT_PROJECTION, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.stringOrNull(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    ?: continue
                val documentId = cursor.stringOrNull(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    ?: continue
                val mime = cursor.stringOrNull(DocumentsContract.Document.COLUMN_MIME_TYPE).orEmpty()
                result += Triple(
                    name,
                    mime,
                    DocumentsContract.buildDocumentUriUsingTree(rootDocument, documentId),
                )
            }
        }
        return result
    }

    private companion object {
        val FOLDERS = listOf(DEVICE_FOLDER, DELETED_FOLDER)
        const val DEVICE_FOLDER = "devices"
        const val DELETED_FOLDER = "deleted"
        const val MIME_TYPE = "application/octet-stream"
        val PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val ROOT_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
    }
}

internal fun android.database.Cursor.stringOrNull(column: String): String? {
    val index = getColumnIndex(column).takeIf { it >= 0 } ?: return null
    return if (isNull(index)) null else getString(index)
}

internal fun android.database.Cursor.longOrNull(column: String): Long? {
    val index = getColumnIndex(column).takeIf { it >= 0 } ?: return null
    return if (isNull(index)) null else getLong(index)
}
