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
import com.firesahc.xposed.godmodepro.runtime.window.WindowRuntime.Options;
import com.firesahc.xposed.godmodepro.runtime.window.WindowRuntime.Selection;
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
    private View evidence;
    private Selection selection;
    private Options options;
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
        if (!runtime.currentSelection(selected, evidence)) {
            releaseEvidence();
            clearSelection();
            return state("列表项或窗口证据已改变，请重新选择");
        }
        if ("status".equals(action)) {
            if (selected != null && (!selected.isAttachedToWindow()
                    || selected.getRootView() != session.root())) clearSelection();
            if (draft != null && !valid()) {
                clearSelection();
                return state("内容或作用范围已变化，请重新选择并预览");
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
            if (!cancel && draft != null && !valid()) {
                clearSelection();
                return state("内容或作用范围已变化，请重新选择并预览");
            }
            View candidate = evidence != null ? evidence : selected;
            clearSelection();
            if (cancel) return state("已取消整窗预览");
            if (!session.canClose()) return state("仅支持关闭独立弹窗");
            draft = runtime.captureWindow(session, candidate);
            releaseEvidence();
            if (draft == null) return state("缺少可靠标题，请先点选弹窗特有的控件");
            whole = true;
            highlight();
            return state("确认后将关闭匹配的弹窗");
        }
        if ("evidence".equals(action)) {
            if (previewing || whole) return state("请先取消预览");
            if (evidence != null) {
                releaseEvidence();
                clearSelection();
                return state("已取消窗口证据，请重新选择目标");
            }
            if (selection == null) return state("请先选择窗口特有的控件");
            if (!runtime.pinEvidence(session, selected)) return state("此控件缺少可用的窗口证据");
            evidence = selected;
            clearSelection();
            return state("已固定证据控件，请选择要隐藏的目标");
        }
        if (action.startsWith("condition:")) {
            if (selection == null || previewing) return state("请先选择可编辑的控件");
            return configure(action.substring(10));
        }
        if ("preview".equals(action)) {
            if (whole) return state("整窗仅高亮预览");
            if (previewing) {
                cancelPreview();
                return state("已取消预览");
            }
            if (!valid()) {
                clearSelection();
                return state("范围已变化，请重新选择并预览");
            }
            if (captureImage) beforePreview = PreviewCapture.draw(session.root(), selected, false, outline);
            previewing = runtime.preview(session, selected, draft);
            if (!previewing) discardImage();
            highlight();
            return state(previewing ? "预览中 · " + selection.targetCount()
                    + (options.itemRoot() ? " 个列表项" : " 个控件") : "预览失败");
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
        if (v != evidence) v.addOnAttachStateChangeListener(this);
        highlight();
        return update(null);
    }

    private Bundle configure(String command) {
        var text = options.text();
        var description = options.description();
        boolean parent = options.parent(), path = options.path(), all = options.all();
        boolean item = options.item(), itemRoot = options.itemRoot(), matchType = options.matchType();
        switch (command) {
            case "item" -> {
                if (!selection.itemAvailable()) return state("当前列表无法验证绑定");
                item = !item;
                if (item && text == null && description == null) {
                    if (selection.text() != null) text = new Rule.TextCondition(Rule.Mode.EXACT, selection.text());
                    else if (selection.description() != null)
                        description = new Rule.TextCondition(Rule.Mode.EXACT, selection.description());
                }
                itemRoot = false;
                matchType = false;
                path = false;
            }
            case "itemRoot" -> {
                if (!item || !selection.itemAvailable()) return state("请先开启逐项匹配");
                itemRoot = !itemRoot;
            }
            case "matchType" -> {
                if (!item || !selection.itemAvailable() || selection.viewType() == null)
                    return state("无法确认列表项类型");
                matchType = !matchType;
            }
            case "parent" -> parent = !parent;
            case "path" -> path = !path;
            case "all" -> all = !all;
            default -> {
                String[] parts = command.split(":", 3);
                if (parts.length != 3) return state("条件格式错误");
                Rule.TextCondition condition = "IGNORE".equals(parts[1]) ? null
                        : new Rule.TextCondition(Rule.Mode.valueOf(parts[1]), parts[2]);
                if ("text".equals(parts[0])) text = condition;
                else if ("description".equals(parts[0])) description = condition;
                else return state("未知条件");
            }
        }
        return update(new Options(text, description, parent, path, all, item, itemRoot, matchType));
    }

    private Bundle update(Options requested) {
        selection = runtime.select(session, selected, evidence, requested);
        if (selection == null || requested != null && requested.item() && !selection.itemAvailable()) {
            clearSelection();
            return state("无法确认窗口或控件条件，请重新选择");
        }
        draft = selection.draft();
        options = requested;
        if (requested == null) {
            Rule.ElementSelector initial = draft == null ? null : ((Rule.ElementRule) ActiveRules.decode(draft)).element();
            options = new Options(initial == null ? null : initial.text(), initial == null ? null : initial.description(),
                    initial != null && initial.parentClass() != null, initial != null && initial.path() != null, false);
        }
        return state("");
    }

    private void releaseEvidence() {
        if (evidence != null) evidence.removeOnAttachStateChangeListener(this);
        runtime.releaseEvidence();
        evidence = null;
    }

    private boolean needsPreview() {
        return options != null && (options.all() || options.item());
    }

    /** Even UNIQUE can affect multiple rows when applied per item. */
    public String capture() {
        if (needsPreview() && !previewing) return null;
        return valid() ? draft : null;
    }

    private boolean valid() {
        if (draft == null || session == null || picker != null) return false;
        try {
            if (!session.root().isShown() || session.root().getWindowVisibility() != View.VISIBLE) return false;
            return runtime.validate(session, selected, draft);
        } catch (RuntimeException ignored) {
            return false;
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
            else if (rule.window().title() != null) window += " · 标题「" + rule.window().title().value() + "」";
            Rule.ElementSelector marker = rule.window().contains();
            if (marker != null) {
                window += "\n窗口证据 · " + marker.viewClass();
                if (marker.resource() != null) window += " · " + marker.resource();
                if (marker.text() != null) window += " · 精确文字「" + marker.text().value() + "」";
                if (marker.description() != null) window += " · 精确描述「" + marker.description().value() + "」";
            }
            if (rule.window().kind() != Rule.Kind.ACTIVITY && rule.window().title() == null)
                window += " · 不限定标题";
        }
        out.putString("window", window);
        String label = whole ? "整个弹窗" : selected == null ? "" : selected.getClass().getSimpleName();
        if (selected != null && draft != null) {
            Rule.ElementRule rule = (Rule.ElementRule) ActiveRules.decode(draft);
            Rule.ItemScope item = rule.item();
            if (item != null) {
                Rule.ElementSelector container = item.container();
                label += "\n列表 · " + container.viewClass();
                if (container.resource() != null) label += " · " + container.resource();
                if (container.path() != null) label += " · 路径 " + container.path();
                if (item.rootClass() != null) label += "\n项根 · " + item.rootClass();
                if (item.viewType() != null) label += " · 类型 " + item.viewType();
                label += "\n项内控件 · " + rule.element().viewClass();
            }
            Rule.ElementSelector element = rule.element();
            String res = element.resource();
            if (res != null) label += " · " + res;
            if (element.parentClass() != null) label += " · 父类 " + element.parentClass();
            if (element.path() != null) label += (item == null ? " · 路径 " : " · 项内路径 ") + element.path();
        }
        out.putBoolean("evidence", evidence != null);
        if (selection != null) {
            out.putBoolean("editable", true);
            out.putBoolean("parent", options.parent());
            out.putBoolean("path", options.path());
            out.putBoolean("all", options.all());
            out.putBoolean("itemAvailable", selection.itemAvailable());
            out.putBoolean("item", options.item());
            out.putBoolean("itemRoot", options.itemRoot());
            out.putBoolean("matchType", options.matchType());
            if (selection.viewType() != null) out.putInt("viewType", selection.viewType());
            putCondition(out, "text", selection.text(), options.text());
            putCondition(out, "description", selection.description(), options.description());
            String scope;
            if (options.item()) {
                scope = (options.all() ? "逐项全部" : "逐项唯一") + " · 证据 " + selection.count()
                        + (options.itemRoot() ? " · 目标列表项 " : " · 目标控件 ") + selection.targetCount();
                if (selection.ambiguousGroups() > 0) scope += " · 跳过歧义项 " + selection.ambiguousGroups();
                if (draft == null) scope += " · 未定位所选项，请调整条件";
                else scope += previewing ? " · 预览中" : " · 须预览后保存";
            } else {
                scope = "候选 " + selection.count() + " 个";
                if (draft == null) scope += selection.count() > 1 && !options.all()
                        ? " · 不唯一，请限定条件或选择全部" : " · 无法定位，请调整条件";
                else if (options.all()) scope += previewing ? " · 全部预览中" : " · 全部隐藏，须预览后保存";
                else scope += " · 唯一匹配";
            }
            out.putString("scope", scope);
        }
        out.putString("element", label);
        out.putString("message", message);
        out.putBoolean("whole", whole);
        out.putBoolean("picking", picker != null);
        out.putBoolean("previewing", previewing);
        out.putBoolean("canPreview", draft != null && selection != null);
        out.putBoolean("canSave", draft != null && picker == null && (!needsPreview() || previewing));
        return out;
    }

    private static void putCondition(Bundle out, String key, String observed, Rule.TextCondition condition) {
        out.putString(key, observed);
        if (condition != null) {
            out.putString(key + "Mode", condition.mode().name());
            out.putString(key + "Value", condition.value());
        }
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
        if (selected != null && selected != evidence) selected.removeOnAttachStateChangeListener(this);
        runtime.clearSelection();
        selection = null;
        options = null;
        cancelPreview();
        selected = null;
        draft = null;
        whole = false;
        highlight();
    }

    public void reset() {
        WindowSession old = session;
        session = null;
        releaseEvidence();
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
        else if (v == evidence) {
            releaseEvidence();
            clearSelection();
        } else if (v == selected) clearSelection();
    }
}
