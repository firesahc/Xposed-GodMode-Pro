package com.firesahc.xposed.godmodepro.runtime.editor;

import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.runtime.window.EditSession;
import com.firesahc.xposed.godmodepro.runtime.window.ElementSelectionOptions;

/** Exercise the actual Bundle format without a window, target session or editor. */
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
        var pending = new EditSession.WindowInfo(null, "Dialog", EditSession.TitleState.PENDING);
        EditorPageReply.window(window, 0, 4, 1, true, "DIALOG", marker, "Host");
        EditorPageReply.scope(window, pending, null, marker, false);
        check(window.containsKey("windowReady") && !window.getBoolean("windowReady")
                && "PENDING".equals(window.getString("titleState")) && !window.containsKey("matchedTitle")
                && "offer".equals(window.getString("evidenceDescendantTextValue")), "pending window with child");

        var candidate = EditorPageReply.cursor("windows", 17, 2, 3, false, "WINDOW_DESCENDANT", true);
        EditorPageReply.element(candidate, observed, false, null, options, anchor);
        check("evidence".equals(candidate.getString("page")) && candidate.getLong("version") == 17
                && candidate.getBoolean("choosingDescendant") && candidate.getBoolean("canConfirmEvidence")
                && !candidate.containsKey("selectionId") && !candidate.containsKey("windowReady")
                && "new offer".equals(candidate.getString("text")) && "offer".equals(candidate.getString("textValue")),
                "candidate is separate from confirmed selection and observed text");

        var item = new Rule.ItemScope(new Rule.ElementSelector("List", "app:id/list", null, null, null, null), "Card", 7);
        var scope = new Rule.WindowSelector(Rule.Kind.ACTIVITY, "app.example/Host", null, null, null, null);
        var draft = new Rule.ElementRule(java.util.UUID.randomUUID().toString(), "app.example", scope,
                item, anchor, Rule.Target.ITEM_ROOT);
        var selection = new EditSession.Selection(5, "AVAILABLE", item, 2, 1, 7, 4, 3);
        var card = EditorPageReply.cursor("elements", 18, 1, 5, false, null, false);
        EditorPageReply.element(card, observed, false, draft.selector(), null, null);
        var feed = new ElementSelectionOptions(label, null, false, true,
                ElementSelectionOptions.Mode.FEED_ROOT, true, false);
        EditorPageReply.selection(card, observed, selection, feed, true, draft.id(), draft.operation());
        EditorPageReply.actions(card, "", true, false, true, selection, false, true, draft);
        check(card.getInt("candidateCount") == 5 && card.getInt("targetCount") == 2 && card.getInt("viewType") == 7
                && "FEED_ROOT".equals(card.getString("selectionMode")) && "op:gone".equals(card.getString("operation"))
                && card.getBoolean("canPreview") && !card.getBoolean("canSave"), "mapped card requires preview");
        EditorPageReply.actions(card, "", true, false, true, selection, true, true, draft);
        check(card.getBoolean("canSave"), "preview unlocks save");

        var drag = EditorPageReply.cursor("elements", 18, 2, 5, true, null, false);
        EditorPageReply.element(drag, observed, false, null, null, null);
        EditorPageReply.actions(drag, "", false, false, false, selection, false, true, draft);
        check(!drag.containsKey("selectionId") && !drag.containsKey("editable") && !drag.getBoolean("canPreview")
                && !drag.getBoolean("canSave") && !drag.getString("message").isEmpty(), "incomplete frozen sequence");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
