package com.firesahc.xposed.godmodepro.manager.overlay;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.os.Parcelable;
import android.util.SparseArray;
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

    EditorOperation(EditorOperationBinding ui, Consumer<String> submit) {
        this.ui = ui;
        ui.removeGone.setOnClickListener(v -> submit.accept("op:gone"));
        ui.removeKeep.setOnClickListener(v -> submit.accept("op:invisible"));
        ui.clearText.setOnCheckedChangeListener((v, checked) -> ui.replacement.setEnabled(!checked));
        ui.applyModify.setOnClickListener(v -> {
            try {
                String text = ui.replacement.getText().toString();
                var modification = new Rule.Modify(integer(ui.widthPx), integer(ui.heightPx),
                        decimal(ui.opacity), decimal(ui.fontSize), integer(ui.horizontal), integer(ui.vertical),
                        ui.clearText.isChecked() ? "" : text.isEmpty() ? null : text,
                        ui.useImage.isChecked() ? image : null);
                submit.accept(OperationCommand.encode(modification));
            } catch (IllegalArgumentException invalid) {
                show(ui.error, true);
                ui.error.post(() -> ui.error.requestRectangleOnScreen(
                        new android.graphics.Rect(0, 0, ui.error.getWidth(), ui.error.getHeight())));
            }
        });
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

    void load(String command) {
        Rule.Modify m = OperationCommand.decode(command) instanceof Rule.Modify modify ? modify : null;
        set(ui.widthPx, m == null ? null : m.width());
        set(ui.heightPx, m == null ? null : m.height());
        set(ui.opacity, m == null ? null : m.alpha());
        set(ui.fontSize, m == null ? null : m.textSize());
        set(ui.horizontal, m == null ? null : m.xOffset());
        set(ui.vertical, m == null ? null : m.yOffset());
        set(ui.replacement, m == null ? null : m.text());
        ui.clearText.setChecked(m != null && "".equals(m.text()));
        boolean selected = m != null && m.image() != null;
        String pending = ui.getRoot().getContext().getSharedPreferences("editor", Context.MODE_PRIVATE)
                .getString("replacement", null);
        display(selected ? m.image() : pending);
        ui.useImage.setChecked(selected);
        ui.removeGone.setSelected("op:gone".equals(command));
        ui.removeKeep.setSelected("op:invisible".equals(command));
        show(ui.error, false);
    }

    void clearSensitiveInput() {
        ui.replacement.setText(null);
        ui.useImage.setChecked(false);
        display(null);
    }

    void restore(EditorOperation old) {
        SparseArray<Parcelable> fields = new SparseArray<>();
        old.ui.getRoot().saveHierarchyState(fields);
        display(old.image);
        ui.getRoot().restoreHierarchyState(fields);
    }

    private void display(String encoded) {
        image = encoded;
        ui.useImage.setText(image == null ? R.string.op_no_image : R.string.op_image);
        ui.useImage.setEnabled(image != null);
        show(ui.icon, image != null);
        if (image != null) {
            byte[] png = Base64.getDecoder().decode(image);
            ui.icon.setImageBitmap(BitmapFactory.decodeByteArray(png, 0, png.length));
        } else ui.icon.setImageDrawable(null);
    }
}
