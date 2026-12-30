package com.firesahc.xposed.godmodepro.runtime.window;

import android.content.res.Resources;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.runtime.execution.VisibilityLedger;
import com.firesahc.xposed.godmodepro.runtime.execution.PropertyLedger;
import com.firesahc.xposed.godmodepro.runtime.execution.PropertyLedger.Key;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.State;

import java.util.ArrayList;
import java.util.List;

/** Maps one observation's indices back to local views. Never retained across evaluations. */
final class WindowTree {
    private final List<View> views = new ArrayList<>();
    private final WindowSnapshot snapshot;

    WindowTree(WindowSession session, VisibilityLedger<View> visibility, PropertyLedger<View> properties,
               WindowRuntime.Items itemType, boolean observeLists) {
        String host = session.host();
        int slash = host.indexOf('/');
        String pkg = slash > 0 ? host.substring(0, slash) : "";
        snapshot = WindowSnapshot.capture(pkg, session.ruleKind(), host, session.ownerClass(),
                session.root(), new WindowSnapshot.Source<View>() {
            private boolean itemRoot;
            @Override public Integer viewType(View v) {
                // Unknown type must still delimit this item, especially inside nested lists.
                itemRoot = itemType != null && itemType.isRoot(v);
                return itemRoot ? itemType.viewType(v) : null;
            }
            @Override public boolean itemRoot(View v) { return itemRoot; }

            // A list can be empty or its binding hooks unavailable. Neither permits taking
            // evidence from a distinct list, including the container itself.
            @Override public boolean listContainer(View v) {
                if (!observeLists || !(v instanceof ViewGroup)) return false;
                return v instanceof AdapterView<?> || recyclerView(v);
            }
            private String resource;
            private String title = "";
            private boolean headingSeen;

            @Override public State state(View v) {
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
                CharSequence value = (CharSequence) properties.original(v, Key.TEXT, label.getText());
                String text = value == null ? "" : value.length() > 256 ? null : value.toString().trim();
                if (v != session.root() && !(v instanceof Button) && !(boolean) properties.original(v, Key.CLICKABLE, v.isClickable())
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

    static boolean recyclerView(View view) {
        return inherits(view.getClass(), "androidx.recyclerview.widget.RecyclerView");
    }

    static boolean inherits(Class<?> type, String name) {
        for (; type != null && type != View.class; type = type.getSuperclass())
            if (type.getName().equals(name)) return true;
        return false;
    }

    static boolean password(TextView label) {
        if (label.getTransformationMethod() instanceof PasswordTransformationMethod) return true;
        int type = label.getInputType() & (InputType.TYPE_MASK_CLASS | InputType.TYPE_MASK_VARIATION);
        return type == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)
                || type == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                || type == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                || type == (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
    }

    static String resourceName(View v) {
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
    ElementSequence<View> elements(long revision) {
        return elements(revision, 0);
    }

    ElementSequence<View> elements(long revision, int root) {
        ElementSequence<View> sequence = new ElementSequence<>(revision, snapshot, root);
        boolean[] allowed = root == 0 ? null : ReferenceMatcher.descendants(snapshot, root);
        android.graphics.Rect visible = new android.graphics.Rect();
        boolean[] shown = new boolean[views.size()];
        boolean[] feedHints = root == 0 ? RuleCapture.feedHints(snapshot) : null;
        for (int i = 0; i < views.size(); i++) {
            View view = views.get(i);
            var node = snapshot.nodes().get(i);
            shown[i] = (i == 0 || shown[node.parentIndex()])
                    && view.getVisibility() == View.VISIBLE && view.getAlpha() > 0;
            if (i > 0 && shown[i] && (allowed == null || allowed[i])
                    && view.getGlobalVisibleRect(visible) && !visible.isEmpty())
                sequence.add(view, views.get(node.parentIndex()), i, feedHints != null && feedHints[i]);
        }
        return sequence;
    }
}
