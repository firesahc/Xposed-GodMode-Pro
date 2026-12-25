package com.firesahc.xposed.godmodepro.manager.overlay;

import com.firesahc.xposed.godmodepro.manager.overlay.EditorFeedback.Result;

import org.junit.Test;

import static org.junit.Assert.*;

public class EditorFeedbackTest {
    @Test public void candidatesAreNotTargetsUntilSelectionIsValid() {
        assertEquals("候选 3 个 · 请限定条件", new Result(3, 0, 0, false, false, false, false, false).summary("op:gone"));
        assertEquals("无法定位 · 请调整条件", new Result(1, 0, 0, false, false, false, false, false).summary("op:gone"));
        assertEquals("唯一匹配 · 命中 1 个", new Result(1, 1, 0, true, false, false, false, false).summary("op:gone"));
    }

    @Test public void previewPersistsAcrossPollsForUniqueAndBatch() {
        assertEquals("预览中 · 已隐藏 1 个", new Result(1, 1, 0, true, true, false, false, false).summary("op:gone"));
        assertEquals("全部命中 3 个 · 请先预览", new Result(3, 3, 0, true, false, true, false, false).summary("op:gone"));
        assertEquals("预览中 · 已隐藏 3 个", new Result(3, 3, 0, true, true, true, false, false).summary("op:gone"));
    }

    @Test public void perItemReportsDistinctTargetsAndSkippedRows() {
        assertEquals("命中 2 项 · 跳过 1 项 · 请先预览", new Result(4, 2, 1, true, false, false, true, true).summary("op:gone"));
        assertEquals("预览中 · 已隐藏 2 项", new Result(4, 2, 1, true, true, true, true, true).summary("op:gone"));
        assertEquals("逐项命中 2 个 · 请先预览", new Result(2, 2, 0, true, false, false, true, false).summary("op:gone"));
    }

    @Test public void locatedWithoutOperationIsNotAMissingMatch() {
        var located = new Result(1, 1, 0, true, false, false, false, false);
        assertEquals("命中 1 个 · 请选择移除或修改", located.summary(null));
        assertEquals("命中 1 个 · 请先预览", located.summary("op:modify:payload"));
        var ambiguous = new Result(2, 0, 0, false, false, false, false, false);
        assertEquals("候选 2 个 · 请限定条件", ambiguous.summary(null));
        var items = new Result(4, 2, 1, true, false, false, true, true);
        assertEquals("命中 2 项 · 跳过 1 项 · 请选择移除或修改", items.summary(null));
    }

    @Test public void modificationPreviewDoesNotReportHiddenTargets() {
        var preview = new Result(2, 2, 0, true, true, true, false, false);
        assertEquals("预览中 · 已修改 2 个", preview.summary("op:modify:payload"));
        assertEquals("预览中 · 已隐藏 2 个", preview.summary("op:invisible"));
    }

    @Test public void successfulOperationsAreNotWarnings() {
        assertFalse(EditorFeedback.isWarningMessage("规则已保存"));
        assertFalse(EditorFeedback.isWarningMessage("已撤销"));
        assertFalse(EditorFeedback.isWarningMessage("预览中 · 1 个控件"));
        assertTrue(EditorFeedback.isWarningMessage("预览失败"));
        assertTrue(EditorFeedback.isWarningMessage("目标已改变，请重新选择"));
    }
}
