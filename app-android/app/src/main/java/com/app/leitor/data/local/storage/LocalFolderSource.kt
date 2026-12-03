package com.app.leitor.data.local.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.app.leitor.domain.model.LibraryAccessException
import com.app.leitor.domain.model.ScannedFile
import com.app.leitor.domain.model.TreeNode
import com.app.leitor.domain.model.buildLocalItemKey
import com.app.leitor.domain.model.walkLibraryTree
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Varredura de pasta local via Storage Access Framework (permissão persistente, sem acesso amplo). */
@Singleton
class LocalFolderSource @Inject constructor(@ApplicationContext private val context: Context) {

    fun persistPermission(treeUri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun hasPermission(treeUri: String): Boolean =
        context.contentResolver.persistedUriPermissions.any { it.uri.toString() == treeUri && it.isReadPermission }

    fun displayName(treeUri: Uri): String = treeUri.lastPathSegment?.substringAfterLast(':')?.ifBlank { null } ?: "Pasta local"

    suspend fun scan(treeUriString: String, isEbook: Boolean): List<ScannedFile> = withContext(Dispatchers.IO) {
        val tree = Uri.parse(treeUriString)
        if (!hasPermission(treeUriString)) {
            throw LibraryAccessException("Sem permissão para a pasta local. Selecione-a novamente.")
        }
        walkLibraryTree(
            rootId = DocumentsContract.getTreeDocumentId(tree),
            isEbook = isEbook,
            listChildren = { listChildren(tree, it) },
            toFileId = { node, slug -> buildLocalItemKey(slug, node.name) },
        )
    }

    private fun listChildren(tree: Uri, docId: String): List<TreeNode> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val result = mutableListOf<TreeNode>()
        try {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    result += TreeNode(
                        id = id,
                        name = c.getString(1).orEmpty(),
                        isFolder = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                        size = if (c.isNull(3)) 0L else c.getLong(3),
                        uri = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(),
                    )
                }
            }
        } catch (e: SecurityException) {
            throw LibraryAccessException("Sem permissão para a pasta local. Selecione-a novamente.", e)
        }
        return result
    }
}
