package com.firesahc.xposed.godmodepro.runtime.window;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.view.Gravity;
import android.widget.PopupWindow;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.ipc.EditorNotice;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.runtime.editor.TargetEditor;

/** Exercises the target command protocol without writing to the user's rule store. */
final class WindowEditorSmoke {
    private static void check(boolean ok, String step) {
        if (!ok) throw new AssertionError("Window editor: " + step);
    }

    private static void step(Instrumentation instrumentation, Runnable action) throws Exception {
        var task = new FutureTask<Void>(action, null);
        instrumentation.runOnMainSync(task);
        task.get();
        instrumentation.waitForIdleSync();
    }

    /** Drive actual Android owners through the editor, index and posted dismissal without persisting a rule. */
    static void verifyDismissal(Instrumentation instrumentation, Activity activity, WindowRuntime runtime,
                                boolean popup) throws Exception {
        var closed = new AtomicInteger();
        var editor = new TargetEditor(runtime);
        var show = new FutureTask<LinearLayout>(() -> {
            runtime.setRules(List.of());
            var column = new LinearLayout(activity);
            column.setOrientation(LinearLayout.VERTICAL);
            label(column, android.R.id.title, "加载中…");
            label(column, android.R.id.button1, "确认");
            if (popup) {
                var menu = new PopupWindow(column, 360, 220, true);
                menu.setAnimationStyle(0);
                menu.setOnDismissListener(closed::incrementAndGet);
                menu.showAtLocation(activity.getWindow().getDecorView(), Gravity.CENTER, 0, 0);
                runtime.onWindowShown(menu);
            } else {
                var dialog = new Dialog(activity);
                dialog.setOwnerActivity(activity);
                dialog.setContentView(column);
                dialog.setOnDismissListener(ignored -> closed.incrementAndGet());
                dialog.show();
                runtime.onWindowShown(dialog);
            }
            return column;
        });
        instrumentation.runOnMainSync(show);
        var column = show.get();
        instrumentation.waitForIdleSync();
        String kind = popup ? "POPUP" : "DIALOG";
        step(instrumentation, () -> {
            var page = editor.command("status");
            for (int i = 1; i < page.getInt("windowCount") && !kind.equals(page.getString("windowKind")); i++)
                page = editor.command("windowNext");
            check(kind.equals(page.getString("windowKind")) && page.getBoolean("canClose"), kind + " owner");
            pin(editor, "加载中…");
            check(!editor.command("status").getBoolean("canDismiss"), kind + " single feature");
            var button = find(editor, editor.command("beginEvidence:1"), "确认");
            var ready = editor.command("confirmEvidence:" + coordinate(button));
            check(ready.getBoolean("canDismiss"), kind + " distinct evidence");
            check(editor.command("whole").getBoolean("canSave"), kind + " preview");
            String encoded = editor.capture();
            check(encoded != null && RuleCodec.decode(encoded) instanceof Rule.WindowRule, kind + " capture");
            editor.reset();
            check(runtime.setRules(List.of(encoded)), kind + " publish");
            // The first plan already matched. Mutate before the queued close can run.
            ((TextView) column.getChildAt(1)).setText("Other");
        });
        step(instrumentation, () -> {
            check(closed.get() == 0 && column.isAttachedToWindow(), kind + " stale dismissal");
            ((TextView) column.getChildAt(1)).setText("确认");
            column.requestLayout();
        });
        for (int i = 0; i < 20 && closed.get() == 0; i++) {
            android.os.SystemClock.sleep(50);
            instrumentation.waitForIdleSync();
        }
        step(instrumentation, () -> {
            check(closed.get() == 1 && !column.isAttachedToWindow(), kind + " matching dismissal");
            runtime.setRules(List.of());
        });
    }

