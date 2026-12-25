package com.firesahc.xposed.godmodepro.manager.overlay;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.os.Parcelable;
import android.util.SparseArray;
import android.view.View;
import android.widget.EditText;
import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorOperationBinding;
import com.firesahc.xposed.godmodepro.ipc.OperationCommand;
import com.firesahc.xposed.godmodepro.rule.Rule;

import java.util.Base64;
import java.util.function.Consumer;

import static com.firesahc.xposed.godmodepro.manager.overlay.EditorWindow.show;

/** Unsaved form input lives only in this overlay. Applying updates the target-side draft. */
final class EditorOperation {
    private final EditorOperationBinding ui;
    private String image;

    EditorOperation(EditorOperationBinding ui, Consumer<String> submit, Runnable pick) {
        this.ui = ui;
        ui.removeGone.setOnClickListener(v -> submit.accept("op:gone"));
        ui.removeKeep.setOnClickListener(v -> submit.accept("op:invisible"));
        ui.clearSelection.setOnClickListener(v -> submit.accept("op:clear"));
        ui.pickImage.setOnClickListener(v -> pick.run());
        ui.removeImage.setOnClickListener(v -> setImage(null));
        ui.clearText.setOnCheckedChangeListener((v, checked) -> ui.replacement.setEnabled(!checked));
        ui.applyModify.setOnClickListener(v -> {
            String action;
            try {
                String text = ui.replacement.getText().toString();
                var modification = new Rule.Modify(integer(ui.widthPx), integer(ui.heightPx),
                        decimal(ui.opacity), decimal(ui.fontSize), integer(ui.horizontal), integer(ui.vertical),
                        ui.clearText.isChecked() ? "" : text.isEmpty() ? null : text, image);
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
        ui.replacement.setEnabled(!busy && !ui.clearText.isChecked());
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

    boolean removing() { return ui.removeForm.getVisibility() == View.VISIBLE; }

    private void page(boolean removing, boolean configured, boolean imageCapable) {
        show(ui.removeForm, removing);
        show(ui.modifyForm, !removing);
        show(ui.applyModify, !removing);
        show(ui.clearSelection, configured);
        show(ui.imageSection, !removing && imageCapable);
        show(ui.error, false);
    }

    void load(String command, boolean removing, boolean imageCapable) {
        setBusy(false);
        if (removing) {
            boolean gone = "op:gone".equals(command);
            boolean keep = "op:invisible".equals(command);
            page(true, gone || keep, false);
            ui.removeGone.setSelected(gone);
            ui.removeKeep.setSelected(keep);
            return;
        }
        Rule.Modify m = command != null && OperationCommand.decode(command) instanceof Rule.Modify modify
                ? modify : null;
        page(false, m != null, imageCapable || m != null && m.image() != null);
        set(ui.widthPx, m == null ? null : m.width());
        set(ui.heightPx, m == null ? null : m.height());
        set(ui.opacity, m == null ? null : m.alpha());
        set(ui.fontSize, m == null ? null : m.textSize());
        set(ui.horizontal, m == null ? null : m.xOffset());
        set(ui.vertical, m == null ? null : m.yOffset());
        set(ui.replacement, m == null ? null : m.text());
        ui.clearText.setChecked(m != null && "".equals(m.text()));
        setImage(m == null ? null : m.image());
    }

    void clearSensitiveInput() {
        ui.replacement.setText(null);
        ui.clearText.setChecked(false);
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
                old.ui.imageSection.getVisibility() == View.VISIBLE);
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
