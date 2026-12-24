package com.firesahc.xposed.godmodepro.manager.overlay;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.MotionEvent;
import android.widget.ImageButton;
import android.widget.SeekBar;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorNavigatorBinding;

import java.util.function.Consumer;

/** Keeps one candidate version for a gesture. Only the final position requests a full draft. */
final class ElementNavigator implements SeekBar.OnSeekBarChangeListener {
    private final EditorNavigatorBinding ui;
    private final Consumer<String> command;
    private final Runnable repeat = this::step;
    private final Runnable seek = this::sendSeek;
    private long version;
    private int total;
    private int direction;
    private boolean tracking;
    private boolean queued;

    ElementNavigator(EditorNavigatorBinding ui, Consumer<String> command) {
        this.ui = ui;
        this.command = command;
        ui.slider.setOnSeekBarChangeListener(this);
        bind(ui.prev, -1);
        bind(ui.next, 1);
    }

    @SuppressLint("ClickableViewAccessibility")
    private void bind(ImageButton button, int delta) {
        button.setOnClickListener(v -> command.accept(delta > 0 ? "next" : "prev"));
        button.setOnLongClickListener(v -> {
            if (!tracking && v.isPressed()) {
                direction = delta;
                tracking = true;
                step();
            }
            return tracking;
        });
        button.setOnTouchListener((v, event) -> {
            if (direction == delta && (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL)) finish();
            return false;
        });
    }

    private void step() {
        if (!tracking || direction == 0) return;
        if (!(direction > 0 ? ui.next : ui.prev).isPressed()) {
            finish();
            return;
        }
        int position = ui.slider.getProgress() + direction;
        if (position < 0 || position >= total) {
            finish();
            return;
        }
        ui.slider.setProgress(position);
        sendSeek();
        ui.slider.postDelayed(repeat, 125);
    }

    boolean tracking() { return tracking; }

    void render(Bundle state, boolean enabled) {
        long current = state.getLong("version");
        if (tracking && current == version && enabled) return;
        cancel();
        version = current;
        total = state.getInt("total");
        int position = state.getInt("position", -1);
        ui.slider.setMax(Math.max(0, total - 1));
        ui.slider.setProgress(Math.max(0, position));
        ui.slider.setEnabled(enabled && total > 1);
        ui.prev.setEnabled(enabled && position > 0);
        ui.next.setEnabled(enabled && position + 1 < total);
        count(position);
    }

    private void count(int index) {
        ui.position.setText(ui.position.getResources().getString(R.string.element_index,
                total > 0 ? index + 1 : 0, total));
    }

    @Override public void onStartTrackingTouch(SeekBar bar) { tracking = true; }
    @Override public void onStopTrackingTouch(SeekBar bar) { if (tracking) finish(); }

    @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) {
        if (!user) return;
        count(progress);
        if (!tracking) {
            // Accessibility and keyboard changes have no touch lifecycle.
            command.accept("finish:" + version + ":" + progress);
        } else if (!queued) {
            queued = true;
            bar.postDelayed(seek, 48);
        }
    }

    private void sendSeek() {
        queued = false;
        count(ui.slider.getProgress());
        command.accept("seek:" + version + ":" + ui.slider.getProgress());
    }

    void finish() {
        if (!tracking) return;
        cancel();
        command.accept("finish:" + version + ":" + ui.slider.getProgress());
    }

    void cancel() {
        tracking = false;
        queued = false;
        direction = 0;
        ui.slider.removeCallbacks(seek);
        ui.slider.removeCallbacks(repeat);
    }
}
