package com.firesahc.xposed.godmodepro.ipc;

import android.content.Context;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** One serial worker per controller. UI polling clients never own an editing grant. */
public final class ControlClient implements AutoCloseable {
    private final Context context;
    private IAuthority authority;
    private ITarget peer;
    private IBinder token;
    private boolean canUndo;

    public ControlClient(Context context) { this.context = context.getApplicationContext(); }

    private IAuthority connect() throws Exception {
        if (authority == null || !authority.asBinder().isBinderAlive())
            authority = Discovery.connect(context);
        return authority;
    }

    public List<String> targets() throws Exception { return connect().targets(); }

    public Bundle select(String id) throws Exception {
        release();
        token = new Binder();
        peer = connect().select(id, token);
        return command("status");
    }

    private static final class Answer extends IResult.Stub {
        private final CompletableFuture<Bundle> answer = new CompletableFuture<>();
        @Override public void complete(Bundle data) { if (data != null) answer.complete(data); }
        Bundle await() throws Exception { return answer.get(5, TimeUnit.SECONDS); }
    }

    private Bundle send(String action) throws Exception {
        if (peer == null) throw new IllegalStateException("未选择目标");
        Answer reply = new Answer();
        peer.command(token, action, reply);
        Bundle data = reply.await();
        if (data.containsKey("error")) throw new IllegalStateException("编辑授权已失效");
        return data;
    }

    public Bundle command(String action) throws Exception {
        Bundle state;
        if ("save".equals(action) || "undo".equals(action)) {
            String rule = null;
            if ("save".equals(action)) {
                rule = send("capture").getString("rule");
                if (rule == null) {
                    state = send("status");
                    state.putString("message", "目标已改变，请重新选择");
                    state.putBoolean("canUndo", canUndo);
                    return state;
                }
            }
            Answer reply = new Answer();
            connect().change(token, UUID.randomUUID().toString(), rule, reply);
            Bundle result = reply.await();
            if (result.containsKey("error")) {
                state = send("status");
                state.putString("message", result.getString("error"));
            } else {
                canUndo = result.getBoolean("canUndo");
                state = send("reset");
                state.putString("message", result.getString("message"));
            }
        } else state = send(action);
        state.putBoolean("canUndo", canUndo);
        return state;
    }

    public void release() throws Exception {
        IBinder previous = token;
        peer = null;
        token = null;
        canUndo = false;
        if (previous != null && authority != null) authority.release(previous);
    }

    @Override public void close() {
        try { release(); } catch (Exception ignored) { }
        authority = null;
    }
}
