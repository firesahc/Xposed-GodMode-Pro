package com.firesahc.xposed.godmodepro.runtime.editor;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.ipc.EditorCommand;
import com.firesahc.xposed.godmodepro.ipc.EditorPage;
import com.firesahc.xposed.godmodepro.ipc.EditorNotice;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.runtime.window.WindowRuntime;
import com.firesahc.xposed.godmodepro.runtime.window.EditSession;
import com.firesahc.xposed.godmodepro.runtime.window.FeedAvailability;
import com.firesahc.xposed.godmodepro.runtime.window.ElementSelectionOptions;

/** Exercise page bundles and synchronous host callbacks while reading a selection. */
public final class EditorPageReplySmoke {
    private EditorPageReplySmoke() {}

    public static void verify() {
        var label = new Rule.TextCondition(Rule.Mode.CONTAINS, "offer");
        var anchor = new Rule.ElementSelector("Label", null, label, null, null, null);
        var observed = new ElementInfo("Label", "app:id/title", "new offer", null);
        var options = new ElementSelectionOptions(label, null, false, false,
                ElementSelectionOptions.Mode.UNIQUE, true, false);

        var window = EditorPageReply.cursor("windows", 0, -1, 0, false, null, false);
        var marker = new Rule.ElementConditions(new Rule.ElementSelector("Card", null, null, null, null, null), anchor);
        var pending = new EditSession.WindowInfo(null);
        EditorPageReply.window(window, 0, 4, 1, true, "DIALOG", "Host");
        EditorPageReply.scope(window, pending, null, java.util.List.of(marker), false, false);
        check(window.containsKey("windowReady") && !window.getBoolean("windowReady")
                && window.getInt("evidenceCount") == 1 && !window.containsKey("matchedTitle")
                && "offer".equals(window.getString("evidenceDescendantTextValue")), "pending window with child");

        EditorPage.requireValid(window);
        var refused = new Bundle();
        refused.putString("rule", null);
        refused.putBoolean("recovering", true);
        EditorPage.requireCapture(refused);
        refused.putString("rule", "unexpected");
        try {
            EditorPage.requireCapture(refused);
            throw new AssertionError("conflicting capture accepted");
        } catch (IllegalArgumentException expected) { }
        var malformed = new Bundle(window);
        malformed.putInt("evidenceCount", 2);
        reject(malformed);
        malformed = new Bundle(window);
        malformed.putInt("evidenceSlot", -1);
        reject(malformed);
        malformed = new Bundle(window);
        malformed.putInt("windowId", 4);
        reject(malformed);
        malformed = new Bundle(window);
        malformed.remove("total");
        reject(malformed);
        malformed = new Bundle(window);
        malformed.putInt("selectionId", 1);
        reject(malformed);
        malformed = new Bundle(window);
        malformed.putString("editable", "false");
        reject(malformed);
        for (String key : new String[]{"pickTicket", "restoredPick", "reselectTicket", "imageCapable",
                "recoveryTicket", "recovering", "rangePreviewing"}) {
            malformed = new Bundle(window);
            malformed.putInt(key, 1);
            reject(malformed);
        }

        var candidate = EditorPageReply.cursor("windows", 17, 2, 3, false, "WINDOW_DESCENDANT", true);
        EditorPageReply.window(candidate, 0, 4, 1, true, "DIALOG", "Host");
        EditorPageReply.element(candidate, observed, false, null, options, anchor);
        check("evidence".equals(candidate.getString("page")) && candidate.getLong("version") == 17
                && candidate.getBoolean("choosingDescendant") && candidate.getBoolean("canConfirmEvidence")
                && !candidate.containsKey("selectionId") && !candidate.containsKey("windowReady")
                && "new offer".equals(candidate.getString("text")) && "offer".equals(candidate.getString("textValue")),
                "candidate is separate from confirmed selection and observed text");

        EditorPage.requireValid(candidate);
        var item = new Rule.ItemScope(new Rule.ElementSelector("List", "app:id/list", null, null, null, null), "Card", 7);
        var scope = new Rule.WindowSelector(Rule.Kind.ACTIVITY, "app.example/Host", null, java.util.List.of());
        var draft = new Rule.ElementRule(java.util.UUID.randomUUID().toString(), "app.example", scope,
                item, anchor, Rule.Target.ITEM_ROOT);
        var selection = new EditSession.Selection(5, FeedAvailability.AVAILABLE, item, 2, 1, 7, 4, 3);
        var card = EditorPageReply.cursor("elements", 18, 1, 5, false, null, false);
        EditorPageReply.window(card, 0, 4, 1, false, "ACTIVITY", "Host");
        EditorPageReply.element(card, observed, false, draft.selector(), null, null);
        var feed = new ElementSelectionOptions(label, null, false, true,
                ElementSelectionOptions.Mode.FEED_ROOT, true, false);
        EditorPageReply.selection(card, observed, selection, feed, true, draft.id(), draft.operation());
        EditorPageReply.actions(card, EditorNotice.NONE, true, false, true, selection, false, true, draft);
        check(card.getInt("candidateCount") == 5 && card.getInt("targetCount") == 2 && card.getInt("viewType") == 7
                && "FEED_ROOT".equals(card.getString("selectionMode")) && "op:gone".equals(card.getString("operation"))
                && card.getBoolean("canPreview") && !card.getBoolean("canSave"), "mapped card requires preview");
        EditorPageReply.actions(card, EditorNotice.NONE, true, false, true, selection, true, true, draft);
        check(card.getBoolean("canSave"), "preview unlocks save");

        EditorPage.requireValid(card);
        var waiting = new Bundle(card);
        waiting.putBoolean("previewing", false);
        EditorPageReply.recovery(waiting, true, null, false);
        EditorPage.requireValid(waiting);
        check(!waiting.getBoolean("canSave") && !waiting.getBoolean("canPreview")
                && !waiting.containsKey("recoveryTicket"), "rollback grants no action");
        String ticket = java.util.UUID.randomUUID().toString();
        EditorPageReply.recovery(waiting, true, ticket, false);
        EditorPage.requireValid(waiting);
        check(ticket.equals(waiting.getString("recoveryTicket")) && !waiting.getBoolean("canSave"),
                "range offer keeps save locked");
        malformed = new Bundle(waiting);
        malformed.putBoolean("canSave", true);
        reject(malformed);
        malformed = new Bundle(waiting);
        malformed.putString("selectionMode", "UNIQUE");
        reject(malformed);
        malformed = new Bundle(waiting);
        malformed.putString("recoveryTicket", "wrong");
        reject(malformed);
        EditorPageReply.recovery(card, false, null, true);
        EditorPage.requireValid(card);
        check(card.getBoolean("rangePreviewing") && card.getBoolean("canSave")
                && "op:gone".equals(card.getString("operation")), "range preview retains collapse draft");
        malformed = new Bundle(card);
        malformed.putString("recoveryTicket", ticket);
        reject(malformed);
        malformed = new Bundle(card);
        malformed.putBoolean("previewing", false);
        reject(malformed);
        var drag = EditorPageReply.cursor("elements", 18, 2, 5, true, null, false);
        EditorPageReply.window(drag, 0, 4, 1, false, "ACTIVITY", "Host");
        EditorPageReply.element(drag, observed, false, null, null, null);
        EditorPageReply.actions(drag, EditorNotice.NONE, false, false, false, selection, false, true, draft);
        check(!drag.containsKey("selectionId") && !drag.containsKey("editable") && !drag.getBoolean("canPreview")
                && !drag.getBoolean("canSave") && drag.getBoolean("observationIncomplete"), "incomplete frozen sequence");
        EditorPage.requireValid(drag);
    }

