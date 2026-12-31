package com.firesahc.xposed.godmodepro.manager.overlay;

import android.content.Context;
import android.os.Bundle;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorOperationBinding;
import com.firesahc.xposed.godmodepro.databinding.EditorRangeBinding;
import com.firesahc.xposed.godmodepro.databinding.EditorToolbarBinding;
import com.firesahc.xposed.godmodepro.ipc.OperationCommand;
import com.firesahc.xposed.godmodepro.rule.Rule;

import java.util.ArrayList;
import java.util.List;

/** Run on the main thread with a real layout but no foreground grant or system picker. */
public final class EditorOperationSmoke {
    private EditorOperationSmoke() {}

    public static void verify(Context context, String png) {
        var inflater = LayoutInflater.from(new ContextThemeWrapper(context, R.style.Theme_GodModePro_Editor));
        verifyScope(inflater);
        verifyWindowPages(inflater);
        verifyEvidenceFilters(inflater);
        var ui = EditorOperationBinding.inflate(inflater);
        var commands = new ArrayList<String>();
        var form = new EditorOperation(ui, commands::add, () -> commands.add("pick"));
        Bundle target = new Bundle();
        target.putBoolean("imageCapable", true);
        target.putInt("originalWidth", 320);
        target.putInt("originalHeight", 180);
        target.putFloat("originalAlpha", 0.75f);
        form.load(null, true, target);
        check(form.removing() && !ui.removeGone.isSelected() && !ui.removeKeep.isSelected());
        check(ui.modifyForm.getVisibility() == View.GONE && commands.isEmpty());
        ui.removeKeep.performClick();
        check(commands.equals(List.of("op:invisible")));
        form.load("op:invisible", false, target);
        check(ui.imageSection.getVisibility() == View.VISIBLE && ui.textSection.getVisibility() == View.GONE);
        check(ui.widthPx.getHint().toString().contains("320") && ui.heightPx.getHint().toString().contains("180"));
        check(ui.opacity.getHint().toString().contains("75"));
        ui.applyModify.performClick();
        check(commands.size() == 1 && ui.error.getVisibility() == View.VISIBLE);
        ui.widthPx.setText("0");
        ui.heightPx.setText("120");
        ui.opacity.setText("101");
        ui.applyModify.performClick();
        check(ui.error.getVisibility() == View.VISIBLE && commands.size() == 1);
        ui.opacity.setText("50");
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
        check(patch.alpha() == 0.5f && patch.text() == null && patch.textSize() == null);
        next.load(commands.get(2), false, target);
        check("50".contentEquals(rebuilt.opacity.getText()));
        rebuilt.removeImage.performClick();
        check(commands.size() == 3);
        rebuilt.applyModify.performClick();
        var remaining = (Rule.Modify) OperationCommand.decode(commands.get(3));
        check(remaining.image() == null && remaining.width() == 0);
        rebuilt.clearSelection.performClick();
        check(commands.get(4).equals("op:clear"));
        target.putBoolean("imageCapable", false);
        target.putBoolean("textCapable", true);
        target.putString("originalText", "原文");
        target.putFloat("originalTextSize", 36f);
        next.load(null, false, target);
        check(rebuilt.imageSection.getVisibility() == View.GONE && rebuilt.textSection.getVisibility() == View.VISIBLE);
        check("原文".contentEquals(rebuilt.replacement.getText()));
        rebuilt.opacity.setText("100");
        rebuilt.applyModify.performClick();
        var opaque = (Rule.Modify) OperationCommand.decode(commands.get(5));
        check(opaque.alpha() == 1f && opaque.text() == null && opaque.width() == null && opaque.image() == null);
        rebuilt.opacity.setText("0");
        rebuilt.fontSize.setText("16");
        rebuilt.replacement.setText("");
        check(commands.size() == 6);
        form.restore(next);
        ui.applyModify.performClick();
        var cleared = (Rule.Modify) OperationCommand.decode(commands.get(6));
        check(cleared.alpha() == 0f && "".equals(cleared.text()) && cleared.textSize() == 16f);
        form.load(commands.get(6), false, target);
        check(ui.replacement.length() == 0);
        target.remove("originalText");
        form.load(null, false, target);
        ui.widthPx.setText("64");
        ui.applyModify.performClick();
        check(((Rule.Modify) OperationCommand.decode(commands.get(7))).text() == null);
        form.load(null, false, Bundle.EMPTY);
        check(ui.textSection.getVisibility() == View.GONE && ui.imageSection.getVisibility() == View.GONE);
    }

