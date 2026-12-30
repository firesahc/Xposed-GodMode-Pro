package com.firesahc.xposed.godmodepro.runtime.window;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.text.InputFilter;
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
            EditorOperationSmoke.verify(context, icon);
            EditorHighlightSmoke.verify(context);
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
            var attached = new FutureTask<Void>(() -> {
                for (Scenario scenario : Scenario.values()) verifyWindow(activity, runtime, scenario);
                return null;
            });
            instrumentation.runOnMainSync(attached);
            attached.get();
        } finally {
            instrumentation.runOnMainSync(() -> { runtime.stop(); activity.finish(); });
        }
    }

    private enum Scenario { EARLY, ONCE, REPEATED, HIDDEN, LATE, EXPIRED, CHANGED, BURST, STOPPED }

    // Drive the same before/after boundary as the hook. All writes until layout() run
    // within one main-thread turn, on a registered window without an AndroidX observer.
    private static void verifyWindow(Activity activity, WindowRuntime runtime, Scenario scenario) {
        String pkg = activity.getPackageName();
        String host = activity.getComponentName().flattenToString();
        var window = new Rule.WindowSelector(Rule.Kind.ACTIVITY, host, null, null, null, null);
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
        var plan = new RuleIndex.Plan(false, Map.of(), Set.of(), List.of(1), 1, 0);
        return effects.reconcile(plan, i -> view, Set.of(view), v -> true, 0, operation, "preview")
                .previewApplied();
    }

    private void cancel() {
        var empty = new RuleIndex.Plan(false, Map.of(), Set.of(), List.of(), 0, 0);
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
