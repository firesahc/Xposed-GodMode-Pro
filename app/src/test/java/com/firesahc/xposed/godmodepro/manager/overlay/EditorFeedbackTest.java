package com.firesahc.xposed.godmodepro.manager.overlay;

import com.firesahc.xposed.godmodepro.manager.overlay.EditorFeedback.Result;

import org.junit.Test;

import static com.firesahc.xposed.godmodepro.manager.overlay.EditorRange.*;
import static org.junit.Assert.*;

public class EditorFeedbackTest {
    @Test public void candidatesAreNotTargetsUntilSelectionIsValid() {
        assertEquals("候选 3 个 · 请限定条件", new Result(3, 0, 0, 0, false, false, UNIQUE, false).summary("op:gone"));
        assertEquals("无法定位 · 请调整条件", new Result(1, 0, 0, 0, false, false, UNIQUE, false).summary(null));
        assertEquals("未定位基准元素 · 请调整条件", new Result(3, 1, 1, 0, false, false, ROOT, true).summary(null));
        assertEquals("有 2 张卡片读取不完整 · 请重新选择", new Result(3, 1, 0, 2, false, false, ELEMENT, true).summary(null));
    }

    @Test public void uniqueRemovalDoesNotRequirePreviewButModificationDoes() {
        assertEquals("唯一匹配 · 命中 1 个", new Result(1, 1, 0, 0, true, false, UNIQUE, false).summary("op:gone"));
        assertEquals("预览中 · 已隐藏 1 个", new Result(1, 1, 0, 0, true, true, UNIQUE, false).summary("op:gone"));
        assertEquals("命中 1 个 · 请先预览", new Result(1, 1, 0, 0, true, false, UNIQUE, true).summary("op:modify:payload"));
    }

    @Test public void feedReportsDistinctTargetsAndSkippedCardsEvenWhilePreviewing() {
        var cards = new Result(4, 2, 1, 0, true, false, ROOT, true);
        assertEquals("命中 2 张卡片 · 跳过 1 张歧义卡片 · 请先预览", cards.summary("op:gone"));
        assertEquals("命中 2 张卡片 · 跳过 1 张歧义卡片 · 请选择移除或修改", cards.summary(null));
        var preview = new Result(4, 2, 1, 0, true, true, ROOT, true);
        assertEquals("预览中 · 已隐藏 2 张卡片 · 跳过 1 张歧义卡片", preview.summary("op:gone"));
        assertEquals("命中 2 个元素 · 请先预览", new Result(2, 2, 0, 0, true, false, ELEMENT, true).summary("op:gone"));
    }

    @Test public void locatedWithoutOperationIsNotAMissingMatch() {
        var located = new Result(1, 1, 0, 0, true, false, UNIQUE, false);
        assertEquals("命中 1 个 · 请选择移除或修改", located.summary(null));
    }

    @Test public void modificationPreviewDoesNotReportHiddenTargets() {
        var preview = new Result(2, 2, 0, 0, true, true, ELEMENT, true);
        assertEquals("预览中 · 已修改 2 个元素", preview.summary("op:modify:payload"));
        assertEquals("预览中 · 已隐藏 2 个元素", preview.summary("op:invisible"));
    }

    @Test public void receiptPresenceIsSeparateFromSeverity() {
        assertTrue(EditorFeedback.hasReceipt("CONFIRMED"));
        assertTrue(EditorFeedback.hasReceipt("REJECTED"));
        assertTrue(EditorFeedback.hasReceipt("UNKNOWN"));
        assertFalse(EditorFeedback.hasReceipt(null));
        assertFalse(EditorFeedback.hasReceipt("invalid"));
        assertFalse(EditorFeedback.isWarningMessage("CONFIRMED", "INFO"));
        assertTrue(EditorFeedback.isWarningMessage("CONFIRMED", "WARNING"));
        assertTrue(EditorFeedback.isWarningMessage("REJECTED", "INFO"));
        assertTrue(EditorFeedback.isWarningMessage("UNKNOWN", "INFO"));
        assertTrue(EditorFeedback.isWarningMessage("invalid", "INFO"));
    }

    @Test public void ordinaryMessagesUseStructuredKindsAndUnknownKindsWarn() {
        assertFalse(EditorFeedback.isWarningMessage(null, "INFO"));
        assertFalse(EditorFeedback.isWarningMessage(null, "PREVIEW"));
        assertTrue(EditorFeedback.isWarningMessage(null, "WARNING"));
        assertTrue(EditorFeedback.isWarningMessage(null, null));
        assertTrue(EditorFeedback.isWarningMessage(null, "other"));
    }
}
