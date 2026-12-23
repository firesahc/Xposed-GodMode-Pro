package com.firesahc.xposed.godmodepro.manager.overlay;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.drawable.Drawable;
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
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorToolbarBinding;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;

/** A real, bounded overlay. Hit testing and highlighting stay inside the selected application. */
final class EditorWindow implements DisplayManager.DisplayListener,
        SharedPreferences.OnSharedPreferenceChangeListener {
    private final EditorService service;
    private final Context context;
    private final WindowManager wm;
    private final DisplayManager displays;
    private final WindowManager.LayoutParams params;
    private final EditorToolbarBinding ui;
    private final Point origin = new Point();
    private final ExecutorService labels = Executors.newSingleThreadExecutor();
    private List<String> options;
    private final ElementNavigator navigator;
    private String target;
    private String page;
    private View expanded;
    private boolean closed;
    private String editing;
    private boolean returningFocus;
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
        navigator = new ElementNavigator(ui, service::runCommand);
        bind();
    }

    @SuppressLint("ClickableViewAccessibility")
    private void bind() {
        ui.handle.setText(context.getString(R.string.drag, context.getString(R.string.choose_target)));
        ui.handle.setOnTouchListener((view, event) -> drag(event));
        ui.exit.setOnClickListener(v -> service.finish(0));
        ui.collapse.setOnClickListener(v -> {
            boolean collapse = !collapsed();
            if (collapse) {
                navigator.finish();
                if (editing != null) {
                    returningFocus = true;
                    releaseInputFocus();
                }
            }
            ui.body.setVisibility(collapse ? View.GONE : View.VISIBLE);
            ui.collapse.setText(collapse ? R.string.expand : R.string.collapse);
            show(ui.back, !collapse && page != null && !"windows".equals(page));
            show(ui.chooseProcess, !collapse && "windows".equals(page));
            if (!collapse && editing != null) focusInput();
        });
        ui.chooseProcess.setOnClickListener(v -> service.choose(null));
        ui.switchTarget.setOnClickListener(v -> service.choose(null));
        ui.follow.setOnClickListener(v -> service.follow());
        ui.windowPrev.setOnClickListener(v -> service.runCommand("windowPrev"));
        ui.windowNext.setOnClickListener(v -> service.runCommand("windowNext"));
        ui.whole.setOnClickListener(v -> service.runCommand("whole"));
        ui.enterElements.setOnClickListener(v -> service.runCommand("enterElements"));
        ui.back.setOnClickListener(v -> {
            if (editing()) closeInput();
            else if (expanded != null) expand(null);
            else service.runCommand("evidence".equals(page) ? "cancelEvidence" : "back");
        });
        ui.beginEvidence.setOnClickListener(v -> service.runCommand("beginEvidence"));
        ui.clearEvidence.setOnClickListener(v -> service.runCommand("clearEvidence"));
        ui.confirmEvidence.setOnClickListener(v -> service.runCommand("confirmEvidence:"
                + latest.getLong("version") + ":" + latest.getInt("position")));
        ui.cancelEvidence.setOnClickListener(v -> service.runCommand("cancelEvidence"));
        ui.conditions.setOnClickListener(v -> expand(ui.filters));
        ui.range.setOnClickListener(v -> expand(ui.rangePanel));
        ui.enterElements.setSelected(true);
        ui.confirmEvidence.setSelected(true);
        ui.preview.setOnClickListener(v -> service.runCommand("preview"));
        ui.matchText.setOnClickListener(v -> openInput("text"));
        ui.matchDescription.setOnClickListener(v -> openInput("description"));
        ui.matchParentType.setOnClickListener(v -> service.runCommand("condition:parent"));
        ui.matchPath.setOnClickListener(v -> service.runCommand("condition:path"));
        ui.matchUnique.setOnClickListener(v -> {
            if (latest.getBoolean("all")) service.runCommand("condition:all");
        });
        ui.matchAll.setOnClickListener(v -> {
            if (!latest.getBoolean("all")) service.runCommand("condition:all");
        });
        ui.byItem.setOnClickListener(v -> service.runCommand("condition:item"));
        ui.itemRoot.setOnClickListener(v -> service.runCommand("condition:itemRoot"));
        ui.matchType.setOnClickListener(v -> service.runCommand("condition:matchType"));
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

    private static void show(View view, boolean shown) {
        view.setVisibility(shown ? View.VISIBLE : View.GONE);
    }

    private void expand(View panel) {
        expanded = panel == expanded ? null : panel;
        show(ui.filters, expanded == ui.filters);
        show(ui.rangePanel, expanded == ui.rangePanel);
        show(ui.recognition, "whole".equals(page) || expanded == ui.filters);
        ui.conditions.setSelected(expanded == ui.filters);
        ui.range.setSelected(expanded == ui.rangePanel);
    }

    private void openInput(String key) {
        editing = key;
        ui.actions.setVisibility(View.GONE);
        ui.conditionEditor.setVisibility(View.VISIBLE);
        ui.conditionInput.setText(latest.getString(key + "Value", latest.getString(key)));
        ui.conditionInput.setHint("text".equals(key) ? R.string.element_text : R.string.element_description);
        focusInput();
        ui.conditionInput.selectAll();
    }

    private void focusInput() {
        params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        reposition();
        ui.conditionInput.requestFocus();
        ui.conditionInput.post(() -> {
            if (!closed && editing())
                context.getSystemService(InputMethodManager.class).showSoftInput(ui.conditionInput, 0);
        });
    }

    private void releaseInputFocus() {
        context.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(ui.conditionInput.getWindowToken(), 0);
        ui.conditionInput.clearFocus();
        params.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        reposition();
    }

    private void closeInput() {
        if (editing == null) return;
        editing = null;
        returningFocus = false;
        releaseInputFocus();
        ui.conditionInput.setText(null);
        ui.conditionEditor.setVisibility(View.GONE);
        ui.actions.setVisibility(View.VISIBLE);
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
        button.setEnabled(button.isEnabled() && (!mode.isEmpty() || latest.getString(key) != null));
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
        params.alpha = EditorService.toolbarAlpha(EditorService.toolbarTransparency(service));
        wm.addView(ui.getRoot(), params);
        EditorService.preferences(service).registerOnSharedPreferenceChangeListener(this);
        displays.registerDisplayListener(this, null);
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (closed || (key != null && !EditorService.TRANSPARENCY.equals(key))) return;
        params.alpha = EditorService.toolbarAlpha(EditorService.toolbarTransparency(service));
        reposition();
    }

    boolean visible() {
        return ui.getRoot().isAttachedToWindow() && ui.getRoot().getWindowVisibility() == View.VISIBLE;
    }

    boolean collapsed() { return ui.body.getVisibility() != View.VISIBLE; }
    // Only a visible input can take focus from the foreground application.
    boolean editing() { return editing != null && !collapsed(); }
    // A foreground lookup started while the keyboard owned focus can complete after collapse.
    boolean keepInputOnMissingTarget() {
        boolean keep = editing() || returningFocus;
        returningFocus = false;
        return keep;
    }

    boolean draggingSlider() { return navigator.tracking(); }

    private void measureDisplay() {
        var metrics = wm.getCurrentWindowMetrics();
        var bars = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        maxWidth = Math.max(1, metrics.getBounds().width() - bars.left - bars.right);
        maxHeight = Math.max(1, metrics.getBounds().height() - bars.top - bars.bottom);
        params.width = Math.min(maxWidth, Math.round(context.getResources().getDisplayMetrics().density * 336));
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
        ui.back.setEnabled(false);
        ui.chooseProcess.setEnabled(false);
        enable(ui.actions, false);
        enable(ui.targets, false);
        enable(ui.connection, false);
        ui.chooseProcess.setEnabled(false);
    }

    private static void enable(ViewGroup group, boolean enabled) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View v = group.getChildAt(i);
            if (v instanceof ViewGroup inner) enable(inner, enabled);
            else v.setEnabled(enabled);
        }
    }

    void noConnection() { disconnected(R.string.disconnected_hint, false); }

    void waiting() { disconnected(R.string.waiting_hint, false); }

    private void disconnected(int hint, boolean manual) {
        closeInput();
        navigator.cancel();
        latest = null;
        target = null;
        page = null;
        ui.handle.setTag(null);
        ui.handle.setCompoundDrawablesRelative(null, null, null, null);
        ui.handle.setText(context.getString(R.string.drag,
                context.getString(manual ? R.string.choose_target : R.string.waiting_target)));
        ui.status.setText(hint);
        show(ui.status, true);
        show(ui.connection, true);
        show(ui.back, false);
        show(ui.chooseProcess, false);
        enable(ui.connection, true);
        show(ui.follow, manual);
        show(ui.switchTarget, !manual);
        show(ui.targets, manual);
        show(ui.actions, false);
    }

    void showTargets(List<String> ids) {
        disconnected(ids.isEmpty() ? R.string.empty_targets : R.string.selection_hint, true);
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
            showApp(item, id);
            item.setOnClickListener(v -> service.choose(id));
            ui.targets.addView(item);
        }
    }

    private void showApp(TextView view, String id) {
        int separator = id.lastIndexOf(':');
        String name = separator > 0 ? id.substring(0, separator) : id;
        view.setTag(id);
        view.setCompoundDrawablesRelative(null, null, null, null);
        view.setText(appLabel(view, id, name));
        labels.execute(() -> {
            try {
                var pm = context.getPackageManager();
                var info = pm.getApplicationInfo(name, 0);
                String label = info.loadLabel(pm).toString().trim();
                Drawable icon = info.loadIcon(pm);
                ui.getRoot().post(() -> {
                    if (closed || !id.equals(view.getTag())) return;
                    view.setText(appLabel(view, id, label.isEmpty() ? name : label));
                    if (icon != null) {
                        int size = Math.round(context.getResources().getDisplayMetrics().density * 24);
                        icon.setBounds(0, 0, size, size);
                        view.setCompoundDrawablePadding(size / 3);
                        view.setCompoundDrawablesRelative(icon, null, null, null);
                    }
                });
            } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
                // Package visibility can prevent resolving the target. Keep the package name.
            }
        });
    }

    private String appLabel(TextView view, String id, String label) {
        if (view == ui.handle) return context.getString(R.string.drag, label);
        int separator = id.lastIndexOf(':');
        return separator > 0 ? context.getString(R.string.target_process, label, id.substring(separator + 1)) : label;
    }

    void render(String id, Bundle state) {
        String next = state.getString("page", "");
        boolean windows = "windows".equals(next);
        boolean elements = "elements".equals(next);
        boolean evidence = "evidence".equals(next);
        boolean whole = "whole".equals(next);
        if (!windows && !elements && !evidence && !whole) {
            service.finish(R.string.safety_stop);
            return;
        }
        if (navigator.tracking() && next.equals(page) && id.equals(target)
                && latest != null && latest.getLong("version") == state.getLong("version")) {
            // Keep the controls stationary and preserve the touch stream during live browsing.
            renderElement(state);
            ui.save.setEnabled(false);
            ui.preview.setEnabled(false);
            ui.confirmEvidence.setEnabled(false);
            ui.undo.setEnabled(false);
            enable(ui.elementPanel, false);
            enable(ui.recognition, false);
            return;
        }
        returningFocus = false;
        boolean reconnected = !id.equals(target);
        if (reconnected) showApp(ui.handle, id);
        if (!next.equals(page) || reconnected) {
            closeInput();
            navigator.cancel();
            expand(null);
            ui.body.scrollTo(0, 0);
        }
        page = next;
        target = id;
        latest = state;
        boolean editable = elements && state.getBoolean("editable");
        if (!editable) closeInput();
        boolean preview = state.getBoolean("previewing");
        boolean browsing = state.getBoolean("browsing");
        boolean hasWindow = state.getInt("windowCount") > 0;
        show(ui.targets, false);
        show(ui.connection, false);
        show(ui.chooseProcess, windows && !collapsed());
        ui.chooseProcess.setEnabled(true);
        show(ui.actions, editing == null);
        enable(ui.actions, true);
        String message = state.getString("message");
        ui.status.setText(message);
        show(ui.status, !(windows && hasWindow) && !TextUtils.isEmpty(message));
        show(ui.windowBar, windows && state.getInt("windowCount") > 1);
        show(ui.windowPanel, windows && hasWindow);
        show(ui.windowLabel, hasWindow && !elements);
        show(ui.navigator, elements || evidence);
        show(ui.evidencePanel, evidence);
        show(ui.elementPanel, elements);
        show(ui.wholeHint, whole && TextUtils.isEmpty(message));
        ui.wholeHint.setText(state.getBoolean("canSave") ? R.string.whole_hint : R.string.window_required);
        show(ui.footer, !evidence && (!windows || state.getBoolean("canUndo")));
        show(ui.recognition, whole || elements && expanded == ui.filters);
        enable(ui.recognition, !preview && !browsing);
        ui.save.setText(whole ? R.string.save_window : R.string.block_element);
        show(ui.back, !windows && !collapsed());
        ui.back.setEnabled(!browsing);
        show(ui.undo, !whole);
        show(ui.preview, elements);
        show(ui.save, elements || whole);
        renderWindow(state, windows, evidence);
        ui.confirmEvidence.setEnabled(!browsing && state.getBoolean("canConfirmEvidence"));
        renderElement(state);
        navigator.render(state, (elements || evidence) && !preview && !browsing);
        renderConditions(state, editable && !preview && !browsing);
        ui.preview.setSelected(preview);
        ui.preview.setText(preview ? R.string.revert : R.string.preview);
        ui.preview.setEnabled(!browsing && (preview || state.getBoolean("canPreview")));
        ui.save.setEnabled(!browsing && state.getBoolean("canSave"));
        ui.undo.setEnabled(!browsing && state.getBoolean("canUndo"));
    }

    private void renderWindow(Bundle state, boolean windows, boolean evidence) {
        ui.windowPrev.setEnabled(state.getInt("windowIndex") > 0);
        ui.windowNext.setEnabled(state.getInt("windowIndex") + 1 < state.getInt("windowCount"));
        String kind = context.getString(switch (state.getString("windowKind", "")) {
            case "DIALOG" -> R.string.dialog_kind;
            case "POPUP" -> R.string.popup_kind;
            default -> R.string.page_kind;
        });
        ui.windowPosition.setText(context.getString(R.string.window_index, kind,
                state.getInt("windowIndex") + 1, state.getInt("windowCount")));
        String title = state.getString("windowTitle");
        String label = TextUtils.isEmpty(title) ? context.getString(R.string.window_unnamed) : title;
        if (evidence) label = context.getString(R.string.choose_evidence);
        else if (!windows || state.getInt("windowCount") == 1) label = context.getString(R.string.condition_label, kind, label);
        // Use the reserved title space for transient feedback without moving the window controls.
        boolean feedback = windows && !TextUtils.isEmpty(state.getString("message"));
        ui.windowLabel.setText(feedback ? state.getString("message") : label);
        ui.windowLabel.setTextColor(context.getColor(feedback ? R.color.gold : R.color.panel_hint));
        String host = state.getString("host", "");
        String match = state.getString("matchedTitle");
        String conditions = context.getString(R.string.window_host, host.substring(host.lastIndexOf('/') + 1));
        if (match != null) conditions += "\n" + context.getString(R.string.matched_title, match);
        ui.windowConditions.setText(conditions);
        boolean pinned = state.getBoolean("evidence");
        show(ui.evidenceLabel, pinned);
        ui.evidenceLabel.setText(context.getString(R.string.evidence_summary, state.getString("evidenceLabel", "")));
        ui.beginEvidence.setText(pinned ? R.string.change_evidence : R.string.set_evidence);
        show(ui.clearEvidence, pinned);
        ui.whole.setEnabled(state.getBoolean("canClose"));
    }

    private void renderElement(Bundle state) {
        String type = state.getString("elementClass");
        if (TextUtils.isEmpty(type)) {
            ui.elementLabel.setText(state.getString("element", ""));
            ui.elementId.setText(null);
            ui.elementContent.setText(null);
            return;
        }
        ui.elementLabel.setText(context.getString(R.string.current_element, type.substring(type.lastIndexOf('.') + 1)));
        String resource = state.getString("elementResource");
        ui.elementId.setText(TextUtils.isEmpty(resource) ? context.getString(R.string.no_element_id)
                : context.getString(R.string.element_id, resource.substring(resource.lastIndexOf('/') + 1)));
        String text = state.getString("elementText");
        String description = state.getString("elementDescription");
        String content = TextUtils.isEmpty(text) ? "" : context.getString(R.string.condition_label,
                context.getString(R.string.element_text), text);
        if (!TextUtils.isEmpty(description) && !description.equals(text)) {
            if (!content.isEmpty()) content += "  ";
            content += context.getString(R.string.condition_label, context.getString(R.string.element_description), description);
        }
        ui.elementContent.setText(content.isEmpty() ? context.getString(R.string.no_element_content) : content);
    }

    private void renderConditions(Bundle state, boolean enabled) {
        String type = state.getString("ruleClass");
        String resource = state.getString("ruleResource");
        String base = TextUtils.isEmpty(type) ? context.getString(R.string.no_element_rule)
                : context.getString(R.string.auto_element_class, type);
        if (!TextUtils.isEmpty(resource)) base += "\n" + context.getString(R.string.auto_element_id, resource);
        String structure = state.getString("ruleStructure");
        if (!TextUtils.isEmpty(structure)) base += "\n" + structure.trim();
        ui.baseConditions.setText(base);
        ui.conditions.setEnabled(enabled);
        ui.range.setEnabled(enabled);
        enable(ui.filters, enabled);
        enable(ui.rangePanel, enabled);
        boolean item = state.getBoolean("item");
        ui.itemOptions.setVisibility(state.getBoolean("itemAvailable") ? View.VISIBLE : View.GONE);
        ui.byItem.setSelected(item);
        ui.itemRoot.setEnabled(enabled && item);
        ui.itemRoot.setSelected(state.getBoolean("itemRoot"));
        ui.matchType.setEnabled(enabled && item && state.containsKey("viewType"));
        ui.matchType.setSelected(state.getBoolean("matchType"));
        ui.matchType.setText(state.containsKey("viewType")
                ? context.getString(R.string.match_item_type, state.getInt("viewType"))
                : context.getString(R.string.no_item_type));
        ui.matchPath.setText(item ? R.string.relative_path : R.string.absolute_path);
        ui.matchParentType.setSelected(state.getBoolean("parent"));
        ui.matchPath.setSelected(state.getBoolean("path"));
        ui.matchUnique.setSelected(!state.getBoolean("all"));
        ui.matchAll.setSelected(state.getBoolean("all"));
        showCondition(ui.matchText, "text", R.string.element_text);
        showCondition(ui.matchDescription, "description", R.string.element_description);
        ui.scope.setText(state.getString("scope"));
    }

    void close() {
        navigator.cancel();
        closed = true;
        EditorService.preferences(service).unregisterOnSharedPreferenceChangeListener(this);
        labels.shutdownNow();
        displays.unregisterDisplayListener(this);
        try {
            wm.removeViewImmediate(ui.getRoot());
        } catch (IllegalArgumentException notAttached) {
            // A permission revocation can already have removed the window.
        }
    }
}
