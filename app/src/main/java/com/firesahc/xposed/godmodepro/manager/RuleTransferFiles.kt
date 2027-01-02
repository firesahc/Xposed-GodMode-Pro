package com.firesahc.xposed.godmodepro.manager

import android.content.Context
import android.net.Uri
import com.firesahc.xposed.godmodepro.backup.RuleArchive
import com.firesahc.xposed.godmodepro.backup.RuleArchive.*
import com.firesahc.xposed.godmodepro.backup.RuleArchiveCodec
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner
import com.firesahc.xposed.godmodepro.storage.RuleManager
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files

internal fun RuleManager.Entry.transferKey() = rule().packageName() + "/" + rule().id()

/** One private working copy per operation. Only the final copy touches the chosen provider. */
internal class RuleTransferFiles(private val context: Context) {
    class OutputFailure(cause: Exception) : IOException("Destination may contain a partial archive", cause)

    private val work = createWorkspace(context)
    private val zip = File(work, "rules.zip")

    companion object {
        private var swept = false
        @Synchronized private fun createWorkspace(context: Context): File {
            val root = File(context.cacheDir, "rule-transfer")
            if (!root.mkdirs() && !root.isDirectory) throw IOException()
            if (!swept) {
                root.listFiles()?.filter { it.name.startsWith("job-") }?.forEach { it.deleteRecursively() }
                swept = true
            }
            return Files.createTempDirectory(root.toPath(), "job-").toFile()
        }
    }

    fun close() {
        try { work.deleteRecursively() } catch (_: SecurityException) { /* Retry on next process start. */ }
    }

    private suspend fun copy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(32768)
        var remaining = RuleArchiveCodec.MAX_ZIP_BYTES
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) return
            remaining -= count
            if (remaining < 0 || count == 0) throw IOException()
            output.write(buffer, 0, count)
        }
    }

    // Never decode in the storage transaction, nor silently convert a damaged image to an absent one.
    private suspend fun validatePictures(archive: RuleArchive) {
        for (app in archive.apps()) for (row in app.rows()) {
            currentCoroutineContext().ensureActive()
            val picture = row.picture() ?: continue
            if (picture.file().length() !in 1L..RuleArchiveCodec.MAX_PREVIEW_BYTES.toLong())
                throw RuleArchiveCodec.InvalidPreview()
            val saved = RuleManager.Preview(picture.file().readBytes(), picture.region())
            val bitmap = try { decodePreview(saved, false) }
            catch (_: RuntimeException) { null }
            catch (_: OutOfMemoryError) { null }
            if (bitmap == null) throw RuleArchiveCodec.InvalidPreview()
            bitmap.recycle()
        }
    }

    suspend fun read(uri: Uri): RuleArchive {
        val source = context.contentResolver.openInputStream(uri) ?: throw IOException()
        source.use { input -> zip.outputStream().use { copy(input, it) } }
        val archive = RuleArchiveCodec.read(zip, File(work, "images"))
        validatePictures(archive)
        return archive
    }

    suspend fun write(uri: Uri, store: RuleManager, baseline: List<RuleManager.Entry>,
                      selected: Set<String>): TransferResult.Exported {
        val entries = baseline.filter { it.transferKey() in selected }
        if (entries.isEmpty() || entries.size != selected.size || entries.mapTo(mutableSetOf()) { it.transferKey() } != selected)
            throw RuleImportPlanner.Stale()
        if (entries.size > RuleArchiveCodec.MAX_RULES ||
            entries.mapTo(mutableSetOf()) { it.rule().packageName() }.size > RuleArchiveCodec.MAX_APPS)
            throw IOException("Too many applications or rules")
        val coroutine = currentCoroutineContext()
        val rows = mutableListOf<Row>()
        var saved = 0
        var budget = RuleArchiveCodec.MAX_ZIP_BYTES
        store.exportSnapshot(entries) { entry, image ->
            coroutine.ensureActive()
            if (entry.hasPreview() != (image != null)) throw RuleArchiveCodec.InvalidPreview()
            val picture = image?.let {
                val bytes = it.webp()
                if (bytes.size !in 1..RuleArchiveCodec.MAX_PREVIEW_BYTES) throw RuleArchiveCodec.InvalidPreview()
                budget -= bytes.size
                if (budget < 0) throw IOException("Preview budget exceeded")
                val file = File(work, "image-" + saved++)
                file.writeBytes(bytes)
                Picture(file, it.region())
            }
            rows.add(Row(entry.rule(), entry.enabled(), picture))
        }
        if (rows.size != entries.size) throw RuleImportPlanner.Stale()
        val apps = rows.groupBy { it.rule().packageName() }.map { (pkg, group) -> App(pkg, group) }
        val archive = RuleArchive(apps, emptyList())
        validatePictures(archive)
        RuleArchiveCodec.write(zip, archive)
        coroutine.ensureActive()
        zip.inputStream().use { input ->
            // A provider may resolve the chosen URI to an existing file. Never delete it on failure.
            try {
                val destination = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                destination.use { out -> copy(input, out) }
            } catch (failure: Exception) {
                coroutine.ensureActive()
                throw OutputFailure(failure)
            }
        }
        return TransferResult.Exported(apps.size, rows.size, rows.count { !it.enabled() }, saved)
    }
}
