package com.firesahc.xposed.godmodepro.manager

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DiagnosticExportTest {
    private var deletes = 0
    private val remove = { deletes++; true }

    @Test fun staleSnapshotNeverOpensDocument() {
        assertThrows(IOException::class.java) {
            runBlocking {
                writeDiagnosticExport({ throw IOException() }, { error("opened") }, remove) {}
            }
        }
        assertEquals(0, deletes)
    }

    @Test fun failedOrNullOpenCannotDelete() {
        for (throws in listOf(false, true)) {
            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    writeDiagnosticExport({}, { if (throws) error("open") else null }, remove) {}
                }
            }
        }
        assertEquals(0, deletes)
    }

    @Test fun successLeavesCompleteOutput() = runBlocking {
        val output = ByteArrayOutputStream()
        writeDiagnosticExport({}, { output }, remove) { it.write(42) }
        assertArrayEquals(byteArrayOf(42), output.toByteArray())
        assertEquals(0, deletes)
    }

    @Test fun partialWriteAndCloseFailureCleanOnceEach() {
        for (closeFails in listOf(false, true)) {
            val output = object : ByteArrayOutputStream() {
                override fun close() { if (closeFails) throw IOException() }
            }
            assertThrows(IOException::class.java) {
                runBlocking {
                    writeDiagnosticExport({}, { output }, remove) {
                        it.write(42)
                        if (!closeFails) throw IOException()
                    }
                }
            }
        }
        assertEquals(2, deletes)
    }

    @Test fun cleanupFailureReportsPartialFileButPreservesCancellation() {
        val cleanup = { deletes++; error("denied") }
        assertThrows(IncompleteExport::class.java) {
            runBlocking {
                writeDiagnosticExport({}, { ByteArrayOutputStream() }, cleanup) { throw IOException() }
            }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking {
                writeDiagnosticExport({}, { ByteArrayOutputStream() }, cleanup) { throw CancellationException() }
            }
        }
        assertEquals(2, deletes)
    }
}
