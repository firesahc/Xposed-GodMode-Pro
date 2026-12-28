package com.firesahc.xposed.godmodepro.manager.overlay;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.View;
import android.widget.EditText;
import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorOperationBinding;
import com.firesahc.xposed.godmodepro.ipc.OperationCommand;
import com.firesahc.xposed.godmodepro.rule.Rule;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Base64;
import java.util.function.Consumer;

import static com.firesahc.xposed.godmodepro.manager.overlay.EditorWindow.show;

/** Unsaved form input lives only in this overlay. Applying updates the target-side draft. */
final class EditorOperation {
    private final EditorOperationBinding ui;
    private String image;
    private String originalText;
    private String draftText;

    EditorOperation(EditorOperationBinding ui, Consumer<String> submit, Runnable pick) {
        this.ui = ui;
        ui.removeGone.setOnClickListener(v -> submit.accept("op:gone"));
        ui.removeKeep.setOnClickListener(v -> submit.accept("op:invisible"));
        ui.clearSelection.setOnClickListener(v -> submit.accept("op:clear"));
        ui.pickImage.setOnClickListener(v -> pick.run());
        ui.removeImage.setOnClickListener(v -> setImage(null));
        ui.applyModify.setOnClickListener(v -> {
            String action;
            try {
                boolean text = ui.textSection.getVisibility() == View.VISIBLE;
                Float size = text ? decimal(ui.fontSize) : null;
                if (size != null && !(size > 0 && size <= 512)) {
                    showError(ui.getRoot().getContext().getString(R.string.op_size_error));
                    return;
                }
                Float percent = decimal(ui.opacity);
                var modification = new Rule.Modify(integer(ui.widthPx), integer(ui.heightPx),
                        percent == null ? null : percent / 100f, size, text ? replacement() : null,
                        ui.imageSection.getVisibility() == View.VISIBLE ? image : null);
                action = OperationCommand.encode(modification);
            } catch (IllegalArgumentException invalid) {
                showError(ui.getRoot().getContext().getString(R.string.op_error));
                return;
            }
            show(ui.error, false);
            submit.accept(action);
        });
    }

    void showError(String message) {
        ui.error.setText(message);
        show(ui.error, true);
        ui.error.post(() -> ui.error.requestRectangleOnScreen(
                new android.graphics.Rect(0, 0, ui.error.getWidth(), ui.error.getHeight())));
    }

    void setBusy(boolean busy) {
        EditorWindow.enable(ui.getRoot(), !busy);
    }

    private String replacement() {
        String value = ui.replacement.getText().toString();
        if (value.equals(draftText)) return draftText;
        if (value.equals(originalText) || originalText == null && value.isEmpty()) return null;
        return value;
    }

    private static Integer integer(EditText field) {
        return field.length() == 0 ? null : Integer.valueOf(field.getText().toString());
    }

    private static Float decimal(EditText field) {
        return field.length() == 0 ? null : Float.valueOf(field.getText().toString().replace(',', '.'));
    }

    private static void set(EditText field, Object value) {
        field.setText(value == null ? "" : value.toString());
    }

    private static String percent(float alpha) {
        return new BigDecimal(Float.toString(alpha)).movePointRight(2).stripTrailingZeros().toPlainString();
    }

    private static void original(EditText field, Object value) {
        field.setHint(value == null ? field.getContext().getString(R.string.op_unchanged)
                : field.getContext().getString(R.string.op_original, value.toString()));
    }

