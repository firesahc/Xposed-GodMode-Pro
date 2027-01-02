package com.firesahc.xposed.godmodepro.runtime.window;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.manager.MainActivity;
import com.firesahc.xposed.godmodepro.manager.ReplacementImageKt;
import com.firesahc.xposed.godmodepro.manager.overlay.EditorOperationSmoke;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.rule.Rule.ElementOperation;
import com.firesahc.xposed.godmodepro.rule.Rule.Modify;
import com.firesahc.xposed.godmodepro.rule.Rule.Remove;
import com.firesahc.xposed.godmodepro.runtime.editor.EditorHighlightSmoke;
import com.firesahc.xposed.godmodepro.runtime.editor.EditorPageReplySmoke;
import com.firesahc.xposed.godmodepro.runtime.execution.PropertyLedger;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;
import com.firesahc.xposed.godmodepro.runtime.execution.VisibilityLedger;
import com.firesahc.xposed.godmodepro.runtime.execution.WindowEffects;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.FutureTask;

/** Exercises framework setters and window callbacks on the UI thread without injection. */
public final class ElementEffectsSmoke {
    private final PropertyLedger<View> properties = new PropertyLedger<>(new ViewProperties());
    private final WindowEffects<View> effects = new WindowEffects<>(
            new VisibilityLedger<>(new VisibilityLedger.Access<View>() {
                @Override public boolean visible(View view) { return view.getVisibility() == View.VISIBLE; }
                @Override public boolean hidden(View view) { return view.getVisibility() == View.GONE; }
                @Override public boolean hidden(View view, boolean invisible) {
                    return view.getVisibility() == (invisible ? View.INVISIBLE : View.GONE);
                }
                @Override public void hide(View view, boolean invisible) {
                    view.setVisibility(invisible ? View.INVISIBLE : View.GONE);
                }
                @Override public void setHidden(View view, boolean hidden) {
                    view.setVisibility(hidden ? View.GONE : View.VISIBLE);
                }
            }), properties);

    public static void verify(Instrumentation instrumentation) throws Exception {
        String icon = importedImage();
        // Propagate failures to the instrumentation result instead of crashing the app's main thread.
        var task = new FutureTask<Void>(() -> {
            Context context = instrumentation.getTargetContext();
            EditorHighlightSmoke.verify(context);
            EditorPageReplySmoke.verify();
            var test = new ElementEffectsSmoke();
            test.textAndLayout(context);
            test.replacementImage(context);
            test.refusedText(context);
            test.removal(context);
            return null;
        });
        instrumentation.runOnMainSync(task);
        task.get();

        var app = (android.app.Application) instrumentation.getTargetContext().getApplicationContext();
        var runtime = new WindowRuntime(app, app.getPackageName());
        instrumentation.runOnMainSync(() -> runtime.start(() -> {}, () -> {}));
        var monitor = instrumentation.addMonitor(MainActivity.class.getName(), null, false);
        Activity activity;
        try {
            // Some devices block background starts from the instrumented app.
            String component = instrumentation.getTargetContext().getPackageName() + "/" + MainActivity.class.getName();
            try (var output = instrumentation.getUiAutomation().executeShellCommand("am start -n " + component)) {
                activity = instrumentation.waitForMonitorWithTimeout(monitor, 10000);
            }
            check(activity != null, "window activity did not start");
            instrumentation.waitForIdleSync();
        } finally {
            instrumentation.removeMonitor(monitor);
        }
        try {
            WindowEditorSmoke.verifyDismissal(instrumentation, activity, runtime, false);
            WindowEditorSmoke.verifyDismissal(instrumentation, activity, runtime, true);
            var attached = new FutureTask<Void>(() -> {
                EditorOperationSmoke.verify(activity, icon);
                WindowEditorSmoke.verify(activity, runtime);
                EditorPageReplySmoke.verifyReentry(activity, runtime);
                verifyModifications(activity, runtime, icon);
                verifyRebinding(activity, runtime);
                verifyRangeRecovery(activity, runtime);
                for (Scenario scenario : Scenario.values()) verifyWindow(activity, runtime, scenario);
                return null;
            });
            instrumentation.runOnMainSync(attached);
            attached.get();
        } finally {
            instrumentation.runOnMainSync(() -> { runtime.stop(); activity.finish(); });
        }
    }

    private static String rule(Activity activity, View view, ElementOperation operation) {
        var window = new Rule.WindowSelector(Rule.Kind.ACTIVITY, activity.getComponentName().flattenToString(),
                null, List.of());
        var text = view instanceof TextView label
                ? new Rule.TextCondition(Rule.Mode.EXACT, label.getText().toString()) : null;
        var selector = new Rule.ElementSelector(view.getClass().getName(),
                view.getResources().getResourceName(view.getId()), text, null, null, null);
        return RuleCodec.encode(new Rule.ElementRule(UUID.randomUUID().toString(), activity.getPackageName(),
                window, null, selector, Rule.Target.ELEMENT).withOperation(operation));
    }

