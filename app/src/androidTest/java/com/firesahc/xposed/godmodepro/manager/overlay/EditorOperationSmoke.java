package com.firesahc.xposed.godmodepro.manager.overlay;

import android.content.Context;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorOperationBinding;
import com.firesahc.xposed.godmodepro.ipc.OperationCommand;
import com.firesahc.xposed.godmodepro.rule.Rule;

import java.util.ArrayList;
import java.util.List;

/** Run on the main thread with a real layout but no foreground grant or system picker. */
public final class EditorOperationSmoke {
    private EditorOperationSmoke() {}

    public static void verify(Context context, String png) {
        var inflater = LayoutInflater.from(new ContextThemeWrapper(context, R.style.Theme_GodModePro_Editor));
        var ui = EditorOperationBinding.inflate(inflater);
        var commands = new ArrayList<String>();
        var form = new EditorOperation(ui, commands::add, () -> commands.add("pick"));
        form.load(null, true, true);
        check(form.removing() && !ui.removeGone.isSelected() && !ui.removeKeep.isSelected());
        check(ui.modifyForm.getVisibility() == View.GONE && commands.isEmpty());
        ui.removeKeep.performClick();
        check(commands.equals(List.of("op:invisible")));
        form.load("op:invisible", false, true);
        ui.applyModify.performClick();
        check(commands.size() == 1 && ui.error.getVisibility() == View.VISIBLE);
        ui.widthPx.setText("0");
        ui.heightPx.setText("120");
        ui.opacity.setText("0.5");
        ui.fontSize.setText("16");
        ui.replacement.setText("draft");
        check(commands.equals(List.of("op:invisible")));
        ui.pickImage.performClick();
        check(commands.get(1).equals("pick"));
        form.setImage(png);
        var rebuilt = EditorOperationBinding.inflate(inflater);
        var next = new EditorOperation(rebuilt, commands::add, () -> {});
        next.restore(form);
        check(commands.equals(List.of("op:invisible", "pick")));
        rebuilt.applyModify.performClick();
        check(commands.size() == 3 && commands.get(2).startsWith("op:modify:"));
        var patch = (Rule.Modify) OperationCommand.decode(commands.get(2));
        check(png.equals(patch.image()) && Integer.valueOf(0).equals(patch.width()));
        next.load(commands.get(2), false, true);
        rebuilt.removeImage.performClick();
        check(commands.size() == 3);
        rebuilt.applyModify.performClick();
        var remaining = (Rule.Modify) OperationCommand.decode(commands.get(3));
        check(remaining.image() == null && remaining.width() == 0);
        rebuilt.clearSelection.performClick();
        check(commands.get(4).equals("op:clear"));
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Editor operation form");
    }
}
