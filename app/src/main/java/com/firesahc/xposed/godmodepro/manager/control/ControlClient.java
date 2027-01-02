package com.firesahc.xposed.godmodepro.manager.control;

import android.content.Context;
import com.firesahc.xposed.godmodepro.R;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes.Code;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt;
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt.Status;
import com.firesahc.xposed.godmodepro.ipc.Discovery;
import com.firesahc.xposed.godmodepro.ipc.EditorCommand;
import com.firesahc.xposed.godmodepro.ipc.EditorPage;
import com.firesahc.xposed.godmodepro.ipc.IAuthority;
import com.firesahc.xposed.godmodepro.ipc.IResult;
import com.firesahc.xposed.godmodepro.ipc.ITarget;
import com.firesahc.xposed.godmodepro.ipc.PreviewPixels;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.storage.RuleManager;

import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** One serial worker per controller. UI polling clients never own an editing grant. */
public final class ControlClient implements AutoCloseable {
    private final Context context;
    private IAuthority authority;
    private ITarget peer;
    private IBinder token;
    private String following;
    private boolean canUndo;
    private boolean supportsPreviews;

    public ControlClient(Context context) { this.context = context.getApplicationContext(); }

    private IAuthority connect() throws Exception {
        if (authority == null || !authority.asBinder().isBinderAlive())
            authority = Discovery.connect(context);
        return authority;
    }

    public List<String> targets() throws Exception { return connect().targets(); }

    /** Keep the manager's online count separate from targets eligible for editing. */
    public List<String> visibleTargets() throws Exception {
        return connect().visibleTargets();
    }

    /** A missing candidate is distinct from a failed transaction. */
    public String foreground() throws Exception {
        return connect().foreground();
    }

    /** Repeated polls preserve the current editor, preview, and undo history. */
    public Bundle follow(String id, BooleanSupplier current) throws Exception {
        if (id == null) throw new IllegalArgumentException();
        if (id.equals(following) && peer != null) return command("status", current);
        return acquire(id, true, null, current);
    }

    public Bundle select(String id, BooleanSupplier current) throws Exception {
        return acquire(id, false, null, current);
    }

    /** Only a pre-dispatch refusal of the old token permits reacquiring the original target. */
    public Bundle resumePick(String id, boolean manual, String action, BooleanSupplier current) throws Exception {
        IBinder original = peer.asBinder();
        try {
            command("status", current);
        } catch (ExpiredGrant expired) {
            acquire(id, !manual, original, current);
        }
        if (peer.asBinder() != original) throw new IllegalStateException("Target process changed");
        return command(action, current);
    }

    private static final class ExpiredGrant extends Exception {}

    private static void checkCurrent(BooleanSupplier current) {
        if (!current.getAsBoolean()) throw new IllegalStateException("Session changed");
    }

    private Bundle acquire(String id, boolean automatic, IBinder original, BooleanSupplier current) throws Exception {
        checkCurrent(current);
        release();
        checkCurrent(current);
        IAuthority service = connect();
        token = new Binder();
        try {
            peer = requestGrant(service, id, automatic, token, original, current);
            Bundle state = command("status", current);
            checkCurrent(current);
            following = automatic ? id : null;
            supportsPreviews = state.getBoolean(PreviewPixels.SUPPORTED);
            return state;
        } catch (Exception failure) {
            try { release(); } catch (Exception ignored) { }
            throw failure;
        }
    }

    // Observe and use a revision on the same Authority. Never retry a conflicting intent.
    static ITarget requestGrant(IAuthority service, String id, boolean automatic, IBinder token,
                                IBinder original, BooleanSupplier current) throws RemoteException {
        checkCurrent(current);
        long expected = service.grantRevision();
        checkCurrent(current);
        return automatic ? service.follow(id, token, expected, original)
                : service.select(id, token, expected, original);
    }

    private static final class Answer extends IResult.Stub {
        private final CompletableFuture<Bundle> answer = new CompletableFuture<>();
        @Override public void complete(Bundle data) {
            if (data != null && !answer.complete(data)) PreviewPixels.close(data);
        }

        Bundle await() throws Exception {
            try {
                return answer.get(5, TimeUnit.SECONDS);
            } catch (Exception failure) {
                // Either discard the late reply or close one that raced the timeout.
                if (!answer.cancel(false)) answer.thenAccept(PreviewPixels::close);
                throw failure;
            }
        }
    }

    private Bundle send(String action, BooleanSupplier current) throws Exception {
        if (peer == null) throw new IllegalStateException("No selected target");
        // The serial worker retains the original peer/token. Never retry a dispatched
        // operation, a generic error or a lost reply. Only an explicit focus refusal is safe.
        long until = android.os.SystemClock.elapsedRealtime() + 1000;
        while (true) {
            Answer reply = new Answer();
            checkCurrent(current);
            peer.command(token, action, reply);
            Bundle data = reply.await();
            if (!data.containsKey("error")) {
                // A target can supply an observation or notice, never a storage receipt.
                try {
                    data.remove(CommitReceipt.STATUS);
                    data.remove("receiptNotice");
                    if ("capture".equals(action) || PreviewPixels.CAPTURE.equals(action)) {
                        EditorPage.requireCapture(data);
                    } else {
                        EditorPage.requireValid(data);
                        EditorMessages.present(context, data);
                    }
                    return data;
                } catch (RuntimeException malformed) {
                    PreviewPixels.close(data);
                    throw malformed;
                }
            }
            boolean expired = "status".equals(action) && data.getBoolean("expiredGrant");
            boolean waiting = "reset".equals(action) && following != null && data.getBoolean("resetAwaitingFocus");
            PreviewPixels.close(data);
            if (expired) throw new ExpiredGrant();
            if (!waiting || !current.getAsBoolean() || android.os.SystemClock.elapsedRealtime() >= until)
                throw new IllegalStateException("Grant expired");
            Thread.sleep(100);
            if (!current.getAsBoolean() || android.os.SystemClock.elapsedRealtime() >= until)
                throw new IllegalStateException("Session changed or timed out");
        }
    }

