package com.firesahc.xposed.godmodepro.diagnostics.store

import com.firesahc.xposed.godmodepro.BuildConfig
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class LogFilter(val domain: String, val level: String, val query: String, val minutes: Int)
internal data class LogPage(val rows: List<JSONObject>, val more: Boolean, val gaps: Int, val jumps: Int = 0)

/** Snapshot only the segment boundaries. Never hold the writer lock across a read or SAF operation. */
internal class LogReader(root: File, private val filter: LogFilter, private val current: () -> Long,
                         health: () -> String, mode: () -> Int, val stats: DiagnosticsStore.Health? = null) {
    constructor(store: DiagnosticsStore, filter: LogFilter) : this(store.root(), filter,
        { if (store.clearing()) throw IOException("Clear incomplete") else store.generation() },
        { "" }, store::mode, store.snapshot())
    private val generation = current()
    private val snapshotMode = mode()
    private val snapshotHealth = stats?.let {
        "sync=${it.syncMs()} dropped=${it.dropped()} errors=${it.errors()} remote=${it.remoteMs()} " +
            "policy=${it.policy()} lowSpace=${it.lowSpace()} checkpoint=${it.checkpoint()}"
    } ?: health()
    private val end = System.currentTimeMillis()
    private val start = if (filter.minutes == 0) 0L else end - filter.minutes * 60000L
    private val partitions = LogPartition.values().associate { role ->
        val dir = File(root, role.directory())
        role.name to (dir.listFiles() ?: throw IOException()).filter {
            it.name.matches(Regex("segment-[0-9]+\\.(open|jsonl)"))
        }.sortedByDescending { it.nameWithoutExtension.substringAfter('-').toLong() }
            .map { it to it.length() }
    }
    val usage = partitions.map { (name, files) -> "$name ${files.sumOf { it.second } / 1024} KiB" }.joinToString(" · ")
    private val refs = listOf("sourceId", "appRef", "ruleRef", "traceRef", "authorityId", "bootScope")
    private val labels = listOf("reason", "phase", "status", "errorCode", "outcome")
    private val numbers = listOf("timestamp", "receivedMs", "sequence", "elapsedNs", "count", "durationUs",
        "windowSeq", "editSeq", "revision", "firstNs", "lastNs")
    private val token = Regex("[a-zA-Z0-9_-]{1,96}")
    private class Scan {
        var job: kotlinx.coroutines.Job? = null
        var gaps = 0
        var jumps = 0
        val watermarks = JSONArray()
        val missing = JSONArray()
    }
    private val paging = Scan()

    internal fun checkCurrent() { if (generation != current()) throw IOException("Stale view") }

    private fun decode(text: String, domain: String): JSONObject? {
        val row = JSONObject(text)
        // Android JSON numeric coercion of decimal strings can lose 64-bit precision.
        if (row.getString("generation") != generation.toString() || row.getString("source") != domain) return null
        require(row.getInt("schema") == 1 && row.has("sourceId") && row.has("sequence") && row.has("timestamp"))
        if (row.getLong("receivedMs") !in maxOf(start, end - LogPartition.valueOf(domain).retentionMs)..end) return null
        val code = DiagnosticCodes.fromWireName(row.getString("event"))
        val level = DiagnosticLevel.valueOf(row.getString("level"))
        val clean = JSONObject().put("schema", 1).put("event", code.wireName()).put("source", domain).put("level", level.name)
        for (key in numbers) if (row.has(key)) clean.put(key, row.getLong(key))
        for (key in refs + labels) if (row.has(key)) {
            val value = row.getString(key)
            require(token.matches(value))
            clean.put(key, value)
        }
        return clean
    }

    private fun Scan.rows(domain: String) = sequence {
        if (filter.domain.isNotEmpty() && filter.domain != domain) return@sequence
        val recent = LinkedHashSet<String>()
        val previous = LinkedHashMap<String, Long>()
        for ((file, size) in partitions.getValue(domain)) {
            checkCurrent()
            val mark = JSONObject().put("source", domain)
                .put("segment", file.nameWithoutExtension.substringAfter('-').toLong())
                .put("snapshotBytes", size).put("startOffset", 0)
            watermarks.put(mark)
            if (size !in 0..524288L) {
                gaps++
                mark.put("error", "INVALID_SIZE")
                continue
            }
            val data = ByteArray(size.toInt())
            try {
                val stream = try { file.inputStream() } catch (missing: java.io.FileNotFoundException) {
                    if (file.extension != "open") throw missing
                    File(file.parentFile, file.nameWithoutExtension + ".jsonl").inputStream()
                }
                stream.use { java.io.DataInputStream(it).readFully(data) }
            }
            catch (failure: IOException) {
                gaps++
                if (failure is java.io.FileNotFoundException) {
                    missing.put(mark.put("error", "MISSING"))
                } else mark.put("error", "READ_FAILED")
                continue
            }
            var last = data.lastIndexOf(10.toByte())
            mark.put("endOffsetExclusive", last + 1)
            if (last != data.lastIndex) {
                mark.put("partialTailBytes", data.lastIndex - last)
                gaps++
            }
            val before = gaps
            for (i in last - 1 downTo -1) {
                if (i and 8191 == 0) job?.ensureActive()
                if (i >= 0 && data[i] != 10.toByte()) continue
                val length = last - i - 1
                last = i
                if (length !in 1..4095) { gaps++; continue }
                val row = try { decode(String(data, i + 1, length, Charsets.UTF_8), domain) }
                    catch (_: Exception) { gaps++; null } ?: continue
                val source = row.getString("sourceId")
                val seq = row.getLong("sequence")
                // Older C1 archives reused the thread alias and sequence across boots.
                val crash = domain == "MANAGER" && row.getString("event") == "manager.uncaught"
                val boot = row.optString("bootScope")
                val key = if (crash) {
                    "crash:${source.removeSuffix("-$boot")}:$boot:${row.getLong("timestamp")}:${row.optLong("elapsedNs")}"
                } else "$source:$seq"
                if (!recent.add(key)) continue
                if (recent.size > 1024) recent.remove(recent.first())
                val newer = if (crash) null else previous.put(source, seq)
                if (previous.size > 256) previous.remove(previous.keys.first())
                if (newer != null && newer > seq && newer - seq > 1) jumps++
                if (filter.level.isNotEmpty() && filter.level != row.getString("level")) continue
                if (filter.query.isNotBlank() && !row.toString().contains(filter.query.trim(), true)) continue
                yield(row)
            }
            mark.put("invalidRows", gaps - before)
        }
    }

    private val cursors by lazy { partitions.keys.map { paging.rows(it).iterator() } }
    private val heads by lazy { cursors.map { if (it.hasNext()) it.next() else null }.toMutableList() }
    suspend fun page(): LogPage {
        paging.job = currentCoroutineContext()[kotlinx.coroutines.Job]
        checkCurrent()
        val result = mutableListOf<JSONObject>()
        while (result.size < 100) {
            currentCoroutineContext().ensureActive()
            val index = heads.indices.maxByOrNull { heads[it]?.optLong("receivedMs") ?: -1 } ?: break
            result.add(heads[index] ?: break)
            val cursor = cursors[index]
            heads[index] = if (cursor.hasNext()) cursor.next() else null
        }
        checkCurrent()
        return LogPage(result, heads.any { it != null }, paging.gaps, paging.jumps)
    }

    suspend fun export(out: OutputStream) {
        val scan = Scan().also { it.job = currentCoroutineContext()[kotlinx.coroutines.Job] }
        checkCurrent()
        val salt = java.util.UUID.randomUUID().toString()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        ZipOutputStream(out.buffered()).use { zip ->
            fun write(row: JSONObject) { zip.write((row.toString() + "\n").toByteArray()) }
            for (domain in partitions.keys) {
                zip.putNextEntry(ZipEntry(domain.lowercase() + ".jsonl"))
                for (row in scan.rows(domain)) {
                    currentCoroutineContext().ensureActive()
                    checkCurrent()
                    for (key in refs) if (row.has(key)) {
                        val bytes = digest.digest((salt + key + row.getString(key)).toByteArray())
                        row.put(key, java.util.Base64.getUrlEncoder().encodeToString(bytes).take(16))
                    }
                    write(row)
                }
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("health.json"))
            val report = JSONObject().put("state", snapshotHealth).put("usage", usage)
                .put("gaps", scan.gaps).put("sequenceJumps", scan.jumps)
            stats?.let {
                report.put("lanes", JSONObject(it.lanes())).put("checkpoint", it.checkpoint())
                    .put("policy", it.policy()).put("confirmed", it.confirmed()).put("targets", it.targets())
                    .put("observedMs", it.observedMs()).put("invalidBatches", it.invalidBatches())
                    .put("staleBatches", it.staleBatches()).put("disabledBatches", it.disabledBatches())
                    .put("syncMs", it.syncMs()).put("dropped", it.dropped()).put("errors", it.errors())
                    .put("lowSpace", it.lowSpace()).put("remoteMs", it.remoteMs())
            }
            write(report)
            zip.closeEntry()
            checkCurrent()
            zip.putNextEntry(ZipEntry("manifest.json"))
            write(JSONObject().put("schema", 1).put("version", BuildConfig.VERSION_NAME).put("mode", snapshotMode)
                .put("watermarks", scan.watermarks).put("missingSegments", scan.missing)
                .put("healthAtSnapshot", snapshotHealth)
                .put("from", start).put("to", end).put("source", filter.domain).put("level", filter.level)
                .put("filtered", filter.query.isNotBlank()).put("readGaps", scan.gaps).put("sequenceJumps", scan.jumps)
                .put("readComplete", scan.gaps == 0).put("delivery", "best-effort"))
        }
        checkCurrent()
    }
}
