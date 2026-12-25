package com.firesahc.xposed.godmodepro.runtime.editor;

import android.graphics.Rect;
import android.os.Bundle;
import android.view.Display;
import android.view.View;
import android.view.ViewTreeObserver;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes.Code;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;

import com.firesahc.xposed.godmodepro.preview.CapturedPreview;
import com.firesahc.xposed.godmodepro.ipc.OperationCommand;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.runtime.window.ElementSequence;
import com.firesahc.xposed.godmodepro.runtime.window.WindowRuntime;
import com.firesahc.xposed.godmodepro.runtime.window.ElementSelectionOptions;
import com.firesahc.xposed.godmodepro.runtime.window.EditSession;
import com.firesahc.xposed.godmodepro.runtime.window.WindowSession;

import java.util.List;

/** Active authorization only. No live target object crosses the process boundary. */
public final class TargetEditor implements View.OnAttachStateChangeListener,
        ViewTreeObserver.OnPreDrawListener {
    private final WindowRuntime runtime;
    private final Rect rect = new Rect();
    private final EditorHighlight outline = new EditorHighlight();
    private WindowSession session;
    private final EditSession edit;

    private enum Page { WINDOWS, ELEMENTS, WHOLE }
    private Page page = Page.WINDOWS;
    private ElementSequence<View> sequence;
    private boolean choosingEvidence;
    private boolean browsing, picking;
    private int position = -1;
    private int windowIndex;
    private int windowCount;
    private String windowTitle;

    public TargetEditor(WindowRuntime runtime) {
        this.runtime = runtime;
        this.edit = runtime.editSession();
    }

    public record Pick(String ticket, EditSession.Bookmark bookmark) {}

    public Pick preparePick() {
        if (page != Page.ELEMENTS || browsing || choosingEvidence) return null;
        var bookmark = edit.bookmark();
        if (bookmark == null) return null;
        picking = true;
        outline.hide();
        return new Pick(java.util.UUID.randomUUID().toString(), bookmark);
    }

    public Bundle resumePick(Pick pick) {
        var saved = pick.bookmark();
        for (WindowSession candidate : runtime.windows()) {
            if (candidate.id() != saved.windowId() || !candidate.root().isShown()
                    || candidate.root().getWindowVisibility() != View.VISIBLE
                    || candidate.root().getDisplay() == null
                    || candidate.root().getDisplay().getDisplayId() != Display.DEFAULT_DISPLAY) continue;
            attach(candidate);
            if (!edit.restore(saved)) break;
            page = Page.ELEMENTS;
            refreshSequence();
            position = sequence.position(edit.selected());
            if (!sequence.complete() || position < 0 || edit.stale()) break;
            Bundle reply = command("status");
            if (saved.id().equals(reply.getString("selectionId"))) {
                reply.putString("restoredPick", pick.ticket());
                return reply;
            }
            break;
        }
        Bundle lost = stale("原控件已失效，请重新选择目标");
        lost.putBoolean("reselectPick", true);
        return lost;
    }

    public Bundle command(String action) {
        return command(action, false);
    }

    private enum Edit { COMMAND_FAILED, STALE_SELECTION, PREVIEW_APPLIED, PREVIEW_FAILED,
        PREVIEW_CANCELLED, CAPTURE_READY, CAPTURE_REJECTED, IMAGE_UNAVAILABLE }
    private final long[] lastEdit = new long[Edit.values().length];

    private void report(Edit event) {
        long now = System.nanoTime();
        int index = event.ordinal();
        if (lastEdit[index] != 0 && now - lastEdit[index] < 10_000_000_000L) return;
        lastEdit[index] = now;
        Long seq = session == null ? null : session.id();
        DiagnosticLevel level = switch (event) {
            case COMMAND_FAILED, PREVIEW_FAILED, IMAGE_UNAVAILABLE -> DiagnosticLevel.WARN;
            default -> DiagnosticLevel.INFO;
        };
        DiagnosticRuntime.emit(Code.EDIT_COMMAND, level, DiagnosticRole.TARGET, null,
                b -> b.windowSeq(seq).outcome(event.name()));
    }

    public Bundle command(String action, boolean captureImage) {
        try {
            return perform(action, captureImage);
        } catch (RuntimeException error) {
            report(Edit.COMMAND_FAILED);
            reset();
            return state("窗口已改变，请重新选择");
        }
    }

    private Bundle perform(String action, boolean captureImage) {
        // A drag uses only its frozen coordinates. No registry scan, matching or preview capture per tick.
        if ("cancelPreview".equals(action)) edit.cancelPreview();
        if (edit.stale()) return stale("列表项或窗口证据已改变，请重新选择");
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
            if (switchWindow) return state("");
            if (lost || !("status".equals(action) || "reset".equals(action)))
                return state("原窗口已失效，请重新选择");
            return state("");
        }
        windowIndex = index;
        windowCount = windows.size();
        if ("reset".equals(action)) {
            boolean stay = page == Page.ELEMENTS && !choosingEvidence;
            int old = position;
            edit.clearSelection();
            edit.releaseEvidence();
            resetSequence();
            if (stay) {
                refreshSequence();
                return move(Math.min(Math.max(0, old), sequence.size() - 1));
            }
            page = Page.WINDOWS;
            return state("");
        }
        if ("cancelPreview".equals(action)) return state("");
        if (action.startsWith("finish:")) return seek(action, true);
        if ("back".equals(action)) {
            edit.releaseEvidence();
            edit.clearSelection();
            page = Page.WINDOWS;
            resetSequence();
            windowTitle = runtime.title(session);
            return state("");
        }
        if ("status".equals(action)) {
            if (browsing) return state("");
            if (edit.located() && !edit.valid()) return stale("内容或作用范围已变化，请重新选择并预览");
            if (navigating() && !edit.previewing()) {
                View cursor = current();
                refreshSequence();
                position = sequence.position(cursor);
                if (cursor == null && sequence.size() > 0) return move(0);
                if (cursor != null && position < 0) return stale("控件已离开可见区域，请重新选择");
            } else if (!edit.previewing()) windowTitle = runtime.title(session);
            if (page == Page.WHOLE && !choosingEvidence && edit.draft() == null) return restoreTarget();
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
            edit.cancelPreview();
            choosingEvidence = true;
            resetCoordinates();
            refreshSequence();
            int start = sequence.position(edit.evidence() != null ? edit.evidence() : edit.selected());
            return move(Math.max(0, start));
        }
        if ("clearEvidence".equals(action)) {
            edit.cancelPreview();
            edit.releaseEvidence();
            return restoreTarget();
        }
        if ("whole".equals(action)) {
            if (!session.canClose()) return state("仅支持关闭独立弹窗");
            edit.clearSelection();
            resetSequence();
            page = Page.WHOLE;
            return restoreTarget();
        }
        if ("enterElements".equals(action)) {
            if (page == Page.WHOLE) edit.clearSelection();
            page = Page.ELEMENTS;
            resetSequence();
            refreshSequence();
            position = sequence.position(edit.selected());
            if (position >= 0) return restoreTarget();
            return move(0);
        }
        if ("prev".equals(action) || "next".equals(action)) {
            if (!navigating()) return state("请先进入控件浏览");
            edit.cancelPreview();
            View cursor = current();
            refreshSequence();
            int old = sequence.position(cursor);
            if (cursor != null && old < 0) return stale("控件已离开可见区域，请重新选择");
            return move(sequence.step(old, "next".equals(action) ? 1 : -1));
        }
        if (page != Page.ELEMENTS) return state("请先进入控件浏览");
        if (action.startsWith("op:")) {
            if (edit.selection() == null || edit.previewing()) return state("请先选择控件并取消预览");
            try {
                if (edit.located() && !edit.valid()) return stale("内容或作用范围已变化，请重新选择");
                String prefix = "op:set:" + edit.selectionId() + ":";
                if (!action.startsWith(prefix)) return state("选区已变化，请重新选择控件");
                String value = action.substring(prefix.length());
                edit.configure("op:clear".equals(value) ? null : OperationCommand.decode(value));
                Bundle accepted = state("");
                accepted.putBoolean("opAccepted", true);
                return accepted;
            } catch (IllegalArgumentException invalid) {
                return state("操作参数无效或超出规则限制");
            }
        }
        if (action.startsWith("condition:")) {
            if (edit.selection() == null || edit.previewing()) return state("请先选择可编辑的控件");
            return configure(action.substring(10));
        }
        if ("preview".equals(action)) {
            if (edit.previewing()) {
                edit.cancelPreview();
                report(Edit.PREVIEW_CANCELLED);
                return state("已取消预览");
            }
            if (edit.operation() == null) return state("请先选择移除或修改");
            if (!edit.located()) return state("请先调整匹配条件");
            if (!edit.valid()) return stale("范围已变化，请重新选择并预览");
            boolean applied = edit.preview(captureImage
                    ? PreviewCapture.draw(session.root(), edit.selected(), false, outline) : null);
            report(applied ? Edit.PREVIEW_APPLIED : Edit.PREVIEW_FAILED);
            return state(applied ? (edit.operation() instanceof Rule.Modify ? "预览中 · 已修改 " : "预览中 · 已隐藏 ")
                    + edit.selection().targetCount()
                    + (edit.options().itemRoot() ? " 个列表项" : " 个控件") : "预览失败，请检查目标是否支持该操作");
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
        report(Edit.STALE_SELECTION);
        reset();
        return state(message);
    }

    private Bundle seek(String action, boolean finish) {
        if (!navigating() || sequence == null || session == null || edit.previewing()) return state("请重新浏览");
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
            if (!choosingEvidence) edit.clearSelection();
            return state("没有可选控件");
        }
        if (choosingEvidence) return state("");
        View view = current();
        return update(view, view == edit.selected() ? edit.options() : null);
    }

    private Bundle closeEvidence(boolean confirm) {
        if (!choosingEvidence || confirm && browsing) return state("请先选择证据控件");
        if (confirm) {
            var candidate = sequence.at(position);
            long version = sequence.version();
            refreshSequence();
            if (version != sequence.version() || candidate == null
                    || !edit.pinEvidence(candidate.view(), candidate.marker()))
                return stale("窗口证据已变化，请重新选择");
        }
        resetSequence();
        if (edit.selected() != null) page = Page.ELEMENTS;
        return restoreTarget();
    }

    private Bundle restoreTarget() {
        if (page == Page.WHOLE) {
            return state(!edit.captureWindow() ? "缺少可靠标题，请添加弹窗特有的识别特征" : "确认后将关闭匹配的弹窗");
        }
        if (page == Page.ELEMENTS && sequence == null) refreshSequence();
        if (edit.selected() != null) {
            position = sequence.position(edit.selected());
            if (position < 0 || edit.stale()) return stale("原目标已失效，请重新选择");
            return update(edit.selected(), edit.options());
        }
        return state("");
    }

    private void attach(WindowSession next) {
        reset();
        session = next;
        edit.attach(next);
        View root = next.root();
        root.addOnAttachStateChangeListener(this);
        root.getViewTreeObserver().addOnPreDrawListener(this);
        outline.attach(root);
    }

    private Bundle configure(String command) {
        var options = edit.options();
        var selection = edit.selection();
        var text = options.text();
        var description = options.description();
        boolean parent = options.parent(), path = options.path(), all = options.all();
        boolean item = options.item(), itemRoot = options.itemRoot(), matchType = options.matchType();
        switch (command) {
            case "item" -> {
                if (!selection.itemAvailable()) return state("当前列表无法验证绑定");
                item = !item;
                if (item && text == null && description == null) {
                    if (edit.selected() == null || current() != edit.selected()) return stale("控件已变化，请重新选择");
                    ElementInfo observed = ElementInfo.from(sequence.at(position).node());
                    if (observed.text() != null) text = new Rule.TextCondition(Rule.Mode.EXACT, observed.text());
                    else if (observed.description() != null)
                        description = new Rule.TextCondition(Rule.Mode.EXACT, observed.description());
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
        return update(edit.selected(), new ElementSelectionOptions(text, description, parent, path, all, item, itemRoot, matchType));
    }

    private Bundle update(View view, ElementSelectionOptions requested) {
        if (!edit.select(view, requested)) {
            edit.clearSelection();
            return state("无法确认窗口或控件条件，请重新选择");
        }
        return state("");
    }

    public boolean needsOperation() {
        return page == Page.ELEMENTS && edit.selection() != null && edit.operation() == null;
    }

    /** Even UNIQUE can affect multiple rows when applied per item. */
    public String capture() {
        if (page == Page.WINDOWS || browsing || choosingEvidence) return null;
        String encoded = edit.capture();
        report(encoded != null ? Edit.CAPTURE_READY : Edit.CAPTURE_REJECTED);
        return encoded;
    }

    /** Call immediately after capture() succeeds for save. Caller owns the returned pixels. */
    public CapturedPreview takePreview() {
        if (edit.draft() == null || session == null) return null;
        View root = session.root();
        boolean whole = page == Page.WHOLE;
        View target = whole ? root : edit.selected();
        CapturedPreview image = edit.previewing() ? edit.takeImage() : PreviewCapture.draw(root, target, whole, outline);
        CapturedPreview result = PreviewCapture.validated(root, target, image);
        if (result == null) report(Edit.IMAGE_UNAVAILABLE);
        return result;
    }

    private Bundle state(String message) {
        highlight();
        var options = edit.options();
        var selection = edit.selection();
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
        out.putString("evidenceLabel", edit.marker() == null ? "" : describe(edit.marker()));
        out.putBoolean("browsing", browsing);
        var entry = sequence == null ? null : sequence.at(position);
        out.putBoolean("canConfirmEvidence", choosingEvidence && !browsing && entry != null && entry.marker() != null);
        Rule active = editing || whole ? edit.draft() : null;
        if (session != null && !browsing) out.putString("host", session.host());
        var rule = editing ? edit.selector() : null;
        if (active != null || rule != null) {
            var selector = rule == null ? active.window() : rule.window();
            if (selector.title() != null) out.putString("matchedTitle", selector.title().value());
            if (whole) out.putString("windowTitle", selector.title() == null ? "" : selector.title().value());
        }
        if (sequence != null && !sequence.complete()) message = "窗口结构过大或正在变化，无法完整读取元素";
        // A rule may ignore a field or match just a substring. Always show the actual cursor node.
        ElementInfo observed = ElementInfo.from(entry == null ? null : entry.node());
        out.putString("elementClass", observed.viewClass());
        out.putString("elementResource", observed.resource());
        out.putString("elementText", observed.text());
        out.putString("elementDescription", observed.description());
        out.putString("element", whole ? "整个弹窗" : observed.summary());
        if (rule != null) {
            out.putString("ruleClass", rule.element().viewClass());
            out.putString("ruleResource", rule.element().resource());
            out.putString("ruleParent", rule.element().parentClass());
            if (rule.element().path() != null) out.putString("rulePath", rule.element().path().toString());
            if (rule.item() != null) out.putString("ruleList", listConditions(rule.item()));
        }
        out.putBoolean("evidence", edit.evidence() != null);
        if (editing && selection != null) {
            out.putBoolean("editable", true);
            out.putBoolean("located", edit.located());
            out.putBoolean("imageCapable", edit.selected() instanceof android.widget.ImageView);
            out.putString("selectionId", edit.selectionId());
            if (edit.operation() != null) out.putString("operation", OperationCommand.encode(edit.operation()));
            out.putBoolean("parent", options.parent());
            out.putBoolean("path", options.path());
            out.putBoolean("all", options.all());
            out.putBoolean("itemAvailable", selection.itemAvailable());
            out.putBoolean("item", options.item());
            out.putBoolean("itemRoot", options.itemRoot());
            out.putBoolean("matchType", options.matchType());
            if (selection.viewType() != null) out.putInt("viewType", selection.viewType());
            putCondition(out, "text", observed.text(), options.text());
            putCondition(out, "description", observed.description(), options.description());
            out.putInt("candidateCount", selection.count());
            out.putInt("targetCount", selection.targetCount());
            out.putInt("ambiguousGroups", selection.ambiguousGroups());
            // Older toolbars display this field directly. New clients also use it for range details.
            String scope;
            if (options.item()) {
                scope = (options.all() ? "逐项全部" : "逐项唯一") + " · 证据 " + selection.count()
                        + (options.itemRoot() ? " · 目标列表项 " : " · 目标控件 ") + selection.targetCount();
                if (selection.ambiguousGroups() > 0) scope += " · 跳过歧义项 " + selection.ambiguousGroups();
                if (!edit.located()) scope += " · 未定位所选项，请调整条件";
                else if (edit.operation() == null) scope += " · 请选择移除或修改";
                else scope += edit.previewing() ? " · 预览中" : " · 须预览后保存";
            } else {
                scope = "候选 " + selection.count() + " 个";
                if (!edit.located()) scope += selection.count() > 1 && !options.all()
                        ? " · 不唯一，请限定条件或选择全部" : " · 无法定位，请调整条件";
                else if (edit.operation() == null) scope += " · 请选择移除或修改";
                else if (options.all()) scope += edit.previewing() ? " · 全部预览中" : " · 全部匹配，须预览后保存";
                else if (edit.needsPreview()) scope += edit.previewing() ? " · 修改预览中" : " · 修改须预览后保存";
                else scope += " · 唯一匹配";
            }
            out.putString("scope", scope);
        }
        out.putString("message", message);
        out.putBoolean("whole", whole);
        out.putBoolean("previewing", edit.previewing());
        out.putBoolean("needsPreview", editing && edit.needsPreview());
        out.putBoolean("canPreview", editing && edit.draft() != null && selection != null);
        out.putBoolean("canSave", (whole || editing) && edit.draft() != null && (!edit.needsPreview() || edit.previewing()));
        return out;
    }

    private static String listConditions(Rule.ItemScope item) {
        Rule.ElementSelector container = item.container();
        String details = "列表 · " + container.viewClass();
        if (container.resource() != null) details += " · " + container.resource();
        if (container.path() != null) details += " · 路径 " + container.path();
        if (item.rootClass() != null) details += "\n项根 · " + item.rootClass();
        if (item.viewType() != null) details += " · 类型 " + item.viewType();
        return details;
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
        View v = !navigating() ? session.root() : choosingEvidence || browsing ? current() : edit.selected();
        if (picking || edit.stale() || edit.previewing() || v == null || !v.isAttachedToWindow()) outline.hide();
        else outline.show(v);
    }

    public void reset() {
        picking = false;
        WindowSession old = session;
        session = null;
        resetSequence();
        page = Page.WINDOWS;
        windowIndex = windowCount = 0;
        windowTitle = null;
        try {
            edit.reset();
        } finally {
            if (old != null) {
                View root = old.root();
                root.removeOnAttachStateChangeListener(this);
                ViewTreeObserver observer = root.getViewTreeObserver();
                if (observer.isAlive()) observer.removeOnPreDrawListener(this);
                outline.detach();
            }
        }
    }

    @Override public boolean onPreDraw() {
        try { highlight(); }
        catch (RuntimeException ignored) { reset(); }
        return true;
    }

    @Override public void onViewAttachedToWindow(View v) {}
    @Override public void onViewDetachedFromWindow(View v) {
        if (session != null && v == session.root()) reset();
    }
}
