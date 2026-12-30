package com.firesahc.xposed.godmodepro.manager.overlay;

import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorRangeBinding;

/** Only the target confirms the scope and the list that owns the sample element. */
final class EditorRange {
    static final String UNIQUE = "UNIQUE", ELEMENT = "FEED_ELEMENT", ROOT = "FEED_ROOT";

    private EditorRange() {}

    static boolean feed(String mode) {
        return ELEMENT.equals(mode) || ROOT.equals(mode);
    }

    static String command(String selectionId, String current, String next, String availability) {
        if (selectionId == null || selectionId.isEmpty() || next.equals(current)) return null;
        if (!UNIQUE.equals(current) && !feed(current)) return null;
        if (!UNIQUE.equals(next) && (!feed(next) || !"AVAILABLE".equals(availability))) return null;
        return "scope:set:" + selectionId + ":" + next;
    }

    static void render(EditorRangeBinding ui, Bundle state, boolean enabled) {
        String mode = state.getString("selectionMode");
        String availability = state.getString("feedAvailability", "");
        boolean child = state.getBoolean("descendant") || state.getBoolean("descendantInvalid");
        boolean available = !child && "AVAILABLE".equals(availability);
        boolean feed = feed(mode);
        boolean root = ROOT.equals(mode);
        ui.scopeChoices.check(feed ? R.id.matchFeed : R.id.matchUnique);
        ui.matchUnique.setSelected(!feed);
        ui.matchFeed.setSelected(feed);
        ui.matchUnique.setEnabled(enabled);
        ui.matchFeed.setEnabled(enabled && available);
        ui.rangeHint.setText(child ? R.string.range_clear_descendant
                : !available ? unavailable(availability) : !feed ? R.string.range_window_unique
                : root ? R.string.range_feed_root : R.string.range_feed_element);
        ui.feedOptions.setVisibility(feed && available ? View.VISIBLE : View.GONE);
        if (!feed || !available) return;

        ui.targetChoices.check(root ? R.id.feedRoot : R.id.feedElement);
        ui.feedElement.setSelected(!root);
        ui.feedRoot.setSelected(root);
        ui.feedElement.setEnabled(enabled);
        ui.feedRoot.setEnabled(enabled);

        Context context = ui.getRoot().getContext();
        String type = shortClass(state.getString("itemRootClass", ""));
        ui.sampleCard.setText(context.getString(R.string.range_sample_card, type, state.getInt("viewType")));
        String label = state.getString("elementText");
        if (TextUtils.isEmpty(label)) label = resource(state.getString("elementResource"));
        ui.sampleElement.setText(context.getString(R.string.range_sample_element,
                describe(context, state.getString("elementClass", ""), label)));
        condition(ui.textCondition, state, "text", R.string.element_text);
        condition(ui.descriptionCondition, state, "description", R.string.element_description);
        ui.sampleList.setText(context.getString(R.string.range_sample_list, describe(context,
                state.getString("containerClass", ""), resource(state.getString("containerResource")))));
        int eligible = state.getInt("eligibleItemCount");
        ui.cardCounts.setText(context.getString(R.string.range_card_counts, state.getInt("attachedItemCount"), eligible));
        boolean everyCard = root && state.getBoolean("located") && eligible > 0 && eligible == state.getInt("targetCount");
        ui.cardWarning.setVisibility(everyCard ? View.VISIBLE : View.GONE);
    }

    private static void condition(android.widget.TextView row, Bundle state, String key, int label) {
        String value = state.getString(key + "Value");
        row.setVisibility(value == null ? View.GONE : View.VISIBLE);
        Context c = row.getContext();
        row.setText(value == null ? null : c.getString(R.string.range_condition, c.getString(label),
                c.getString(EditorContent.conditionLabel(state, key)), value));
    }

    private static String shortClass(String type) {
        return type.substring(type.lastIndexOf('.') + 1);
    }

    private static String resource(String resource) {
        return resource == null ? null : resource.substring(resource.lastIndexOf('/') + 1);
    }

    private static String describe(Context context, String type, String label) {
        String name = shortClass(type);
        return TextUtils.isEmpty(label) ? name : context.getString(R.string.condition_label, name, label);
    }

    private static int unavailable(String reason) {
        return switch (reason) {
            case "NOT_IN_LIST" -> R.string.range_no_list;
            case "CONTAINER_AMBIGUOUS" -> R.string.range_duplicate_list;
            case "BINDING_UNKNOWN" -> R.string.range_unknown_binding;
            case "STALE" -> R.string.range_stale;
            case "INCOMPLETE" -> R.string.range_incomplete;
            case "ROOT_SELECTED" -> R.string.range_root_selected;
            default -> R.string.range_unavailable;
        };
    }
}
