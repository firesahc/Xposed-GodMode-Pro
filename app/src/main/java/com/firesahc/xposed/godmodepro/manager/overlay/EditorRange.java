package com.firesahc.xposed.godmodepro.manager.overlay;

import android.os.Bundle;
import android.view.View;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorRangeBinding;

/** Keep the matching unit explicit. The shared status row already reports the affected targets. */
final class EditorRange {
    private EditorRange() {}

    static void render(EditorRangeBinding ui, Bundle state, boolean enabled) {
        boolean all = state.getBoolean("all");
        boolean available = state.getBoolean("itemAvailable");
        boolean item = available && state.getBoolean("item");
        ui.cardinality.check(all ? R.id.matchAll : R.id.matchUnique);
        ui.matchUnique.setSelected(!all);
        ui.matchAll.setSelected(all);
        ui.matchUnique.setEnabled(enabled);
        ui.matchAll.setEnabled(enabled);
        ui.rangeHint.setText(item
                ? (all ? R.string.range_item_all : R.string.range_item_unique)
                : (all ? R.string.range_window_all : R.string.range_window_unique));

        ui.itemOptions.setVisibility(available ? View.VISIBLE : View.GONE);
        ui.byItem.setChecked(item);
        ui.byItem.setEnabled(enabled && available);
        ui.itemSettings.setVisibility(item ? View.VISIBLE : View.GONE);
        boolean typed = item && state.containsKey("viewType");
        ui.matchType.setEnabled(enabled && typed);
        ui.matchType.setChecked(typed && state.getBoolean("matchType"));
        ui.itemRoot.setEnabled(enabled && item);
        ui.itemRoot.setChecked(item && state.getBoolean("itemRoot"));
        if (!item) return;

        var context = ui.getRoot().getContext();
        ui.matchType.setText(typed ? context.getString(R.string.range_item_type, state.getInt("viewType"))
                : context.getString(R.string.range_item_unknown));
        boolean evidence = state.containsKey("candidateCount");
        ui.itemEvidence.setVisibility(evidence ? View.VISIBLE : View.GONE);
        if (evidence) ui.itemEvidence.setText(context.getString(R.string.range_evidence, state.getInt("candidateCount")));
    }
}
