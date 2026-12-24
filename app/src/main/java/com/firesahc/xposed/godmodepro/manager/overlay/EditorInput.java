package com.firesahc.xposed.godmodepro.manager.overlay;

import android.content.Context;
import android.os.Bundle;
import android.util.AttributeSet;
import android.widget.Button;
import android.widget.LinearLayout;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorInputBinding;

/** The two pairs of modes share one row when the floating window has enough room. */
public final class EditorInput extends LinearLayout {
    public EditorInput(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected void onMeasure(int width, int height) {
        int available = MeasureSpec.getSize(width) - getPaddingLeft() - getPaddingRight();
        boolean stack = getResources().getConfiguration().fontScale >= 1.3f
                || available < 240 * getResources().getDisplayMetrics().density;
        int orientation = stack ? VERTICAL : HORIZONTAL;
        if (getOrientation() != orientation) {
            setOrientation(orientation);
            for (int i = 0; i < getChildCount(); i++) {
                LayoutParams params = (LayoutParams) getChildAt(i).getLayoutParams();
                params.width = stack ? LayoutParams.MATCH_PARENT : 0;
                params.weight = stack ? 0 : 1;
            }
        }
        super.onMeasure(width, height);
    }

    static void render(EditorInputBinding ui, Bundle state, String editing) {
        if (editing == null) return;
        Button active = switch (state.getString(editing + "Mode", "")) {
            case "EXACT" -> ui.exact;
            case "CONTAINS" -> ui.contains;
            case "PREFIX" -> ui.prefix;
            case "SUFFIX" -> ui.suffix;
            default -> null;
        };
        ui.exact.setSelected(active == ui.exact);
        ui.contains.setSelected(active == ui.contains);
        ui.prefix.setSelected(active == ui.prefix);
        ui.suffix.setSelected(active == ui.suffix);
        if (active == null) ui.modeHint.setText(R.string.editor_mode_ignored);
        else ui.modeHint.setText(ui.modeHint.getResources().getString(R.string.editor_mode_active, active.getText()));
    }
}
