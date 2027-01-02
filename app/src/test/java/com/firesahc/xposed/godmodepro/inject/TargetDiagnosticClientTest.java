package com.firesahc.xposed.godmodepro.inject;

import com.firesahc.xposed.godmodepro.diagnostics.core.LogPolicy;
import com.firesahc.xposed.godmodepro.ipc.ILogIngress;
import org.junit.Test;
import static org.junit.Assert.*;

public class TargetDiagnosticClientTest {
    @Test public void onlyKnownPoliciesOnSynchronousChannelsSendBestEffortReceipts() {
        var channel = new ILogIngress.Default() {
            int calls;
            @Override public void applied(long generation, long version, int confirmed, int total) {
                fail("targets must not send aggregate receipts");
            }
            @Override public boolean confirmPolicy(long generation, long version) {
                assertEquals(7, generation);
                assertEquals(-3, version);
                if (++calls == 1) throw new IllegalStateException();
                return false;
            }
        };
        var policy = new LogPolicy(7, -3, 0, "", 0);
        TargetDiagnosticClient.confirm(channel, 0, policy);
        TargetDiagnosticClient.confirm(channel, 5, policy);
        TargetDiagnosticClient.confirm(channel, 7, policy);
        TargetDiagnosticClient.confirm(channel, 9, LogPolicy.UNKNOWN);
        assertEquals(0, channel.calls);
        TargetDiagnosticClient.confirm(channel, 9, policy);
        TargetDiagnosticClient.confirm(channel, 9, policy);
        assertEquals(2, channel.calls);
    }
}
