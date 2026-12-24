package com.firesahc.xposed.godmodepro.diagnostics.core;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class BatchCodec {
    private static final int MAGIC = 0x474D4431;
    private static final int VERSION = 1;
    public static final int MAX_EVENTS = 32;
    public static final int MAX_BATCH_BYTES = 16 * 1024;
    public static final int MAX_EVENT_BYTES = 2 * 1024;

    private BatchCodec() {}

    public static byte[] encode(List<DiagnosticEvent> events) {
        if (events == null || events.size() > MAX_EVENTS) throw new IllegalArgumentException("invalid batch");
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(events.size());
            for (DiagnosticEvent event : events) {
                int start = out.size();
                writeEvent(out, event);
                if (out.size() - start > MAX_EVENT_BYTES) throw new IllegalArgumentException("event too large");
                if (out.size() > MAX_BATCH_BYTES) throw new IllegalArgumentException("batch too large");
            }
            out.flush();
            return bytes.toByteArray();
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    public static List<DiagnosticEvent> decode(byte[] encoded) {
        if (encoded == null || encoded.length > MAX_BATCH_BYTES) throw new IllegalArgumentException("invalid batch");
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(encoded));
            if (in.readInt() != MAGIC || in.readInt() != VERSION) throw new IllegalArgumentException("unsupported batch");
            int count = in.readInt();
            if (count < 0 || count > MAX_EVENTS) throw new IllegalArgumentException("invalid event count");
            List<DiagnosticEvent> events = new ArrayList<>(count);
            // V1 has no record length prefix. Limit each parser view without copying the payload.
            int offset = encoded.length - in.available();
            for (int i = 0; i < count; i++) {
                int limit = Math.min(MAX_EVENT_BYTES, encoded.length - offset);
                ByteArrayInputStream record = new ByteArrayInputStream(encoded, offset, limit);
                events.add(readEvent(new DataInputStream(record)));
                offset += limit - record.available();
            }
            if (offset != encoded.length) throw new IllegalArgumentException("trailing batch data");
            return List.copyOf(events);
        } catch (EOFException failure) {
            throw new IllegalArgumentException("truncated batch", failure);
        } catch (IOException failure) {
            throw new IllegalArgumentException("invalid batch", failure);
        }
    }

    private static void writeEvent(DataOutputStream out, DiagnosticEvent event) throws IOException {
        if (event == null) throw new IllegalArgumentException("event is required");
        writeString(out, event.code().wireName());
        out.writeByte(event.level().wireValue());
        out.writeByte(event.role().wireValue());
        writeString(out, event.sourceId());
        out.writeLong(event.sequence());
        out.writeLong(event.wallTimeMs());
        out.writeLong(event.elapsedNanos());
        writeOptionalString(out, event.bootScope());
        writeOptionalString(out, event.appRef());
        writeOptionalString(out, event.ruleRef());
        writeOptionalString(out, event.traceRef());
        writeOptionalString(out, event.reason());
        writeOptionalString(out, event.outcome());
        writeOptionalString(out, event.authorityId());
        writeOptionalLong(out, event.revision());
        writeOptionalLong(out, event.windowSeq());
        writeOptionalLong(out, event.editSeq());
        writeOptionalLong(out, event.count());
        writeOptionalLong(out, event.durationUs());
        writeOptionalLong(out, event.firstNs());
        writeOptionalLong(out, event.lastNs());
        writeOptionalString(out, event.errorCode());
        writeOptionalString(out, event.phase());
        writeOptionalString(out, event.status());
        out.writeByte(event.frames().size());
        for (String frame : event.frames()) writeString(out, frame);
    }

    private static DiagnosticEvent readEvent(DataInputStream in) throws IOException {
        DiagnosticCodes.Code code = DiagnosticCodes.fromWireName(readString(in));
        DiagnosticLevel level = DiagnosticLevel.fromWireValue(in.readUnsignedByte());
        DiagnosticRole role = DiagnosticRole.fromWireValue(in.readUnsignedByte());
        DiagnosticEvent.Builder builder = DiagnosticEvent.builder(code, level, role, readString(in))
                .sequence(in.readLong()).wallTimeMs(in.readLong()).elapsedNanos(in.readLong())
                .bootScope(readOptionalString(in)).appRef(readOptionalString(in)).ruleRef(readOptionalString(in))
                .traceRef(readOptionalString(in)).reason(readOptionalString(in)).outcome(readOptionalString(in))
                .authorityId(readOptionalString(in)).revision(readOptionalLong(in)).windowSeq(readOptionalLong(in))
                .editSeq(readOptionalLong(in)).count(readOptionalLong(in)).durationUs(readOptionalLong(in))
                .firstNs(readOptionalLong(in)).lastNs(readOptionalLong(in)).errorCode(readOptionalString(in))
                .phase(readOptionalString(in)).status(readOptionalString(in));
        int frames = in.readUnsignedByte();
        if (frames > DiagnosticEvent.MAX_FRAMES) throw new IllegalArgumentException("too many frames");
        for (int i = 0; i < frames; i++) builder.frame(readString(in));
        return builder.build();
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_EVENT_BYTES) throw new IllegalArgumentException("string too long");
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    private static String readString(DataInputStream in) throws IOException {
        int length = in.readUnsignedShort();
        if (length > MAX_EVENT_BYTES) throw new IllegalArgumentException("string too long");
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
    }

    private static void writeOptionalString(DataOutputStream out, String value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) writeString(out, value);
    }

    private static String readOptionalString(DataInputStream in) throws IOException {
        return in.readBoolean() ? readString(in) : null;
    }

    private static void writeOptionalLong(DataOutputStream out, Long value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) out.writeLong(value);
    }

    private static Long readOptionalLong(DataInputStream in) throws IOException {
        return in.readBoolean() ? in.readLong() : null;
    }
}
