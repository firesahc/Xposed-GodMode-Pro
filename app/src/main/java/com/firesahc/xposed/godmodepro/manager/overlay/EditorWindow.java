package com.firesahc.xposed.godmodepro.manager.overlay;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.view.inputmethod.InputMethodManager;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorToolbarBinding;

import java.util.List;

import static android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;

/** A real, bounded overlay. Hit testing and highlighting stay inside the selected application. */
final class EditorWindow implements DisplayManager.DisplayListener {
    private final EditorService service;
    private final Context context;
    private final WindowManager wm;
    private final DisplayManager displays;
    private final WindowManager.LayoutParams params;
    private final EditorToolbarBinding ui;
    private final Point origin = new Point();
    private List<String> options;
    private boolean intercepting;
    private boolean closed;
    private String editing;
    private Bundle latest;
    private int maxWidth, maxHeight;
    private float touchX, touchY;

    // Drag deltas use screen X measured from the physical left edge in both directions.
    @SuppressLint("RtlHardcoded")
    EditorWindow(EditorService service) {
        this.service = service;
        displays = service.getSystemService(DisplayManager.class);
        Context window = service.createDisplayContext(displays.getDisplay(Display.DEFAULT_DISPLAY))
                .createWindowContext(TYPE_APPLICATION_OVERLAY, null);
        context = new ContextThemeWrapper(window, R.style.Theme_GodModePro);
        wm = window.getSystemService(WindowManager.class);
        params = new WindowManager.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT,
                TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.setFitInsetsTypes(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        params.setTitle("GodMode Pro");
        ui = EditorToolbarBinding.inflate(LayoutInflater.from(context));
        bind();
    }

    @SuppressLint("ClickableViewAccessibility")
    private void bind() {
        ui.handle.setText(context.getString(R.string.drag, context.getString(R.string.choose_target)));
        ui.handle.setOnTouchListener((view, event) -> drag(event));
        ui.exit.setOnClickListener(v -> service.finish(0));
        ui.collapse.setOnClickListener(v -> {
            closeInput();
            boolean collapse = ui.body.getVisibility() == View.VISIBLE;
            ui.body.setVisibility(collapse ? View.GONE : View.VISIBLE);
            ui.collapse.setText(collapse ? R.string.expand : R.string.collapse);
            if (collapse && intercepting) service.runCommand("pick");
        });
        ui.switchTarget.setOnClickListener(v -> service.choose(null));
        ui.windowNext.setOnClickListener(v -> service.runCommand("windowNext"));
        ui.pick.setOnClickListener(v -> service.runCommand("pick"));
        ui.whole.setOnClickListener(v -> service.runCommand("whole"));
        ui.prev.setOnClickListener(v -> service.runCommand("prev"));
        ui.next.setOnClickListener(v -> service.runCommand("next"));
        ui.parentElement.setOnClickListener(v -> service.runCommand("parent"));
        ui.childElement.setOnClickListener(v -> service.runCommand("child"));
        ui.preview.setOnClickListener(v -> service.runCommand("preview"));
        ui.matchText.setOnClickListener(v -> openInput("text"));
        ui.matchDescription.setOnClickListener(v -> openInput("description"));
        ui.matchParentType.setOnClickListener(v -> service.runCommand("condition:parent"));
        ui.matchPath.setOnClickListener(v -> service.runCommand("condition:path"));
        ui.matchAll.setOnClickListener(v -> service.runCommand("condition:all"));
        ui.byItem.setOnClickListener(v -> service.runCommand("condition:item"));
        ui.itemRoot.setOnClickListener(v -> service.runCommand("condition:itemRoot"));
        ui.matchType.setOnClickListener(v -> service.runCommand("condition:matchType"));
        ui.evidence.setOnClickListener(v -> service.runCommand("evidence"));
        ui.cancelCondition.setOnClickListener(v -> closeInput());
        ui.ignore.setOnClickListener(v -> apply("IGNORE"));
        ui.exact.setOnClickListener(v -> apply("EXACT"));
        ui.contains.setOnClickListener(v -> apply("CONTAINS"));
        ui.prefix.setOnClickListener(v -> apply("PREFIX"));
        ui.suffix.setOnClickListener(v -> apply("SUFFIX"));
        ui.undo.setOnClickListener(v -> service.runCommand("undo"));
        ui.save.setSelected(true);
        ui.save.setOnClickListener(v -> service.runCommand("save"));
    }

    private void openInput(String key) {
        editing = key;
        ui.actions.setVisibility(View.GONE);
        ui.conditionEditor.setVisibility(View.VISIBLE);
        ui.conditionInput.setText(latest.getString(key + "Value", latest.getString(key)));
        ui.conditionInput.setHint("text".equals(key) ? R.string.element_text : R.string.element_description);
        params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        reposition();
        ui.conditionInput.requestFocus();
        ui.conditionInput.selectAll();
        ui.conditionInput.post(() -> {
            if (!closed && editing != null)
                context.getSystemService(InputMethodManager.class).showSoftInput(ui.conditionInput, 0);
        });
    }

    private void closeInput() {
        if (editing == null) return;
        editing = null;
        context.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(ui.conditionInput.getWindowToken(), 0);
        ui.conditionInput.clearFocus();
        ui.conditionInput.setText(null);
        ui.conditionEditor.setVisibility(View.GONE);
        ui.actions.setVisibility(View.VISIBLE);
        params.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        reposition();
    }

    private void apply(String mode) {
        String value = "IGNORE".equals(mode) ? "" : ui.conditionInput.getText().toString().trim();
        if (value.isEmpty() && !"IGNORE".equals(mode)) {
            ui.conditionInput.setError(context.getString(R.string.condition_value));
            return;
        }
        String action = "condition:" + editing + ":" + mode + ":" + value;
        closeInput();
        service.runCommand(action);
    }

    private void showCondition(Button button, String key, int label) {
        String mode = latest.getString(key + "Mode", "");
        int description = switch (mode) {
            case "EXACT" -> R.string.mode_exact;
            case "CONTAINS" -> R.string.mode_contains;
            case "PREFIX" -> R.string.mode_prefix;
            case "SUFFIX" -> R.string.mode_suffix;
            default -> latest.getString(key) == null ? R.string.condition_unavailable : R.string.condition_ignored;
        };
        button.setSelected(!mode.isEmpty());
        button.setEnabled(!latest.getBoolean("previewing") && (!mode.isEmpty() || latest.getString(key) != null));
        button.setText(mode.isEmpty()
                ? context.getString(R.string.condition_label, context.getString(label), context.getString(description))
                : context.getString(R.string.condition_active, context.getString(label), context.getString(description),
                        latest.getString(key + "Value")));
    }

    void show() {
        measureDisplay();
        params.x = (maxWidth - params.width) / 2;
        params.y = maxHeight / 8;
        ui.getRoot().addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l != oldR - oldL || b - t != oldB - oldT) v.post(this::reposition);
        });
        wm.addView(ui.getRoot(), params);
        displays.registerDisplayListener(this, null);
    }

    boolean visible() {
        return ui.getRoot().isAttachedToWindow() && ui.getRoot().getWindowVisibility() == View.VISIBLE;
    }

    boolean intercepting() { return intercepting; }

    private void measureDisplay() {
        var metrics = wm.getCurrentWindowMetrics();
        var bars = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        maxWidth = Math.max(1, metrics.getBounds().width() - bars.left - bars.right);
        maxHeight = Math.max(1, metrics.getBounds().height() - bars.top - bars.bottom);
        params.width = Math.min(maxWidth, Math.round(context.getResources().getDisplayMetrics().density * 300));
    }

    private boolean drag(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                touchX = event.getRawX();
                touchY = event.getRawY();
                origin.set(params.x, params.y);
            }
            case MotionEvent.ACTION_MOVE -> {
                params.x = origin.x + Math.round(event.getRawX() - touchX);
                params.y = origin.y + Math.round(event.getRawY() - touchY);
                reposition();
            }
        }
        return true;
    }

    private void reposition() {
        if (closed || !ui.getRoot().isAttachedToWindow()) return;
        params.x = Math.max(0, Math.min(params.x, maxWidth - params.width));
        params.y = Math.max(0, Math.min(params.y, maxHeight - ui.getRoot().getHeight()));
        try {
            wm.updateViewLayout(ui.getRoot(), params);
        } catch (RuntimeException lost) {
            service.finish(R.string.safety_stop);
        }
    }

    @Override public void onDisplayAdded(int id) {}
    @Override public void onDisplayRemoved(int id) {
        if (id == Display.DEFAULT_DISPLAY) service.finish(R.string.safety_stop);
    }
    @Override public void onDisplayChanged(int id) {
        if (id != Display.DEFAULT_DISPLAY || closed) return;
        measureDisplay();
        reposition();
    }

    void busy() {
        enable(ui.actions, false);
        enable(ui.targets, false);
    }

    private static void enable(ViewGroup group, boolean enabled) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View v = group.getChildAt(i);
            if (v instanceof ViewGroup inner) enable(inner, enabled);
            else v.setEnabled(enabled);
        }
    }

    void noConnection() {
        showTargets(java.util.Collections.emptyList());
        ui.status.setText(R.string.disconnected_hint);
    }

    void showTargets(List<String> ids) {
        closeInput();
        latest = null;
        intercepting = false;
        ui.handle.setText(context.getString(R.string.drag, context.getString(R.string.choose_target)));
        ui.status.setText(ids.isEmpty() ? R.string.empty_targets : R.string.selection_hint);
        ui.targets.setVisibility(View.VISIBLE);
        ui.actions.setVisibility(View.GONE);
        if (ids.equals(options)) {
            enable(ui.targets, true);
            return;
        }
        options = new java.util.ArrayList<>(ids);
        ui.targets.removeAllViews();
        for (String id : options) {
            var item = new Button(context, null, android.R.attr.borderlessButtonStyle);
            item.setTextColor(context.getColor(R.color.mint));
            item.setTextSize(14);
            item.setAllCaps(false);
            int separator = id.lastIndexOf(':');
            item.setText(separator > 0 ? context.getString(R.string.target_process,
                    id.substring(0, separator), id.substring(separator + 1)) : id);
            item.setOnClickListener(v -> service.choose(id));
            ui.targets.addView(item);
        }
    }

    void render(String target, Bundle state) {
        ui.handle.setText(context.getString(R.string.drag, target));
        ui.targets.setVisibility(View.GONE);
        latest = state;
        boolean editable = state.getBoolean("editable");
        if (!editable) closeInput();
        ui.actions.setVisibility(editing == null ? View.VISIBLE : View.GONE);
        enable(ui.actions, true);
        intercepting = state.getBoolean("picking");
        boolean preview = state.getBoolean("previewing");
        boolean whole = state.getBoolean("whole");
        ui.pick.setSelected(intercepting);
        ui.pick.setText(intercepting ? R.string.cancel_pick : R.string.pick);
        ui.preview.setSelected(preview);
        ui.preview.setText(preview ? R.string.revert : R.string.preview);
        ui.whole.setSelected(whole);
        ui.whole.setEnabled(!intercepting);
        ui.whole.setText(whole ? R.string.cancel_whole : R.string.whole);
        ui.filters.setVisibility(editable ? View.VISIBLE : View.GONE);
        enable(ui.filters, !preview);
        boolean item = state.getBoolean("item");
        ui.itemOptions.setVisibility(state.getBoolean("itemAvailable") ? View.VISIBLE : View.GONE);
        ui.byItem.setSelected(item);
        ui.itemRoot.setEnabled(item && !preview);
        ui.itemRoot.setSelected(state.getBoolean("itemRoot"));
        ui.matchType.setEnabled(item && !preview && state.containsKey("viewType"));
        ui.matchType.setSelected(state.getBoolean("matchType"));
        ui.matchType.setText(state.containsKey("viewType")
                ? context.getString(R.string.match_item_type, state.getInt("viewType"))
                : context.getString(R.string.no_item_type));
        ui.matchPath.setText(item ? R.string.relative_path : R.string.absolute_path);
        ui.matchParentType.setSelected(state.getBoolean("parent"));
        ui.matchPath.setSelected(state.getBoolean("path"));
        ui.matchAll.setSelected(state.getBoolean("all"));
        showCondition(ui.matchText, "text", R.string.element_text);
        showCondition(ui.matchDescription, "description", R.string.element_description);
        boolean evidence = state.getBoolean("evidence");
        ui.evidence.setVisibility(editable || evidence ? View.VISIBLE : View.GONE);
        ui.evidence.setEnabled(!preview && !intercepting);
        ui.evidence.setSelected(evidence);
        ui.evidence.setText(evidence ? R.string.unset_evidence : R.string.set_evidence);
        ui.scope.setText(state.getString("scope"));
        ui.preview.setEnabled(!whole && !intercepting && (preview || state.getBoolean("canPreview")));
        ui.save.setText(whole ? R.string.save_window : R.string.save);
        ui.save.setEnabled(!intercepting && state.getBoolean("canSave"));
        ui.undo.setEnabled(!intercepting && state.getBoolean("canUndo"));
        String message = state.getString("message");
        String label = whole ? context.getString(R.string.window_scope)
                : state.getString("element", context.getString(R.string.no_selection));
        String summary = context.getString(R.string.window_summary,
                state.getString("window", context.getString(R.string.no_selection)), label);
        if (intercepting) summary = context.getString(R.string.pick_hint);
        ui.status.setText(TextUtils.isEmpty(message) ? summary : message + "\n" + summary);
    }

    void close() {
        closed = true;
        displays.unregisterDisplayListener(this);
        try {
            wm.removeViewImmediate(ui.getRoot());
        } catch (IllegalArgumentException notAttached) {
            // A permission revocation can already have removed the window.
        }
    }
}
