package com.firesahc.xposed.godmodepro.runtime.editor;

import android.graphics.Rect;
import android.os.Bundle;
import android.view.Display;
import android.view.View;
import android.view.ViewTreeObserver;
import com.firesahc.xposed.godmodepro.ipc.EditorCommand;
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
        if (page != Page.ELEMENTS || browsing || choosingEvidence() || edit.recovering()) return null;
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
        lost.putString("reselectTicket", pick.ticket());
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
            return execute(EditorCommand.parse(action), captureImage);
        } catch (IllegalArgumentException invalid) {
            return state("指令格式错误");
        }
    }

    public Bundle execute(EditorCommand command, boolean captureImage) {
        try {
            return perform(command, captureImage);
        } catch (RuntimeException error) {
            report(Edit.COMMAND_FAILED);
            reset();
            return state("窗口已改变，请重新选择");
        }
    }

    private Bundle perform(EditorCommand command, boolean captureImage) {
        String action = command.action();
        // A drag uses only its frozen coordinates. No registry scan, matching or preview capture per tick.
        boolean cancelling = "cancelPreview".equals(action) && (edit.previewing() || edit.recovering());
        if ("cancelPreview".equals(action)) {
            edit.cancelPreview();
            if (cancelling) report(Edit.PREVIEW_CANCELLED);
        }
        if (edit.stale()) return stale("列表项或窗口证据已改变，请重新选择");
        if (action.equals("seek")) return edit.recovering() ? state("") : seek(command, false);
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
        if ("cancelPreview".equals(action)) return cancelling ? state("已取消预览", "INFO") : state("");
        if ("back".equals(action)) {
            return windowPage("");
        }
        if ("status".equals(action)) {
            if (browsing) return state("");
            if (edit.located() && !edit.valid()) return stale("内容或作用范围已变化，请重新选择并预览");
            if (navigating() && !edit.previewing() && !edit.recovering()) {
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
        // Keep the original coordinates until the session completes or abandons rollback.
        if (edit.recovering() && !command.rangePreview()) return state("");
        if (action.equals("finish")) return seek(command, true);
        if (action.equals("cancelEvidence"))
            return coordinates(command) ? closeEvidence(false) : state("识别特征已变化，请重新确认");
        if (browsing) return state("请先结束快速浏览");
        if (action.equals("confirmEvidence")) {
            if (!choosingEvidence() || !coordinates(command))
                return state("识别特征已变化，请重新确认");
            return closeEvidence(true);
        }
        if (action.equals("evidenceCondition")) {
            if (!choosingEvidence() || sequence == null || evidenceOptions == null)
                return state("请先选择识别特征");
            if (!coordinates(command)) return state("识别特征已变化，请重新确认");
            return configure(command.value());
        }
        if (action.equals("beginDescendant") || action.equals("clearDescendant")) {
            boolean clear = action.equals("clearDescendant");
            if (!coordinates(command) || current() == null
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
        if (command.selectionId() != null && (page != Page.ELEMENTS || edit.selection() == null
                || !command.matches(edit.selectionId(), edit.options().mode().name())))
            return state("选区或范围已变化，请重新选择控件");
        if (action.equals("op:set")) {
            if (edit.selection() == null || edit.previewing()) return state("请先选择控件并取消预览");
            try {
                if (edit.located() && !edit.valid()) return stale("内容或作用范围已变化，请重新选择");
                String value = command.value();
                edit.configure("op:clear".equals(value) ? null : OperationCommand.decode(value));
                Bundle accepted = state("");
                if (command.matches(accepted.getString("selectionId"), accepted.getString("selectionMode")))
                    accepted.putBoolean("opAccepted", true);
                return accepted;
            } catch (IllegalArgumentException invalid) {
                return state("操作参数无效或超出规则限制");
            }
        }
        if (action.equals("scope:set")) {
            if (edit.selection() == null || edit.previewing())
                return state("选区已变化，请重新选择控件");
            ElementSelectionOptions.Mode mode;
            try {
                mode = ElementSelectionOptions.Mode.valueOf(command.value());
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
        if (action.equals("condition")) {
            if (edit.selection() == null || edit.previewing()) return state("请先选择可编辑的控件");
            return configure(command.value());
        }
        if ("preview".equals(action) || command.rangePreview()) {
            if (command.rangePreview() && !command.value().equals(edit.recoveryTicket()))
                return state("范围预览已失效，请重新确认");
            if (edit.previewing()) {
                edit.cancelPreview();
                report(Edit.PREVIEW_CANCELLED);
                return state("已取消预览", "INFO");
            }
            if (edit.operation() == null) return state("请先选择移除或修改");
            if (!edit.located()) return state("请先调整匹配条件");
            if (!edit.valid()) return stale("范围已变化，请重新选择并预览");
            CapturedPreview image = captureImage
                    ? PreviewCapture.draw(session.root(), edit.target(), false, outline) : null;
            boolean applied = command.rangePreview() ? edit.previewRange(command.value(), image) : edit.preview(image);
            report(applied ? Edit.PREVIEW_APPLIED : Edit.PREVIEW_FAILED);
            return state(applied ? (edit.operation() instanceof Rule.Modify ? "预览中 · 已修改 " : "预览中 · 已隐藏 ")
                    + edit.selection().targetCount()
                    + (edit.options().itemRoot() ? " 张卡片" : " 个控件") : "预览失败，请检查目标是否支持该操作", applied ? "PREVIEW" : "WARNING");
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

    private Bundle seek(EditorCommand command, boolean finish) {
        if (!navigating() || sequence == null || session == null || edit.previewing()) return state("请重新浏览");
        long version = command.version();
        int target = command.position();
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

    private boolean coordinates(EditorCommand command) {
        return sequence != null && command.version() == sequence.version() && command.position() == position;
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
        return edit.captureWindow() ? state("确认后将关闭匹配的弹窗", "INFO")
                : state("缺少可靠标题，请返回窗口页添加识别特征");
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
        try {
            var change = EditorCommand.Condition.parse(command);
            return switch (change.field()) {
                case "path", "parent" -> applyOptions(options.structure("path".equals(change.field())));
                default -> applyOptions(options.condition("text".equals(change.field()), change.text()));
            };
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

    public boolean recovering() { return edit.recovering(); }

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
        return state(message, "WARNING");
    }

    private Bundle state(String message, String kind) {
        if (edit.evidenceInvalid() && page != Page.WINDOWS) return windowPage(message);
        WindowSession owner = session;
        var options = edit.options();
        var selection = edit.selection();
        highlight();
        boolean whole = page == Page.WHOLE && !choosingEvidence();
        boolean editing = page == Page.ELEMENTS && !choosingEvidence() && !browsing;
        Bundle out = EditorPageReply.cursor(page.name().toLowerCase(java.util.Locale.ROOT),
                sequence == null ? 0 : sequence.version(), position, sequence == null ? 0 : sequence.size(),
                browsing, role == null ? null : role.name(), choosingDescendant());
        EditorPageReply.window(out, windowIndex, session == null ? 0L : session.id(), windowCount,
                session != null && session.canClose(), session == null ? "" : session.kind().name(), edit.marker(),
                session != null && !browsing ? session.host() : null);
        var entry = sequence == null ? null : sequence.at(position);
        boolean candidate = choosingEvidence() && !browsing && entry != null && evidenceOptions != null;
        var condition = candidate ? candidateCondition() : null;
        if (candidate && role == EvidenceRole.WINDOW_ELEMENT) {
            EditorPageReply.descendant(out, current() instanceof android.view.ViewGroup, pendingChild != null,
                    invalidChild(), pendingCondition);
        }
        var rule = editing ? edit.selector() : null;
        EditSession.WindowInfo info = null;
        if (session != null && !choosingEvidence() && (whole || page == Page.WINDOWS)) {
            info = whole && edit.draft() != null ? EditSession.WindowInfo.from(edit.draft().window()) : edit.windowInfo();
            if (whole && edit.evidenceInvalid()) return windowPage(message);
        }
        EditorPageReply.scope(out, info, rule == null ? null : rule.window(),
                edit.evidence() == null ? null : edit.marker(), edit.evidenceInvalid());
        ElementInfo observed = ElementInfo.from(entry == null ? null : entry.node());
        EditorPageReply.element(out, observed, whole, rule, candidate ? evidenceOptions : null, condition);
        if (editing && selection != null) {
            boolean located = edit.located();
            EditorPageReply.descendant(out, edit.selected() instanceof android.view.ViewGroup,
                    edit.descendant() != null, edit.descendantInvalid(), edit.descendantMarker());
            putOriginals(out);
            // Host getters can synchronously detach the selection or rebind its row.
            // An unrelated row's rebind does not invalidate these editing objects.
            if (session != owner || edit.stale() || selection != edit.selection() || options != edit.options())
                return stale("控件已变化，请重新选择");
            EditorPageReply.selection(out, observed, selection, options, located, edit.selectionId(), edit.operation());
        }
        boolean complete = sequence == null || sequence.complete();
        if (!complete || !message.isEmpty()) out.putString("messageKind", complete ? kind : "WARNING");
        EditorPageReply.actions(out, message, complete, whole, editing,
                selection, edit.previewing(), edit.needsPreview(), edit.draft());
        if (editing && selection != null)
            EditorPageReply.recovery(out, edit.recovering(), edit.recoveryTicket(), edit.rangePreviewing());
        return out;
    }

    private void putOriginals(Bundle out) {
        View target = edit.target();
        if (target == null || edit.stale() || edit.previewing()) return;
        EditorPageReply.originals(out, target.getWidth(), target.getHeight(), target.getAlpha(), edit.imageCapable());
        if (!edit.textCapable()) return;
        var label = (android.widget.TextView) target;
        float size = label.getTextSize();
        CharSequence text = label.getText();
        EditorPageReply.originalText(out, size, text != null && text.length() <= 512
                && !(text instanceof android.text.Editable) ? text.toString() : null);
    }

    private void highlight() {
        if (session == null) return;
        if (picking || edit.stale() || edit.previewing() || edit.recovering()) {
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