    private Bundle command(String action, BooleanSupplier current) throws Exception {
        return command(action, message -> {}, current);
    }

    public Bundle command(String action, Consumer<CommitFeedback> receipt, BooleanSupplier current) throws Exception {
        Bundle state;
        boolean withImage = supportsPreviews && ("save".equals(action) || "preview".equals(action)
                || action.startsWith("previewRange:"))
                && RuleManager.previewsEnabled(context);
        if ("save".equals(action) || "undo".equals(action)) {
            Bundle capture = "save".equals(action) ? send(withImage ? PreviewPixels.CAPTURE : "capture", current) : null;
            try {
                state = commit(capture, receipt, current);
            } finally {
                PreviewPixels.close(capture);
            }
        } else state = send(withImage ? EditorCommand.withPreviewImage(action) : action, current);
        state.putBoolean("canUndo", canUndo);
        return state;
    }

    private Bundle commit(Bundle capture, Consumer<CommitFeedback> receipt,
                          BooleanSupplier current) throws Exception {
        // Capture may outlive the session. Never follow a stale capture with another command.
        checkCurrent(current);
        String rule = null;
        Bundle state;
        if (capture != null) {
            rule = capture.getString("rule");
            if (rule == null) {
                // Save may race the layout rollback. A rejected capture must not consume the offer.
                if (capture.getBoolean("recovering")) return send("status", current);
                state = send("cancelPreview", current);
                state.putString("messageKind", "WARNING");
                state.putString("message", context.getString(capture.getBoolean("needsOperation")
                        ? R.string.notice_operation_required : R.string.notice_element_lost));
                return state;
            }
        }
        Answer reply = new Answer();
        String request = UUID.randomUUID().toString();
        EditRef edit = EditRef.of(request, rule);
        IAuthority service = connect();
        // Discovery can block. A local refusal before dispatch is not an uncertain receipt.
        checkCurrent(current);
        edit.report(Code.EDIT_COMMAND, DiagnosticLevel.INFO, "REQUESTED");
        CommitReceipt result;
        try {
            service.change(token, request, rule, reply);
            result = CommitReceipt.decode(request, reply.await());
            if (rule != null && result.reason() == CommitReceipt.Reason.NO_UNDO)
                throw new IllegalArgumentException("Undo receipt for save");
        } catch (Exception failure) {
            receipt.accept(new CommitFeedback(rule == null, CommitReceipt.Reason.UNCONFIRMED));
            edit.report(Code.EDIT_REPLY, DiagnosticLevel.WARN, "UNCONFIRMED");
            if (rule != null) {
                try { send("cancelPreview", current); }
                catch (Exception cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
        Status status = result.reason().status;
        CommitFeedback feedback = new CommitFeedback(rule == null, result.reason());
        receipt.accept(feedback);
        String text = feedback.text(context);
        canUndo = result.canUndo();
        if (status != Status.CONFIRMED) {
            edit.report(Code.EDIT_REPLY, DiagnosticLevel.WARN, status == Status.UNKNOWN ? "UNCONFIRMED" : "ERROR");
            state = send(rule == null ? "status" : "cancelPreview", current);
            state.putString("messageKind", "WARNING");
            state.putString("message", text);
        } else {
            edit.report(Code.EDIT_REPLY, DiagnosticLevel.INFO, "CONFIRMED");
            if (rule != null && supportsPreviews && RuleManager.previewsEnabled(context)) {
                String outcome = PreviewAttachment.store(context, capture, rule, request);
                edit.report(Code.PREVIEW_RESULT, "ATTACHED".equals(outcome) ? DiagnosticLevel.INFO
                        : DiagnosticLevel.WARN, outcome);
            }
            state = send("reset", current);
            String notice = state.getString("message", "");
            if (notice.isEmpty()) state.putString("messageKind", "INFO");
            else state.putString("receiptNotice", notice);
            state.putString("message", notice.isEmpty() ? text : context.getString(R.string.notice_pair, text, notice));
        }
        state.putString(CommitReceipt.STATUS, status.name());
        return state;
    }

    private record EditRef(String request, String phase, String app, String id) {
        static EditRef of(String request, String encoded) {
            if (encoded == null) return new EditRef(request, "UNDO", null, null);
            try {
                Rule rule = ActiveRules.decode(encoded);
                return new EditRef(request, "SAVE", rule.packageName(), rule.id());
            } catch (RuntimeException | OutOfMemoryError ignored) {
                // Only the authority decides whether to accept the command.
                return new EditRef(request, "SAVE", null, null);
            }
        }

        void report(Code code, DiagnosticLevel level, String outcome) {
            DiagnosticRuntime.emit(code, level, DiagnosticRole.MANAGER, app,
                    b -> b.traceRef(request).ruleRef(id).phase(phase).outcome(outcome));
        }
    }

    public void release() throws Exception {
        IBinder previous = token;
        following = null;
        peer = null;
        token = null;
        canUndo = false;
        supportsPreviews = false;
        if (previous != null && authority != null) authority.release(previous);
    }

    @Override public void close() {
        try { release(); } catch (Exception ignored) { }
        authority = null;
    }
}
