package com.firesahc.xposed.godmodepro.runtime.window;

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
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.manager.ReplacementImageKt;
import com.firesahc.xposed.godmodepro.manager.overlay.EditorOperationSmoke;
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
import java.util.concurrent.FutureTask;

/** Exercises real framework setters on the UI thread without an injected process or a visible window. */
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