    private static void reject(Bundle page) {
        try {
            EditorPage.requireValid(page);
            throw new AssertionError("Accepted malformed page identity");
        } catch (IllegalArgumentException expected) {
            // A wrong type must not silently become a missing optional field.
        }
    }

    public static void verifyReentry(Activity activity, WindowRuntime runtime) {
        class Label extends TextView {
            View rebind;
            Label() { super(activity); }

            @Override public float getTextSize() {
                View row = rebind;
                rebind = null;
                if (row != null) runtime.beforeItemChange(row);
                return super.getTextSize();
            }
        }
        ViewGroup content = activity.findViewById(android.R.id.content);
        var column = new LinearLayout(activity);
        var label = new Label();
        label.setId(android.R.id.button3);
        label.setText("Reentrant editor label");
        var sibling = new View(activity);
        column.addView(label, 220, 80);
        column.addView(sibling, 60, 80);
        content.addView(column, 300, 100);
        var editor = new TargetEditor(runtime);
        runtime.enableItems(new WindowRuntime.Items() {
            @Override public boolean isRoot(View view) { return view.getParent() == column; }
            @Override public Integer viewType(View view) { return 0; }
        });
        try {
            column.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY));
            column.layout(0, 0, 300, 100);
            EditorPage.requireValid(editor.command("status"));
            Bundle page = editor.command("enterElements");
            int remaining = page.getInt("total");
            while (!"Reentrant editor label".equals(page.getString("elementText")) && --remaining > 0)
                page = editor.command("next");
            check(remaining > 0 && page.getBoolean("located"), "reentrant target located");
            String id = page.getString("selectionId");
            String action = EditorCommand.selected("op:set", id, page.getString("selectionMode"), "op:gone");

            label.rebind = sibling;
            Bundle valid = editor.command(action);
            EditorPage.requireValid(valid);
            check(label.rebind == null && valid.getBoolean("opAccepted")
                    && id.equals(valid.getString("selectionId")), "sibling rebind preserves selection");

            label.rebind = label;
            Bundle stale = editor.command(action);
            EditorPage.requireValid(stale);
            check(label.rebind == null && "windows".equals(stale.getString("page"))
                    && !stale.getBoolean("opAccepted") && !stale.containsKey("selectionId")
                    && editor.capture() == null, "invalidated selection cannot accept or save");
        } finally {
            editor.reset();
            runtime.disableItems();
            content.removeView(column);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
