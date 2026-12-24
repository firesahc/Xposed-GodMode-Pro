package com.firesahc.xposed.godmodepro.ipc;
import com.firesahc.xposed.godmodepro.ipc.ILogCheckpoint;

interface ILogIngress {
    String[] policy();
    int offer(long generation, long version, in byte[] batch);
    // Append-only extension: bit 0 atomic admission, bit 1 asynchronous drain.
    int capabilities();
    oneway void checkpoint(long generation, long version, ILogCheckpoint callback);
    // Bit 2: a target confirms itself (1/1); only the system may aggregate live channels.
    oneway void applied(long generation, long version, int confirmed, int total);
}
