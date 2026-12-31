package com.firesahc.xposed.godmodepro.manager

import android.content.Context
import android.net.Uri
import com.firesahc.xposed.godmodepro.backup.RuleArchive
import com.firesahc.xposed.godmodepro.backup.RuleArchive.*
import com.firesahc.xposed.godmodepro.backup.RuleArchiveCodec
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner
import com.firesahc.xposed.godmodepro.preview.PreviewRegion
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

        fun removeOutput(context: Context, uri: Uri): Boolean = try {
            context.contentResolver.delete(uri, null, null) > 0
        } catch (_: Exception) { false }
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

    private fun valid(rule: com.firesahc.xposed.godmodepro.rule.Rule, saved: RuleManager.Preview): Boolean {
        val kind = saved.region().kind()
        if (kind != PreviewRegion.Kind.TARGET && (kind == PreviewRegion.Kind.WINDOW) != rule.closesWindow())
            return false
        val bitmap = try { decodePreview(saved, false) ?: return false }
        catch (_: RuntimeException) { return false }
        catch (_: OutOfMemoryError) { return false }
        bitmap.recycle()
        return true
    }

    suspend fun read(uri: Uri): RuleArchive {
        val source = context.contentResolver.openInputStream(uri) ?: throw IOException()
        source.use { input -> zip.outputStream().use { copy(input, it) } }
        val archive = RuleArchiveCodec.read(zip, File(work, "images"))
        val warnings = archive.warnings().toMutableList()
        val apps = archive.apps().map { app ->
            App(app.packageName(), app.full(), app.rows().map row@{ row ->
                currentCoroutineContext().ensureActive()
                val p = row.picture() ?: return@row row
                if (valid(row.rule(), RuleManager.Preview(p.file().readBytes(), p.region()))) row
                else {
                    warnings.add("INVALID_PREVIEW:" + app.packageName())
                    Row(row.rule(), row.enabled(), null)
                }
            })
        }
        return RuleArchive(apps, archive.includesPreviews(), warnings)
    }

    suspend fun write(uri: Uri, store: RuleManager, baseline: List<RuleManager.Entry>,
                      selected: Set<String>, partial: Boolean, pictures: Boolean): String {
        val wanted = baseline.filter { it.transferKey() in selected }.associateBy { it.transferKey() }
        val latest = store.list()
        val rows = latest.filter { it.transferKey() in selected }
        if (rows.isEmpty() || rows.size != selected.size || rows.any {
                val old = wanted[it.transferKey()]
                old == null || old.rule() != it.rule() || old.enabled() != it.enabled()
            }) throw RuleImportPlanner.Stale()
        val totals = latest.groupingBy { it.rule().packageName() }.eachCount()
        val chosen = rows.groupBy { it.rule().packageName() }
        if (rows.size > RuleArchiveCodec.MAX_RULES || chosen.size > RuleArchiveCodec.MAX_APPS) throw IOException()
        // A complete export must not silently degrade to a partial archive after a concurrent edit.
        val original = baseline.groupBy { it.rule().packageName() }
        if (!partial) {
            for ((pkg, selectedRows) in chosen) {
                if (selectedRows.size == original[pkg]?.size && selectedRows.size != totals[pkg])
                    throw RuleImportPlanner.Stale()
            }
        }
        var missing = 0
        var saved = 0
        var budget = RuleArchiveCodec.MAX_ZIP_BYTES
        val apps = chosen.map { (pkg, entries) ->
            val full = !partial && totals[pkg] == entries.size && original[pkg]?.size == entries.size
            App(pkg, full, entries.map { entry ->
                currentCoroutineContext().ensureActive()
                val image = if (pictures && entry.hasPreview()) store.exportPreview(entry.rule()) else null
                val picture = if (image != null && valid(entry.rule(), image)) {
                    budget -= image.webp().size
                    if (budget < 0) throw IOException()
                    val file = File(work, "image-" + saved++)
                    file.writeBytes(image.webp())
                    Picture(file, image.region())
                } else {
                    if (pictures && entry.hasPreview()) missing++
                    null
                }
                Row(entry.rule(), entry.enabled(), picture)
            })
        }
        RuleArchiveCodec.write(zip, RuleArchive(apps, pictures, emptyList()))
        currentCoroutineContext().ensureActive()
        val destination = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
        destination.use { out -> zip.inputStream().use { copy(it, out) } }
        return "已导出 ${apps.size} 个应用、${rows.size} 条规则（停用 ${rows.count { !it.enabled() }} 条）、$saved 张预览图。" +
            if (missing == 0) "" else "\n$missing 张预览图无法读取，未包含在备份中。"
    }
}
