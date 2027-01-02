package com.firesahc.xposed.godmodepro.runtime.editor;

import android.graphics.Rect;
import android.os.Bundle;
import android.view.Display;
import android.view.View;
import android.view.ViewTreeObserver;
import com.firesahc.xposed.godmodepro.ipc.EditorCommand;
import com.firesahc.xposed.godmodepro.ipc.EditorNotice;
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
    private int evidenceSlot;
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
        Bundle lost = stale(EditorNotice.ELEMENT_LOST);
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
            return state(EditorNotice.INVALID_COMMAND);
        }
    }

    public Bundle execute(EditorCommand command, boolean captureImage) {
        try {
            return perform(command, captureImage);
        } catch (RuntimeException error) {
            report(Edit.COMMAND_FAILED);
            reset();
            return state(EditorNotice.WINDOW_CHANGED);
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
        if (edit.stale()) return stale(EditorNotice.BINDING_CHANGED);
        if (action.equals("seek")) return edit.recovering() ? state(EditorNotice.NONE) : seek(command, false);
        List<WindowSession> windows = runtime.windows();
        windows.removeIf(w -> w.root().getDisplay() == null || w.root().getDisplay().getDisplayId() != Display.DEFAULT_DISPLAY
                || !w.root().isShown() || w.root().getWindowVisibility() != View.VISIBLE
                || w.kind() == WindowSession.Kind.UNKNOWN);
        if (windows.isEmpty()) {
            reset();
            return state(EditorNotice.NO_WINDOW);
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
            if (switchWindow) return state(EditorNotice.NONE);
            if (lost || !("status".equals(action) || "reset".equals(action)))
                return state(EditorNotice.WINDOW_LOST);
            return state(EditorNotice.NONE);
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
            return state(EditorNotice.NONE);
        }
        if ("cancelPreview".equals(action)) return cancelling ? state(EditorNotice.PREVIEW_CANCELLED) : state(EditorNotice.NONE);
        if ("back".equals(action)) {
            return windowPage(EditorNotice.NONE);
        }
        if ("status".equals(action)) {
            if (browsing) return state(EditorNotice.NONE);
            if (edit.located() && !edit.valid()) return stale(EditorNotice.RESELECT_PREVIEW);
            if (navigating() && !edit.previewing() && !edit.recovering()) {
                View cursor = current();
                refreshSequence();
                position = sequence.position(cursor);
                if (cursor == null && sequence.size() > 0) return move(0);
                if (cursor != null && position < 0) return stale(EditorNotice.OFFSCREEN);
                // A refreshed sequence can retain its coordinates while list eligibility changes.
                if (!choosingEvidence() && cursor != null && cursor == edit.selected() && edit.selection() != null
                        && sequence.at(position).feedAvailable() != edit.selection().feedAvailable()) {
                    if (edit.options().item()) return stale(EditorNotice.CARD_CHANGED);
                    return update(cursor, edit.options());
                }
            }
            if (page == Page.WHOLE && edit.draft() == null) return prepareClose();
            return state(EditorNotice.NONE);
        }
        // Keep the original coordinates until the session completes or abandons rollback.
        if (edit.recovering() && !command.rangePreview()) return state(EditorNotice.NONE);
        if (action.equals("finish")) return seek(command, true);
        if (action.equals("cancelEvidence"))
            return coordinates(command) ? closeEvidence(false) : state(EditorNotice.EVIDENCE_CHANGED);
        if (browsing) return state(EditorNotice.FINISH_BROWSING);
        if (action.equals("confirmEvidence")) {
            if (!choosingEvidence() || !coordinates(command))
                return state(EditorNotice.EVIDENCE_CHANGED);
            return closeEvidence(true);
        }
        if (action.equals("evidenceCondition")) {
            if (!choosingEvidence() || sequence == null || evidenceOptions == null)
                return state(EditorNotice.SELECT_EVIDENCE);
            if (!coordinates(command)) return state(EditorNotice.EVIDENCE_CHANGED);
            return configure(command.value());
        }
        if (action.equals("beginDescendant") || action.equals("clearDescendant")) {
            boolean clear = action.equals("clearDescendant");
            if (!coordinates(command) || current() == null
                    || choosingDescendant() || edit.previewing()) return state(EditorNotice.SELECTION_CHANGED);
            if (role == EvidenceRole.WINDOW_ELEMENT) {
                if (sequence.bindingRevision() != session.bindingRevision()) return stale(EditorNotice.WINDOW_EVIDENCE_CHANGED);
                if (clear) {
                    pendingChild = null;
                    pendingCondition = null;
                    return state(EditorNotice.NONE);
                }
                parentChoice = new ParentChoice(sequence.at(position), sequence.bindingRevision(), evidenceOptions);
                return beginEvidence(EvidenceRole.WINDOW_DESCENDANT, pendingChild);
            }
            if (page != Page.ELEMENTS || edit.selection() == null || current() != edit.selected())
                return state(EditorNotice.SELECT_IDLE);
            if (clear) return edit.clearDescendant() ? state(EditorNotice.NONE) : stale(EditorNotice.ELEMENT_LOST);
            return beginEvidence(EvidenceRole.ELEMENT_DESCENDANT, edit.descendant());
        }
        if (choosingEvidence() && !"prev".equals(action) && !"next".equals(action)) return state(EditorNotice.FINISH_EVIDENCE);
        if (page != Page.WINDOWS && ("beginEvidence".equals(action) || "clearEvidence".equals(action)
                || "whole".equals(action) || "enterElements".equals(action))) return state(EditorNotice.WINDOW_PAGE_REQUIRED);
        if ("beginEvidence".equals(action)) {
            if (command.position() > edit.markers().size()) return state(EditorNotice.WINDOW_SCOPE_CHANGED);
            evidenceSlot = command.position();
            return beginEvidence(EvidenceRole.WINDOW_ELEMENT, edit.evidence(evidenceSlot));
        }
        if ("clearEvidence".equals(action)) {
            if (!edit.releaseEvidence(command.position())) return state(EditorNotice.WINDOW_SCOPE_CHANGED);
            return state(EditorNotice.NONE);
        }
        if (("whole".equals(action) || "enterElements".equals(action)) && edit.windowInfo().selector() == null)
            return state(EditorNotice.WINDOW_SCOPE_CHANGED);
        if ("whole".equals(action)) {
            if (!session.canClose()) return state(EditorNotice.DISMISS_UNAVAILABLE);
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
            if (!navigating()) return state(EditorNotice.BROWSE_REQUIRED);
            edit.cancelPreview();
            View cursor = current();
            refreshSequence();
            int old = sequence.position(cursor);
            if (cursor != null && old < 0) return stale(EditorNotice.OFFSCREEN);
            int next = sequence.step(old, "next".equals(action) ? 1 : -1);
            if (choosingEvidence() && next == old && old >= 0) {
                position = old;
                return state(EditorNotice.NONE);
            }
            return move(next);
        }
        if (page != Page.ELEMENTS) return state(EditorNotice.BROWSE_REQUIRED);
        if (command.selectionId() != null && (page != Page.ELEMENTS || edit.selection() == null
                || !command.matches(edit.selectionId(), edit.options().mode().name())))
            return state(EditorNotice.SELECTION_CHANGED);
        if (action.equals("op:set")) {
            if (edit.selection() == null || edit.previewing()) return state(EditorNotice.SELECT_IDLE);
            try {
                if (edit.located() && !edit.valid()) return stale(EditorNotice.RESELECT_SCOPE);
                String value = command.value();
                edit.configure("op:clear".equals(value) ? null : OperationCommand.decode(value));
                Bundle accepted = state(EditorNotice.NONE);
                if (command.matches(accepted.getString("selectionId"), accepted.getString("selectionMode")))
                    accepted.putBoolean("opAccepted", true);
                return accepted;
            } catch (IllegalArgumentException invalid) {
                return state(EditorNotice.INVALID_OPERATION);
            }
        }
        if (action.equals("scope:set")) {
            if (edit.selection() == null || edit.previewing())
                return state(EditorNotice.SELECTION_CHANGED);
            ElementSelectionOptions.Mode mode;
            try {
                mode = ElementSelectionOptions.Mode.valueOf(command.value());
            } catch (IllegalArgumentException invalid) {
                return state(EditorNotice.INVALID_SCOPE);
            }
            if (mode == edit.options().mode()) return state(EditorNotice.NONE);
            if (mode != ElementSelectionOptions.Mode.UNIQUE && !edit.selection().feedAvailable())
                return state(EditorNotice.CARD_ANCHOR_REQUIRED);
            boolean reset = edit.operation() != null;
            if (!edit.changeMode(mode)) return stale(EditorNotice.BINDING_CHANGED);
            return state(reset ? EditorNotice.SCOPE_RESET : EditorNotice.NONE);
        }
        if (action.equals("condition")) {
            if (edit.selection() == null || edit.previewing()) return state(EditorNotice.SELECT_ELEMENT);
            return configure(command.value());
        }
        if ("preview".equals(action) || command.rangePreview()) {
            if (command.rangePreview() && !command.value().equals(edit.recoveryTicket()))
                return state(EditorNotice.RANGE_EXPIRED);
            if (edit.previewing()) {
                edit.cancelPreview();
                report(Edit.PREVIEW_CANCELLED);
                return state(EditorNotice.PREVIEW_CANCELLED);
            }
            if (edit.operation() == null) return state(EditorNotice.OPERATION_REQUIRED);
            if (!edit.located()) return state(EditorNotice.ADJUST_CONDITIONS);
            if (!edit.valid()) return stale(EditorNotice.RESELECT_PREVIEW);
            CapturedPreview image = captureImage
                    ? PreviewCapture.draw(session.root(), edit.target(), false, outline) : null;
            boolean applied = command.rangePreview() ? edit.previewRange(command.value(), image) : edit.preview(image);
            report(applied ? Edit.PREVIEW_APPLIED : Edit.PREVIEW_FAILED);
            if (!applied) return state(EditorNotice.PREVIEW_FAILED);
            return state(edit.operation() instanceof Rule.Modify
                    ? (edit.options().itemRoot() ? EditorNotice.MODIFIED_CARDS : EditorNotice.MODIFIED_ELEMENTS)
                    : (edit.options().itemRoot() ? EditorNotice.HIDDEN_CARDS : EditorNotice.HIDDEN_ELEMENTS));
        }
        return state(EditorNotice.INVALID_COMMAND);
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

    private Bundle stale(EditorNotice message) {
        report(Edit.STALE_SELECTION);
        if (session == null || !session.root().isAttachedToWindow()) reset();
        else return windowPage(message);
        return state(message);
    }

    private Bundle windowPage(EditorNotice message) {
        edit.returnToWindow();
        resetSequence();
        page = Page.WINDOWS;
        return state(message);
    }

    private Bundle seek(EditorCommand command, boolean finish) {
        if (!navigating() || sequence == null || session == null || edit.previewing()) return state(EditorNotice.BROWSE_REQUIRED);
        long version = command.version();
        int target = command.position();
        if (version != sequence.version()) return state(EditorNotice.SEQUENCE_CHANGED);
        if (finish) refreshSequence();
        var entry = sequence.at(target);
        if (version != sequence.version() || sequence.bindingRevision() != session.bindingRevision()
                || entry == null || !entry.view().isShown() || entry.view().getRootView() != session.root()
                || entry.view().getParent() != entry.parent() || !entry.view().getGlobalVisibleRect(rect))
            return stale(EditorNotice.SEQUENCE_CHANGED);
        browsing = !finish;
        if (finish) return move(target);
        position = target;
        return state(EditorNotice.NONE);
    }

    private Bundle move(int target) {
        position = target;
        if (sequence.at(position) == null) {
            position = -1;
            if (!choosingEvidence()) edit.clearSelection();
            evidenceOptions = null;
            return state(choosingDescendant() ? EditorNotice.NO_DESCENDANTS : EditorNotice.NO_ELEMENTS);
        }
        if (choosingEvidence()) {
            if (role == EvidenceRole.WINDOW_ELEMENT) {
                childRevision = sequence.bindingRevision();
                pendingChild = current() == edit.evidence(evidenceSlot) ? edit.windowChild(evidenceSlot) : null;
                pendingCondition = pendingChild == null ? null : edit.marker(evidenceSlot).descendant();
            }
            evidenceOptions = role == EvidenceRole.WINDOW_DESCENDANT
                    ? EditSession.evidenceOptions(sequence.at(position), true, pendingChild, pendingCondition)
                    : edit.evidenceOptions(evidenceSlot, choosingDescendant(), sequence.at(position));
            return state(EditorNotice.NONE);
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
                || !parent.entry().equals(sequence.at(position))) return stale(EditorNotice.WINDOW_EVIDENCE_CHANGED);
        evidenceOptions = parent.options();
        return state(EditorNotice.NONE);
    }

    private Bundle closeEvidence(boolean confirm) {
        if (role == null || confirm && browsing) return state(EditorNotice.SELECT_EVIDENCE);
        if (confirm) {
            var candidate = sequence.at(position);
            var condition = candidateCondition();
            long version = sequence.version();
            refreshSequence();
            if (version != sequence.version() || candidate == null || current() != candidate.view())
                return stale(EditorNotice.EVIDENCE_CHANGED);
            if (condition == null || !condition.equals(candidateCondition())) return state(EditorNotice.INVALID_EVIDENCE);
            if (role == EvidenceRole.WINDOW_DESCENDANT) {
                childRevision = sequence.bindingRevision();
                pendingChild = current();
                pendingCondition = condition;
            } else if (role == EvidenceRole.WINDOW_ELEMENT) {
                if (!edit.confirmWindowEvidence(evidenceSlot, current(), condition, pendingChild, pendingCondition))
                    return state(EditorNotice.DISTINCT_FEATURES_REQUIRED);
            } else if (!edit.confirmDescendant(current(), condition)) return state(EditorNotice.DESCENDANT_CHANGED);
        }
        if (role == EvidenceRole.WINDOW_DESCENDANT) return resumeWindowCandidate();
        if (role == EvidenceRole.WINDOW_ELEMENT) return windowPage(EditorNotice.NONE);
        resetSequence();
        refreshSequence();
        position = sequence.position(edit.selected());
        if (position < 0) return stale(EditorNotice.OFFSCREEN);
        return state(EditorNotice.NONE);
    }

    private Bundle prepareClose() {
        return edit.captureWindow() ? state(EditorNotice.DISMISS_CONFIRM)
                : state(EditorNotice.DISMISS_EVIDENCE_REQUIRED);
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
            return state(EditorNotice.INVALID_CONDITION);
        }
    }

    private Bundle applyOptions(ElementSelectionOptions options) {
        if (!choosingEvidence()) return update(edit.selected(), options);
        evidenceOptions = options;
        return state(EditorNotice.NONE);
    }

    private Bundle update(View view, ElementSelectionOptions requested) {
        if (!edit.select(view, requested)) {
            edit.clearSelection();
            return state(EditorNotice.CONDITIONS_CHANGED);
        }
        return state(EditorNotice.NONE);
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

    private Bundle state(EditorNotice message) {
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
                session != null && session.canClose(), session == null ? "" : session.kind().name(),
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
                edit.markers(), edit.evidenceInvalid(0), edit.evidenceInvalid(1));
        out.putInt("evidenceSlot", evidenceSlot);
        out.putBoolean("canDismiss", info != null && edit.permitsDismissal(info.selector()));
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
                return stale(EditorNotice.ELEMENT_LOST);
            EditorPageReply.selection(out, observed, selection, options, located, edit.selectionId(), edit.operation());
        }
        boolean complete = sequence == null || sequence.complete();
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
