package com.firesahc.xposed.godmodepro.manager.control;

import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;

import com.firesahc.xposed.godmodepro.ipc.CommitReceipt;
import com.firesahc.xposed.godmodepro.ipc.EditorCommand;
import java.util.concurrent.atomic.AtomicBoolean;

/** Opt in only with the injected project's own Chinese update dialog or popup already in the foreground. */
public final class InjectedWindowSmoke {
    private InjectedWindowSmoke() {}

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }

    private static Bundle command(ControlClient client, String action) throws Exception {
        return client.command(action, receipt -> {}, () -> true);
    }

    private static Bundle pin(ControlClient client, int slot, String sample) throws Exception {
        Bundle page = command(client, "beginEvidence:" + slot);
        int count = page.getInt("total");
        for (int i = 0; i < count; i++) {
            if (sample.equals(page.getString("elementText"))) {
                Bundle result = command(client, EditorCommand.coordinate("confirmEvidence",
                        page.getLong("version"), page.getInt("position")));
                check(result.getInt("evidenceCount") == slot + 1, "Missing pin " + slot);
                return result;
            }
            page = command(client, "next");
        }
        throw new AssertionError("Missing sample " + slot);
    }

    public static void verify(Context context) throws Exception {
        try (var client = new ControlClient(context)) {
            String id = client.foreground();
            check(id != null && id.startsWith(context.getPackageName() + ".testtarget:"), "Expected test host");
            var initial = client.follow(id, () -> true);
            String kind = initial.getString("windowKind");
            check(("DIALOG".equals(kind) || "POPUP".equals(kind)) && initial.getBoolean("canClose"),
                    "Expected test dialog or popup");
            long window = initial.getLong("windowId");
            check(!pin(client, 0, "发现新版本").getBoolean("canDismiss"), "Single feature could close");
            check(pin(client, 1, "关闭").getBoolean("canDismiss"), "Independent controls required");
            Bundle preview = command(client, "whole");
            check(preview.getLong("windowId") == window && preview.getBoolean("canSave"), "Wrong preview");
            var saved = new AtomicBoolean();
            try {
                var reply = client.command("save", receipt -> saved.set(!receipt.undo()
                        && receipt.reason() == CommitReceipt.Reason.APPLIED), () -> true);
                check(saved.get() && reply.getBoolean("canUndo"), "Unconfirmed commit");
                for (int i = 0; i < 25; i++) {
                    if ("ACTIVITY".equals(reply.getString("windowKind")) && reply.getInt("windowCount") == 1) return;
                    SystemClock.sleep(100);
                    reply = command(client, "status");
                }
                throw new AssertionError("Test window still present");
            } finally {
                if (saved.get()) {
                    var undo = command(client, "undo");
                    check("CONFIRMED".equals(undo.getString(CommitReceipt.STATUS)), "Unconfirmed undo");
                }
            }
        }
    }
}
