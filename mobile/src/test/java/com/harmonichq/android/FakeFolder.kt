package com.harmonichq.android

import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException

/** A folder kept by another app, as Google Drive's is, read and written through Android's own folder picker's interface. */
class FakeFolder : DocumentsProvider() {
    /** What is in it. */
    lateinit var dir: File

    /** The app that keeps it does not answer. */
    var away = false

    /** It takes this many more files. */
    var room = Int.MAX_VALUE

    val names get() = dir.list()!!.sorted()

    private fun file(id: String) = if (away) throw IllegalStateException("away") else if (id == ROOT) dir else File(dir, id)

    override fun onCreate() = true
    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(emptyArray())
    override fun isChildDocument(parent: String, id: String) = true

    override fun queryDocument(id: String, projection: Array<out String>?): Cursor = cursor(listOf(file(id)))
    override fun queryChildDocuments(parent: String, projection: Array<out String>?, sort: String?): Cursor = cursor(file(parent).listFiles()!!.toList())

    private fun cursor(files: List<File>) = MatrixCursor(arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)).apply {
        files.forEach { addRow(if (it == dir) arrayOf(ROOT, "Harmonic", Document.MIME_TYPE_DIR) else arrayOf(it.name, it.name, "application/zip")) }
    }

    override fun createDocument(parent: String, type: String, name: String): String {
        file(parent)
        if (room-- <= 0) throw FileNotFoundException("full")
        return name.also { File(dir, it).createNewFile() }
    }

    override fun deleteDocument(id: String) {
        if (!file(id).delete()) throw FileNotFoundException(id)
    }

    override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.parseMode(mode))

    companion object {
        private const val ROOT = "root"

        /** A folder of its own, kept in [dir], by the app [authority]. */
        fun set(dir: File, authority: String = "made.up.drive"): Pair<FakeFolder, Uri> {
            val info = ProviderInfo().apply {
                this.authority = authority
                exported = true
                grantUriPermissions = true
                readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
                writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
            }
            val provider = Robolectric.buildContentProvider(FakeFolder::class.java).create(info).get()
            provider.dir = dir.apply { mkdirs() }
            return provider to DocumentsContract.buildTreeDocumentUri(authority, ROOT)
        }
    }
}