    private static void verifyScope(LayoutInflater inflater) {
        var ui = EditorRangeBinding.inflate(inflater);
        Bundle state = new Bundle();
        state.putString("selectionMode", "UNIQUE");
        state.putString("feedAvailability", "ROOT_SELECTED");
        EditorRange.render(ui, state, true);
        check(ui.matchUnique.isChecked() && !ui.matchFeed.isEnabled() && ui.feedOptions.getVisibility() == View.GONE);
        check(inflater.getContext().getString(R.string.range_root_selected).contentEquals(ui.rangeHint.getText()));
        state.putString("feedAvailability", "AVAILABLE");
        state.putBoolean("descendant", true);
        EditorRange.render(ui, state, true);
        check(ui.matchFeed.isEnabled() && inflater.getContext().getString(R.string.range_window_unique)
                .contentEquals(ui.rangeHint.getText()));

        state.putString("selectionMode", "FEED_ROOT");
        state.putString("feedAvailability", "AVAILABLE");
        state.putString("itemRootClass", "android.widget.FrameLayout");
        state.putInt("viewType", 0);
        state.putString("elementClass", "android.widget.TextView");
        state.putString("elementText", "广告");
        state.putString("containerClass", "androidx.recyclerview.widget.RecyclerView");
        state.putString("containerResource", "demo:id/feed");
        state.putInt("attachedItemCount", 5);
        state.putInt("eligibleItemCount", 3);
        state.putInt("candidateCount", 3);
        state.putInt("targetCount", 3);
        state.putBoolean("located", true);
        EditorRange.render(ui, state, true);
        check(ui.matchFeed.isChecked() && ui.feedRoot.isChecked() && ui.cardWarning.getVisibility() == View.VISIBLE);
        check(ui.sampleCard.getText().toString().contains("FrameLayout") && ui.sampleCard.getText().toString().contains("0"));
        check(ui.sampleElement.getText().toString().contains("广告") && ui.sampleList.getText().toString().contains("feed"));

        state.putString("selectionMode", "FEED_ELEMENT");
        state.putBoolean("previewing", true);
        state.putString("message", "预览中 · 2 个控件");
        state.putString("operation", "op:gone");
        state.putInt("ambiguousGroups", 1);
        state.putInt("targetCount", 2);
        EditorRange.render(ui, state, false);
        check(ui.feedElement.isChecked() && !ui.feedElement.isEnabled() && !ui.matchUnique.isEnabled());
        check(ui.cardWarning.getVisibility() == View.GONE);
        check(EditorFeedback.summary(state).equals("预览中 · 已隐藏 2 个元素 · 跳过 1 张歧义卡片"));
    }

    private static void verifyWindowPages(LayoutInflater inflater) {
        var toolbar = EditorToolbarBinding.inflate(inflater);
        var content = new EditorContent(toolbar);
        var pane = toolbar.recognition;
        var state = new Bundle();
        state.putString("windowKind", "POPUP");
        state.putString("owner", "android.widget.PopupWindow");
        state.putString("host", "example.app/example.app.MainActivity");
        state.putInt("windowCount", 2);
        state.putBoolean("canClose", true);
        state.putBoolean("windowReady", true);
        state.putString("matchedTitle", "更新应用");
        state.putString("titleState", "EXACT");
        state.putBoolean("evidence", true);
        state.putString("evidenceClass", "android.widget.TextView");
        state.putString("evidenceResource", "example.app:id/tab");
        state.putString("evidenceText", "推荐");
        state.putString("evidenceTextMode", "CONTAINS");
        state.putString("evidenceParent", "android.widget.LinearLayout");
        state.putString("evidencePath", "[0, 2]");
        state.putString("message", "规则已保存");
        content.renderWindow(state, EditorPages.Recognition.EDIT);
        check(pane.windowBar.getVisibility() == View.VISIBLE && !pane.windowPrev.isEnabled() && pane.windowNext.isEnabled());
        check("PopupWindow".contentEquals(pane.windowName.getText()) && "更新应用".contentEquals(pane.windowCaption.getText()));
        check("规则已保存".contentEquals(toolbar.status.getText()));
        check("TextView · tab\n推荐".contentEquals(pane.beginEvidence.propertyValue.getText()));
        check(pane.windowConditions.getVisibility() == View.GONE && pane.clearEvidence.getVisibility() == View.VISIBLE);
        content.renderWindow(state, EditorPages.Recognition.DETAILS);
        check(pane.windowSummary.getVisibility() == View.GONE && pane.windowBar.getVisibility() == View.GONE);
        check("example.app.MainActivity".contentEquals(pane.host.propertyValue.getText()));
        var parent = pane.markerDetails;
        check("example.app:id/tab".contentEquals(parent.markerResource.propertyValue.getText()));
        check(parent.markerDescription.getRoot().getVisibility() == View.GONE);
        check(inflater.getContext().getString(R.string.mode_contains).contentEquals(parent.markerText.propertyState.getText()));
        check("android.widget.LinearLayout".contentEquals(parent.markerParent.propertyValue.getText()));
        check("[0, 2]".contentEquals(parent.markerPath.propertyValue.getText()));
        var child = pane.childDetails;
        check(child.getRoot().getVisibility() == View.GONE);
        state.putString("evidenceClass", "android.widget.FrameLayout");
        state.putString("evidenceDescendantLabel", "TextView · 限时活动");
        state.putString("evidenceDescendantClass", "android.widget.TextView");
        state.putString("evidenceDescendantText", "限时活动");
        state.putString("evidenceDescendantTextMode", "EXACT");
        state.putString("evidenceDescendantPath", "[1]");
        content.renderWindow(state, EditorPages.Recognition.DETAILS);
        check(child.getRoot().getVisibility() == View.VISIBLE);
        check("限时活动".contentEquals(child.markerText.propertyValue.getText()));
        check("[1]".contentEquals(child.markerPath.propertyValue.getText()));
        check("[0, 2]".contentEquals(parent.markerPath.propertyValue.getText()));
        check(inflater.getContext().getString(R.string.editor_descendant_path).contentEquals(child.markerPath.propertyName.getText()));
        content.renderWindow(state, EditorPages.Recognition.SUMMARY);
        check(pane.beginEvidence.getRoot().getVisibility() == View.GONE && pane.clearEvidence.getVisibility() == View.GONE);
        check(pane.windowConditions.getVisibility() == View.VISIBLE && parent.getRoot().getVisibility() == View.GONE);
        check(child.getRoot().getVisibility() == View.GONE);
        check(pane.evidenceSummary.propertyValue.getText().toString().contains("限时活动"));
        state.putInt("windowCount", 1);
        state.putBoolean("evidenceInvalid", true);
        state.putBoolean("windowReady", false);
        content.renderWindow(state, EditorPages.Recognition.EDIT);
        check(!toolbar.whole.isEnabled() && !toolbar.enterElements.isEnabled());
        check(pane.windowBar.getVisibility() == View.GONE && pane.beginEvidence.getRoot().isEnabled());
        check(toolbar.status.getText().toString().startsWith("规则已保存"));
    }