    private static void verifyModifications(Activity activity, WindowRuntime runtime, String icon) {
        var scroll = new ScrollView(activity);
        var column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column);
        var next = new View(activity);
        column.addView(next, 200, 400);
        var row = new LinearLayout(activity);
        row.setId(android.R.id.widget_frame);
        var label = new TextView(activity);
        label.setId(android.R.id.button3);
        label.setText("sample");
        label.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f);
        label.setClickable(true);
        row.addView(label, 160, 60);
        var resize = rule(activity, label, new Modify(100, 44, null, null, null, null));
        var font = rule(activity, label, new Modify(null, null, null, 19f, null, null));
        var alpha = rule(activity, label, new Modify(null, null, 0.25f, null, null, null));
        var keep = rule(activity, label, new Remove(true));
        var height = rule(activity, row, new Modify(null, 90, null, null, null, null));
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 19f,
                label.getResources().getDisplayMetrics());
        ViewGroup content = activity.findViewById(android.R.id.content);
        content.addView(scroll, 200, 200);
        try {
            var session = runtime.windows().stream().filter(s -> s.root() == scroll.getRootView())
                    .findFirst().orElseThrow();
            WindowBinding binding = runtime.binding(session);
            check(runtime.setRules(List.of(height, resize, font, alpha))
                    && runtime.requiresEarlyObservation(), "layout rules activate additions");
            column.addView(row, 0, new LinearLayout.LayoutParams(200, 120));
            runtime.viewAdded(row);
            for (int pass = 0; pass < 2; pass++) {
                layout(scroll);
                check(next.getTop() == 90 && label.getWidth() == 100 && label.getHeight() == 44
                        && Math.abs(label.getTextSize() - px) < 0.01f && label.getAlpha() == 0.25f,
                        "parent, child and shared selector pass " + pass);
                binding.onGlobalLayout();
                binding.onPreDraw();
            }
            check(runtime.setRules(List.of()), "clear combined rules");
            layout(scroll);
            check(next.getTop() == 120 && label.getWidth() == 160 && label.getHeight() == 60
                    && label.getTextSize() == 14f && label.getAlpha() == 1f, "combined restoration");

            check(runtime.setRules(List.of(keep, alpha)) && runtime.requiresBindingObservation()
                    && !runtime.requiresEarlyObservation(), "keep protects visibility without early scans");
            check(label.getVisibility() == View.INVISIBLE && label.getAlpha() == 0f, "keep overrides alpha");
            runtime.beforeVisibility(label, View.INVISIBLE);
            label.setVisibility(View.INVISIBLE);
            check(runtime.setRules(List.of()) && label.getVisibility() == View.INVISIBLE
                    && label.getAlpha() == 1f, "same-value host hide survives removal and releases alpha");
            label.setVisibility(View.VISIBLE);
            check(runtime.setRules(List.of(keep)) && label.getVisibility() == View.INVISIBLE, "keep only");
            check(runtime.setRules(List.of()) && label.getVisibility() == View.VISIBLE, "owned keep restores");

            verifyWindowMarker(activity, runtime, binding, row, label);

            row.removeView(label);
            check(runtime.setRules(List.of(resize, keep)), "keep with resize");
            row.addView(label);
            runtime.viewAdded(label);
            layout(scroll);
            check(label.getVisibility() == View.INVISIBLE && !label.isClickable()
                    && label.getWidth() == 100 && label.getHeight() == 44, "invisible retains modified size");
            binding.onGlobalLayout();
            binding.onPreDraw();
            check(label.getVisibility() == View.INVISIBLE && label.getLayoutParams().height == 44,
                    "keep with resize confirmed");
            check(runtime.setRules(List.of()) && label.getVisibility() == View.VISIBLE
                    && label.isClickable() && label.getLayoutParams().height == 60, "keep restored");

            row.removeView(label);
            check(runtime.setRules(List.of(alpha, keep)) && !runtime.requiresEarlyObservation(),
                    "appearance alone does not activate additions");
            row.addView(label);
            runtime.viewAdded(label);
            check(label.getVisibility() == View.VISIBLE && label.getAlpha() == 1f, "appearance waits");
            binding.onGlobalLayout();
            binding.onPreDraw();
            check(label.getVisibility() == View.INVISIBLE && label.getAlpha() == 0f, "formal appearance");
            check(runtime.setRules(List.of()), "clear appearance");

            var image = new ImageView(activity);
            image.setId(android.R.id.icon);
            var original = new ColorDrawable(0xff112233);
            image.setImageDrawable(original);
            check(runtime.setRules(List.of(rule(activity, image,
                    new Modify(null, 36, null, null, null, icon)))), "image and height");
            row.addView(image, 24, 48);
            runtime.viewAdded(image);
            check(image.getDrawable() == original && image.getLayoutParams().height == 36,
                    "decode deferred but height applied");
            binding.onGlobalLayout();
            binding.onPreDraw();
            check(image.getDrawable() instanceof BitmapDrawable && image.getLayoutParams().height == 36,
                    "formal image");
            check(runtime.setRules(List.of()) && image.getDrawable() == original
                    && image.getLayoutParams().height == 48, "image restoration");
            row.removeView(image);
            row.removeView(label);
            verifyMixedBudget(activity, runtime, binding, row, label, resize);
            verifyCombinedRecheck(activity, runtime, binding, row, label, font, px);
            verifyEarlyText(activity, runtime, binding, row, label);
            verifyWideTree(activity, runtime, binding, row);
        } finally {
            runtime.setRules(List.of());
            content.removeView(scroll);
        }
    }

    // Measure a large surrounding window separately from the bounded newly attached subtree.
    private static void verifyWideTree(Activity activity, WindowRuntime runtime, WindowBinding binding,
                                       LinearLayout row) {
        row.removeAllViews();
        for (int i = 0; i < 384; i++) row.addView(new View(activity), 1, 1);
        var label = new TextView(activity);
        label.setId(android.R.id.button2);
        label.setText("benchmark");
        for (boolean shared : new boolean[] {true, false}) {
            var rules = new java.util.ArrayList<String>();
            for (int i = 0; i < 16; i++) {
                label.setText(shared || i == 0 ? "benchmark" : "other" + i);
                rules.add(rule(activity, label, new Modify(null, 30 + i, null, null, null, null)));
            }
            label.setText("benchmark");
            check(runtime.setRules(rules), "wide tree rules");
            long[] micros = new long[40];
            for (int i = 0; i < micros.length; i++) {
                binding.onGlobalLayout();
                binding.onPreDraw();
                row.addView(label, 60, 80);
                long start = System.nanoTime();
                runtime.viewAdded(label);
                micros[i] = (System.nanoTime() - start) / 1000;
                int height = label.getLayoutParams().height;
                check(height >= 30 && height <= (shared ? 45 : 30), "wide tree resize");
                binding.onPreDraw();
                check(label.getLayoutParams().height == height, "same winner after formal pass");
                row.removeView(label);
            }
            check(runtime.setRules(List.of()) && label.getLayoutParams().height == 80, "wide tree release");
            java.util.Arrays.sort(micros);
            android.util.Log.i("ElementEffectsSmoke", "wide shared=" + shared
                    + " us p50=" + micros[19] + " p95=" + micros[37]);
        }
    }

    private static void verifyMixedBudget(Activity activity, WindowRuntime runtime, WindowBinding binding,
                                          LinearLayout row, TextView label, String resize) {
        var other = new View(activity);
        other.setId(android.R.id.button2);
        check(runtime.setRules(List.of(resize, rule(activity, other, new Remove(false)))), "mixed rules");
        runtime.enableItems(new WindowRuntime.Items() {
            @Override public boolean isRoot(View view) { return view == label; }
            @Override public Integer viewType(View view) { return view == label ? 1 : null; }
        });
        try {
            long[] micros = new long[40];
            for (int batch = 0; batch < 20; batch++) {
                binding.onPreDraw();
                for (int i = 0; i < 3; i++) {
                    row.addView(label);
                    long start = System.nanoTime();
                    runtime.viewAdded(label);
                    long elapsed = (System.nanoTime() - start) / 1000;
                    if (i < 2) micros[batch * 2 + i] = elapsed;
                    check(label.getLayoutParams().height == (i < 2 ? 44 : 60), "mixed budget " + i);
                    runtime.beforeItemChange(label);
                    check(label.getLayoutParams().width == 160 && label.getLayoutParams().height == 60,
                            "rebind releases both dimensions");
                    row.removeView(label);
                }
            }
            java.util.Arrays.sort(micros);
            android.util.Log.i("ElementEffectsSmoke", "resize us p50=" + micros[19] + " p95=" + micros[37]);
            row.addView(other, 24, 48);
            runtime.viewAdded(other);
            check(other.getVisibility() == View.GONE && other.getLayoutParams().height == 0,
                    "mixed burst still permits collapse");
            row.addView(label);
            runtime.viewAdded(label);
            check(label.getLayoutParams().height == 60, "exhausted layout quota");
            binding.onGlobalLayout();
            binding.onPreDraw();
            check(label.getLayoutParams().height == 44 && other.getVisibility() == View.GONE,
                    "formal resize after quota");
            runtime.beforeItemChange(label);
            label.setText("different");
            binding.onPreDraw();
            check(label.getLayoutParams().height == 60, "no inherited size on reused instance");
            label.setText("sample");
        } finally {
            runtime.setRules(List.of());
            runtime.disableItems();
            row.removeView(other);
            row.removeView(label);
        }
    }

    private static void verifyWindowMarker(Activity activity, WindowRuntime runtime, WindowBinding binding,
                                           LinearLayout row, TextView label) {
        var parent = new Rule.ElementSelector(LinearLayout.class.getName(),
                activity.getResources().getResourceName(row.getId()), null, null, null, null);
        var child = new Rule.ElementSelector(TextView.class.getName(), null,
                new Rule.TextCondition(Rule.Mode.EXACT, "sample"), null, null, null);
        var window = new Rule.WindowSelector(Rule.Kind.ACTIVITY, activity.getComponentName().flattenToString(),
                null, List.of(new Rule.ElementConditions(parent, child)));
        var rule = new Rule.ElementRule(UUID.randomUUID().toString(), activity.getPackageName(), window,
                null, parent, Rule.Target.ELEMENT).withOperation(new Modify(null, null, 0.25f, null, null, null));
        check(runtime.setRules(List.of(RuleCodec.encode(rule))) && runtime.requiresBindingObservation()
                && !runtime.requiresEarlyObservation(), "window marker alone requires list boundaries");
        binding.onGlobalLayout();
        binding.onPreDraw();
        check(row.getAlpha() == 0.25f, "window marker authorizes element effect");
        label.setText("other");
        binding.onGlobalLayout();
        binding.onPreDraw();
        check(row.getAlpha() == 1f, "lost window child releases element effect");
        label.setText("sample");
        check(runtime.setRules(List.of()), "clear window marker");
    }

    private static void verifyCombinedRecheck(Activity activity, WindowRuntime runtime, WindowBinding binding,
                                               LinearLayout row, TextView label, String font, float px) {
        // Change the text after the before callback. Only the ID-based removal remains applicable.
        var selector = new Rule.ElementSelector(TextView.class.getName(),
                activity.getResources().getResourceName(label.getId()), null, null, null, null);
        var window = new Rule.WindowSelector(Rule.Kind.ACTIVITY, activity.getComponentName().flattenToString(),
                null, List.of());
        var remove = new Rule.ElementRule(UUID.randomUUID().toString(), activity.getPackageName(),
                window, null, selector, Rule.Target.ELEMENT);
        check(runtime.setRules(List.of(font, RuleCodec.encode(remove))), "combined recheck rules");
        binding.onPreDraw();
        row.addView(label);
        runtime.viewAdded(label);
        check(label.getVisibility() == View.GONE && Math.abs(label.getTextSize() - px) < 0.01f,
                "combined collapse and font");
        Runnable retry = runtime.beforeVisibility(label, View.VISIBLE);
        check(retry != null, "collapse grants recheck");
        label.setText("different");
        label.setVisibility(View.VISIBLE);
        retry.run();
        check(label.getVisibility() == View.GONE && label.getTextSize() == 14f, "fresh recheck omits old font");
        check(runtime.setRules(List.of()) && label.getVisibility() == View.VISIBLE
                && label.getLayoutParams().height == 60, "restore after combined recheck");
        row.removeView(label);
        label.setText("sample");
    }

    private static void verifyEarlyText(Activity activity, WindowRuntime runtime, WindowBinding binding,
                                        LinearLayout row, TextView label) {
        String text = rule(activity, label, new Modify(null, null, null, null, "short", null));
        check(runtime.setRules(List.of(text)) && runtime.requiresEarlyObservation(), "text activates additions");
        row.addView(label);
        runtime.viewAdded(label);
        check("short".contentEquals(label.getText()), "early text");
        binding.onGlobalLayout();
        binding.onPreDraw();
        check("short".contentEquals(label.getText()), "match against original text");
        check(runtime.setRules(List.of()) && "sample".contentEquals(label.getText()), "text restored");
        row.removeView(label);
        label.setText("");
        check(runtime.setRules(List.of(text)), "pending text");
        row.addView(label);
        runtime.viewAdded(label);
        check(label.length() == 0, "missing text evidence");
        label.setText("sample");
        binding.onGlobalLayout();
        binding.onPreDraw();
        check("short".contentEquals(label.getText()), "late text");
        label.setText("replaced by host");
        check(runtime.setRules(List.of()) && "replaced by host".contentEquals(label.getText()),
                "retain host override");

        row.removeView(label);
        label.setText("sample");
        var sibling = new TextView(activity);
        sibling.setId(android.R.id.button1);
        sibling.setText("second");
        String resize = rule(activity, sibling, new Modify(null, 25, null, null, null, null));
        check(runtime.setRules(List.of(text, resize)), "combined text and sibling");
        row.addView(label);
        row.addView(sibling, 40, 50);
        runtime.viewAdded(row);
        check("sample".contentEquals(label.getText()) && sibling.getLayoutParams().height == 25,
                "multi-target text waits while sibling is sized");
        binding.onGlobalLayout();
        binding.onPreDraw();
        check("short".contentEquals(label.getText()), "deferred text applied");
        check(runtime.setRules(List.of()), "reset text and sibling");
        row.removeView(label);
        row.removeView(sibling);
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (!"short".contentEquals(s) || sibling.getParent() != null) return;
                row.addView(sibling);
                runtime.viewAdded(sibling);
            }
        };
        check(runtime.setRules(List.of(text, resize)), "nested text callback");
        label.addTextChangedListener(watcher);
        row.addView(label);
        runtime.viewAdded(label);
        label.removeTextChangedListener(watcher);
        check(sibling.getParent() == row && sibling.getLayoutParams().height == 50,
                "nested addition cannot write a second plan");
        binding.onGlobalLayout();
        binding.onPreDraw();
        check(sibling.getLayoutParams().height == 25, "nested sibling resized formally");
        check("short".contentEquals(label.getText()), "nested text retained");
        check(runtime.setRules(List.of()) && "sample".contentEquals(label.getText()), "nested text restored");
    }

    // Deliver capture or status before traversal, with a second matching card already attached.
    private static void verifyRangeRecovery(Activity activity, WindowRuntime runtime) {
        var scroll = new ScrollView(activity);
        var column = new LinearLayout(activity);
        column.setId(android.R.id.list);
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column);
        ViewGroup content = activity.findViewById(android.R.id.content);
        content.addView(scroll, 200, 200);
        var row = adRow(activity);
        column.addView(row, 200, 80);
        var edit = runtime.editSession();
        runtime.enableItems(new WindowRuntime.Items() {
            @Override public boolean isRoot(View view) { return view.getParent() == column; }
            @Override public Integer viewType(View view) { return 1; }
        });
        try {
            var session = runtime.windows().stream().filter(s -> s.root() == scroll.getRootView())
                    .findFirst().orElseThrow();
            var binding = runtime.binding(session);
            check(runtime.setRules(List.of()), "empty formal plan");
            for (int pass = 0; pass < 3; pass++) {
                edit.attach(session);
                layout(scroll);
                check(edit.select(row.getChildAt(0), null)
                        && edit.changeMode(ElementSelectionOptions.Mode.FEED_ROOT), "select feed root");
                edit.configure(new Remove(false));
                String draft = RuleCodec.encode(edit.draft());
                check(edit.preview(null) && row.getVisibility() == View.GONE, "real collapse first");
                var extra = adRow(activity);
                column.addView(extra, 200, 80);
                layout(scroll);
                if (pass == 0) check(edit.capture() == null, "save before draw must not publish");
                else check(edit.valid(), "status before draw must preserve recovery");
                check(edit.recovering() && !edit.previewing() && edit.recoveryTicket() == null
                        && row.getVisibility() == View.VISIBLE && edit.capture() == null, "rollback before offer");
                if (pass != 2) column.removeView(extra);
                layout(scroll);
                binding.onGlobalLayout();
                binding.onPreDraw();
                if (pass == 2) {
                    check(edit.stale() && edit.capture() == null, "persistent expansion fails closed");
                    continue;
                }
                String ticket = edit.recoveryTicket();
                check(ticket != null && edit.capture() == null, "ticket cannot authorize save");
                if (pass == 1) {
                    edit.cancelPreview();
                    check(!edit.previewRange(ticket, null) && edit.capture() == null, "cancel retires ticket");
                    continue;
                }
                check(edit.previewRange(ticket, null) && row.getVisibility() == View.INVISIBLE
                        && row.getLayoutParams().height == 80, "explicit range preview preserves space");
                check(!edit.previewRange(ticket, null) && draft.equals(edit.capture()), "one-shot, original draft");
                edit.cancelPreview();
            }
        } finally {
            edit.reset();
            runtime.disableItems();
            content.removeView(scroll);
        }
    }

    private static LinearLayout adRow(Activity activity) {
        var row = new LinearLayout(activity);
        var label = new TextView(activity);
        label.setId(android.R.id.button3);
        label.setText("ad");
        row.addView(label, 200, 80);
        return row;
    }

    // Model an attached holder whose child is the match anchor and whose root is the effect target.
    private static void verifyRebinding(Activity activity, WindowRuntime runtime) {
        var scroll = new ScrollView(activity);
        var column = new LinearLayout(activity);
        column.setId(android.R.id.list);
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column);
        var next = new View(activity);
        column.addView(next, 200, 400);
        var row = new LinearLayout(activity);
        row.setAlpha(0.5f);
        row.setClickable(true);
        var label = new TextView(activity);
        label.setId(android.R.id.button3);
        label.setText("ad");
        row.addView(label, 200, 80);
        var window = new Rule.WindowSelector(Rule.Kind.ACTIVITY, activity.getComponentName().flattenToString(),
                null, List.of());
        var container = new Rule.ElementSelector(LinearLayout.class.getName(),
                activity.getResources().getResourceName(column.getId()), null, null, null, null);
        var item = new Rule.ItemScope(container, LinearLayout.class.getName(), 1);
        var anchor = new Rule.ElementSelector(TextView.class.getName(),
                activity.getResources().getResourceName(label.getId()),
                new Rule.TextCondition(Rule.Mode.EXACT, "ad"), null, null, null);
        var rule = new Rule.ElementRule(UUID.randomUUID().toString(), activity.getPackageName(),
                window, item, anchor, Rule.Target.ITEM_ROOT);
        ViewGroup content = activity.findViewById(android.R.id.content);
        content.addView(scroll, 200, 200);
        runtime.enableItems(new WindowRuntime.Items() {
            @Override public boolean isRoot(View view) { return view.getParent() == column; }
            @Override public Integer viewType(View view) { return view == row ? 1 : 2; }
        });
        try {
            var session = runtime.windows().stream().filter(s -> s.root() == scroll.getRootView())
                    .findFirst().orElseThrow();
            var binding = runtime.binding(session);
            check(runtime.setRules(List.of(RuleCodec.encode(rule))), "row collapse rule");
            binding.onPreDraw();
            check(runtime.beforeItemBind(row) == null, "detached bind waits for addition");
            column.addView(row, 0, new LinearLayout.LayoutParams(200, 80));
            runtime.viewAdded(row);
            layout(scroll);
            binding.onGlobalLayout();
            binding.onPreDraw();
            checkCollapsed(row, "confirmed before rebind");
            check(next.getTop() == 0, "no initial slot");

            Runnable same = runtime.beforeItemBind(row);
            check(same != null, "owned row qualifies for a fresh match");
            checkRestored(row, "release before host binds");
            same.run();
            checkCollapsed(row, "same row collapsed before measurement without addition");
            layout(scroll);
            check(next.getTop() == 0, "no slot after rebind");
            binding.onGlobalLayout();
            binding.onPreDraw();
            checkCollapsed(row, "formal confirmation after rebind");

            Runnable changed = runtime.beforeItemBind(row);
            check(changed != null, "second rebind");
            label.setText("comment");
            changed.run();
            checkRestored(row, "ordinary content cannot inherit collapse");
            layout(scroll);
            binding.onGlobalLayout();
            binding.onPreDraw();
            check(next.getTop() == 80, "ordinary row occupies space");
            checkRestored(row, "ordinary row stays visible");
            check(runtime.beforeItemBind(row) == null, "ordinary bind needs no early scan");

            column.removeView(row);
            label.setText("ad");
            column.addView(row, 0);
            runtime.viewAdded(row);
            checkCollapsed(row, "added again");
            Runnable stale = runtime.beforeItemBind(row);
            check(stale != null, "pending rebind");
            runtime.beforeItemChange(next);
            stale.run();
            checkRestored(row, "nested binding invalidates the old revision");
            binding.onPreDraw();
            check(row.getVisibility() == View.INVISIBLE && row.getLayoutParams().height == 80,
                    "stale rebind leaves late scroll protection intact");

            runtime.beforeItemChange(row);
            column.removeView(row);
            column.addView(row, 0);
            runtime.viewAdded(row);
            checkCollapsed(row, "new addition can collapse after late protection");
            Runnable detached = runtime.beforeItemBind(row);
            check(detached != null, "rebind before detach");
            column.removeView(row);
            detached.run();
            checkRestored(row, "detached row cannot receive a stale write");

            // Read the matching label first, then rebind from a later accessor in this scan.
            runtime.setRules(List.of());
            column.addView(row, 0);
            label.setText("ad");
            class Reentrant extends View {
                boolean armed;
                Reentrant() { super(activity); }
                @Override public boolean onCheckIsTextEditor() {
                    if (armed) {
                        armed = false;
                        runtime.beforeItemChange(row);
                        label.setText("ordinary");
                    }
                    return false;
                }
            }
            var trigger = new Reentrant();
            row.addView(trigger, 1, 1);
            trigger.armed = true;
            check(runtime.setRules(List.of(RuleCodec.encode(rule))) && !trigger.armed, "rebind during inspection");
            checkRestored(row, "discard mixed observation");
            binding.onPreDraw();
            checkRestored(row, "stable ordinary row");
            label.setText("ad");
            binding.onGlobalLayout();
            binding.onPreDraw();
            check(row.getVisibility() == View.INVISIBLE, "fresh plan after interrupted inspection");
        } finally {
            runtime.setRules(List.of());
            runtime.disableItems();
            content.removeView(scroll);
        }
    }

    private enum Scenario { EARLY, ONCE, REPEATED, HIDDEN, LATE, EXPIRED, CHANGED, BURST, STOPPED }

    // Drive the same before/after boundary as the hook. All writes until layout() run
    // within one main-thread turn, on a registered window without an AndroidX observer.
    private static void verifyWindow(Activity activity, WindowRuntime runtime, Scenario scenario) {
        String pkg = activity.getPackageName();
        String host = activity.getComponentName().flattenToString();
        var window = new Rule.WindowSelector(Rule.Kind.ACTIVITY, host, null, List.of());
        var selector = new Rule.ElementSelector(TextView.class.getName(),
                activity.getResources().getResourceName(android.R.id.button3),
                new Rule.TextCondition(Rule.Mode.EXACT, "target"), null, null, null);
        var rule = new Rule.ElementRule(UUID.randomUUID().toString(), pkg, window, null,
                selector, Rule.Target.ELEMENT);
        var rules = List.of(RuleCodec.encode(rule));
        var scroll = new ScrollView(activity);
        var column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column);
        var next = new View(activity);
        column.addView(next, 200, 400);
        var target = new TextView(activity);
        target.setId(android.R.id.button3);
        target.setText("target");
        target.setClickable(true);
        target.setAlpha(0.5f);
        if (scenario == Scenario.HIDDEN) target.setVisibility(View.GONE);
        ViewGroup content = activity.findViewById(android.R.id.content);
        content.addView(scroll, 200, 200);
        try {
            check(runtime.setRules(List.of()), "reset");
            var session = runtime.windows().stream()
                    .filter(s -> s.root() == scroll.getRootView()).findFirst().orElseThrow();
            var binding = runtime.binding(session);
            // Each scenario starts a fresh traversal, even after the burst exhausted its quota.
            binding.onPreDraw();
            if (scenario != Scenario.LATE)
                check(runtime.setRules(rules), "live rules");
            column.addView(target, 0, new LinearLayout.LayoutParams(200, 80));
            if (scenario == Scenario.BURST) {
                verifyBudget(runtime, binding, target, next);
                return;
            }
            runtime.viewAdded(scenario == Scenario.ONCE ? column : target);
            if (scenario == Scenario.HIDDEN || scenario == Scenario.LATE) {
                check(target.getLayoutParams().height == 80 && target.isClickable(),
                        "no premature ownership " + scenario);
                if (scenario == Scenario.HIDDEN) {
                    check(target.getVisibility() == View.GONE, "host hidden");
                    show(runtime, target);
                }
            } else {
                checkCollapsed(target, "before measure " + scenario);
                if (scenario == Scenario.ONCE || scenario == Scenario.REPEATED) {
                    show(runtime, target);
                    checkCollapsed(target, "first host write");
                    if (scenario == Scenario.REPEATED) {
                        for (int i = 2; i <= 4; i++) {
                            show(runtime, target);
                            check(target.getVisibility() == View.VISIBLE,
                                    "no repeated synchronous write " + i);
                        }
                    }
                } else if (scenario == Scenario.EXPIRED) {
                    binding.onGlobalLayout();
                    show(runtime, target);
                    checkRestored(target, "expired retry");
                } else if (scenario == Scenario.CHANGED || scenario == Scenario.STOPPED) {
                    Runnable after = runtime.beforeVisibility(target, View.VISIBLE);
                    check(after != null, "pending recheck");
                    target.setVisibility(View.VISIBLE);
                    if (scenario == Scenario.CHANGED) target.setText("different");
                    else runtime.stop();
                    after.run();
                    checkRestored(target, "obsolete callback " + scenario);
                    return;
                }
            }
            boolean early = scenario == Scenario.EARLY || scenario == Scenario.ONCE;
            layout(scroll);
            check(next.getTop() == (early ? 0 : 80), "first geometry " + scenario);
            if (scenario == Scenario.LATE) check(runtime.setRules(rules), "late activation");
            binding.onGlobalLayout();
            binding.onPreDraw();
            if (early) {
                checkCollapsed(target, "formal confirmation");
                check(runtime.setRules(rules), "resend");
                checkCollapsed(target, "resend retains collapse");
            } else {
                check(target.getVisibility() == View.INVISIBLE && target.getAlpha() == 0f
                        && !target.isClickable() && target.getLayoutParams().height == 80,
                        "late scroll protection " + scenario);
            }
            layout(scroll);
            check(next.getTop() == (early ? 0 : 80), "stable geometry " + scenario);
            check(runtime.setRules(List.of()), "clear rules");
            checkRestored(target, "rule removal " + scenario);
            layout(scroll);
            check(next.getTop() == 80, "restored geometry " + scenario);
        } finally {
            content.removeView(scroll);
        }
    }

    private static void verifyBudget(WindowRuntime runtime, WindowBinding binding, View target, View unrelated) {
        long[] micros = new long[80];
        for (int batch = 0; batch < 10; batch++) {
            binding.onPreDraw();
            if (target.getVisibility() != View.VISIBLE) show(runtime, target);
            for (int i = 0; i < 12; i++) {
                ViewGroup parent = (ViewGroup) target.getParent();
                parent.removeView(target);
                parent.addView(target, 0);
                runtime.viewAdded(unrelated);
                long start = System.nanoTime();
                runtime.viewAdded(target);
                if (i < 8) {
                    micros[batch * 8 + i] = (System.nanoTime() - start) / 1000;
                    checkCollapsed(target, "budgeted addition");
                    show(runtime, target);
                    checkCollapsed(target, "budgeted recheck");
                    show(runtime, target);
                }
                checkRestored(target, "burst limit");
            }
        }
        java.util.Arrays.sort(micros);
        android.util.Log.i("ElementEffectsSmoke", "addition us p50=" + micros[39] + " p95=" + micros[75]);
    }

    private static void show(WindowRuntime runtime, View target) {
        Runnable after = runtime.beforeVisibility(target, View.VISIBLE);
        target.setVisibility(View.VISIBLE);
        if (after != null) after.run();
    }

    private static void layout(ScrollView scroll) {
        int spec = View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY);
        scroll.measure(spec, spec);
        scroll.layout(0, 0, 200, 200);
    }

    private static void checkCollapsed(View target, String message) {
        check(target.getVisibility() == View.GONE && target.getAlpha() == 0f
                && !target.isClickable() && target.getLayoutParams().width == 0
                && target.getLayoutParams().height == 0, message);
    }

    private static void checkRestored(View target, String message) {
        check(target.getVisibility() == View.VISIBLE && target.getAlpha() == 0.5f
                && target.isClickable() && target.getLayoutParams().width == 200
                && target.getLayoutParams().height == 80, message);
    }

    private static String importedImage() throws IOException {
        Bitmap source = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888);
        source.eraseColor(0x80000000);
        var stream = new ByteArrayOutputStream();
        check(source.compress(Bitmap.CompressFormat.PNG, 100, stream), "encode test icon");
        source.recycle();
        String png = ReplacementImageKt.importIcon(ImageDecoder.createSource(ByteBuffer.wrap(stream.toByteArray())));
        check(png != null, "import icon");
        new Modify(null, null, null, null, null, png);
        byte[] bytes = Base64.getDecoder().decode(png);
        check(bytes.length <= 3072, "bounded PNG");
        Bitmap result = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        check(result.getWidth() == 256 && result.getHeight() == 128, "bounded aspect ratio");
        check(result.getPixel(0, 0) >>> 24 == 128, "preserved alpha");
        result.recycle();
        try {
            ReplacementImageKt.importIcon(ImageDecoder.createSource(ByteBuffer.wrap(new byte[32])));
            throw new AssertionError("accepted damaged image");
        } catch (IOException expected) {
            // The picker reports unreadable input without replacing the current form field.
        }
        return png;
    }

    private boolean preview(View view, ElementOperation operation) {
        var plan = new RuleIndex.Plan(Set.of(), Map.of(), Set.of(), List.of(1), 1, 0);
        return effects.reconcile(plan, i -> view, Set.of(view), v -> true, 0, operation, "preview")
                .previewApplied();
    }

    private void cancel() {
        var empty = new RuleIndex.Plan(Set.of(), Map.of(), Set.of(), List.of(), 0, 0);
        effects.reconcile(empty, i -> null, null, v -> true, 1, null, "");
    }

    private void textAndLayout(Context context) {
        TextView text = new TextView(context);
        text.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        text.setText("original");
        text.setAlpha(0.75f);
        float originalSize = text.getTextSize();
        var params = new ViewGroup.MarginLayoutParams(120, 48);
        params.setMargins(12, 9, 4, 5);
        text.setLayoutParams(params);
        var patch = new Modify(90, 24, 0.25f, 22f, "preview", null);
        check(preview(text, patch) && preview(text, patch), "preview accepted twice");
        check(params.width == 90 && params.height == 24 && params.leftMargin == 12
                && params.topMargin == 9, "resizing preserves margins");
        check("preview".contentEquals(text.getText()) && text.getAlpha() == 0.25f, "text and alpha");
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 22f,
                text.getResources().getDisplayMetrics());
        check(Math.abs(px - text.getTextSize()) < 0.01f, "sp conversion");
        check("original".equals(properties.original(text, PropertyLedger.Key.TEXT, text.getText())),
                "original matching text");
        cancel();
        check(params.width == 120 && params.height == 48 && params.leftMargin == 12
                && params.topMargin == 9, "layout restored");
        check("original".contentEquals(text.getText()) && text.getTextSize() == originalSize
                && text.getAlpha() == 0.75f, "text and alpha restored");
        check(preview(text, new Modify(null, null, null, null, "", null))
                && text.length() == 0, "empty text explicitly clears content");
        cancel();
        check("original".contentEquals(text.getText()), "cleared text restored");
        check(preview(text, patch), "second preview");
        text.setText("host changed");
        cancel();
        check("host changed".contentEquals(text.getText()) && text.getAlpha() == 0.75f,
                "host write survives cancellation");
    }

    private void replacementImage(Context context) {
        ImageView image = new ImageView(context);
        var original = new ColorDrawable(0xff445566);
        image.setImageDrawable(original);
        String png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJ"
                + "AAAADUlEQVR4nGNgYGBgAAAABQABpfZFQAAAAABJRU5ErkJggg==";
        check(preview(image, new Modify(null, null, null, null, null, png)),
                "image preview accepted");
        check(image.getDrawable() instanceof BitmapDrawable drawable
                && drawable.getBitmap().getWidth() == 1, "image decoded");
        cancel();
        check(image.getDrawable() == original, "drawable identity restored");
    }

    private void refusedText(Context context) {
        TextView text = new TextView(context);
        text.setText("host");
        text.setFilters(new InputFilter[]{(source, start, end, dest, dstart, dend) -> "host"});
        var patch = new Modify(null, null, 0.25f, null, "blocked", null);
        check(!preview(text, patch), "filtered write must reject preview");
        check(text.getAlpha() == 1f && "host".contentEquals(text.getText()),
                "rejected preview releases successful writes");
    }

    private void removal(Context context) {
        View view = new View(context);
        view.setAlpha(0.5f);
        view.setClickable(true);
        check(preview(view, new Remove(false)) && view.getVisibility() == View.GONE
                && view.getAlpha() == 0f && !view.isClickable(), "removal");
        cancel();
        check(view.getVisibility() == View.VISIBLE && view.getAlpha() == 0.5f && view.isClickable(),
                "removal restored");

        var params = new ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(1, 2, 3, 4);
        view.setLayoutParams(params);
        check(preview(view, new Remove(false)) && preview(view, new Remove(false))
                && view.getVisibility() == View.GONE && params.width == 0 && params.height == 0,
                "collapsed twice");
        check(preview(view, new Remove(true)) && view.getVisibility() == View.INVISIBLE
                && params.width == ViewGroup.LayoutParams.MATCH_PARENT
                && params.height == ViewGroup.LayoutParams.WRAP_CONTENT, "keep space restores layout");
        check(preview(view, new Remove(false)) && params.width == 0 && params.height == 0,
                "collapse again");
        cancel();
        check(view.getVisibility() == View.VISIBLE && view.getAlpha() == 0.5f && view.isClickable()
                && params.width == ViewGroup.LayoutParams.MATCH_PARENT
                && params.height == ViewGroup.LayoutParams.WRAP_CONTENT
                && params.leftMargin == 1 && params.topMargin == 2
                && params.rightMargin == 3 && params.bottomMargin == 4, "cancel restores layout");

        check(preview(view, new Remove(false)), "collapse before layout replacement");
        var replacement = new ViewGroup.LayoutParams(0, 0);
        view.setLayoutParams(replacement);
        cancel();
        check(view.getLayoutParams() == replacement && replacement.width == 0 && replacement.height == 0,
                "do not restore dimensions across layout parameter replacement");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
