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
    // The owning page stays fixed while the cursor browses a temporary evidence sequence.
    private enum EvidenceRole { WINDOW_ELEMENT, WINDOW_DESCENDANT, ELEMENT_DESCENDANT }
    private EvidenceRole role;
    private record ParentChoice(ElementSequence.Entry<View> entry, long revision, ElementSelectionOptions options) {}
    private ParentChoice parentChoice;
    private long childRevision;
    private View pendingChild;
    private Rule.ElementSelector pendingCondition;

    private boolean choosingEvidence() { return role != null; }
    private ElementSelectionOptions evidenceOptions;
    private boolean browsing, picking;
    private int position = -1;
    private int windowIndex;
    private int windowCount;

    public TargetEditor(WindowRuntime runtime) {
        this.runtime = runtime;
        this.edit = runtime.editSession();
    }

    public record Pick(String ticket, EditSession.Bookmark bookmark) {}

    public Pick preparePick() {
        if (page != Page.ELEMENTS || browsing || choosingEvidence()) return null;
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
        reset();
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
            if (switchWindow) return state("");
            if (lost || !("status".equals(action) || "reset".equals(action)))
                return state("原窗口已失效，请重新选择");
            return state("");
        }
        windowIndex = index;
        windowCount = windows.size();
        if ("reset".equals(action)) {
            boolean stay = page == Page.ELEMENTS && !choosingEvidence();
            int old = position;
            edit.returnToWindow();
            resetSequence();
            if (stay && edit.windowInfo().selector() != null) {
                refreshSequence();
                return move(Math.min(Math.max(0, old), sequence.size() - 1));
            }
            page = Page.WINDOWS;
            return state("");
        }
        if ("cancelPreview".equals(action)) return state("");
        if (action.startsWith("finish:")) return seek(action, true);
        if ("back".equals(action)) {
            return windowPage("");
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
                // A refreshed sequence can retain its coordinates while list eligibility changes.
                if (!choosingEvidence() && cursor != null && cursor == edit.selected() && edit.selection() != null
                        && sequence.at(position).feedAvailable() != edit.selection().feedAvailable()) {
                    if (edit.options().item()) return stale("卡片已变化，请重新选择");
                    return update(cursor, edit.options());
                }
            }
            if (page == Page.WHOLE && edit.draft() == null) return prepareClose();
            return state("");
        }
        if (action.startsWith("cancelEvidence:"))
            return coordinates(action, "cancelEvidence") ? closeEvidence(false) : state("识别特征已变化，请重新确认");
        if (browsing) return state("请先结束快速浏览");
        if (action.startsWith("confirmEvidence:")) {
            if (!choosingEvidence() || !coordinates(action, "confirmEvidence"))
                return state("识别特征已变化，请重新确认");
            return closeEvidence(true);
        }
        if (action.startsWith("evidenceCondition:")) {
            if (!choosingEvidence() || sequence == null || evidenceOptions == null)
                return state("请先选择识别特征");
            String prefix = "evidenceCondition:" + sequence.version() + ":" + position + ":";
            if (!action.startsWith(prefix)) return state("识别特征已变化，请重新确认");
            return configure(action.substring(prefix.length()));
        }
        if (action.startsWith("beginDescendant:") || action.startsWith("clearDescendant:")) {
            boolean clear = action.startsWith("clearDescendant:");
            if (!coordinates(action, clear ? "clearDescendant" : "beginDescendant") || current() == null
                    || choosingDescendant() || edit.previewing()) return state("选区已变化，请重新选择");
            if (role == EvidenceRole.WINDOW_ELEMENT) {
                if (sequence.bindingRevision() != session.bindingRevision()) return stale("窗口特征已变化，请重新选择");
                if (clear) {
                    pendingChild = null;
                    pendingCondition = null;
                    return state("");
                }
                parentChoice = new ParentChoice(sequence.at(position), sequence.bindingRevision(), evidenceOptions);
                return beginEvidence(EvidenceRole.WINDOW_DESCENDANT, pendingChild);
            }
            if (page != Page.ELEMENTS || edit.selection() == null || current() != edit.selected())
                return state("请先选择元素并取消预览");
            if (clear) return edit.clearDescendant() ? state("") : stale("原控件已失效，请重新选择");
            return beginEvidence(EvidenceRole.ELEMENT_DESCENDANT, edit.descendant());
        }
        if (choosingEvidence() && !"prev".equals(action) && !"next".equals(action)) return state("请先结束证据选择");
        if (page != Page.WINDOWS && ("beginEvidence".equals(action) || "clearEvidence".equals(action)
                || "whole".equals(action) || "enterElements".equals(action))) return state("请先返回窗口页");
        if ("beginEvidence".equals(action)) return beginEvidence(EvidenceRole.WINDOW_ELEMENT, edit.evidence());
        if ("clearEvidence".equals(action)) {
            edit.releaseEvidence();
            return state("");
        }
        if (("whole".equals(action) || "enterElements".equals(action)) && edit.windowInfo().selector() == null)
            return state("窗口条件已变化，请重新确认");
        if ("whole".equals(action)) {
            if (!session.canClose()) return state("仅支持关闭独立弹窗");
            edit.clearSelection();
            resetSequence();
            page = Page.WHOLE;
            return prepareClose();
        }
        if ("enterElements".equals(action)) {
            page = Page.ELEMENTS;
            resetSequence();
            refreshSequence();
            return move(0);
        }
        if ("prev".equals(action) || "next".equals(action)) {
            if (!navigating()) return state("请先进入控件浏览");
            edit.cancelPreview();
            View cursor = current();
            refreshSequence();
            int old = sequence.position(cursor);
            if (cursor != null && old < 0) return stale("控件已离开可见区域，请重新选择");
            int next = sequence.step(old, "next".equals(action) ? 1 : -1);
            if (choosingEvidence() && next == old && old >= 0) {
                position = old;
                return state("");
            }
            return move(next);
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
        if (action.startsWith("scope:set:")) {
            String prefix = "scope:set:" + edit.selectionId() + ":";
            if (edit.selection() == null || edit.previewing() || !action.startsWith(prefix))
                return state("选区已变化，请重新选择控件");
            ElementSelectionOptions.Mode mode;
            try {
                mode = ElementSelectionOptions.Mode.valueOf(action.substring(prefix.length()));
            } catch (IllegalArgumentException invalid) {
                return state("未知匹配范围");
            }
            if (mode == edit.options().mode()) return state("");
            if (mode != ElementSelectionOptions.Mode.UNIQUE && !edit.selection().feedAvailable())
                return state("请先选择可识别的卡片内元素");
            boolean reset = edit.operation() != null;
            if (!edit.changeMode(mode)) return stale("卡片或窗口已变化，请重新选择");
            return state(reset ? "作用范围已更改，请重新选择移除或修改" : "");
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
                    ? PreviewCapture.draw(session.root(), edit.target(), false, outline) : null);
            report(applied ? Edit.PREVIEW_APPLIED : Edit.PREVIEW_FAILED);
            return state(applied ? (edit.operation() instanceof Rule.Modify ? "预览中 · 已修改 " : "预览中 · 已隐藏 ")
                    + edit.selection().targetCount()
                    + (edit.options().itemRoot() ? " 张卡片" : " 个控件") : "预览失败，请检查目标是否支持该操作");
        }
        return state("未知指令");
    }

    private boolean navigating() { return choosingEvidence() || page == Page.ELEMENTS; }

    private View current() {
        var entry = sequence == null ? null : sequence.at(position);
        return entry == null ? null : entry.view();
    }

    private void refreshSequence() {
        var next = choosingDescendant() ? edit.descendants(role == EvidenceRole.WINDOW_DESCENDANT
                ? parentChoice.entry().view() : edit.selected()) : runtime.elements(session);
        next.inheritVersion(sequence, choosingEvidence() ? position : -1);
        sequence = next;
    }

    private void resetCoordinates() {
        sequence = null;
        evidenceOptions = null;
        browsing = false;
        position = -1;
    }

    private void resetSequence() {
        role = null;
        parentChoice = null;
        pendingChild = null;
        pendingCondition = null;
        resetCoordinates();
    }

    private Bundle stale(String message) {
        report(Edit.STALE_SELECTION);
        if (session == null || !session.root().isAttachedToWindow()) reset();
        else return windowPage(message);
        return state(message);
    }

    private Bundle windowPage(String message) {
        edit.returnToWindow();
        resetSequence();
        page = Page.WINDOWS;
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
            if (!choosingEvidence()) edit.clearSelection();
            evidenceOptions = null;
            return state(choosingDescendant() ? "当前元素没有可用的子元素" : "没有可选控件");
        }
        if (choosingEvidence()) {
            if (role == EvidenceRole.WINDOW_ELEMENT) {
                childRevision = sequence.bindingRevision();
                pendingChild = current() == edit.evidence() ? edit.windowChild() : null;
                pendingCondition = pendingChild == null ? null : edit.marker().descendant();
            }
            evidenceOptions = role == EvidenceRole.WINDOW_DESCENDANT
                    ? EditSession.evidenceOptions(sequence.at(position), true, pendingChild, pendingCondition)
                    : edit.evidenceOptions(choosingDescendant(), sequence.at(position));
            return state("");
        }
        View view = current();
        return update(view, view == edit.selected() ? edit.options() : null);
    }

    private boolean coordinates(String action, String command) {
        return sequence != null && action.equals(command + ":" + sequence.version() + ":" + position);
    }

    private boolean choosingDescendant() {
        return role == EvidenceRole.ELEMENT_DESCENDANT || role == EvidenceRole.WINDOW_DESCENDANT;
    }

    private Bundle beginEvidence(EvidenceRole next, View pinned) {
        role = next;
        resetCoordinates();
        refreshSequence();
        return move(Math.max(0, sequence.position(pinned)));
    }

    private boolean invalidChild() {
        return role == EvidenceRole.WINDOW_ELEMENT && pendingChild != null
                && (sequence.bindingRevision() != childRevision || !sequence.matchesChild(position, pendingChild, pendingCondition));
    }

    private Rule.ElementSelector candidateCondition() {
        if (invalidChild()) return null;
        return sequence.condition(position, evidenceOptions, role == EvidenceRole.WINDOW_ELEMENT && pendingChild != null);
    }

    private Bundle resumeWindowCandidate() {
        var parent = parentChoice;
        parentChoice = null;
        role = EvidenceRole.WINDOW_ELEMENT;
        resetCoordinates();
        refreshSequence();
        position = sequence.position(parent.entry().view());
        if (!sequence.complete() || sequence.bindingRevision() != parent.revision() || position < 0
                || sequence.at(position).parent() != parent.entry().parent()
                || !parent.entry().equals(sequence.at(position))) return stale("原窗口特征已变化，请重新选择");
        evidenceOptions = parent.options();
        return state("");
    }

    private Bundle closeEvidence(boolean confirm) {
        if (role == null || confirm && browsing) return state("请先选择证据控件");
        if (confirm) {
            var candidate = sequence.at(position);
            var condition = candidateCondition();
            long version = sequence.version();
            refreshSequence();
            if (version != sequence.version() || candidate == null || current() != candidate.view())
                return stale("识别特征已变化，请重新选择");
            if (condition == null || !condition.equals(candidateCondition())) return state("识别特征已变化或条件不足，请重新确认");
            if (role == EvidenceRole.WINDOW_DESCENDANT) {
                childRevision = sequence.bindingRevision();
                pendingChild = current();
                pendingCondition = condition;
            } else if (role == EvidenceRole.WINDOW_ELEMENT) {
                if (!edit.confirmWindowEvidence(current(), condition, pendingChild, pendingCondition))
                    return state("窗口特征已变化，请重新选择内部特征");
            } else if (!edit.confirmDescendant(current(), condition)) return state("子元素已变化，请重新选择");
        }
        if (role == EvidenceRole.WINDOW_DESCENDANT) return resumeWindowCandidate();
        if (role == EvidenceRole.WINDOW_ELEMENT) return windowPage("");
        resetSequence();
        refreshSequence();
        position = sequence.position(edit.selected());
        if (position < 0) return stale("原控件已离开可见区域，请重新选择");
        return state("");
    }

    private Bundle prepareClose() {
        return state(!edit.captureWindow() ? "缺少可靠标题，请返回窗口页添加识别特征" : "确认后将关闭匹配的弹窗");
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
        var options = choosingEvidence() ? evidenceOptions : edit.options();
        if ("parent".equals(command) || "path".equals(command))
            return applyOptions(options.structure("path".equals(command)));
        String[] parts = command.split(":", 3);
        if (parts.length != 3 || !("text".equals(parts[0]) || "description".equals(parts[0])))
            return state("未知条件");
        try {
            Rule.TextCondition condition = "IGNORE".equals(parts[1]) ? null
                    : new Rule.TextCondition(Rule.Mode.valueOf(parts[1]), parts[2]);
            return applyOptions(options.condition("text".equals(parts[0]), condition));
        } catch (IllegalArgumentException invalid) {
            return state("条件格式错误");
        }
    }

    private Bundle applyOptions(ElementSelectionOptions options) {
        if (!choosingEvidence()) return update(edit.selected(), options);
        evidenceOptions = options;
        return state("");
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

    /** The session verifies the preview and selected instances immediately before save. */
    public String capture() {
        if (page == Page.WINDOWS || browsing || choosingEvidence()) return null;
        String encoded = edit.capture();
        report(encoded != null ? Edit.CAPTURE_READY : Edit.CAPTURE_REJECTED);
        return encoded;
    }

    /** Call immediately after capture() succeeds for save. Caller owns the returned pixels. */
    public CapturedPreview takePreview() {
        if (edit.draft() == null || session == null) return null;
        View root = session.root();
        boolean whole = page == Page.WHOLE;
        View target = whole ? root : edit.target();
        CapturedPreview image = edit.previewing() ? edit.takeImage() : PreviewCapture.draw(root, target, whole, outline);
        CapturedPreview result = PreviewCapture.validated(root, target, image);
        if (result == null) report(Edit.IMAGE_UNAVAILABLE);
        return result;
    }

    private Bundle state(String message) {
        if (edit.evidenceInvalid() && page != Page.WINDOWS) return windowPage(message);
        highlight();
        var options = edit.options();
        var selection = edit.selection();
        boolean whole = page == Page.WHOLE && !choosingEvidence();
        boolean editing = page == Page.ELEMENTS && !choosingEvidence() && !browsing;
        Bundle out = new Bundle();
        out.putString("page", choosingEvidence() ? "evidence" : page.name().toLowerCase(java.util.Locale.ROOT));
        out.putLong("version", sequence == null ? 0 : sequence.version());
        out.putInt("position", position);
        out.putInt("total", sequence == null ? 0 : sequence.size());
        out.putInt("windowIndex", windowIndex);
        out.putLong("windowId", session == null ? 0L : session.id());
        out.putInt("windowCount", windowCount);
        out.putBoolean("canClose", session != null && session.canClose());
        out.putString("windowKind", session == null ? "" : session.kind().name());
        out.putString("evidenceLabel", edit.marker() == null ? "" : describe(edit.marker().self()));
        out.putBoolean("browsing", browsing);
        var entry = sequence == null ? null : sequence.at(position);
        out.putBoolean("choosingDescendant", choosingDescendant());
        boolean candidate = choosingEvidence() && !browsing && entry != null && evidenceOptions != null;
        var condition = candidate ? candidateCondition() : null;
        if (role != null) out.putString("evidenceRole", role.name());
        if (candidate && role == EvidenceRole.WINDOW_ELEMENT) {
            out.putBoolean("canChooseDescendant", current() instanceof android.view.ViewGroup);
            out.putBoolean("descendant", pendingChild != null);
            out.putBoolean("descendantInvalid", invalidChild());
            if (pendingCondition != null) out.putString("descendantLabel", describe(pendingCondition));
        }
        out.putBoolean("canConfirmEvidence", condition != null);
        if (session != null && !browsing) out.putString("host", session.host());
        var rule = editing ? edit.selector() : null;
        Rule.WindowSelector selector = rule == null ? null : rule.window();
        if (session != null && !choosingEvidence() && (whole || page == Page.WINDOWS)) {
            var info = whole && edit.draft() != null ? EditSession.WindowInfo.from(edit.draft().window()) : edit.windowInfo();
            if (whole && edit.evidenceInvalid()) return windowPage(message);
            selector = info.selector();
            out.putString("titleState", info.titleState().name());
            out.putString("owner", info.owner());
            if (edit.evidence() != null) {
                putEvidence(out, "evidence", edit.marker().self());
                if (edit.marker().descendant() != null) {
                    putEvidence(out, "evidenceDescendant", edit.marker().descendant());
                    out.putString("evidenceDescendantLabel", describe(edit.marker().descendant()));
                }
            }
            out.putBoolean("windowReady", selector != null);
            out.putBoolean("evidenceInvalid", edit.evidenceInvalid());
            out.putString("windowTitle", selector == null || selector.title() == null ? "" : selector.title().value());
        } else if (selector != null) {
            out.putString("owner", selector.owner());
        }
        if (selector != null && selector.title() != null) out.putString("matchedTitle", selector.title().value());
        if (sequence != null && !sequence.complete()) message = "窗口结构过大或正在变化，无法完整读取元素";
        // A rule may ignore a field or match just a substring. Always show the actual cursor node.
        ElementInfo observed = ElementInfo.from(entry == null ? null : entry.node());
        out.putString("elementClass", observed.viewClass());
        out.putString("elementResource", observed.resource());
        out.putString("elementText", observed.text());
        out.putString("elementDescription", observed.description());
        out.putString("element", whole ? "整个弹窗" : observed.summary());
        if (candidate) {
            out.putBoolean("editable", true);
            out.putBoolean("located", condition != null);
            out.putBoolean("parent", evidenceOptions.parent());
            out.putBoolean("path", evidenceOptions.path());
            putCondition(out, "text", observed.text(), evidenceOptions.text());
            putCondition(out, "description", observed.description(), evidenceOptions.description());
            if (condition == null) {
                out.putString("ruleClass", observed.viewClass());
                out.putString("ruleResource", observed.resource());
            }
        }
        var filters = rule != null ? rule.conditions().self() : condition;
        if (filters != null) {
            out.putString("ruleClass", filters.viewClass());
            out.putString("ruleResource", filters.resource());
            out.putString("ruleParent", filters.parentClass());
            if (filters.path() != null) out.putString("rulePath", filters.path().toString());
        }
        if (rule != null && rule.item() != null) out.putString("ruleList", listConditions(rule.item()));
        out.putBoolean("evidence", edit.evidence() != null);
        if (editing && selection != null) {
            out.putBoolean("editable", true);
            out.putBoolean("located", edit.located());
            out.putBoolean("canChooseDescendant", edit.selected() instanceof android.view.ViewGroup);
            out.putBoolean("descendantInvalid", edit.descendantInvalid());
            out.putBoolean("descendant", edit.descendant() != null);
            if (edit.descendantMarker() != null) out.putString("descendantLabel", describe(edit.descendantMarker()));
            putOriginals(out);
            out.putString("selectionId", edit.selectionId());
            if (edit.operation() != null) out.putString("operation", OperationCommand.encode(edit.operation()));
            out.putBoolean("parent", options.parent());
            out.putBoolean("path", options.path());
            out.putString("selectionMode", options.mode().name());
            out.putString("feedAvailability", selection.availability());
            var item = selection.item();
            if (item != null) {
                out.putString("containerClass", item.container().viewClass());
                out.putString("containerResource", item.container().resource());
                out.putString("itemRootClass", item.rootClass());
                out.putInt("viewType", item.viewType());
            }
            out.putInt("attachedItemCount", selection.attached());
            out.putInt("eligibleItemCount", selection.eligible());
            out.putInt("incompleteGroups", selection.incomplete());
            putCondition(out, "text", observed.text(), options.text());
            putCondition(out, "description", observed.description(), options.description());
            out.putInt("candidateCount", selection.count());
            out.putInt("targetCount", selection.targetCount());
            out.putInt("ambiguousGroups", selection.ambiguousGroups());
        }
        out.putString("message", message);
        out.putBoolean("whole", whole);
        out.putBoolean("previewing", edit.previewing());
        out.putBoolean("needsPreview", editing && edit.needsPreview());
        out.putBoolean("canPreview", editing && edit.draft() != null && selection != null);
        out.putBoolean("canSave", (whole || editing) && edit.draft() != null && (!edit.needsPreview() || edit.previewing()));
        return out;
    }

    private void putOriginals(Bundle out) {
        View target = edit.target();
        if (target == null || edit.stale() || edit.previewing()) return;
        out.putInt("originalWidth", target.getWidth());
        out.putInt("originalHeight", target.getHeight());
        float alpha = target.getAlpha();
        if (Float.isFinite(alpha)) out.putFloat("originalAlpha", alpha);
        out.putBoolean("imageCapable", edit.imageCapable());
        if (!edit.textCapable()) return;
        var label = (android.widget.TextView) target;
        out.putBoolean("textCapable", true);
        float size = label.getTextSize();
        if (Float.isFinite(size)) out.putFloat("originalTextSize", size);
        CharSequence text = label.getText();
        if (text != null && text.length() <= 512 && !(text instanceof android.text.Editable))
            out.putString("originalText", text.toString());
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

    private static void putEvidence(Bundle out, String prefix, Rule.ElementSelector marker) {
        if (marker.viewClass() != null) out.putString(prefix + "Class", marker.viewClass());
        if (marker.resource() != null) out.putString(prefix + "Resource", marker.resource());
        if (marker.text() != null) putCondition(out, prefix + "Text", marker.text().value(), marker.text());
        if (marker.description() != null)
            putCondition(out, prefix + "Description", marker.description().value(), marker.description());
        out.putString(prefix + "Parent", marker.parentClass());
        if (marker.path() != null) out.putString(prefix + "Path", marker.path().toString());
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
        if (picking || edit.stale() || edit.previewing()) {
            outline.hide();
            return;
        }
        if (!navigating()) {
            outline.show(session.root(), false);
        } else if (browsing || choosingEvidence()) {
            // A drag moves independently of the confirmed selection. Never reuse its feed hint.
            var entry = sequence == null ? null : sequence.at(position);
            if (entry == null || sequence.bindingRevision() != session.bindingRevision()
                    || entry.view().getParent() != entry.parent()) {
                outline.hide();
                return;
            }
            outline.show(entry.view(), !choosingEvidence() && runtime.itemsEnabled() && entry.feedAvailable());
        } else {
            var selection = edit.selection();
            outline.show(edit.selected(), selection != null && selection.feedAvailable());
        }
    }

    public void reset() {
        picking = false;
        WindowSession old = session;
        session = null;
        resetSequence();
        page = Page.WINDOWS;
        windowIndex = windowCount = 0;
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