    private static void verifyEvidenceFilters(LayoutInflater inflater) {
        var toolbar = EditorToolbarBinding.inflate(inflater);
        var content = new EditorContent(toolbar);
        var filters = toolbar.filters;
        var state = new Bundle();
        state.putString("page", "elements");
        state.putBoolean("canChooseDescendant", true);
        content.renderConditions(state, true);
        check(filters.noRule.getVisibility() == View.VISIBLE);
        check(filters.beginDescendant.getRoot().getVisibility() == View.VISIBLE && filters.beginDescendant.getRoot().isEnabled());
        check(filters.clearDescendant.getVisibility() == View.GONE);
        state.putBoolean("descendant", true);
        state.putString("descendantLabel", "TextView · 广告");
        content.renderConditions(state, true);
        check("TextView · 广告".contentEquals(filters.beginDescendant.propertyValue.getText()));
        check(filters.clearDescendant.getVisibility() == View.VISIBLE);
        var context = inflater.getContext();
        state.putString("page", "evidence");
        state.putString("evidenceRole", "WINDOW_DESCENDANT");
        state.putBoolean("choosingDescendant", true);
        state.putBoolean("path", true);
        state.putString("rulePath", "[1, 0]");
        state.putString("textMode", "PREFIX");
        state.putString("textValue", "推广");
        content.renderConditions(state, true);
        check(filters.beginDescendant.getRoot().getVisibility() == View.GONE && filters.clearDescendant.getVisibility() == View.GONE);
        check(context.getString(R.string.editor_descendant_path).contentEquals(filters.matchPath.getText()));
        check(filters.matchPath.isChecked() && "[1, 0]".contentEquals(filters.pathValue.getText()));
        check(context.getString(R.string.mode_prefix).contentEquals(filters.matchText.propertyState.getText()));
        state.putBoolean("choosingDescendant", false);
        state.putString("evidenceRole", "WINDOW_ELEMENT");
        content.renderConditions(state, true);
        check(context.getString(R.string.absolute_path).contentEquals(filters.matchPath.getText()));
        check(filters.beginDescendant.getRoot().getVisibility() == View.VISIBLE && filters.clearDescendant.getVisibility() == View.VISIBLE);
        state.putBoolean("descendant", false);
        content.renderConditions(state, true);
        check(filters.beginDescendant.getRoot().isEnabled() && filters.clearDescendant.getVisibility() == View.GONE);
        state.putBoolean("descendant", true);
        state.remove("evidenceRole");
        state.putString("page", "elements");
        state.putString("selectionMode", "FEED_ELEMENT");
        content.renderConditions(state, true);
        check(context.getString(R.string.relative_path).contentEquals(filters.matchPath.getText()));
        check(filters.beginDescendant.getRoot().getVisibility() == View.VISIBLE && filters.clearDescendant.getVisibility() == View.VISIBLE);
        state.putString("selectionMode", "FEED_ROOT");
        content.renderConditions(state, true);
        check(filters.beginDescendant.getRoot().isEnabled() && filters.clearDescendant.getVisibility() == View.VISIBLE);
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Editor operation form");
    }
}
