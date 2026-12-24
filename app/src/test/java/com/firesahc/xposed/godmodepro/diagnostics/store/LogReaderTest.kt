package com.firesahc.xposed.godmodepro.diagnostics.store

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

class LogReaderTest {
    @get:Rule val temp = TemporaryFolder()
    private var generation = Long.MAX_VALUE - 2
    private val root by lazy {
        temp.root.also { dir -> LogPartition.values().forEach { File(dir, it.directory()).mkdir() } }
    }
    private fun reader(domain: String = "") = LogReader(root, LogFilter(domain, "", "", 0),
        { generation }, { "ok" }, { 2 })
    private fun line(seq: Int, role: String = "MANAGER") = DiagnosticEvent.builder(generation, 123,
        DiagnosticLevel.INFO, role, "module.init").field("schema", 1).field("sourceId", "source-private")
        .field("sequence", seq).field("receivedMs", System.currentTimeMillis()).field("appRef", "privateAlias")
        .field("extra", "secretText").build().toJsonLine()

    @Test fun pagesSurviveRotationAndRejectClearedGeneration() = runBlocking {
        val active = File(root, "manager/segment-000001.open")
        active.writeText((1..101).joinToString("") { line(it) } + line(101) + "partial")
        val view = reader()
        assertTrue(active.renameTo(File(root, "manager/segment-000001.jsonl")))
        val first = view.page()
        assertEquals(100, first.rows.size)
        assertEquals(101, first.rows.first().getInt("sequence"))
        assertTrue(first.more)
        assertEquals(1, view.page().rows.single().getInt("sequence"))
        generation--
        assertTrue(runCatching { view.page() }.exceptionOrNull() is IOException)
        assertTrue(reader().page().rows.isEmpty())
    }

    @Test fun filteredExportUsesFreshAliasesAndOmitsUnknownFields() = runBlocking {
        File(root, "manager/segment-1.open").writeText(line(1))
        File(root, "target/segment-1.open").writeText(line(2, "TARGET") + "bad\n")
        suspend fun export(): String {
            val bytes = ByteArrayOutputStream()
            val view = reader("TARGET")
            val active = File(root, "target/segment-1.open")
            val original = active.readText()
            active.appendText(line(3, "TARGET"))
            view.export(bytes)
            active.writeText(original)
            val files = ZipInputStream(bytes.toByteArray().inputStream()).use { zip ->
                generateSequence { zip.nextEntry }.associate { it.name to String(zip.readBytes()) }
            }
            assertEquals(5, files.size)
            assertEquals("", files["manager.jsonl"])
            assertEquals(1, files.getValue("target.jsonl").trim().lines().size)
            assertFalse(JSONObject(files.getValue("manifest.json")).getBoolean("readComplete"))
            for (secret in listOf("secretText", "source-private", "privateAlias")) assertFalse(files.toString().contains(secret))
            return JSONObject(files.getValue("target.jsonl")).getString("appRef")
        }
        assertNotEquals(export(), export())
    }
}