    static void verify(Activity activity, WindowRuntime runtime) {
        var editor = new TargetEditor(runtime);
        ViewGroup content = activity.findViewById(android.R.id.content);
        var column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        var marker = label(column, android.R.id.text1, "Section X");
        marker.setContentDescription("Section description");
        var firstTarget = label(column, android.R.id.button1, "First target");
        label(column, android.R.id.button2, "Second target");
        content.addView(column, 300, 240);
        try {
            column.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY));
            column.layout(0, 0, 300, 240);
            var initial = editor.command("status");
            check(initial.getBoolean("windowReady") && !initial.getBoolean("canClose"), "activity");
            check(initial.getBoolean("windowReady") && initial.getLong("windowId") != 0, "window identity");
            pin(editor, "Section X");
            var pinned = editor.command("status");
            check(pinned.getLong("windowId") == initial.getLong("windowId")
                    && TextView.class.getName().equals(pinned.getString("evidenceClass"))
                    && marker.getResources().getResourceName(marker.getId()).equals(pinned.getString("evidenceResource"))
                    && "Section X".equals(pinned.getString("evidenceText"))
                    && "Section description".equals(pinned.getString("evidenceDescription")), "window details");
            var choosing = editor.command("beginEvidence:0");
            check(editor.command("cancelEvidence:" + coordinate(choosing)).getBoolean("evidence"), "cancel retains pin");
            var first = capture(editor, editor.command("enterElements"), "First target");
            var next = editor.command("reset"); // save and undo share this success command
            var second = capture(editor, next, "Second target");
            check(!first.id().equals(second.id()) && first.window().equals(second.window()), "inherit");
            check("Section X".equals(second.window().features().get(0).self().text().value()), "encoded pin");
            check(editor.command("back").getBoolean("evidence"), "back retains pin");
            verifyTwoFeatures(editor, firstTarget);
            verifyDescendant(editor, column, marker);
            verifyWindowDescendant(editor, column);
            pin(editor, "First target");
            check(!editor.command("status").containsKey("evidenceDescription"), "absent description");
            var replacement = capture(editor, editor.command("enterElements"), "First target");
            check(!first.window().equals(replacement.window()), "replace pin and select same view");
            column.removeViewAt(1);
            var lost = editor.command("reset");
            check(lost.getBoolean("evidenceInvalid") && !lost.containsKey("evidenceClass"), "lost pin");
            check("windows".equals(editor.command("enterElements").getString("page")), "block widening");
            pin(editor, "Section X");
            marker.setText("Changed");
            check(editor.command("status").getBoolean("evidenceInvalid"), "changed pin");
            check(editor.command("clearEvidence:0").getBoolean("windowReady"), "explicit clear");
            check(!editor.command("status").getBoolean("evidence"), "cleared");
        } finally {
            editor.reset();
            content.removeView(column);
        }
    }

    private static String coordinate(Bundle state) {
        return state.getLong("version") + ":" + state.getInt("position");
    }

    private static void verifyTwoFeatures(TargetEditor editor, TextView firstTarget) {
        var duplicate = find(editor, editor.command("beginEvidence:1"), "Section X");
        // Even a different predicate on the same control cannot supply a second anchor.
        editor.command("evidenceCondition:" + coordinate(duplicate) + ":description:IGNORE:");
        var refused = editor.command("confirmEvidence:" + coordinate(duplicate));
        check(EditorNotice.DISTINCT_FEATURES_REQUIRED.name().equals(refused.getString("notice"))
                && refused.getInt("evidenceCount") == 1, "reject duplicate view");
        var candidate = find(editor, refused, "First target");
        var both = editor.command("confirmEvidence:" + coordinate(candidate));
        check("windows".equals(both.getString("page")) && both.getInt("evidenceCount") == 2
                && "Section X".equals(both.getString("evidenceText"))
                && "First target".equals(both.getString("evidence2Text"))
                && !both.getBoolean("canDismiss"), "two ordered features on an Activity");
        var changing = find(editor, editor.command("beginEvidence:1"), "Second target");
        var cancelled = editor.command("cancelEvidence:" + coordinate(changing));
        check("First target".equals(cancelled.getString("evidence2Text")), "cancel retains second feature");

        var captured = capture(editor, editor.command("enterElements"), "Second target");
        check(captured.window().features().size() == 2, "capture both features");
        var pick = editor.preparePick();
        check(pick != null, "bookmark both features");
        var restored = editor.resumePick(pick);
        check(pick.ticket().equals(restored.getString("restoredPick"))
                && "Section X".equals(restored.getString("evidenceText"))
                && "First target".equals(restored.getString("evidence2Text"))
                && captured.equals(RuleCodec.decode(editor.capture())), "restore original slots after canonicalization");
        firstTarget.setText("Changed");
        check(editor.capture() == null, "reject save with changed second feature");
        var invalid = editor.command("back");
        check(invalid.getBoolean("evidence") && invalid.getBoolean("evidence2Invalid")
                && !invalid.getBoolean("windowReady"), "only the second slot is invalid");
        check("windows".equals(editor.command("enterElements").getString("page")), "never narrow to one feature");
        firstTarget.setText("First target");
        var clear = editor.command("clearEvidence:1");
        check(clear.getInt("evidenceCount") == 1 && clear.getBoolean("windowReady")
                && "Section X".equals(clear.getString("evidenceText")), "clear only invalid feature");

        candidate = find(editor, editor.command("beginEvidence:1"), "First target");
        editor.command("confirmEvidence:" + coordinate(candidate));
        var compact = editor.command("clearEvidence:0");
        check(compact.getInt("evidenceCount") == 1 && "First target".equals(compact.getString("evidenceText"))
                && !compact.containsKey("evidence2Text"), "remaining feature becomes first slot");
        pin(editor, "Section X");
    }

    private static void verifyDescendant(TargetEditor editor, LinearLayout column, TextView marker) {
        var window = find(editor, editor.command("beginEvidence:0"), "Section X");
        editor.command("evidenceCondition:" + coordinate(window) + ":text:PREFIX:Section");
        editor.command("evidenceCondition:" + coordinate(window) + ":description:IGNORE:");
        check(editor.command("confirmEvidence:" + coordinate(window)).getBoolean("evidence"), "custom window pin");
        find(editor, editor.command("enterElements"), "Section X");
        var parent = editor.command("prev");
        check(LinearLayout.class.getName().equals(parent.getString("elementClass")), "anonymous parent");
        String id = parent.getString("selectionId");
        String mode = parent.getString("selectionMode");
        boolean path = parent.getBoolean("path");
        String other = java.util.UUID.randomUUID().toString();
        check(editor.command("condition:" + other + ":" + mode + ":path").getBoolean("path") == path,
                "stale selection cannot toggle current path");
        check(!editor.command("op:set:" + id + ":FEED_ROOT:op:gone").getBoolean("opAccepted"),
                "same anchor with obsolete scope cannot configure operation");
        check(editor.command("op:set:" + id + ":" + mode + ":op:gone").getBoolean("opAccepted"),
                "current scope accepts operation");
        var candidate = editor.command("beginDescendant:" + coordinate(parent));
        check(candidate.getBoolean("choosingDescendant") && candidate.getInt("total") == 3
                && "ELEMENT_DESCENDANT".equals(candidate.getString("evidenceRole")), "child scope");
        parent = editor.command("cancelEvidence:" + coordinate(candidate));
        check(id.equals(parent.getString("selectionId")), "cancel retains parent");
        candidate = find(editor, editor.command("beginDescendant:" + coordinate(parent)), "Section X");
        String configure = "evidenceCondition:" + coordinate(candidate) + ":";
        check(!editor.command(configure + "text:EXACT:Elsewhere").getBoolean("canConfirmEvidence"), "wrong value");
        editor.command(configure + "text:CONTAINS:Section");
        check("CONTAINS".equals(editor.command("prev").getString("textMode")), "clamped navigation keeps draft");
        check(!editor.command("evidenceCondition:0:0:path").getBoolean("path"), "reject stale condition");
        editor.command(configure + "path");
        var confirmed = editor.command("confirmEvidence:" + coordinate(candidate));
        check(id.equals(confirmed.getString("selectionId")) && confirmed.getBoolean("descendant")
                && confirmed.getBoolean("canSave"), "operation retained");
        marker.setText("Section Y");
        var pick = editor.preparePick();
        check(pick != null && editor.resumePick(pick).getBoolean("descendant"), "restore matching instance");
        check(editor.command("preview").getBoolean("previewing") && column.getVisibility() != View.VISIBLE,
                "preview affects parent");
        var saved = (Rule.ElementRule) RuleCodec.decode(editor.capture());
        check(saved.window().features().get(0).self().text().mode() == Rule.Mode.PREFIX
                && saved.window().features().get(0).self().description() == null
                && saved.conditions().descendant().text().mode() == Rule.Mode.CONTAINS
                && saved.conditions().descendant().path().equals(java.util.List.of(0)),
                "capture both predicates while parent hidden");
        parent = editor.command("cancelPreview");
        check(column.getVisibility() == View.VISIBLE, "restore parent");
        parent = editor.command("clearDescendant:" + coordinate(parent));
        check(!parent.getBoolean("canSave"), "anonymous parent needs evidence");
        candidate = find(editor, editor.command("beginDescendant:" + coordinate(parent)), "Section Y");
        editor.command("confirmEvidence:" + coordinate(candidate));
        marker.setText("Section X");
        check(editor.capture() == null, "changed child blocks capture despite matching window");
        editor.command("back");
    }

    private static void verifyWindowDescendant(TargetEditor editor, LinearLayout column) {
        find(editor, editor.command("beginEvidence:0"), "Section X");
        var parent = editor.command("prev");
        check("WINDOW_ELEMENT".equals(parent.getString("evidenceRole"))
                && parent.getBoolean("canChooseDescendant") && !parent.getBoolean("canConfirmEvidence"),
                "anonymous window marker needs evidence");
        var child = editor.command("beginDescendant:" + coordinate(parent));
        check("WINDOW_DESCENDANT".equals(child.getString("evidenceRole"))
                && child.getInt("total") == 3 && !child.getBoolean("canChooseDescendant"), "bounded window scope");
        check("WINDOW_DESCENDANT".equals(editor.command("confirmEvidence:" + coordinate(parent))
                .getString("evidenceRole")), "reject stale parent command");
        parent = editor.command("cancelEvidence:" + coordinate(child));
        check("WINDOW_ELEMENT".equals(parent.getString("evidenceRole"))
                && !parent.getBoolean("canConfirmEvidence"), "cancel child retains anonymous parent");
        child = find(editor, editor.command("beginDescendant:" + coordinate(parent)), "Second target");
        parent = editor.command("confirmEvidence:" + coordinate(child));
        check("WINDOW_ELEMENT".equals(parent.getString("evidenceRole")) && parent.getBoolean("descendant")
                && parent.getBoolean("canConfirmEvidence"), "child confirmation returns to parent");
        var pinned = editor.command("confirmEvidence:" + coordinate(parent));
        check("windows".equals(pinned.getString("page")) && pinned.getBoolean("evidence")
                && "Second target".equals(pinned.getString("evidenceDescendantText")), "window child summary");
        var rule = capture(editor, editor.command("enterElements"), "First target");
        check(LinearLayout.class.getName().equals(rule.window().features().get(0).self().viewClass())
                && "Second target".equals(rule.window().features().get(0).descendant().text().value()), "encoded window child");
        editor.command("back");
        parent = editor.command("beginEvidence:0");
        parent = editor.command("clearDescendant:" + coordinate(parent));
        check(!parent.getBoolean("canConfirmEvidence"), "clearing only child cannot broaden the rule");
        pinned = editor.command("cancelEvidence:" + coordinate(parent));
        check("Second target".equals(pinned.getString("evidenceDescendantText")), "cancel parent restores pin");
        column.removeViewAt(2);
        label(column, android.R.id.button2, "Second target");
        column.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY));
        column.layout(0, 0, 300, 240);
        check(editor.command("status").getBoolean("evidenceInvalid"), "replacement cannot inherit child pin");
        check("windows".equals(editor.command("enterElements").getString("page")), "block replaced window child");
        check(editor.command("clearEvidence:0").getBoolean("windowReady"), "clear lost window marker");
    }

    private static TextView label(LinearLayout column, int id, String text) {
        var view = new TextView(column.getContext());
        view.setText(text);
        view.setId(id);
        column.addView(view, 300, 80);
        return view;
    }

    private static Bundle find(TargetEditor editor, Bundle state, String text) {
        for (int i = state.getInt("position"); i > 0; i--) state = editor.command("prev");
        int count = state.getInt("total");
        for (int i = 0; i < count; i++) {
            if (text.equals(state.getString("elementText"))) return state;
            state = editor.command("next");
        }
        throw new AssertionError("Missing editor node " + text + " on " + state.getString("page"));
    }

    private static void pin(TargetEditor editor, String text) {
        var state = find(editor, editor.command("beginEvidence:0"), text);
        var reply = editor.command("confirmEvidence:" + state.getLong("version") + ":" + state.getInt("position"));
        check("windows".equals(reply.getString("page")) && reply.getBoolean("evidence"), "confirm");
    }

    private static Rule capture(TargetEditor editor, Bundle initial, String text) {
        var selected = find(editor, initial, text);
        check(editor.command("clearEvidence:0").getBoolean("evidence"), "reject element-level clear");
        var result = editor.command("op:set:" + selected.getString("selectionId") + ":" + selected.getString("selectionMode") + ":op:gone");
        check(result.getBoolean("canSave"), "select removal");
        return RuleCodec.decode(editor.capture());
    }
}
