package com.firesahc.xposed.godmodepro.diagnostics.store;

public enum LogPartition {
    MANAGER("manager", 4, 7),
    SYSTEM("system", 8, 7),
    TARGET("target", 12, 3);

    private final String directory;

    final int maxSegments;
    final long retentionMs;

    LogPartition(String directory, int maxSegments, int days) {
        this.directory = directory;
        this.maxSegments = maxSegments;
        this.retentionMs = days * 86_400_000L;
    }

    String directory() { return directory; }
}
