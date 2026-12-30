package com.harmonichq.android

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.harmonichq.ui.settings.BackupCopy
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** The folder at [tree], which he chose in Android's picker, with the copies in it. Whoever keeps it (Google Drive, the phone) can fail at any call: each then throws an [IOException]. */
internal class BackupFolder(context: Context, private val tree: Uri) {
    private val resolver = context.contentResolver
    private val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    val name: String get() = asked { query(folder, Document.COLUMN_DISPLAY_NAME).first().first() }

    /** The copies, newest first. */
    fun copies(): List<BackupCopy> = documents().keys.mapNotNull(::copy).sortedByDescending { it.at }

    fun read(name: String): InputStream = asked { resolver.openInputStream(uri(name)) }

    /** Puts [file] in the folder as [name]. One cut short is taken away again. */
    fun write(name: String, file: File) = asked {
        val made = DocumentsContract.createDocument(resolver, folder, "application/zip", name) ?: throw IOException("no file was made")
        try {
            (resolver.openOutputStream(made, "w") ?: throw IOException("the file did not open")).use { out -> file.inputStream().use { it.copyTo(out) } }
            Unit
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, made) }
            throw e
        }
    }

    fun delete(name: String) {
        asked { DocumentsContract.deleteDocument(resolver, uri(name)) }
    }

    private fun uri(name: String) = DocumentsContract.buildDocumentUriUsingTree(tree, documents()[name] ?: throw IOException("$name is not there"))

    /** Every file's id by its name. */
    private fun documents(): Map<String, String> = asked {
        query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(folder)), Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID)
            .associate { (name, id) -> name to id }
    }

    private fun query(uri: Uri, vararg columns: String): List<List<String>> =
        resolver.query(uri, columns, null as Bundle?, null)!!.use { c -> buildList { while (c.moveToNext()) add(columns.map { c.getString(c.getColumnIndexOrThrow(it)) }) } }

    /** Another app answers, so what it throws, or null, says only that it could not. */
    private fun <T> asked(ask: () -> T?): T = try {
        ask() ?: throw IOException("no answer")
    } catch (e: RuntimeException) {
        throw IOException(e)
    }

    companion object {
        private val Name = DateTimeFormatter.ofPattern("'Harmonic' yyyy-MM-dd HHmmss'.zip'")

        /** The name of a copy made [at] this time. */
        fun nameAt(at: LocalDateTime): String = Name.format(at)

        /** The copy called [name], or null for a file that is no copy. */
        fun copy(name: String): BackupCopy? = runCatching { BackupCopy(name, LocalDateTime.parse(name, Name)) }.getOrNull()
    }
}
