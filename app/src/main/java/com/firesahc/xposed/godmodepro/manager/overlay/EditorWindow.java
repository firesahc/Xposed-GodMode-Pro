package com.firesahc.xposed.godmodepro.manager.overlay;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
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
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.CompoundButton;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorTargetBinding;
import com.firesahc.xposed.godmodepro.databinding.EditorToolbarBinding;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
import static com.firesahc.xposed.godmodepro.manager.overlay.EditorPages.Panel;

/** A real, bounded overlay. Hit testing and highlighting stay inside the selected application. */
final class EditorWindow implements DisplayManager.DisplayListener,
        SharedPreferences.OnSharedPreferenceChangeListener {
    private final EditorService service;
    private final Context context;
    private final WindowManager wm;
    private final DisplayManager displays;
    private final WindowManager.LayoutParams params;
    private final EditorToolbarBinding ui;
    private final EditorContent content;
    private final EditorOperation operation;
    private static final String OPERATION = "operation";
    private final Point origin = new Point();
    private final ExecutorService labels = Executors.newSingleThreadExecutor();
    private List<String> options;
    private final ElementNavigator navigator;
    private String target;
    private String page;
    private EditorPages pages = new EditorPages();
    private boolean dragging, busy, folded;
    private String application;
    private Drawable applicationIcon;
    private final int touchSlop;
    private final int night;
    private final float fontScale;
    private boolean closed;
    private String editing;
    private boolean returningFocus, picking;
    private EditorOperation.Input recoverable;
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
        context = new ContextThemeWrapper(window, R.style.Theme_GodModePro_Editor);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        Configuration config = context.getResources().getConfiguration();
        night = config.uiMode & Configuration.UI_MODE_NIGHT_MASK;
        fontScale = config.fontScale;
        wm = window.getSystemService(WindowManager.class);
        params = new WindowManager.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT,
                TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.setFitInsetsTypes(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        params.setTitle("GodMode Pro");
        ui = EditorToolbarBinding.inflate(LayoutInflater.from(context));
        content = new EditorContent(ui);
        operation = new EditorOperation(ui.operationEditor, action -> {
            if (!busy && latest != null) service.runCommand("op:set:" + latest.getString("selectionId") + ":" + action);
        }, () -> {
            if (!busy && latest != null) service.pickImage(latest.getString("selectionId"));
        });
        navigator = new ElementNavigator(ui.navigator, service::runCommand);
        bind();
    }

    @SuppressLint("ClickableViewAccessibility")
    private void bind() {
        ui.handle.setText(R.string.choose_target);
        ui.handle.setOnTouchListener((view, event) -> drag(event));
        ui.handle.setOnClickListener(v -> chooseApplication());
        ui.down.setOnTouchListener((view, event) -> drag(event));
        ui.down.setOnClickListener(v -> chooseApplication());
        ui.exit.setOnClickListener(v -> service.finish(0));
        ui.collapse.setOnClickListener(v -> fold(!folded));
        ui.switchTarget.setOnClickListener(v -> service.choose(null));
        ui.follow.setOnClickListener(v -> service.follow());
        ui.recognition.windowSummary.setOnClickListener(v -> open(Panel.WINDOW_DETAILS));
        ui.recognition.windowPrev.setOnClickListener(v -> service.runCommand("windowPrev"));
        ui.recognition.windowNext.setOnClickListener(v -> service.runCommand("windowNext"));
        ui.whole.setOnClickListener(v -> service.runCommand("whole"));
        ui.enterElements.setOnClickListener(v -> service.runCommand("enterElements"));
        ui.back.setOnClickListener(v -> {
            if (editing()) cancelInput();
            else if (pages.panel() != Panel.MAIN) open(Panel.MAIN);
            else if ("evidence".equals(page)) candidate("cancelEvidence");
            else service.runCommand("back");
        });
        ui.done.setOnClickListener(v -> open(Panel.MAIN));
        ui.navigator.summary.setOnClickListener(v -> open(Panel.DETAILS));
        ui.recognition.beginEvidence.getRoot().setOnClickListener(v -> service.runCommand("beginEvidence"));
        ui.recognition.clearEvidence.setOnClickListener(v -> service.runCommand("clearEvidence"));
        ui.confirmEvidence.setOnClickListener(v -> candidate("confirmEvidence"));
        ui.cancelEvidence.setOnClickListener(v -> candidate("cancelEvidence"));
        ui.conditions.setOnClickListener(v -> open(Panel.CONDITIONS));
        ui.filters.beginDescendant.getRoot().setOnClickListener(v -> candidate("beginDescendant"));
        ui.filters.clearDescendant.setOnClickListener(v -> candidate("clearDescendant"));
        ui.remove.setOnClickListener(v -> openOperation(true));
        ui.modify.setOnClickListener(v -> openOperation(false));
        ui.resumeInput.setOnClickListener(v -> {
            if (recoverable == null || busy || latest == null || !latest.getBoolean("imageCapable")) return;
            var input = recoverable;
            openOperation(false);
            if (OPERATION.equals(editing)) operation.restoreInput(input);
        });
        ui.range.setOnClickListener(v -> open(Panel.RANGE));
        ui.preview.setOnClickListener(v -> service.runCommand("preview"));
        ui.filters.matchText.getRoot().setOnClickListener(v -> openInput("text"));
        ui.filters.matchDescription.getRoot().setOnClickListener(v -> openInput("description"));
        bindSwitch(ui.filters.matchParentType, "parent");
        bindSwitch(ui.filters.matchPath, "path");
        ui.rangePanel.matchUnique.setOnClickListener(v -> chooseRange(EditorRange.UNIQUE));
        ui.rangePanel.matchFeed.setOnClickListener(v -> {
            if (latest != null && !EditorRange.feed(latest.getString("selectionMode"))) chooseRange(EditorRange.ELEMENT);
        });
        ui.rangePanel.feedElement.setOnClickListener(v -> chooseRange(EditorRange.ELEMENT));
        ui.rangePanel.feedRoot.setOnClickListener(v -> chooseRange(EditorRange.ROOT));
        ui.conditionEditor.cancelCondition.setOnClickListener(v -> cancelInput());
        ui.conditionEditor.ignore.setOnClickListener(v -> apply("IGNORE"));
        ui.conditionEditor.exact.setOnClickListener(v -> apply("EXACT"));
        ui.conditionEditor.contains.setOnClickListener(v -> apply("CONTAINS"));
        ui.conditionEditor.prefix.setOnClickListener(v -> apply("PREFIX"));
        ui.conditionEditor.suffix.setOnClickListener(v -> apply("SUFFIX"));
        ui.undo.setOnClickListener(v -> service.runCommand("undo"));
        ui.save.setOnClickListener(v -> service.runCommand("save"));
    }

    private void chooseRange(String next) {
        if (busy || latest == null || latest.getBoolean("previewing") || pages.panel() != Panel.RANGE) return;
        String action = EditorRange.command(latest.getString("selectionId"), latest.getString("selectionMode"),
                next, latest.getString("feedAvailability"));
        // RadioButton checks itself before onClick. Keep the acknowledged choice until the reply.
        EditorRange.render(ui.rangePanel, latest, true);
        if (action != null) service.runCommand(action);
    }

    private void bindSwitch(CompoundButton button, String key) {
        // A drag also changes the switch. Rendering a reply must never send another toggle.
        button.setOnCheckedChangeListener((view, checked) -> {
            if (!busy && latest != null && view.isEnabled() && checked != latest.getBoolean(key)) {
                condition(key);
            }
        });
    }

    private void candidate(String action) {
        if (busy || latest == null) return;
        service.runCommand(EditorCommands.candidate(action, latest.getLong("version"), latest.getInt("position", -1)));
    }

    private void condition(String options) {
        String action = EditorCommands.condition(page, latest.getLong("version"), latest.getInt("position", -1), options);
        if (action != null) service.runCommand(action);
    }

    static void show(View view, boolean shown) {
        view.setVisibility(shown ? View.VISIBLE : View.GONE);
    }

    private void chooseApplication() {
        if (!busy && !folded && "windows".equals(page) && pages.panel() == Panel.MAIN) service.choose(null);
    }

    private void fold(boolean collapse) {
        if (collapse) {
            navigator.finish();
            if (editing != null) {
                returningFocus = true;
                releaseInputFocus();
            }
        }
        folded = collapse;
        View toolbar = ui.getRoot();
        toolbar.setPaddingRelative(toolbar.getPaddingStart(), 0, toolbar.getPaddingEnd(),
                folded ? 0 : Math.round(4 * context.getResources().getDisplayMetrics().density));
        show(ui.body, !folded);
        show(ui.topDivider, !folded);
        ui.collapse.setImageResource(folded ? R.drawable.ic_tool_expand : R.drawable.ic_tool_collapse);
        ui.collapse.setContentDescription(context.getString(folded ? R.string.expand : R.string.collapse));
        if (latest != null) chrome();
        else {
            show(ui.status, !folded);
            show(ui.connection, !folded);
        }
        int width = params.width;
        measureDisplay();
        // Keep the nearest edge anchored when the capsule changes width.
        if (params.x * 2 + width > maxWidth) params.x += width - params.width;
        reposition();
        if (editing()) focusInput();
    }

    private void open(Panel panel) {
        if (busy || latest == null || navigator.tracking()) return;
        int scroll = pages.navigate(panel, ui.body.savedScroll());
        drawPage();
        ui.body.restoreScroll(scroll);
    }

    private void openOperation(boolean remove) {
        if (busy || latest == null || navigator.tracking()) return;
        try {
            operation.load(latest.getString(OPERATION), remove, latest);
        } catch (IllegalArgumentException invalid) {
            ui.status.setText(R.string.op_error);
            return;
        }
        pages.rememberScroll(ui.body.savedScroll());
        recoverable = null;
        editing = OPERATION;
        drawPage();
        ui.body.restoreScroll(0);
        focusInput();
    }

    void picking(boolean active) {
        picking = active;
        if (active) releaseInputFocus();
        show(ui.getRoot(), !active);
        if (!active && editing()) focusInput();
    }

    void picked(String image, boolean reselect) {
        if (!OPERATION.equals(editing) || operation.removing()) return;
        if (image != null) operation.setImage(image);
        if (reselect) recoverable = operation.input();
    }

    void operationReply(Bundle state) {
        if (state.getBoolean("opAccepted")) {
            closeInput();
            ui.body.restoreScroll(pages.scroll());
        }
        else if (OPERATION.equals(editing)) {
            String message = state.getString("message", "");
            operation.showError(message.isEmpty() ? context.getString(R.string.op_error) : message);
        }
    }

    private void openInput(String key) {
        pages.rememberScroll(ui.body.savedScroll());
        editing = key;
        drawPage();
        ui.body.restoreScroll(0);
        ui.conditionEditor.conditionInput.setText(latest.getString(key + "Value", latest.getString(key)));
        ui.conditionEditor.conditionInput.setHint("text".equals(key) ? R.string.element_text : R.string.element_description);
        focusInput();
        ui.conditionEditor.conditionInput.selectAll();
    }

    private void focusInput() {
        if (picking || OPERATION.equals(editing) && operation.removing()) return;
        params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        reposition();
        if (OPERATION.equals(editing)) return;
        ui.conditionEditor.conditionInput.requestFocus();
        ui.conditionEditor.conditionInput.post(() -> {
            if (!closed && editing())
                context.getSystemService(InputMethodManager.class).showSoftInput(ui.conditionEditor.conditionInput, 0);
        });
    }

    private void releaseInputFocus() {
        context.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(ui.conditionEditor.conditionInput.getWindowToken(), 0);
        View focused = ui.getRoot().findFocus();
        if (focused != null) focused.clearFocus();
        params.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        reposition();
    }

    private void closeInput() {
        if (editing == null) return;
        if (OPERATION.equals(editing)) operation.clearSensitiveInput();
        editing = null;
        returningFocus = false;
        releaseInputFocus();
        ui.conditionEditor.conditionInput.setText(null);
        ui.conditionEditor.getRoot().setVisibility(View.GONE);
        ui.operationEditor.getRoot().setVisibility(View.GONE);
    }

    private void cancelInput() {
        closeInput();
        drawPage();
        ui.body.restoreScroll(pages.scroll());
    }

    private void apply(String mode) {
        String value = "IGNORE".equals(mode) ? "" : ui.conditionEditor.conditionInput.getText().toString().trim();
        if (value.isEmpty() && !"IGNORE".equals(mode)) {
            ui.conditionEditor.conditionInput.setError(context.getString(R.string.condition_value));
            return;
        }
        String options = editing + ":" + mode + ":" + value;
        cancelInput();
        condition(options);
    }

    void show() {
        measureDisplay();
        params.x = (maxWidth - params.width) / 2;
        params.y = maxHeight / 8;
        attach();
    }

    private void attach() {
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

    boolean collapsed() { return folded; }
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
        float density = context.getResources().getDisplayMetrics().density;
        int margin = maxWidth > 300 * density ? Math.round(16 * density) : 0;
        params.width = Math.min(maxWidth - margin, Math.round(density * (folded ? 200 : 320)));
    }

    private boolean drag(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                dragging = false;
                touchX = event.getRawX();
                touchY = event.getRawY();
                origin.set(params.x, params.y);
            }
            case MotionEvent.ACTION_MOVE -> {
                if (!dragging && Math.hypot(event.getRawX() - touchX, event.getRawY() - touchY) <= touchSlop)
                    return true;
                dragging = true;
                params.x = origin.x + Math.round(event.getRawX() - touchX);
                params.y = origin.y + Math.round(event.getRawY() - touchY);
                reposition();
            }
            case MotionEvent.ACTION_UP -> {
                if (!dragging && Math.hypot(event.getRawX() - touchX, event.getRawY() - touchY) <= touchSlop)
                    ui.handle.performClick();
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
        busy = true;
        if (OPERATION.equals(editing)) operation.setBusy(true);
        ui.back.setEnabled(false);
        ui.down.setEnabled(false);
        enable(ui.actions, false);
        enable(ui.targets, false);
        enable(ui.connection, false);
        enable(ui.footer, false);
    }

    static void enable(ViewGroup group, boolean enabled) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View v = group.getChildAt(i);
            if (v instanceof ViewGroup inner && !v.isClickable()) enable(inner, enabled);
            else v.setEnabled(enabled);
        }
    }

    void noConnection() { disconnected(R.string.disconnected_hint, false); }

    void waiting() { disconnected(R.string.waiting_hint, false); }

    private void disconnected(int hint, boolean manual) {
        recoverable = null;
        closeInput();
        navigator.cancel();
        if (latest != null) ui.body.restoreScroll(0);
        latest = null;
        target = null;
        page = null;
        busy = false;
        pages.open(Panel.MAIN);
        applicationIcon = null;
        ui.handle.setTag(null);
        ui.handle.setCompoundDrawablesRelative(null, null, null, null);
        ui.handle.setContentDescription(context.getString(R.string.editor_handle));
        ui.handle.setText(manual ? R.string.choose_target : R.string.waiting_target);
        ui.status.setMinHeight(0);
        ui.status.setText(hint);
        ui.status.setTextColor(context.getColor(R.color.tool_secondary));
        show(ui.status, !folded);
        show(ui.connection, !folded);
        show(ui.back, false);
        show(ui.down, false);
        show(ui.footer, false);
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
            var row = EditorTargetBinding.inflate(LayoutInflater.from(context), ui.targets, false);
            int separator = id.lastIndexOf(':');
            show(row.targetPid, separator > 0);
            if (separator > 0) row.targetPid.setText(context.getString(R.string.editor_process_id, id.substring(separator + 1)));
            showApp(id, row);
            row.getRoot().setOnClickListener(v -> service.choose(id));
            ui.targets.addView(row.getRoot());
        }
    }

    private void showApp(String id, EditorTargetBinding row) {
        TextView view = row == null ? ui.handle : row.targetName;
        int separator = id.lastIndexOf(':');
        String name = separator > 0 ? id.substring(0, separator) : id;
        view.setTag(id);
        view.setCompoundDrawablesRelative(null, null, null, null);
        if (row == null) {
            application = name;
            applicationIcon = null;
        } else {
            view.setText(name);
        }
        labels.execute(() -> {
            try {
                var pm = context.getPackageManager();
                var info = pm.getApplicationInfo(name, 0);
                String label = info.loadLabel(pm).toString().trim();
                Drawable icon = info.loadIcon(pm);
                ui.getRoot().post(() -> {
                    if (closed || !id.equals(view.getTag())) return;
                    String title = label.isEmpty() ? name : label;
                    if (row == null && icon != null) {
                        int size = Math.round(context.getResources().getDisplayMetrics().density * 24);
                        icon.setBounds(0, 0, size, size);
                        view.setCompoundDrawablePadding(size / 3);
                    }
                    if (row == null) {
                        application = title;
                        applicationIcon = icon;
                        header();
                    } else {
                        view.setText(title);
                        row.targetIcon.setImageDrawable(icon);
                        row.targetPackage.setText(name);
                        show(row.targetPackage, !title.equals(name));
                    }
                });
            } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
                // Package visibility can prevent resolving the target. Keep the package name.
            }
        });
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
            content.renderElement(state);
            ui.navigator.summary.setEnabled(false);
            enable(ui.footer, false);
            enable(ui.elementPanel, false);
            enable(ui.operationPanel, false);
            ui.resumeInput.setEnabled(false);
            ui.back.setEnabled(false);
            if (elements) {
                ui.status.setMinHeight(ui.status.getHeight());
                ui.status.setText(R.string.editor_browsing);
                ui.status.setTextColor(context.getColor(R.color.tool_secondary));
            }
            return;
        }
        busy = false;
        returningFocus = false;
        boolean reconnected = !id.equals(target);
        String previousRole = latest == null ? null : latest.getString("evidenceRole");
        String nextRole = state.getString("evidenceRole");
        boolean changed = !next.equals(page) || reconnected || !TextUtils.equals(previousRole, nextRole);
        if (!changed && evidence && latest != null && pages.panel() == Panel.CONDITIONS) {
            changed = latest.getLong("version") != state.getLong("version")
                    || latest.getInt("position") != state.getInt("position");
        }
        if (!changed && (windows || whole) && latest != null) {
            boolean lostMarker = state.getBoolean("evidenceInvalid") && !latest.getBoolean("evidenceInvalid");
            changed = latest.getLong("windowId") != state.getLong("windowId")
                    || pages.panel() == Panel.WINDOW_DETAILS && (state.getInt("windowCount") == 0 || lostMarker);
        }
        if (OPERATION.equals(editing) && latest != null
                && !java.util.Objects.equals(latest.getString("selectionId"), state.getString("selectionId"))) {
            closeInput();
        }
        if (reconnected || whole || (!picking && "elements".equals(page) && windows)) recoverable = null;
        if (reconnected) showApp(id, null);
        int scroll = 0;
        if (changed) {
            boolean sameWindow = !reconnected && latest != null && latest.getLong("windowId") == state.getLong("windowId");
            boolean returnToFilters = sameWindow && state.getBoolean("editable")
                    && EditorPages.parentOf(next, nextRole, previousRole);
            if (sameWindow && EditorPages.parentOf(page, previousRole, nextRole))
                pages.rememberDescendantOrigin(ui.body.savedScroll());
            scroll = pages.remotePage(returnToFilters);
            closeInput();
            navigator.cancel();
        }
        page = next;
        target = id;
        latest = state;
        if (!(elements || evidence) || !state.getBoolean("editable")) {
            closeInput();
            if ((elements || evidence) && pages.panel() != Panel.DETAILS) pages.open(Panel.MAIN);
        }
        show(ui.targets, false);
        show(ui.connection, false);
        drawPage();
        if (changed) ui.body.restoreScroll(scroll);
    }

    private void header() {
        boolean windows = "windows".equals(page) && pages.panel() == Panel.MAIN;
        show(ui.back, !windows && !folded);
        show(ui.down, windows && !folded);
        int title = 0;
        if (!folded) {
            if ("evidence".equals(page) && pages.panel() == Panel.MAIN)
                title = latest.getBoolean("choosingDescendant") ? R.string.editor_descendant : R.string.editor_pick;
            else if ("whole".equals(page) && pages.panel() == Panel.MAIN) title = R.string.whole;
            else if (OPERATION.equals(editing)) title = operation.removing() ? R.string.remove_element : R.string.modify_element;
            else if (editing != null) title = "text".equals(editing) ? R.string.editor_text_match : R.string.editor_description_match;
            else title = switch (pages.panel()) {
                case CONDITIONS -> R.string.conditions;
                case RANGE -> R.string.target_range;
                case DETAILS -> R.string.editor_details;
                case WINDOW_DETAILS -> R.string.editor_window_details;
                case MAIN -> 0;
            };
        }
        String label = title == 0 ? application : context.getString(title);
        ui.handle.setText(label);
        ui.handle.setContentDescription(context.getString(R.string.condition_label, label,
                context.getString(windows && !folded ? R.string.editor_switch_hint : R.string.editor_handle)));
        ui.handle.setCompoundDrawablesRelative(title == 0 && !folded ? applicationIcon : null, null, null, null);
    }

    private void chrome() {
        header();
        boolean windows = "windows".equals(page);
        boolean details = pages.panel() == Panel.DETAILS || pages.panel() == Panel.WINDOW_DETAILS;
        show(ui.footer, !folded && !details && editing == null && (!windows || latest.getInt("windowCount") > 0
                || latest.getBoolean("canUndo")));
        show(ui.status, !folded && editing == null && ("elements".equals(page) && (!details || EditorFeedback.warning(latest))
                || !details && (windows || "whole".equals(page)
                || "evidence".equals(page) && pages.panel() == Panel.CONDITIONS) && ui.status.length() > 0));
    }

    private void markOperation(android.widget.TextView button, int label, boolean selected) {
        button.setSelected(selected);
        String name = context.getString(label);
        button.setText(selected ? context.getString(R.string.op_selected, name) : name);
        button.setTextColor(context.getColor(selected ? R.color.tool_primary : R.color.tool_secondary));
    }

    private void drawPage() {
        Bundle state = latest;
        boolean windows = "windows".equals(page);
        boolean elements = "elements".equals(page);
        boolean whole = "whole".equals(page);
        boolean evidence = "evidence".equals(page);
        boolean editable = (elements || evidence) && state.getBoolean("editable");
        boolean preview = state.getBoolean("previewing");
        boolean browsing = state.getBoolean("browsing");
        boolean hasWindow = state.getInt("windowCount") > 0;
        boolean main = elements && pages.panel() == Panel.MAIN;
        boolean pickingEvidence = evidence && pages.panel() == Panel.MAIN;
        boolean invalidEvidence = evidence && editable && !state.getBoolean("canConfirmEvidence");
        int invalidHint = state.getBoolean("canChooseDescendant") && !state.getBoolean("descendant")
                ? R.string.editor_evidence_container_hint : R.string.editor_invalid_evidence_conditions;
        boolean filters = (elements || evidence) && pages.panel() == Panel.CONDITIONS;
        boolean range = elements && pages.panel() == Panel.RANGE;
        boolean details = elements && pages.panel() == Panel.DETAILS;
        enable(ui.actions, true);
        enable(ui.footer, true);
        var recognition = pages.windowMode(page, hasWindow);
        ui.status.setMinHeight(0);
        if (recognition != EditorPages.Recognition.HIDDEN) content.renderWindow(state, recognition);
        else {
            String message = EditorFeedback.summary(state);
            if (filters && invalidEvidence && message.isEmpty())
                message = context.getString(invalidHint);
            ui.status.setText(message);
            ui.status.setTextColor(context.getColor(EditorFeedback.warning(state) ? R.color.tool_warning
                    : preview ? R.color.tool_primary : R.color.tool_secondary));
        }
        chrome();
        ui.down.setEnabled(true);
        show(ui.actions, editing == null);
        boolean operationForm = OPERATION.equals(editing);
        show(ui.operationEditor.getRoot(), operationForm);
        if (operationForm) operation.setBusy(busy);
        show(ui.conditionEditor.getRoot(), editing != null && !operationForm);
        show(ui.windowPanel, windows && hasWindow && pages.panel() == Panel.MAIN);
        show(ui.navigator.getRoot(), main || pickingEvidence);
        show(ui.evidencePanel, pickingEvidence);
        show(ui.evidenceHint, pickingEvidence);
        if (pickingEvidence) {
            String message = state.getString("message");
            int hint = state.getBoolean("choosingDescendant") ? R.string.choose_descendant : R.string.choose_evidence;
            if (invalidEvidence) hint = invalidHint;
            ui.evidenceHint.setText(TextUtils.isEmpty(message) ? context.getString(hint) : message);
            ui.evidenceHint.setTextColor(context.getColor(EditorFeedback.warning(state)
                    ? R.color.tool_warning : R.color.tool_secondary));
        }
        show(ui.elementPanel, main || pickingEvidence);
        show(ui.rangeDivider, main);
        show(ui.range, main);
        show(ui.filters.getRoot(), filters);
        show(ui.rangePanel.getRoot(), range);
        show(ui.details.getRoot(), details);
        show(ui.done, filters || range);
        show(ui.recognition.getRoot(), recognition != EditorPages.Recognition.HIDDEN);
        ui.save.setText(whole ? R.string.save_window : R.string.block_element);
        ui.back.setEnabled(!browsing);
        show(ui.undo, main || windows && state.getBoolean("canUndo"));
        show(ui.preview, main);
        show(ui.save, main || whole);
        ui.confirmEvidence.setEnabled(!browsing && state.getBoolean("canConfirmEvidence"));
        boolean canInspect = main && !browsing && state.getInt("position", -1) >= 0;
        show(ui.navigator.detailArrow, canInspect);
        ui.navigator.summary.setEnabled(canInspect);
        ui.navigator.summary.setClickable(canInspect);
        ui.navigator.summary.setFocusable(canInspect);
        if (main || pickingEvidence) content.renderElement(state);
        if (details) content.renderDetails(state);
        if (!operationForm) EditorInput.render(ui.conditionEditor, state, editing);
        navigator.render(state, (main || pickingEvidence) && !preview && !browsing);
        boolean enabled = editable && !preview && !browsing;
        show(ui.operationPanel, main);
        show(ui.resumeInput, main && recoverable != null && state.getBoolean("imageCapable"));
        ui.resumeInput.setEnabled(enabled);
        enable(ui.operationPanel, enabled && state.containsKey("located"));
        String command = state.getString(OPERATION, "");
        markOperation(ui.remove, R.string.remove, "op:gone".equals(command) || "op:invisible".equals(command));
        markOperation(ui.modify, R.string.modify, command.startsWith("op:modify:"));
        ui.conditions.setEnabled(enabled);
        ui.range.setText(EditorRange.feed(state.getString("selectionMode")) ? R.string.match_feed : R.string.match_unique);
        ui.range.setContentDescription(context.getString(R.string.condition_label,
                context.getString(R.string.target_range), ui.range.getText()));
        ui.range.setEnabled(enabled);
        if (filters) content.renderConditions(state, enabled);
        if (range) EditorRange.render(ui.rangePanel, state, enabled);
        boolean previewFirst = !preview && state.getBoolean("needsPreview") && state.getBoolean("canPreview");
        content.primary(ui.preview, previewFirst);
        content.primary(ui.save, !previewFirst && (whole || state.getBoolean("canSave")));
        ui.preview.setText(preview ? R.string.editor_cancel_preview : R.string.preview);
        boolean currentProtocol = !elements || state.containsKey("located");
        ui.preview.setEnabled(!browsing && (preview || currentProtocol && state.getBoolean("canPreview")));
        ui.save.setEnabled(currentProtocol && !browsing && state.getBoolean("canSave"));
        ui.undo.setEnabled(!browsing && state.getBoolean("canUndo"));
    }

    boolean needsNewTheme(Configuration config) {
        return night != (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) || fontScale != config.fontScale;
    }

    // The service owns the connection. Reinflate only the manager views on theme/font changes.
    void replace(EditorWindow old) {
        old.navigator.finish();
        int scroll = old.ui.body.savedScroll();
        String text = old.editing == null ? null : old.ui.conditionEditor.conditionInput.getText().toString();
        old.close();
        if (old.latest != null) {
            render(old.target, old.latest);
            pages = old.pages;
            recoverable = old.recoverable;
            editing = old.editing;
            picking = old.picking;
            if (picking) show(ui.getRoot(), false);
            if (OPERATION.equals(editing)) operation.restore(old.operation);
            else if (editing != null) {
                ui.conditionEditor.conditionInput.setHint("text".equals(editing) ? R.string.element_text : R.string.element_description);
                ui.conditionEditor.conditionInput.setText(text);
                ui.conditionEditor.conditionInput.setSelection(text.length());
            }
            drawPage();
        } else if (old.ui.targets.getVisibility() == View.VISIBLE && old.options != null) {
            showTargets(old.options);
        } else waiting();
        if (old.folded) fold(true);
        returningFocus = old.returningFocus;
        if (old.busy) busy();
        measureDisplay();
        params.x = old.params.x;
        params.y = old.params.y;
        attach();
        ui.body.restoreScroll(scroll);
        if (editing()) ui.getRoot().post(() -> { if (!closed && editing()) focusInput(); });
    }

    void close() {
        if (closed) return;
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
