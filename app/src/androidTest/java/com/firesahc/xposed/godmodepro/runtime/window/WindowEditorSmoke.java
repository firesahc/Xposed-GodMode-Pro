package com.firesahc.xposed.godmodepro.runtime.window;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.runtime.editor.TargetEditor;

/** Exercises the target command protocol without writing to the user's rule store. */
final class WindowEditorSmoke {
    private static void check(boolean ok, String step) {
        if (!ok) throw new AssertionError("Window editor: " + step);
    }

    static void verify(Activity activity, WindowRuntime runtime) {
        var editor = new TargetEditor(runtime);
        ViewGroup content = activity.findViewById(android.R.id.content);
        var column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        var marker = label(column, android.R.id.text1, "Section X");
        marker.setContentDescription("Section description");
        label(column, android.R.id.button1, "First target");
        label(column, android.R.id.button2, "Second target");
        content.addView(column, 300, 240);
        try {
            column.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY));
            column.layout(0, 0, 300, 240);
            var initial = editor.command("status");
            check(initial.getBoolean("windowReady") && !initial.getBoolean("canClose"), "activity");
            check("UNUSED".equals(initial.getString("titleState")) && initial.getLong("windowId") != 0, "window identity");
            pin(editor, "Section X");
            var pinned = editor.command("status");
            check(pinned.getLong("windowId") == initial.getLong("windowId")
                    && TextView.class.getName().equals(pinned.getString("evidenceClass"))
                    && marker.getResources().getResourceName(marker.getId()).equals(pinned.getString("evidenceResource"))
                    && "Section X".equals(pinned.getString("evidenceText"))
                    && "Section description".equals(pinned.getString("evidenceDescription")), "window details");
            editor.command("beginEvidence");
            check(editor.command("cancelEvidence").getBoolean("evidence"), "cancel retains pin");
            var first = capture(editor, editor.command("enterElements"), "First target");
            var next = editor.command("reset"); // save and undo share this success command
            var second = capture(editor, next, "Second target");
            check(!first.id().equals(second.id()) && first.window().equals(second.window()), "inherit");
            check("Section X".equals(second.window().contains().text().value()), "encoded pin");
            check(editor.command("back").getBoolean("evidence"), "back retains pin");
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
            check(editor.command("clearEvidence").getBoolean("windowReady"), "explicit clear");
            check(!editor.command("status").getBoolean("evidence"), "cleared");
        } finally {
            editor.reset();
            content.removeView(column);
        }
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
        var state = find(editor, editor.command("beginEvidence"), text);
        var reply = editor.command("confirmEvidence:" + state.getLong("version") + ":" + state.getInt("position"));
        check("windows".equals(reply.getString("page")) && reply.getBoolean("evidence"), "confirm");
    }

    private static Rule capture(TargetEditor editor, Bundle initial, String text) {
        var selected = find(editor, initial, text);
        check(editor.command("clearEvidence").getBoolean("evidence"), "reject element-level clear");
        var result = editor.command("op:set:" + selected.getString("selectionId") + ":op:gone");
        check(result.getBoolean("canSave"), "select removal");
        return RuleCodec.decode(editor.capture());
    }
}
