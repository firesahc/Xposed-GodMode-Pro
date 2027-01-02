package com.firesahc.xposed.godmodepro.ipc;
import com.firesahc.xposed.godmodepro.ipc.ILogCheckpoint;

interface ILogIngress {
    const int ATOMIC_OFFER = 1;
    const int ASYNC_CHECKPOINT = 2;
    const int AGGREGATE_RECEIPTS = 4;
    const int CONFIRM_POLICY = 8;

    String[] policy();
    int offer(long generation, long version, in byte[] batch);
    // Append-only extension: bit 0 atomic admission, bit 1 asynchronous drain.
    int capabilities();
    oneway void checkpoint(long generation, long version, ILogCheckpoint callback);
    // Bit 2: only the system may report aggregate receipts to the manager.
    oneway void applied(long generation, long version, int confirmed, int total);
    // Bit 3: synchronous so the target channel can check the registered caller PID.
    boolean confirmPolicy(long generation, long version);
}
