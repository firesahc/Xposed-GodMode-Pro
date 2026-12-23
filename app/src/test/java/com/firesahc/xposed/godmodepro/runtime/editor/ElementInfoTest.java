package com.firesahc.xposed.godmodepro.runtime.editor;

import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

import org.junit.Test;

import static org.junit.Assert.*;

public class ElementInfoTest {
    @Test public void actualTextAndDescriptionSurviveOutsideTheRule() {
        ElementInfo info = ElementInfo.from(new Node(0, 1, "android.widget.Button", "example:id/messages",
                "消息 19 条", "查看收件箱", null, false));
        assertEquals("android.widget.Button", info.viewClass());
        assertEquals("example:id/messages", info.resource());
        assertEquals("消息 19 条", info.text());
        assertEquals("查看收件箱", info.description());
        assertEquals("Button · messages · 消息 19 条 · 查看收件箱", info.summary());
    }

    @Test public void unavailableContentAndNoCursorDoNotExposeOldValues() {
        ElementInfo info = ElementInfo.from(new Node(0, 0, "View", "", "x".repeat(257), "", null, false));
        assertNull(info.resource());
        assertNull(info.text());
        assertNull(info.description());
        assertEquals("View", info.summary());
        assertEquals("", ElementInfo.from(null).summary());
    }
}
