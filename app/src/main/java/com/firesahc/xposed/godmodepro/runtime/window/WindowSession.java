package com.firesahc.xposed.godmodepro.runtime.window;

import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.view.Window;
import android.widget.PopupWindow;
import com.firesahc.xposed.godmodepro.rule.Rule;

/** Identity lasts for one attachment of a particular root, never persisted. */
public final class WindowSession {
    public enum Kind { ACTIVITY, DIALOG, POPUP, UNKNOWN }

    private final long id;
    private final View root;
    private Kind kind = Kind.UNKNOWN;
    private Object owner;
    private String host = "";
    private boolean closeAttempted;

    WindowSession(long id, View root) {
        this.id = id;
        this.root = root;
    }

    public long id() { return id; }
    public View root() { return root; }
    public Kind kind() { return kind; }
    public Rule.Kind ruleKind() { return kind == Kind.UNKNOWN ? null : Rule.Kind.valueOf(kind.name()); }
    public String host() { return host; }

    public String label() {
        String type = switch (kind) {
            case ACTIVITY -> "页面";
            case DIALOG -> "对话框";
            case POPUP -> "弹出窗口";
            case UNKNOWN -> "其他窗口";
        };
        return type + " #" + id;
    }

    boolean identify(Kind source, Object instance, String activity) {
        // A snapshot can discover the root before the semantic show callback does.
        if (source == Kind.UNKNOWN || owner == instance) return false;
        if (kind != Kind.UNKNOWN) return false;
        kind = source;
        owner = instance;
        host = activity;
        return true;
    }

    boolean belongsTo(Activity activity) { return owner == activity; }

    public boolean canClose() {
        if (closeAttempted || !root.isAttachedToWindow()) return false;
        if (owner instanceof Dialog dialog) {
            Window w = dialog.getWindow();
            return dialog.isShowing() && w != null && w.peekDecorView() == root;
        }
        if (owner instanceof PopupWindow popup) {
            View content = popup.getContentView();
            return popup.isShowing() && content != null && content.getRootView() == root;
        }
        return false;
    }

    boolean dismiss() {
        if (!canClose()) return false;
        // dismiss can synchronously invoke arbitrary host listeners.
        closeAttempted = true;
        if (owner instanceof Dialog dialog) dialog.dismiss();
        else if (owner instanceof PopupWindow popup) popup.dismiss();
        return true;
    }

    String ownerClass() { return owner == null ? "" : owner.getClass().getName(); }
    void release() { owner = null; }
}
