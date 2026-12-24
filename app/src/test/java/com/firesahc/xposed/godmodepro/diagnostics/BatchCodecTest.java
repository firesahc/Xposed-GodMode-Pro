package com.firesahc.xposed.godmodepro.diagnostics;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.BatchCodec;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class BatchCodecTest {
    private static final int HEADER = 12;

    private static DiagnosticEvent sample(int sourceLength, int frames) {
        DiagnosticEvent.Builder builder = DiagnosticEvent.builder(DiagnosticCodes.Code.MODULE_INIT,
                DiagnosticLevel.INFO, DiagnosticRole.MANAGER, "m".repeat(sourceLength));
        for (int i = 0; i < frames; i++) builder.frame("\u754c".repeat(93));
        return builder.build();
    }

    private static DiagnosticEvent sized(int bytes) {
        int base = BatchCodec.encode(List.of(sample(1, 7))).length - HEADER;
        return sample(1 + bytes - base, 7);
    }

    // Extend the last frame by one valid ASCII byte, keeping the V1 record well formed.
    private static byte[] extendFrame(byte[] batch) {
        byte[] result = Arrays.copyOf(batch, batch.length + 1);
        result[batch.length] = 'a';
        ByteBuffer.wrap(result).putShort(batch.length - 279 - 2, (short) 280);
        return result;
    }

    @Test public void countLimitAppliesInBothDirections() {
        DiagnosticEvent event = sample(1, 0);
        byte[] full = BatchCodec.encode(Collections.nCopies(32, event));
        assertEquals(32, BatchCodec.decode(full).size());
        assertThrows(IllegalArgumentException.class, () -> BatchCodec.encode(Collections.nCopies(33, event)));
        byte[] extra = Arrays.copyOf(full, full.length + (full.length - HEADER) / 32);
        System.arraycopy(full, HEADER, extra, full.length, extra.length - full.length);
        ByteBuffer.wrap(extra).putInt(8, 33);
        assertThrows(IllegalArgumentException.class, () -> BatchCodec.decode(extra));
    }

    @Test public void eventLimitCountsAllFieldsInUtf8Bytes() {
        byte[] full = BatchCodec.encode(List.of(sized(2048)));
        assertEquals(HEADER + 2048, full.length);
        assertEquals(7, BatchCodec.decode(full).get(0).frames().size());
        assertThrows(IllegalArgumentException.class, () -> BatchCodec.encode(List.of(sized(2049))));
        assertThrows(IllegalArgumentException.class, () -> BatchCodec.decode(extendFrame(full)));
    }

    @Test public void batchLimitIncludesHeader() {
        List<DiagnosticEvent> events = new ArrayList<>(Collections.nCopies(7, sized(2048)));
        events.add(sized(2048 - HEADER));
        byte[] full = BatchCodec.encode(events);
        assertEquals(16384, full.length);
        assertEquals(8, BatchCodec.decode(full).size());
        events.set(7, sized(2049 - HEADER));
        assertThrows(IllegalArgumentException.class, () -> BatchCodec.encode(events));
        assertThrows(IllegalArgumentException.class, () -> BatchCodec.decode(extendFrame(full)));
    }

    @Test public void truncatedAndMalformedStringsAreRejected() {
        byte[] encoded = BatchCodec.encode(List.of(sample(1, 1)));
        byte[] partial = Arrays.copyOf(encoded, encoded.length - 1);
        assertThrows(IllegalArgumentException.class, () -> BatchCodec.decode(partial));
        encoded[encoded.length - 1] = (byte) 0xff;
        assertThrows(IllegalArgumentException.class, () -> BatchCodec.decode(encoded));
    }

    @Test public void batchRoundTripsStructuredEvents() {
        DiagnosticEvent event = DiagnosticEvent.builder(DiagnosticCodes.Code.EFFECT_APPLY, DiagnosticLevel.INFO,
                        DiagnosticRole.SYSTEM, "system-1")
                .sequence(4).wallTimeMs(5).elapsedNanos(6).appRef("app").revision(8L)
                .outcome("APPLIED").frame("WindowEffects#apply").build();
        DiagnosticEvent decoded = BatchCodec.decode(BatchCodec.encode(List.of(event))).get(0);
        assertEquals(event.code(), decoded.code());
        assertEquals(event.sequence(), decoded.sequence());
        assertEquals(event.appRef(), decoded.appRef());
        assertEquals(event.frames(), decoded.frames());
    }

    @Test(expected = IllegalArgumentException.class)
    public void trailingBytesAreRejected() {
        byte[] encoded = BatchCodec.encode(List.of(DiagnosticEvent.builder(
                DiagnosticCodes.Code.MODULE_INIT, DiagnosticLevel.INFO, DiagnosticRole.MANAGER, "manager").build()));
        byte[] trailing = java.util.Arrays.copyOf(encoded, encoded.length + 1);
        BatchCodec.decode(trailing);
    }
}
