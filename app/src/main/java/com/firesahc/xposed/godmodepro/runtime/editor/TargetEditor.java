package com.firesahc.xposed.godmodepro.runtime.editor;

import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import com.firesahc.xposed.godmodepro.preview.CapturedPreview;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.runtime.window.WindowRuntime;
import com.firesahc.xposed.godmodepro.runtime.window.WindowSession;

import java.util.List;

/** Active authorization only. No live target object crosses the process boundary. */
public final class TargetEditor implements View.OnAttachStateChangeListener,
        ViewTreeObserver.OnPreDrawListener {
    private final WindowRuntime runtime;
    private final Rect rect = new Rect();
    private final GradientDrawable outline = new GradientDrawable();
    private WindowSession session;
    private View selected;
    private View picker;
    private boolean whole;
    private boolean previewing;
    private String draft;
    private CapturedPreview beforePreview;

    public TargetEditor(WindowRuntime runtime) {
        this.runtime = runtime;
        outline.setColor(0x1F008EFA);
    }

    public Bundle command(String action) {
        return command(action, false);
    }

    public Bundle command(String action, boolean captureImage) {
        try {
            return perform(action, captureImage);
        } catch (RuntimeException error) {
            reset();
            return state("窗口已改变，请重新选择");
        }
    }

    private Bundle perform(String action, boolean captureImage) {
        List<WindowSession> windows = runtime.windows();
        windows.removeIf(w -> !w.root().isShown()
                || w.root().getWindowVisibility() != View.VISIBLE
                || w.kind() == WindowSession.Kind.UNKNOWN);
        if (windows.isEmpty()) {
            reset();
            return state("暂无可编辑窗口");
        }
        int index = windows.indexOf(session);
        if (index < 0) attach(windows.get(0));
        if ("windowNext".equals(action)) {
            attach(windows.get((index + 1) % windows.size()));
            return state("已切换窗口");
        }
        if ("status".equals(action)) {
            if (selected != null && (!selected.isAttachedToWindow()
                    || selected.getRootView() != session.root())) clearSelection();
            if (draft != null && capture() == null) {
                clearSelection();
                return state("内容已变化，请重新选择");
            }
            return state("");
        }
        if ("pick".equals(action)) {
            if (picker != null) {
                removePicker();
                return state("已取消点选");
            }
            clearSelection();
            return state(startPicking() ? "请点选当前窗口内的元素" : "请使用导航选择元素");
        }
        removePicker();
        if ("whole".equals(action)) {
            boolean cancel = whole;
            if (!cancel && draft != null && capture() == null) {
                clearSelection();
                return state("内容已变化，请重新选择");
            }
            View candidate = selected;
            clearSelection();
            if (cancel) return state("已取消整窗预览");
            if (!session.canClose()) return state("仅支持关闭独立弹窗");
            draft = runtime.captureWindow(session, candidate);
            if (draft == null) return state("缺少可靠标题，请先点选弹窗特有的控件");
            whole = true;
            highlight();
            return state("确认后将关闭匹配的弹窗");
        }
        if ("matchText".equals(action)) {
            if (whole || previewing || selected == null) return state("请先选中可编辑的控件");
            if (capture() == null) {
                clearSelection();
                return state("内容已变化，请重新选择");
            }
            boolean exact = ((Rule.ElementRule) ActiveRules.decode(draft)).element().text() == null;
            String next = runtime.capture(session, selected, exact);
            if (next == null) return state(exact ? "没有可用的精确文字" : "忽略文字后无法唯一定位");
            draft = next;
            return state(exact ? "已启用精确文字" : "已忽略文字");
        }
        if ("preview".equals(action)) {
            if (whole) return state("整窗仅高亮预览");
            if (previewing) {
                cancelPreview();
                return state("已取消预览");
            }
            if (capture() == null) return state("请重新选择可定位的元素");
            if (captureImage) beforePreview = PreviewCapture.draw(session.root(), selected, false, outline);
            previewing = runtime.preview(session, selected, draft);
            if (!previewing) discardImage();
            highlight();
            return state(previewing ? "正在预览屏蔽" : "预览失败");
        }
        cancelPreview();
        List<View> all = runtime.elements(session);
        int n = all.size();
        if (n == 0) return state("没有可选元素");
        int current = -1;
        for (int i = 0; i < n; i++) if (all.get(i) == selected) current = i;
        switch (action) {
            case "prev", "next" -> {
                int step = "next".equals(action) ? 1 : -1;
                int pos = current < 0 && step < 0 ? 0 : current;
                for (int i = 0; i < n; i++) {
                    pos = Math.floorMod(pos + step, n);
                    View v = all.get(pos);
                    if (v.getGlobalVisibleRect(rect)) return select(v);
                }
            }
            case "parent", "child" -> {
                if (current < 0) return state("请先选择元素");
                for (View v : all) {
                    boolean match = "parent".equals(action) ? selected.getParent() == v : v.getParent() == selected;
                    if (match && v.getGlobalVisibleRect(rect)) return select(v);
                }
            }
            default -> { return state("未知指令"); }
        }
        return state("没有可选元素");
    }

    private void attach(WindowSession next) {
        reset();
        session = next;
        View root = next.root();
        outline.setStroke(Math.max(2, Math.round(root.getResources().getDisplayMetrics().density * 2)), 0xff0382ff);
        root.addOnAttachStateChangeListener(this);
        root.getViewTreeObserver().addOnPreDrawListener(this);
        root.getOverlay().add(outline);
    }

    private Bundle select(View v) {
        clearSelection();
        selected = v;
        v.addOnAttachStateChangeListener(this);
        draft = runtime.capture(session, v, false);
        if (draft == null) draft = runtime.capture(session, v, true);
        highlight();
        return state(draft == null ? "此元素没有唯一定位条件" : "");
    }

    /** Re-evaluate the chosen conditions on this attachment without changing the request ID. */
    public String capture() {
        if (draft == null || session == null || picker != null) return null;
        try {
            if (!session.root().isShown() || session.root().getWindowVisibility() != View.VISIBLE) return null;
            return runtime.validate(session, selected, draft) ? draft : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** Call immediately after capture() succeeds for save. Caller owns the returned pixels. */
    public CapturedPreview takePreview() {
        if (draft == null || session == null || picker != null) return null;
        View root = session.root();
        View target = whole ? root : selected;
        CapturedPreview image = previewing ? beforePreview : PreviewCapture.draw(root, target, whole, outline);
        beforePreview = null;
        return PreviewCapture.validated(root, target, image);
    }

    private void discardImage() {
        if (beforePreview != null) beforePreview.image().recycle();
        beforePreview = null;
    }

    private Bundle state(String message) {
        Bundle out = new Bundle();
        String window = session == null ? "" : session.label();
        if (draft != null) {
            Rule rule = ActiveRules.decode(draft);
            if (whole) window += " · " + rule.label();
            if (rule.window().kind() != Rule.Kind.ACTIVITY && rule.window().title() == null)
                window += " · 不限定标题";
        }
        out.putString("window", window);
        String label = whole ? "整个弹窗" : selected == null ? "" : selected.getClass().getSimpleName();
        if (selected != null && draft != null) {
            Rule.ElementSelector element = ((Rule.ElementRule) ActiveRules.decode(draft)).element();
            String res = element.resource();
            if (res != null) label += " · " + res.substring(res.lastIndexOf('/') + 1);
            if (element.text() != null) out.putString("exactText", element.text().value());
        }
        out.putString("element", label);
        out.putString("message", message);
        out.putBoolean("whole", whole);
        out.putBoolean("picking", picker != null);
        out.putBoolean("previewing", previewing);
        out.putBoolean("canSave", draft != null && picker == null);
        return out;
    }

    /** Only collect one gesture, on the selected root. Never replace any host touch listener. */
    // A temporary coordinate picker only. Accessible navigation uses the toolbar buttons.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private boolean startPicking() {
        if (!(session.root() instanceof FrameLayout root)) return false;
        View layer = new View(root.getContext()) {
            @Override public boolean onTouchEvent(MotionEvent event) {
                if (picker != this) return false;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_CANCEL -> post(() -> {
                        if (picker == this) removePicker();
                    });
                    case MotionEvent.ACTION_UP -> {
                        int x = (int) event.getRawX();
                        int y = (int) event.getRawY();
                        post(() -> {
                            if (picker == this) hitTest(x, y);
                        });
                    }
                    default -> { }
                }
                return true;
            }
        };
        picker = layer;
        runtime.exclude(layer);
        layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        layer.setElevation(10000);
        root.addView(layer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Even when a controller dies during a gesture the interception layer expires.
        layer.postDelayed(expire, 15000);
        return true;
    }

    private final Runnable expire = this::removePicker;

    private void hitTest(int x, int y) {
        removePicker();
        if (session == null) return;
        try {
            int[] origin = new int[2];
            session.root().getLocationOnScreen(origin);
            List<View> all = runtime.elements(session);
            for (int i = all.size() - 1; i >= 0; i--) {
                View v = all.get(i);
                if (v.isShown() && v.getAlpha() > 0 && v.getGlobalVisibleRect(rect)
                        && rect.contains(x - origin[0], y - origin[1])) {
                    select(v);
                    return;
                }
            }
        } catch (RuntimeException ignored) {
            reset();
        }
    }

    private void removePicker() {
        View layer = picker;
        picker = null;
        if (layer == null) return;
        layer.removeCallbacks(expire);
        layer.setVisibility(View.GONE);
        if (layer.getParent() instanceof ViewGroup group) {
            if (group.isInLayout()) group.post(() -> group.removeView(layer));
            else group.removeView(layer);
        }
    }

    private void highlight() {
        if (session == null) return;
        View v = whole ? session.root() : selected;
        if (previewing || v == null || !v.isAttachedToWindow() || !v.getGlobalVisibleRect(rect)) {
            rect.setEmpty();
        }
        if (!outline.getBounds().equals(rect)) outline.setBounds(rect);
    }

    private void cancelPreview() {
        discardImage();
        if (previewing) runtime.cancelPreview();
        previewing = false;
    }

    private void clearSelection() {
        if (selected != null) selected.removeOnAttachStateChangeListener(this);
        cancelPreview();
        selected = null;
        draft = null;
        whole = false;
        highlight();
    }

    public void reset() {
        WindowSession old = session;
        session = null;
        removePicker();
        clearSelection();
        if (old != null) {
            View root = old.root();
            root.removeOnAttachStateChangeListener(this);
            ViewTreeObserver observer = root.getViewTreeObserver();
            if (observer.isAlive()) observer.removeOnPreDrawListener(this);
            root.getOverlay().remove(outline);
        }
        outline.setBounds(0, 0, 0, 0);
    }

    @Override public boolean onPreDraw() {
        try { highlight(); }
        catch (RuntimeException ignored) { reset(); }
        return true;
    }

    @Override public void onViewAttachedToWindow(View v) {}
    @Override public void onViewDetachedFromWindow(View v) {
        if (session != null && v == session.root()) reset();
        else if (v == selected) clearSelection();
    }
}
