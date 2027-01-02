package com.firesahc.xposed.godmodepro.manager.overlay;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;

import com.firesahc.xposed.godmodepro.ipc.EditorCommand;
import com.firesahc.xposed.godmodepro.R;

import java.util.List;

import static android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
import static com.firesahc.xposed.godmodepro.manager.overlay.EditorPages.Panel;

/** A real, bounded overlay. Hit testing and highlighting stay inside the selected application. */
final class EditorWindow implements DisplayManager.DisplayListener,
        SharedPreferences.OnSharedPreferenceChangeListener {
    interface Events {
        void finish(int reason);
        void choose(String id);
        void follow();
        long session();
        void runCommand(String action);
    }

    private final Events events;
    private final Context context;
    private final WindowManager wm;
    private final DisplayManager displays;
    private final WindowManager.LayoutParams params;
    private final EditorToolbar ui;
    private final EditorOperation operation;
    private static final String OPERATION = "operation";
    private final Point origin = new Point();
    private int hint = R.string.checking_status;
    private List<String> options;
    private final ElementNavigator navigator;
    private String target;
    private String page;
    private EditorPages pages = new EditorPages();
    private boolean dragging, busy, folded;
    private final int touchSlop;
    private final int night;
    private final float fontScale;
    private boolean closed;
    private String editing;
    private EditorCommands.Input input;
    private boolean returningFocus, picking;
    private EditorOperation.Input recoverable;
    private Bundle latest;
    private int maxWidth, maxHeight;
    private float touchX, touchY;

    EditorWindow(EditorService service) {
        this(service, service);
    }

    // Drag deltas use screen X measured from the physical left edge in both directions.
    @SuppressLint("RtlHardcoded")
    EditorWindow(Context service, Events events) {
        this.events = events;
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
        ui = new EditorToolbar(context, this);
        operation = ui.getOperation();
        navigator = ui.getNavigator();
    }

    void command(String action) {
        if (!closed && !picking && !busy && !folded && latest != null) events.runCommand(action);
    }

    private EditorCommands.Input owner(String id, Bundle state) {
        String current = state.getString("page");
        boolean evidence = "evidence".equals(current);
        return new EditorCommands.Input(events.session(), id, state.getLong("windowId"), current,
                state.getString("selectionId"), state.getString("selectionMode"), state.getString("evidenceRole"),
                evidence ? state.getInt("evidenceSlot") : -1,
                evidence ? state.getLong("version") : 0, evidence ? state.getInt("position", -1) : -1);
    }

    boolean sameInput(String id, Bundle state) {
        return input != null && input.equals(owner(id, state));
    }

    private boolean validInput() {
        if (closed || busy || latest == null || !editing()) return false;
        if (sameInput(target, latest)) return true;
        cancelInput();
        return false;
    }

    void submit(String action) {
        if (OPERATION.equals(editing) && validInput())
            command(EditorCommand.selected("op:set", input.selection(), input.mode(), action));
    }

    void pickImage() {
        if (OPERATION.equals(editing) && validInput())
            command(EditorCommand.selected("op:pick", input.selection(), input.mode(), null));
    }

    void choose(String id) {
        if (closed || busy) return;
        if (id == null) events.follow();
        else if (options != null && options.contains(id)) events.choose(id);
    }

    void exit() { if (!closed) events.finish(0); }

    void back() {
        if (busy || closed || navigator.tracking()) return;
        if (editing()) cancelInput();
        else if (pages.panel() != Panel.MAIN) open(Panel.MAIN);
        else if ("evidence".equals(page)) candidate("cancelEvidence");
        else command("back");
    }

    void resumeInput() {
        if (recoverable == null || busy || latest == null || !latest.getBoolean("imageCapable")) return;
        var input = recoverable;
        openOperation(false);
        if (OPERATION.equals(editing)) operation.restoreInput(input);
    }

    void chooseRange(String next) {
        if (busy || latest == null || latest.getBoolean("previewing") || pages.panel() != Panel.RANGE) return;
        String action = EditorRange.command(latest.getString("selectionId"), latest.getString("selectionMode"),
                next, latest.getString("feedAvailability"));
        if (action != null) command(action);
    }

    void toggle(String key, boolean checked) {
        if (!busy && latest != null && checked != latest.getBoolean(key)) condition(key);
    }

    void candidate(String action) {
        if (busy || latest == null) return;
        command(EditorCommands.candidate(action, latest.getLong("version"), latest.getInt("position", -1)));
    }

    private void condition(String options) {
        String action = EditorCommands.condition(page, latest.getLong("version"), latest.getInt("position", -1),
                latest.getString("selectionId"), latest.getString("selectionMode"), options);
        if (action != null) command(action);
    }

    void chooseApplication() {
        if (!closed && !busy && !folded && "windows".equals(page) && pages.panel() == Panel.MAIN)
            events.choose(null);
    }

    void switchTarget() {
        if (!closed && !busy && !folded && latest == null && options == null) events.choose(null);
    }

    void fold(boolean collapse) {
        if (collapse) {
            navigator.finish();
            if (editing != null) {
                returningFocus = true;
                releaseInputFocus();
            }
        }
        folded = collapse;
        drawPage();
        int width = params.width;
        measureDisplay();
        // Keep the nearest edge anchored when the capsule changes width.
        if (params.x * 2 + width > maxWidth) params.x += width - params.width;
        reposition();
        if (editing()) focusInput();
    }

    void open(Panel panel) {
        if (busy || latest == null || navigator.tracking()) return;
        int scroll = pages.navigate(panel, ui.savedScroll());
        drawPage();
        ui.restoreScroll(scroll);
    }

    void openOperation(boolean remove) {
        if (busy || latest == null || navigator.tracking()) return;
        try {
            operation.load(latest.getString(OPERATION), remove, latest);
        } catch (IllegalArgumentException invalid) {
            ui.error();
            return;
        }
        pages.rememberScroll(ui.savedScroll());
        recoverable = null;
        input = owner(target, latest);
        editing = OPERATION;
        drawPage();
        ui.restoreScroll(0);
        focusInput();
    }

    void picking(boolean active) {
        picking = active;
        if (active) releaseInputFocus();
        ui.getRoot().setVisibility(active ? View.GONE : View.VISIBLE);
        drawPage();
        if (!active && editing()) focusInput();
    }

    boolean picked(EditorCommands.ImageRequest request, String id, Bundle state) {
        if (closed || !picking || !OPERATION.equals(editing) || operation.removing()
                || !operation.getImageCapable() || latest == null || !sameInput(id, latest)) return false;
        var recovery = request.reply(events.session(), state.getString("restoredPick"),
                state.getString("reselectTicket"));
        if (recovery == EditorCommands.ImageRequest.Recovery.RESELECT && "windows".equals(state.getString("page"))) {
            recoverable = operation.inputWithPickedImage(request.image());
            return false;
        }
        if (recovery != EditorCommands.ImageRequest.Recovery.RESTORE || !sameInput(id, state)
                || !state.getBoolean("editable") || !state.getBoolean("imageCapable")) return false;
        if (request.image() != null) operation.setImage(request.image());
        return true;
    }

    void operationReply(Bundle state) {
        if (state.getBoolean("opAccepted")) {
            closeInput();
            ui.restoreScroll(pages.scroll());
        }
        else if (OPERATION.equals(editing)) {
            String message = state.getString("message", "");
            operation.showError(message.isEmpty() ? context.getString(R.string.op_error) : message);
        }
    }

    void openInput(String key) {
        if (closed || busy || latest == null || pages.panel() != Panel.CONDITIONS || editing != null) return;
        pages.rememberScroll(ui.savedScroll());
        input = owner(target, latest);
        editing = key;
        ui.getInput().load(key, latest);
        focusInput();
        drawPage();
        ui.restoreScroll(0);
    }

    private void focusInput() {
        if (picking || OPERATION.equals(editing) && operation.removing()) return;
        params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        reposition();
    }

    private void releaseInputFocus() {
        context.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(ui.getRoot().getWindowToken(), 0);
        View focused = ui.getRoot().findFocus();
        if (focused != null) focused.clearFocus();
        params.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        reposition();
    }

    private void closeInput() {
        if (editing == null) return;
        if (OPERATION.equals(editing)) operation.clearSensitiveInput();
        editing = null;
        input = null;
        returningFocus = false;
        releaseInputFocus();
        ui.getInput().clear();
    }

    void cancelInput() {
        closeInput();
        drawPage();
        ui.restoreScroll(pages.scroll());
    }

    void apply(String options) {
        if (OPERATION.equals(editing) || !validInput()) return;
        String action = EditorCommands.condition(input.page(), input.version(), input.position(),
                input.selection(), input.mode(), options);
        cancelInput();
        if (action != null) command(action);
    }

    void show() {
        measureDisplay();
        params.x = (maxWidth - params.width) / 2;
        params.y = maxHeight / 8;
        drawPage();
        attach();
    }

    private void attach() {
        ui.getRoot().addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l != oldR - oldL || b - t != oldB - oldT) v.post(this::reposition);
        });
        params.alpha = EditorSettings.toolbarAlpha(EditorSettings.toolbarTransparency(context));
        wm.addView(ui.getRoot(), params);
        ui.start();
        EditorSettings.preferences(context).registerOnSharedPreferenceChangeListener(this);
        displays.registerDisplayListener(this, null);
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (closed || (key != null && !EditorSettings.TRANSPARENCY.equals(key))) return;
        params.alpha = EditorSettings.toolbarAlpha(EditorSettings.toolbarTransparency(context));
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

    boolean drag(MotionEvent event) {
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
                    chooseApplication();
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
            events.finish(R.string.safety_stop);
        }
    }

    @Override public void onDisplayAdded(int id) {}
    @Override public void onDisplayRemoved(int id) {
        if (id == Display.DEFAULT_DISPLAY) events.finish(R.string.safety_stop);
    }
    @Override public void onDisplayChanged(int id) {
        if (id != Display.DEFAULT_DISPLAY || closed) return;
        measureDisplay();
        reposition();
    }

    void busy() {
        busy = true;
        drawPage();
    }

    void noConnection() { disconnected(R.string.disconnected_hint, false); }

    void selectionFailed() { disconnected(R.string.selection_failed, false); }

    void waiting() { disconnected(R.string.waiting_hint, false); }

    private void disconnected(int hint, boolean manual) {
        recoverable = null;
        closeInput();
        navigator.cancel();
        if (latest != null) ui.restoreScroll(0);
        latest = null;
        target = null;
        page = null;
        busy = false;
        pages.open(Panel.MAIN);
        this.hint = hint;
        if (!manual) options = null;
        drawPage();
    }

    void showTargets(List<String> ids) {
        options = List.copyOf(ids);
        disconnected(ids.isEmpty() ? R.string.empty_targets : R.string.selection_hint, true);
    }

    /** True only if this reply can deliver its receipt in the visible feedback area. */
    boolean render(String id, Bundle state) {
        String next = state.getString("page", "");
        boolean windows = "windows".equals(next);
        boolean elements = "elements".equals(next);
        boolean evidence = "evidence".equals(next);
        boolean whole = "whole".equals(next);
        if (!windows && !elements && !evidence && !whole) {
            events.finish(R.string.safety_stop);
            return false;
        }
        if (navigator.tracking() && next.equals(page) && id.equals(target)
                && latest != null && latest.getLong("version") == state.getLong("version")) {
            // Keep the controls stationary and preserve the touch stream during live browsing.
            ui.browse(state);
            return false;
        }
        busy = false;
        returningFocus = false;
        boolean reconnected = !id.equals(target);
        String previousRole = latest == null ? null : latest.getString("evidenceRole");
        String nextRole = state.getString("evidenceRole");
        boolean changed = !next.equals(page) || reconnected || !TextUtils.equals(previousRole, nextRole);
        if (!changed && evidence && latest != null && pages.panel() == Panel.CONDITIONS) {
            changed = latest.getLong("version") != state.getLong("version")
                    || latest.getInt("evidenceSlot") != state.getInt("evidenceSlot")
                    || latest.getInt("position") != state.getInt("position");
        }
        if (!changed && (windows || whole) && latest != null) {
            boolean lostMarker = state.getBoolean("evidenceInvalid") && !latest.getBoolean("evidenceInvalid")
                    || state.getBoolean("evidence2Invalid") && !latest.getBoolean("evidence2Invalid");
            changed = latest.getLong("windowId") != state.getLong("windowId")
                    || pages.panel() == Panel.WINDOW_DETAILS && (state.getInt("windowCount") == 0 || lostMarker);
        }
        if (editing != null && !sameInput(id, state)) closeInput();
        if (reconnected || whole || (!picking && "elements".equals(page) && windows)) recoverable = null;
        options = null;
        int scroll = 0;
        if (changed) {
            boolean sameWindow = !reconnected && latest != null && latest.getLong("windowId") == state.getLong("windowId");
            boolean returnToFilters = sameWindow && state.getBoolean("editable")
                    && EditorPages.parentOf(next, nextRole, previousRole);
            if (sameWindow && EditorPages.parentOf(page, previousRole, nextRole))
                pages.rememberDescendantOrigin(ui.savedScroll());
            scroll = pages.remotePage(returnToFilters);
            closeInput();
            navigator.cancel();
        }
        page = next;
        target = id;
        if (!(elements || evidence) || !state.getBoolean("editable")) {
            closeInput();
            if ((elements || evidence) && pages.panel() != Panel.DETAILS) pages.open(Panel.MAIN);
        }
        boolean delivered = !closed && ui.showsReceipt(state, pages.panel(), editing, folded, picking);
        latest = delivered ? state : EditorFeedback.withoutReceipt(state);
        drawPage();
        if (changed) ui.restoreScroll(scroll);
        return delivered;
    }

    private void drawPage() {
        if (closed) return;
        if (OPERATION.equals(editing)) operation.setBusy(busy);
        ui.present(target, latest, pages.panel(), editing, folded, busy, picking,
                recoverable != null, options, hint);
    }

    boolean needsNewTheme(Configuration config) {
        return night != (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) || fontScale != config.fontScale;
    }

    // The service owns the connection. Reinflate only the manager views on theme/font changes.
    void replace(EditorWindow old) {
        old.navigator.finish();
        int scroll = old.ui.savedScroll();
        if (OPERATION.equals(old.editing)) operation.restore(old.operation);
        else if (old.editing != null) ui.getInput().restore(old.ui.getInput());
        old.close();
        if (old.latest != null) {
            render(old.target, old.latest);
            pages = old.pages;
            recoverable = old.recoverable;
            editing = old.editing;
            input = old.input;
            if (editing != null && !sameInput(target, latest)) closeInput();
            picking = old.picking;
            if (picking) ui.getRoot().setVisibility(View.GONE);
        } else {
            hint = old.hint;
            options = old.options;
        }
        folded = old.folded;
        returningFocus = old.returningFocus;
        busy = old.busy;
        drawPage();
        measureDisplay();
        params.x = old.params.x;
        params.y = old.params.y;
        ui.restoreScroll(scroll);
        attach();
        if (editing()) focusInput();
    }

    void close() {
        if (closed) return;
        navigator.cancel();
        closed = true;
        EditorSettings.preferences(context).unregisterOnSharedPreferenceChangeListener(this);
        displays.unregisterDisplayListener(this);
        try {
            wm.removeViewImmediate(ui.getRoot());
        } catch (IllegalArgumentException notAttached) {
            // A permission revocation can already have removed the window.
        } finally {
            ui.close();
        }
    }
}
