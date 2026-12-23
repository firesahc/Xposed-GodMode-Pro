package com.firesahc.xposed.godmodepro.runtime.window;

import android.content.res.Resources;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.runtime.execution.VisibilityLedger;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.State;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Maps one observation's indices back to local views. Never retained across evaluations. */
final class WindowTree {
    private final List<View> views = new ArrayList<>();
    private final WindowSnapshot snapshot;

    WindowTree(WindowSession session, Set<View> excluded, VisibilityLedger<View> visibility,
               java.util.function.Function<View, Integer> itemType) {
        String host = session.host();
        int slash = host.indexOf('/');
        String pkg = slash > 0 ? host.substring(0, slash) : "";
        snapshot = WindowSnapshot.capture(pkg, session.ruleKind(), host, session.ownerClass(),
                session.root(), new WindowSnapshot.Source<View>() {
            private Integer type;
            @Override public Integer viewType(View v) {
                type = itemType == null ? null : itemType.apply(v);
                return type;
            }
            @Override public boolean itemRoot(View v) { return type != null; }
            private String resource;
            private String title = "";
            private boolean headingSeen;

            @Override public State state(View v) {
                if (excluded.contains(v)) return State.OVERLAY;
                if (!v.isAttachedToWindow()) return State.DETACHED;
                if (v instanceof EditText || v.onCheckIsTextEditor()
                        || v instanceof TextView label && password(label)) return State.SENSITIVE;
                if (v != session.root() && v.getVisibility() != View.VISIBLE) {
                    return visibility.owns(v) ? State.MODULE_HIDDEN : State.HOST_HIDDEN;
                }
                return State.VISIBLE;
            }

            @Override public String viewClass(View v) {
                views.add(v);
                return v.getClass().getName();
            }

            @Override public String resource(View v) {
                resource = resourceName(v);
                return resource;
            }

            @Override public String text(View v) {
                if (!(v instanceof TextView label)) return "";
                CharSequence value = label.getText();
                String text = value == null ? "" : value.length() > 256 ? null : value.toString().trim();
                if (v != session.root() && !(v instanceof Button) && !v.isClickable()
                        && RuleCapture.heading(resource)) {
                    // Multiple headings or an unfilled title cannot identify this presentation.
                    title = headingSeen || text == null || text.isEmpty() ? null : text;
                    headingSeen = true;
                }
                return text;
            }

            @Override public String description(View v) {
                CharSequence value = v.getContentDescription();
                return value == null ? "" : value.length() > 256 ? null : value.toString().trim();
            }

            @Override public String title() { return title; }
            @Override public int childCount(View v) {
                return v instanceof ViewGroup group ? group.getChildCount() : 0;
            }
            @Override public View childAt(View v, int index) {
                return ((ViewGroup) v).getChildAt(index);
            }
        });
    }

    private static boolean password(TextView label) {
        if (label.getTransformationMethod() instanceof PasswordTransformationMethod) return true;
        int type = label.getInputType() & (InputType.TYPE_MASK_CLASS | InputType.TYPE_MASK_VARIATION);
        return type == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)
                || type == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                || type == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                || type == (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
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

    WindowSnapshot snapshot() { return snapshot; }
    View view(int index) { return views.get(index); }
    int index(View view) {
        for (int i = 1; i < snapshot.nodes().size(); i++) if (views.get(i) == view) return i;
        return -1;
    }
    List<View> elements() {
        return snapshot.complete() ? views.subList(1, views.size()) : List.of();
    }
}
