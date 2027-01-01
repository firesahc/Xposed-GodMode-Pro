package com.firesahc.xposed.godmodepro.ipc;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.system.ErrnoException;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes.Code;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.storage.RuleManager;

import java.io.ByteArrayOutputStream;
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

    /** Null means no unique candidate, including when connected to a manual-only authority. */
    public String foreground() throws Exception {
        IAuthority current = connect();
        try { return current.foreground(); }
        catch (android.os.RemoteException unavailable) {
            if (!current.asBinder().isBinderAlive()) throw unavailable;
            return null;
        }
    }

    /** Repeated polls preserve the current editor, preview, and undo history. */
    public Bundle follow(String id) throws Exception {
        if (id == null) throw new IllegalArgumentException();
        if (id.equals(following) && peer != null) return command("status");
        return acquire(id, true);
    }

    public Bundle select(String id) throws Exception { return acquire(id, false); }

    /** Reacquire only the same registered target after the picker took foreground. */
    public Bundle resumePick(String id, boolean manual, String action) throws Exception {
        IBinder original = peer.asBinder();
        try {
            command("status");
        } catch (IllegalStateException expired) {
            acquire(id, !manual);
        }
        if (peer.asBinder() != original) throw new IllegalStateException("目标进程已变化");
        return command(action);
    }

    private Bundle acquire(String id, boolean automatic) throws Exception {
        release();
        token = new Binder();
        try {
            peer = automatic ? connect().follow(id, token) : connect().select(id, token);
            Bundle state = command("status");
            following = automatic ? id : null;
            supportsPreviews = state.getBoolean(PreviewPixels.SUPPORTED);
            return state;
        } catch (Exception failure) {
            try { release(); } catch (Exception ignored) { }
            throw failure;
        }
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

    private Bundle send(String action) throws Exception {
        return send(action, () -> false);
    }

    private Bundle send(String action, BooleanSupplier current) throws Exception {
        if (peer == null) throw new IllegalStateException("未选择目标");
        // The serial worker retains the original peer/token. Never retry a dispatched
        // operation, a generic error or a lost reply. Only an explicit focus refusal is safe.
        long until = android.os.SystemClock.elapsedRealtime() + 1000;
        while (true) {
            Answer reply = new Answer();
            peer.command(token, action, reply);
            Bundle data = reply.await();
            if (!data.containsKey("error")) return data;
            boolean waiting = "reset".equals(action) && following != null && data.getBoolean("resetAwaitingFocus");
            PreviewPixels.close(data);
            if (!waiting || !current.getAsBoolean() || android.os.SystemClock.elapsedRealtime() >= until)
                throw new IllegalStateException("编辑授权已失效");
            Thread.sleep(100);
            if (!current.getAsBoolean() || android.os.SystemClock.elapsedRealtime() >= until)
                throw new IllegalStateException("编辑会话已切换或等待超时");
        }
    }

    public Bundle command(String action) throws Exception {
        return command(action, message -> {}, () -> false);
    }

    public Bundle command(String action, Consumer<String> receipt, BooleanSupplier current) throws Exception {
        Bundle state;
        boolean withImage = supportsPreviews && ("save".equals(action) || "preview".equals(action))
                && RuleManager.previewsEnabled(context);
        if ("save".equals(action) || "undo".equals(action)) {
            Bundle capture = "save".equals(action) ? send(withImage ? PreviewPixels.CAPTURE : "capture") : null;
            try {
                state = commit(capture, receipt, current);
            } finally {
                PreviewPixels.close(capture);
            }
        } else state = send(withImage ? PreviewPixels.PREVIEW : action);
        state.putBoolean("canUndo", canUndo);
        return state;
    }

    private Bundle commit(Bundle capture, Consumer<String> receipt,
                          BooleanSupplier current) throws Exception {
        String rule = null;
        Bundle state;
        if (capture != null) {
            rule = capture.getString("rule");
            if (rule == null) {
                state = send("cancelPreview");
                state.putString("message", capture.getBoolean("needsOperation") ? "请先选择移除或修改" : "目标已改变，请重新选择");
                return state;
            }
        }
        Answer reply = new Answer();
        String request = UUID.randomUUID().toString();
        EditRef edit = EditRef.of(request, rule);
        edit.report(Code.EDIT_COMMAND, DiagnosticLevel.INFO, "REQUESTED");
        Bundle result;
        try {
            connect().change(token, request, rule, reply);
            result = reply.await();
        } catch (Exception failure) {
            receipt.accept("操作结果未确认，请检查规则列表");
            edit.report(Code.EDIT_REPLY, DiagnosticLevel.WARN, "UNCONFIRMED");
            if (rule != null) {
                try { send("cancelPreview"); }
                catch (Exception cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
        if (result.containsKey("error")) {
            receipt.accept(result.getString("error"));
            edit.report(Code.EDIT_REPLY, DiagnosticLevel.WARN, "ERROR");
            canUndo = result.getBoolean("canUndo", canUndo);
            state = send(rule == null ? "status" : "cancelPreview");
            state.putBoolean("commitConfirmed", false);
            state.putString("message", result.getString("error"));
        } else {
            String committed = result.getString("message", rule == null ? "已撤销" : "规则已保存");
            receipt.accept(committed);
            edit.report(Code.EDIT_REPLY, DiagnosticLevel.INFO, "CONFIRMED");
            canUndo = result.getBoolean("canUndo");
            if (rule != null && supportsPreviews && RuleManager.previewsEnabled(context)) {
                String outcome = storePreview(capture, rule, request);
                edit.report(Code.PREVIEW_RESULT, "ATTACHED".equals(outcome) ? DiagnosticLevel.INFO
                        : DiagnosticLevel.WARN, outcome);
            }
            state = send("reset", current);
            state.putBoolean("commitConfirmed", true);
            String notice = state.getString("message", "");
            state.putString("message", notice.isEmpty() ? committed : committed + " · " + notice);
        }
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

    // Runs on the controller worker, only after the authority confirms the save.
    private String storePreview(Bundle capture, String encoded, String request) {
        Bitmap image = null;
        try {
            image = PreviewPixels.copy(capture);
            if (image == null) return "NO_IMAGE";
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (!image.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, bytes)) return "ENCODE_FAILED";
            if (bytes.size() > RuleManager.MAX_PREVIEW_BYTES) {
                // Noisy screenshots can exceed the per-rule budget. Retry once at half size.
                Bitmap smaller = Bitmap.createScaledBitmap(image, Math.max(1, image.getWidth() / 2),
                        Math.max(1, image.getHeight() / 2), true);
                if (smaller != image) image.recycle();
                image = smaller;
                bytes.reset();
                if (!image.compress(Bitmap.CompressFormat.WEBP_LOSSY, 80, bytes)) return "ENCODE_FAILED";
            }
            if (bytes.size() > RuleManager.MAX_PREVIEW_BYTES) return "TOO_LARGE";
            return new RuleManager(context).attachPreview(ActiveRules.decode(encoded), bytes.toByteArray(),
                    PreviewPixels.region(capture), request) ? "ATTACHED" : "REJECTED";
        } catch (ErrnoException | RuntimeException | OutOfMemoryError ignored) {
            // The committed rule must not be retried on an optional image failure.
            return "FAILED";
        } finally {
            if (image != null) image.recycle();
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