    private String sizeSp(float px) {
        var metrics = ui.getRoot().getResources().getDisplayMetrics();
        float sp = Build.VERSION.SDK_INT >= 34 ? TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, px, metrics)
                : px / TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, metrics);
        return BigDecimal.valueOf(sp).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    boolean removing() { return ui.removeForm.getVisibility() == View.VISIBLE; }

    private void page(boolean removing, boolean configured, boolean textCapable, boolean imageCapable) {
        show(ui.removeForm, removing);
        show(ui.modifyForm, !removing);
        show(ui.applyModify, !removing);
        show(ui.clearSelection, configured);
        show(ui.textSection, !removing && textCapable);
        show(ui.imageSection, !removing && imageCapable);
        show(ui.error, false);
    }

    void load(String command, boolean removing, Bundle state) {
        setBusy(false);
        if (removing) {
            boolean gone = "op:gone".equals(command);
            boolean keep = "op:invisible".equals(command);
            page(true, gone || keep, false, false);
            ui.removeGone.setSelected(gone);
            ui.removeKeep.setSelected(keep);
            return;
        }
        Rule.Modify m = command != null && OperationCommand.decode(command) instanceof Rule.Modify modify
                ? modify : null;
        boolean text = state.getBoolean("textCapable");
        boolean picture = state.getBoolean("imageCapable");
        page(false, m != null, text, picture);
        original(ui.widthPx, state.containsKey("originalWidth") ? state.getInt("originalWidth") : null);
        original(ui.heightPx, state.containsKey("originalHeight") ? state.getInt("originalHeight") : null);
        original(ui.opacity, state.containsKey("originalAlpha") ? percent(state.getFloat("originalAlpha")) : null);
        original(ui.fontSize, text && state.containsKey("originalTextSize") ? sizeSp(state.getFloat("originalTextSize")) : null);
        set(ui.widthPx, m == null ? null : m.width());
        set(ui.heightPx, m == null ? null : m.height());
        set(ui.opacity, m == null || m.alpha() == null ? null : percent(m.alpha()));
        set(ui.fontSize, !text || m == null ? null : m.textSize());
        originalText = text ? state.getString("originalText") : null;
        draftText = text && m != null ? m.text() : null;
        set(ui.replacement, draftText == null ? originalText : draftText);
        ui.textHint.setText(originalText == null ? R.string.op_text_missing : R.string.op_text_hint);
        setImage(!picture || m == null ? null : m.image());
    }

    void clearSensitiveInput() {
        ui.replacement.setText(null);
        originalText = draftText = null;
        setImage(null);
    }

    record Input(SparseArray<Parcelable> fields, String image) {}

    Input input() {
        SparseArray<Parcelable> fields = new SparseArray<>();
        ui.getRoot().saveHierarchyState(fields);
        return new Input(fields, image);
    }

    void restoreInput(Input input) {
        ui.getRoot().restoreHierarchyState(input.fields);
        setImage(input.image);
    }

    void restore(EditorOperation old) {
        page(old.removing(), old.ui.clearSelection.getVisibility() == View.VISIBLE,
                old.ui.textSection.getVisibility() == View.VISIBLE,
                old.ui.imageSection.getVisibility() == View.VISIBLE);
        originalText = old.originalText;
        draftText = old.draftText;
        ui.widthPx.setHint(old.ui.widthPx.getHint());
        ui.heightPx.setHint(old.ui.heightPx.getHint());
        ui.opacity.setHint(old.ui.opacity.getHint());
        ui.fontSize.setHint(old.ui.fontSize.getHint());
        ui.textHint.setText(old.ui.textHint.getText());
        ui.removeGone.setSelected(old.ui.removeGone.isSelected());
        ui.removeKeep.setSelected(old.ui.removeKeep.isSelected());
        restoreInput(old.input());
        if (old.ui.error.getVisibility() == View.VISIBLE) showError(old.ui.error.getText().toString());
        setBusy(!old.ui.applyModify.isEnabled());
    }

    void setImage(String encoded) {
        Bitmap bitmap = null;
        if (encoded != null) {
            byte[] png = Base64.getDecoder().decode(encoded);
            bitmap = BitmapFactory.decodeByteArray(png, 0, png.length);
            if (bitmap == null) {
                showError(ui.getRoot().getContext().getString(R.string.op_import_error));
                return;
            }
            ui.dimensions.setText(ui.getRoot().getContext().getString(
                    R.string.op_dimensions, bitmap.getWidth(), bitmap.getHeight()));
        }
        image = encoded;
        BitmapDrawable icon = null;
        if (bitmap != null) {
            var resources = ui.getRoot().getResources();
            icon = new BitmapDrawable(resources, bitmap);
            float scale = 56 * resources.getDisplayMetrics().density / Math.max(bitmap.getWidth(), bitmap.getHeight());
            icon.setBounds(0, 0, Math.max(1, Math.round(bitmap.getWidth() * scale)),
                    Math.max(1, Math.round(bitmap.getHeight() * scale)));
        }
        ui.dimensions.setCompoundDrawablesRelative(icon, null, null, null);
        ui.pickImage.setText(encoded == null ? R.string.op_pick : R.string.op_change);
        show(ui.dimensions, encoded != null);
        show(ui.removeImage, encoded != null);
        show(ui.error, false);
    }
}
