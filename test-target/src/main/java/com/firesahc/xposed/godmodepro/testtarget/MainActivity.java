package com.firesahc.xposed.godmodepro.testtarget;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.RelativeLayout;
import android.widget.TextView;

/** Reports only what the Android host observes. No knowledge of the module or its rules. */
public class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Dialog dialog;
    private PopupWindow popup;
    private int created;
    private int dismissed;
    private int left;
    private int messages = 1;
    private int inbox = 1;
    private int right;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setDecorFitsSystemWindows(false);
        setContentView(R.layout.main);
        findViewById(R.id.dashboard).setOnApplyWindowInsetsListener((v, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        if (saved != null) {
            created = saved.getInt("created");
            dismissed = saved.getInt("dismissed");
            left = saved.getInt("left");
            right = saved.getInt("right");
        }
        refreshCounts();
        findViewById(R.id.update).setOnClickListener(v -> showDialogSample(R.string.update));
        findViewById(R.id.delete).setOnClickListener(v -> showDialogSample(R.string.delete));
        findViewById(R.id.custom_update).setOnClickListener(v -> showCustomSample(R.string.update));
        findViewById(R.id.custom_delete).setOnClickListener(v -> showCustomSample(R.string.delete));
        findViewById(R.id.popup_update).setOnClickListener(v -> showPopup(v, R.string.update));
        findViewById(R.id.popup_delete).setOnClickListener(v -> showPopup(v, R.string.delete));
        findViewById(R.id.popup_menu).setOnClickListener(v -> showPopup(v, 0));
        findViewById(R.id.sample_left).setOnClickListener(v -> {
            left++;
            refreshCounts();
        });
        findViewById(R.id.sample_right).setOnClickListener(v -> {
            right++;
            refreshCounts();
        });
        findViewById(R.id.hide_left).setOnClickListener(v ->
                findViewById(R.id.sample_left).setVisibility(View.INVISIBLE));
        findViewById(R.id.reset_left).setOnClickListener(v ->
                findViewById(R.id.sample_left).setVisibility(View.VISIBLE));
        findViewById(R.id.open_lists).setOnClickListener(v -> startActivity(new Intent(this, ListLabActivity.class)));
        setupMatchingSamples();
        setupPlainCards();
        findViewById(R.id.rebuild).setOnClickListener(v -> recreate());
        Button change = findViewById(R.id.switch_target);
        if (this instanceof SecondaryActivity) {
            this.<TextView>findViewById(R.id.process).setText(R.string.secondary);
            change.setText(R.string.finish);
            change.setOnClickListener(v -> finish());
        } else {
            change.setOnClickListener(v -> startActivity(new Intent(this, SecondaryActivity.class)));
        }
    }

    private void setupPlainCards() {
        LinearLayout cards = findViewById(R.id.plain_cards);
        for (int i = 0; i < 3; i++) {
            // Keep the selectable root distinct from the surrounding LinearLayouts.
            var card = new RelativeLayout(this);
            getLayoutInflater().inflate(R.layout.list_card, card, true);
            card.<TextView>findViewById(R.id.card_title).setText(getString(R.string.card_title, i + 1));
            ViewGroup badges = card.findViewById(R.id.badges);
            getLayoutInflater().inflate(R.layout.list_badge, badges, true);
            getLayoutInflater().inflate(R.layout.list_badge, badges, true);
            cards.addView(card, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        class Samples {
            int position = 1;
            boolean duplicate, twoCards, delayed;

            void render() {
                for (int i = 0; i < cards.getChildCount(); i++) {
                    boolean ad = i == position || twoCards && i == (position + 1) % cards.getChildCount();
                    ViewGroup badges = cards.getChildAt(i).findViewById(R.id.badges);
                    for (int j = 0; j < badges.getChildCount(); j++) {
                        TextView label = (TextView) badges.getChildAt(j);
                        label.setText(ad ? R.string.ad_tag : R.string.normal_tag);
                        label.setVisibility(!delayed && (j == 0 || ad && duplicate) ? View.VISIBLE : View.GONE);
                    }
                }
            }
        }
        Samples samples = new Samples();
        samples.render();
        findViewById(R.id.move_ad).setOnClickListener(v -> {
            samples.position = (samples.position + 1) % cards.getChildCount();
            samples.render();
        });
        findViewById(R.id.repeat_badge).setOnClickListener(v -> {
            samples.duplicate = !samples.duplicate;
            samples.render();
        });
        findViewById(R.id.repeat_ad).setOnClickListener(v -> {
            samples.twoCards = !samples.twoCards;
            samples.render();
        });
        findViewById(R.id.delay_ad).setOnClickListener(v -> {
            v.setEnabled(false);
            samples.delayed = true;
            samples.render();
            handler.postDelayed(() -> {
                samples.delayed = false;
                samples.render();
                v.setEnabled(true);
            }, 2000);
        });
    }

    private void setupMatchingSamples() {
        TextView message = findViewById(R.id.message);
        message.setText(getString(R.string.message, messages));
        message.setContentDescription(getString(R.string.message_description, inbox));
        findViewById(R.id.change_text).setOnClickListener(v ->
                message.setText(getString(R.string.message, ++messages)));
        findViewById(R.id.change_description).setOnClickListener(v -> {
            message.setContentDescription(getString(R.string.message_description, ++inbox));
            message.requestLayout();
        });

        LinearLayout batch = findViewById(R.id.batch);
        addAction(batch, new FrameLayout(this));
        addAction(batch, new LinearLayout(this));
        findViewById(R.id.resize_batch).setOnClickListener(v -> afterDelay(v, () -> {
            if (batch.getChildCount() == 2) addAction(batch, new FrameLayout(this));
            else batch.removeViewAt(2);
        }));
        findViewById(R.id.replace_batch).setOnClickListener(v -> afterDelay(v, () -> {
            for (int i = 0; i < batch.getChildCount(); i++) {
                ViewGroup parent = (ViewGroup) batch.getChildAt(i);
                parent.removeAllViews();
                getLayoutInflater().inflate(R.layout.batch_action, parent, true);
            }
        }));

        LinearLayout swatches = findViewById(R.id.swatches);
        View spacer = new android.widget.Space(this);
        findViewById(R.id.move_swatches).setOnClickListener(v -> {
            if (spacer.getParent() == null) swatches.addView(spacer, 0, new LinearLayout.LayoutParams(0, 1, 1));
            else swatches.removeView(spacer);
        });
    }

    private void addAction(LinearLayout batch, ViewGroup parent) {
        getLayoutInflater().inflate(R.layout.batch_action, parent, true);
        batch.addView(parent, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    }

    private void afterDelay(View trigger, Runnable change) {
        trigger.setEnabled(false);
        handler.postDelayed(() -> {
            change.run();
            trigger.setEnabled(true);
        }, 10_000);
    }

    private void refreshCounts() {
        TextView summary = findViewById(R.id.summary);
        summary.setText(getString(R.string.summary, created, dismissed));
        TextView clicks = findViewById(R.id.clicks);
        clicks.setText(getString(R.string.clicks, left, right));
    }

    private void report(int event, int seq, String source) {
        refreshCounts();
        TextView latest = findViewById(R.id.latest);
        latest.setText(getString(event, seq, source));
    }

    private boolean shouldDelay() {
        return this.<CheckBox>findViewById(R.id.delay).isChecked();
    }

    private void showDialogSample(int title) {
        if (dialog != null) return;
        boolean delayed = shouldDelay();
        AlertDialog sample = new AlertDialog.Builder(this)
                .setTitle(delayed ? R.string.loading : title)
                .setMessage(R.string.dialog_detail)
                .setPositiveButton(R.string.close, null)
                .create();
        display(sample, "AlertDialog", delayed, () -> sample.setTitle(title));
    }

    private void showCustomSample(int title) {
        if (dialog != null) return;
        boolean delayed = shouldDelay();
        Dialog sample = new Dialog(this);
        sample.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        sample.setContentView(R.layout.sample_window);
        sample.findViewById(R.id.sample_left).setOnClickListener(v -> {
            left++;
            refreshCounts();
        });
        sample.findViewById(R.id.add_dialog).setVisibility(View.GONE);
        sample.findViewById(R.id.close).setOnClickListener(v -> sample.dismiss());
        sample.<TextView>findViewById(R.id.sample_detail).setText(R.string.custom_detail);
        TextView heading = sample.findViewById(R.id.sample_title);
        heading.setText(delayed ? R.string.loading : title);
        display(sample, "Dialog", delayed, () -> heading.setText(title));
    }

    private void display(Dialog sample, String type, boolean delayed, Runnable setTitle) {
        dialog = sample;
        int seq = ++created;
        report(R.string.created, seq, type);
        Runnable fill = () -> {
            if (sample.isShowing()) setTitle.run();
        };
        sample.setOnDismissListener(ignored -> {
            handler.removeCallbacks(fill);
            if (dialog == sample) dialog = null;
            dismissed++;
            report(R.string.dismissed, seq, type);
        });
        sample.show();
        if (delayed && sample.isShowing()) handler.postDelayed(fill, 1000);
    }

    private void showPopup(View anchor, int title) {
        if (popup != null) return;
        boolean delayed = title != 0 && shouldDelay();
        boolean focus = this.<CheckBox>findViewById(R.id.focusable).isChecked();
        ViewGroup row = (ViewGroup) anchor.getParent();
        View content = getLayoutInflater().inflate(R.layout.sample_window, row, false);
        PopupWindow sample = new PopupWindow(content, row.getWidth(),
                ViewGroup.LayoutParams.WRAP_CONTENT, focus);
        popup = sample;
        sample.setBackgroundDrawable(getDrawable(R.drawable.panel));
        sample.setElevation(12 * getResources().getDisplayMetrics().density);
        sample.setOutsideTouchable(false);
        sample.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
        content.findViewById(R.id.close).setOnClickListener(v -> sample.dismiss());
        content.findViewById(R.id.sample_left).setOnClickListener(v -> {
            left++;
            refreshCounts();
        });
        content.findViewById(R.id.add_dialog).setOnClickListener(v -> showDialogSample(R.string.delete));
        content.<TextView>findViewById(R.id.sample_detail).setText(R.string.popup_detail);
        TextView heading = content.findViewById(R.id.sample_title);
        if (title == 0) {
            heading.setVisibility(View.GONE);
            content.findViewById(R.id.sample_detail).setVisibility(View.GONE);
        } else {
            heading.setText(delayed ? R.string.loading : title);
        }
        Runnable fill = () -> {
            if (sample.isShowing()) heading.setText(title);
        };
        int seq = ++created;
        String type = focus ? "PopupWindow +" : "PopupWindow";
        report(R.string.created, seq, type);
        sample.setOnDismissListener(() -> {
            handler.removeCallbacks(fill);
            if (popup == sample) popup = null;
            dismissed++;
            report(R.string.dismissed, seq, type);
        });
        sample.showAsDropDown(row);
        if (delayed && sample.isShowing()) handler.postDelayed(fill, 1000);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("created", created);
        state.putInt("dismissed", dismissed);
        state.putInt("left", left);
        state.putInt("right", right);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (popup != null) popup.dismiss();
        if (dialog != null) {
            dialog.setOnDismissListener(null);
            dialog.dismiss();
        }
        super.onDestroy();
    }
}
