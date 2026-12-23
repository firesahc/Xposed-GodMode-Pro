package com.firesahc.xposed.godmodepro.runtime.editor;

import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Display;
import android.view.View;
import android.view.ViewTreeObserver;

import com.firesahc.xposed.godmodepro.preview.CapturedPreview;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.runtime.window.ElementSequence;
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
    private View evidence;
    private Selection selection;
    private Options options;
    private boolean previewing;
    private String draft;
    private CapturedPreview beforePreview;

    private enum Page { WINDOWS, ELEMENTS, WHOLE }
    private Page page = Page.WINDOWS;
    private ElementSequence<View> sequence;
    private boolean choosingEvidence;
    private boolean browsing;
    private boolean collapsed;
    private int position = -1;
    private int windowIndex;
    private int windowCount;
    private String windowTitle;
    private Rule.ElementSelector marker;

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
        if ("collapse".equals(action)) {
            collapsed = true;
            cancelPreview();
            if (browsing) {
                browsing = false;
                if (!choosingEvidence) position = sequence.position(selected);
            }
            return state("");
        }
        if ("expand".equals(action)) {
            collapsed = false;
            action = "status";
        }
        if (collapsed && !"reset".equals(action)) return state("");
        // A drag uses only its frozen coordinates. No registry scan, matching or preview capture per tick.
        if (action.startsWith("seek:")) return seek(action, false);
        List<WindowSession> windows = runtime.windows();
        windows.removeIf(w -> w.root().getDisplay() == null || w.root().getDisplay().getDisplayId() != Display.DEFAULT_DISPLAY
                || !w.root().isShown() || w.root().getWindowVisibility() != View.VISIBLE
                || w.kind() == WindowSession.Kind.UNKNOWN);
        if (windows.isEmpty()) {
            reset();
            return state("暂无可编辑窗口");
        }
        int index = windows.indexOf(session);
        boolean switchWindow = "windowPrev".equals(action) || "windowNext".equals(action);
        if (index < 0 || switchWindow) {
            boolean lost = session != null;
            int delta = "windowPrev".equals(action) ? -1 : 1;
            index = index < 0 ? 0 : Math.max(0, Math.min(index + delta, windows.size() - 1));
            attach(windows.get(index));
            windowIndex = index;
            windowCount = windows.size();
            windowTitle = runtime.title(session);
            if (switchWindow) return state("已切换窗口");
            if (lost || !("status".equals(action) || "reset".equals(action)))
                return state("原窗口已失效，请重新选择");
            return state("");
        }
        windowIndex = index;
        windowCount = windows.size();
        if ("reset".equals(action)) {
            boolean stay = page == Page.ELEMENTS && !choosingEvidence;
            int old = position;
            clearSelection();
            releaseEvidence();
            resetSequence();
            if (stay) {
                refreshSequence();
                return move(Math.min(Math.max(0, old), sequence.size() - 1));
            }
            page = Page.WINDOWS;
            return state("");
        }
        if (!runtime.currentSelection(selected, evidence)) return stale("列表项或窗口证据已改变，请重新选择");
        if (action.startsWith("finish:")) return seek(action, true);
        if ("back".equals(action)) {
            releaseEvidence();
            clearSelection();
            page = Page.WINDOWS;
            resetSequence();
            windowTitle = runtime.title(session);
            return state("");
        }
        if ("status".equals(action)) {
            if (browsing) return state("");
            if (draft != null && !valid()) return stale("内容或作用范围已变化，请重新选择并预览");
            if (navigating() && !previewing) {
                View cursor = current();
                refreshSequence();
                position = sequence.position(cursor);
                if (cursor == null && sequence.size() > 0) return move(0);
                if (cursor != null && position < 0) return stale("控件已离开可见区域，请重新选择");
            } else if (!previewing) windowTitle = runtime.title(session);
            if (page == Page.WHOLE && !choosingEvidence && draft == null) return restoreTarget();
            return state("");
        }
        if ("cancelEvidence".equals(action)) return closeEvidence(false);
        if (browsing) return state("请先结束快速浏览");
        if (action.startsWith("confirmEvidence:")) {
            if (!choosingEvidence || sequence == null
                    || !action.equals("confirmEvidence:" + sequence.version() + ":" + position))
                return state("识别特征已变化，请重新确认");
            return closeEvidence(true);
        }
        if (choosingEvidence && !"prev".equals(action) && !"next".equals(action)) return state("请先结束证据选择");
        if ("beginEvidence".equals(action)) {
            // Only the cursor moves while choosing a marker. Keep the selected target, options,
            // existing pin and its validity checks intact until confirmation succeeds.
            cancelPreview();
            choosingEvidence = true;
            resetCoordinates();
            refreshSequence();
            int start = sequence.position(evidence != null ? evidence : selected);
            return move(Math.max(0, start));
        }
        if ("clearEvidence".equals(action)) {
            cancelPreview();
            releaseEvidence();
            return restoreTarget();
        }
        if ("whole".equals(action)) {
            if (!session.canClose()) return state("仅支持关闭独立弹窗");
            clearSelection();
            resetSequence();
            page = Page.WHOLE;
            return restoreTarget();
        }
        if ("enterElements".equals(action)) {
            if (page == Page.WHOLE) clearSelection();
            page = Page.ELEMENTS;
            resetSequence();
            refreshSequence();
            position = sequence.position(selected);
            if (position >= 0) return restoreTarget();
            return move(0);
        }
        if ("prev".equals(action) || "next".equals(action)) {
            if (!navigating()) return state("请先进入控件浏览");
            cancelPreview();
            View cursor = current();
            refreshSequence();
            int old = sequence.position(cursor);
            if (cursor != null && old < 0) return stale("控件已离开可见区域，请重新选择");
            return move(sequence.step(old, "next".equals(action) ? 1 : -1));
        }
        if (page != Page.ELEMENTS) return state("请先进入控件浏览");
        if (action.startsWith("condition:")) {
            if (selection == null || previewing) return state("请先选择可编辑的控件");
            return configure(action.substring(10));
        }
        if ("preview".equals(action)) {
            if (previewing) {
                cancelPreview();
                return state("已取消预览");
            }
            if (!valid()) return stale("范围已变化，请重新选择并预览");
            if (captureImage) beforePreview = PreviewCapture.draw(session.root(), selected, false, outline);
            previewing = runtime.preview(session, selected, draft);
            if (!previewing) discardImage();
            return state(previewing ? "预览中 · " + selection.targetCount()
                    + (options.itemRoot() ? " 个列表项" : " 个控件") : "预览失败");
        }
        return state("未知指令");
    }

    private boolean navigating() { return choosingEvidence || page == Page.ELEMENTS; }

    private View current() {
        var entry = sequence == null ? null : sequence.at(position);
        return entry == null ? null : entry.view();
    }

    private void refreshSequence() {
        var next = runtime.elements(session);
        next.inheritVersion(sequence, choosingEvidence ? position : -1);
        sequence = next;
        windowTitle = next.title();
    }

    private void resetCoordinates() {
        sequence = null;
        browsing = false;
        position = -1;
    }

    private void resetSequence() {
        choosingEvidence = false;
        resetCoordinates();
    }

    private Bundle stale(String message) {
        releaseEvidence();
        clearSelection();
        resetSequence();
        page = Page.WINDOWS;
        return state(message);
    }

    private Bundle seek(String action, boolean finish) {
        if (!navigating() || sequence == null || session == null || previewing) return state("请重新浏览");
        String[] parts = action.split(":", 3);
        long version = Long.parseLong(parts[1]);
        int target = Integer.parseInt(parts[2]);
        if (version != sequence.version()) return state("控件序列已变化，请重新浏览");
        if (finish) refreshSequence();
        var entry = sequence.at(target);
        if (version != sequence.version() || sequence.bindingRevision() != session.bindingRevision()
                || entry == null || !entry.view().isShown() || entry.view().getRootView() != session.root()
                || entry.view().getParent() != entry.parent() || !entry.view().getGlobalVisibleRect(rect))
            return stale("控件序列已变化，请重新浏览");
        browsing = !finish;
        if (finish) return move(target);
        position = target;
        return state("");
    }

    private Bundle move(int target) {
        position = target;
        if (sequence.at(position) == null) {
            position = -1;
            if (!choosingEvidence) clearSelection();
            return state("没有可选控件");
        }
        if (choosingEvidence) return state("");
        View view = current();
        if (view == selected && options != null) return update(options);
        clearSelection();
        selected = view;
        if (selected != evidence) selected.addOnAttachStateChangeListener(this);
        return update(null);
    }

    private Bundle closeEvidence(boolean confirm) {
        if (!choosingEvidence || confirm && browsing) return state("请先选择证据控件");
        if (confirm) {
            var candidate = sequence.at(position);
            long version = sequence.version();
            refreshSequence();
            if (version != sequence.version() || candidate == null
                    || !runtime.pinEvidence(session, candidate.view(), candidate.marker()))
                return stale("窗口证据已变化，请重新选择");
            if (evidence != null && evidence != selected) evidence.removeOnAttachStateChangeListener(this);
            evidence = candidate.view();
            marker = candidate.marker();
            if (evidence != selected) evidence.addOnAttachStateChangeListener(this);
        }
        resetSequence();
        if (selected != null) page = Page.ELEMENTS;
        return restoreTarget();
    }

    private Bundle restoreTarget() {
        if (page == Page.WHOLE) {
            draft = runtime.captureWindow(session, evidence);
            return state(draft == null ? "缺少可靠标题，请添加弹窗特有的识别特征" : "确认后将关闭匹配的弹窗");
        }
        if (page == Page.ELEMENTS && sequence == null) refreshSequence();
        if (selected != null) {
            position = sequence.position(selected);
            if (position < 0 || !runtime.currentSelection(selected, evidence)) return stale("原目标已失效，请重新选择");
            return update(options);
        }
        return state("");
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
        if (evidence != null && evidence != selected) evidence.removeOnAttachStateChangeListener(this);
        marker = null;
        runtime.releaseEvidence();
        evidence = null;
    }

    private boolean needsPreview() {
        return options != null && (options.all() || options.item());
    }

    /** Even UNIQUE can affect multiple rows when applied per item. */
    public String capture() {
        if (collapsed || page == Page.WINDOWS || browsing || choosingEvidence || needsPreview() && !previewing) return null;
        return valid() ? draft : null;
    }

    private boolean valid() {
        if (draft == null || session == null) return false;
        try {
            if (!session.root().isShown() || session.root().getWindowVisibility() != View.VISIBLE) return false;
            return runtime.validate(session, selected, draft);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** Call immediately after capture() succeeds for save. Caller owns the returned pixels. */
    public CapturedPreview takePreview() {
        if (draft == null || session == null) return null;
        View root = session.root();
        boolean whole = page == Page.WHOLE;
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
        highlight();
        boolean whole = page == Page.WHOLE && !choosingEvidence;
        boolean editing = page == Page.ELEMENTS && !choosingEvidence && !browsing;
        Bundle out = new Bundle();
        out.putString("page", choosingEvidence ? "evidence" : page.name().toLowerCase(java.util.Locale.ROOT));
        out.putLong("version", sequence == null ? 0 : sequence.version());
        out.putInt("position", position);
        out.putInt("total", sequence == null ? 0 : sequence.size());
        out.putInt("windowIndex", windowIndex);
        out.putInt("windowCount", windowCount);
        out.putBoolean("canClose", session != null && session.canClose());
        out.putString("windowTitle", windowTitle == null ? "" : windowTitle);
        out.putString("windowKind", session == null ? "" : session.kind().name());
        out.putString("evidenceLabel", marker == null ? "" : describe(marker));
        out.putBoolean("browsing", browsing);
        var entry = sequence == null ? null : sequence.at(position);
        out.putBoolean("canConfirmEvidence", choosingEvidence && !browsing && entry != null && entry.marker() != null);
        if ((editing || whole) && session != null) {
            out.putString("host", session.host());
            if (draft != null) {
                var selector = ActiveRules.decode(draft).window();
                if (selector.title() != null) out.putString("matchedTitle", selector.title().value());
                if (whole) out.putString("windowTitle", selector.title() == null ? "" : selector.title().value());
            }
        }
        if (sequence != null && !sequence.complete()) message = "窗口结构过大或正在变化，无法完整读取元素";
        String label = whole ? "整个弹窗" : selected == null ? "" : selected.getClass().getSimpleName();
        if (entry != null && (choosingEvidence || browsing || draft == null)) {
            label = entry.view().getClass().getSimpleName();
            var node = entry.node();
            if (node.resource() != null && !node.resource().isEmpty()) label += " · " + node.resource();
            if (node.text() != null && !node.text().isEmpty()) label += " · " + node.text();
            if (node.description() != null && !node.description().isEmpty()) label += " · " + node.description();
        }
        if (editing && selected != null && draft != null) {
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
        if (editing && selection != null) {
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
        out.putBoolean("previewing", previewing);
        out.putBoolean("canPreview", editing && draft != null && selection != null);
        out.putBoolean("canSave", !collapsed && (whole || editing) && draft != null && (!needsPreview() || previewing));
        return out;
    }

    private static String describe(Rule.ElementSelector marker) {
        String result = marker.viewClass();
        if (marker.resource() != null) result += " · " + marker.resource();
        if (marker.text() != null) result += " · 文字「" + marker.text().value() + "」";
        if (marker.description() != null) result += " · 描述「" + marker.description().value() + "」";
        return result;
    }

    private static void putCondition(Bundle out, String key, String observed, Rule.TextCondition condition) {
        out.putString(key, observed);
        if (condition != null) {
            out.putString(key + "Mode", condition.mode().name());
            out.putString(key + "Value", condition.value());
        }
    }

    private void highlight() {
        if (session == null) return;
        View v = !navigating() ? session.root() : choosingEvidence || browsing ? current() : selected;
        if (collapsed || previewing || v == null || !v.isAttachedToWindow() || !v.getGlobalVisibleRect(rect)) {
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
        highlight();
    }

    public void reset() {
        WindowSession old = session;
        session = null;
        releaseEvidence();
        resetSequence();
        page = Page.WINDOWS;
        windowIndex = windowCount = 0;
        windowTitle = null;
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
        else if (v == evidence || v == selected) {
            releaseEvidence();
            clearSelection();
            resetSequence();
            page = Page.WINDOWS;
        }
    }
}
