package com.firesahc.xposed.godmodepro.runtime.window;

import android.content.res.Resources;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.rule.RuleDefinition.Element;
import com.firesahc.xposed.godmodepro.rule.RuleDefinition.WindowSelector;
import com.firesahc.xposed.godmodepro.runtime.execution.VisibilityLedger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One bounded pass through a window. Discard ambiguous elements and incomplete observations. */
final class WindowTree {
    private static final int MAX_VIEWS = 2048;
    private final List<View> elements = new ArrayList<>();
    private final Map<Element, View> unique = new HashMap<>();
    private final Map<View, Element> keys = new IdentityHashMap<>();
    private String title = "";
    private String detail = "";
    private boolean complete;

    WindowTree(WindowSession session, Set<View> excluded, VisibilityLedger<View> visibility) {
        View root = session.root();
        ArrayDeque<View> stack = new ArrayDeque<>();
        stack.push(root);
        int remaining = MAX_VIEWS;
        while (!stack.isEmpty()) {
            View v = stack.pop();
            if (--remaining < 0) return;
            if (excluded.contains(v) || !v.isAttachedToWindow()) continue;
            if (v != root && v.getVisibility() != View.VISIBLE && !visibility.owns(v)) continue;
            if (v != root) inspect(v);
            if (v instanceof ViewGroup group) {
                if (group.getChildCount() > remaining - stack.size()) return;
                for (int i = group.getChildCount() - 1; i >= 0; i--) {
                    View child = group.getChildAt(i);
                    if (child != null) stack.push(child);
                }
            }
        }
        complete = true;
    }

    private void inspect(View v) {
        elements.add(v);
        if (v instanceof EditText || v.onCheckIsTextEditor()) return;
        String text = "";
        if (v instanceof TextView label) {
            if (label.getTransformationMethod() instanceof PasswordTransformationMethod) return;
            text = shortText(label.getText());
            if (!text.isEmpty() && !(v instanceof Button) && !v.isClickable()) {
                if (title.isEmpty()) title = text;
                else if (detail.isEmpty()) detail = text;
            }
        }
        if (text.isEmpty()) text = shortText(v.getContentDescription());
        String resource = resourceName(v);
        if (resource.isEmpty() && text.isEmpty()) return;
        Element key = new Element(v.getClass().getName(), resource, text);
        keys.put(v, key);
        unique.put(key, unique.containsKey(key) ? null : v);
    }

    private static String shortText(CharSequence source) {
        if (source == null || source.length() > 256) return "";
        return source.toString().trim();
    }

    private static String resourceName(View v) {
        int id = v.getId();
        if (id == View.NO_ID || id == android.R.id.content) return "";
        try {
            return v.getResources().getResourceName(id);
        } catch (Resources.NotFoundException ignored) {
            return "";
        }
    }

    List<View> elements() { return elements; }

    Element key(View v) {
        Element key = keys.get(v);
        return complete && key != null && unique.get(key) == v ? key : null;
    }

    WindowSelector selector(WindowSession session) {
        if (!complete || session.host().isEmpty() || session.kind() == WindowSession.Kind.UNKNOWN) return null;
        if (session.kind() == WindowSession.Kind.ACTIVITY) {
            return new WindowSelector("ACTIVITY", session.host(), session.ownerClass(), "", "");
        }
        if (!session.canClose() || title.isEmpty()) return null;
        String normalized = title.replace("…", "").replace("...", "").trim();
        if (normalized.isEmpty() || normalized.equalsIgnoreCase("loading")
                || normalized.equals("正在载入") || normalized.equals("加载中")
                || normalized.equals("正在加载")) return null;
        return new WindowSelector(session.kind().name(), session.host(), session.ownerClass(), title, detail);
    }
}
