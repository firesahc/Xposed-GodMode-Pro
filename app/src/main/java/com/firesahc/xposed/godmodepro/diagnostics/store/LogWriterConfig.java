package com.firesahc.xposed.godmodepro.diagnostics.store;

import java.util.EnumMap;
import java.util.Objects;

public final class LogWriterConfig {
    final int syncIntervalMs;
    private final int queueCapacity;
    private final int queueBytes;
    private final int segmentBytes;
    private final int maxEventBytes;
    private final EnumMap<LogPartition, Long> quotas;
    private final DiagnosticLevel minimumLevel;

    private LogWriterConfig(Builder builder) {
        syncIntervalMs = builder.syncIntervalMs;
        queueCapacity = builder.queueCapacity;
        queueBytes = builder.queueBytes;
        segmentBytes = builder.segmentBytes;
        maxEventBytes = builder.maxEventBytes;
        quotas = new EnumMap<>(builder.quotas);
        minimumLevel = Objects.requireNonNull(builder.minimumLevel);
    }

    public static Builder builder() { return new Builder(); }
    int queueCapacity() { return queueCapacity(LogPartition.MANAGER); }
    int queueCapacity(LogPartition role) {
        return queueCapacity != 0 ? queueCapacity : role == LogPartition.TARGET ? 512 : 256;
    }
    int queueBytes(LogPartition role) {
        return queueBytes != 0 ? queueBytes : role == LogPartition.TARGET ? 256 * 1024 : 128 * 1024;
    }
    int segmentBytes() { return segmentBytes; }
    int maxEventBytes() { return maxEventBytes; }
    long quota(LogPartition partition) { return quotas.get(partition); }
    DiagnosticLevel minimumLevel() { return minimumLevel; }

    public static final class Builder {
        private int syncIntervalMs = 15_000;
        public Builder syncIntervalMs(int value) {
            syncIntervalMs = positive(value, "syncIntervalMs");
            return this;
        }
        private int queueCapacity;
        private int queueBytes;
        private int segmentBytes = 512 * 1024;
        private int maxEventBytes = 4 * 1024;
        private final EnumMap<LogPartition, Long> quotas = new EnumMap<>(LogPartition.class);
        private DiagnosticLevel minimumLevel = DiagnosticLevel.TRACE;

        private Builder() {
            quotas.put(LogPartition.MANAGER, 2L * 1024 * 1024);
            quotas.put(LogPartition.SYSTEM, 4L * 1024 * 1024);
            quotas.put(LogPartition.TARGET, 6L * 1024 * 1024);
        }

        public Builder queueCapacity(int value) { queueCapacity = positive(value, "queueCapacity"); return this; }
        /** Override the UTF-8 byte budget of each partition, including pending flushes. */
        public Builder queueBytes(int value) { queueBytes = positive(value, "queueBytes"); return this; }
        public Builder segmentBytes(int value) { segmentBytes = positive(value, "segmentBytes"); return this; }
        public Builder maxEventBytes(int value) { maxEventBytes = positive(value, "maxEventBytes"); return this; }
        public Builder quota(LogPartition partition, long value) {
            quotas.put(partition, positive(value, "quota"));
            return this;
        }
        public Builder minimumLevel(DiagnosticLevel value) { minimumLevel = value; return this; }

        public LogWriterConfig build() {
            for (long quota : quotas.values()) {
                if (segmentBytes > quota) throw new IllegalArgumentException("segmentBytes exceeds quota");
            }
            return new LogWriterConfig(this);
        }

        private static int positive(int value, String name) {
            if (value <= 0) throw new IllegalArgumentException(name + " <= 0");
            return value;
        }

        private static long positive(long value, String name) {
            if (value <= 0) throw new IllegalArgumentException(name + " <= 0");
            return value;
        }
    }
}
