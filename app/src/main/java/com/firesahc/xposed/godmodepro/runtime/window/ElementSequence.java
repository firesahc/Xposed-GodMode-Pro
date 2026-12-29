package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Editor-local, depth-first sequence. Positions have meaning only for one generation. */
public final class ElementSequence<T> {
    private static final AtomicLong SERIAL = new AtomicLong();
    private final List<Entry<T>> entries = new ArrayList<>();
    private long version = SERIAL.incrementAndGet();
    private final long bindingRevision;
    private final String title;
    private final boolean complete;

    public record Entry<T>(T view, T parent, Node node, boolean feedAvailable) {
        public Rule.ElementSelector marker() {
            try { return RuleCapture.marker(node); }
            catch (IllegalArgumentException unavailable) { return null; }
        }

        boolean samePlace(Entry<T> other) {
            return view == other.view && parent == other.parent && node.childIndex() == other.node.childIndex()
                    && java.util.Objects.equals(node.resource(), other.node.resource())
                    && java.util.Objects.equals(node.viewType(), other.node.viewType());
        }
    }

    ElementSequence(long bindingRevision, String title) {
        this(bindingRevision, title, true);
    }

    static <T> ElementSequence<T> incomplete(long revision) {
        return new ElementSequence<>(revision, null, false);
    }

    private ElementSequence(long bindingRevision, String title, boolean complete) {
        this.complete = complete;
        this.bindingRevision = bindingRevision;
        this.title = title;
    }

    void add(T view, T parent, Node node, boolean feedAvailable) {
        entries.add(new Entry<>(view, parent, node, feedAvailable));
    }

    public boolean complete() { return complete; }
    public int size() { return entries.size(); }
    public long version() { return version; }
    public long bindingRevision() { return bindingRevision; }
    public String title() { return title; }
    public Entry<T> at(int index) { return index < 0 || index >= size() ? null : entries.get(index); }
    public int position(T view) {
        for (int i = 0; i < size(); i++) if (entries.get(i).view == view) return i;
        return -1;
    }

    public int step(int current, int delta) {
        if (entries.isEmpty()) return -1;
        return Math.max(0, Math.min(current + delta, size() - 1));
    }

    /** Only slider coordinates survive a refresh. Content and feed hints always use the new snapshot. */
    public void inheritVersion(ElementSequence<T> previous, int evidencePosition) {
        if (!complete || previous == null || !previous.complete || previous.bindingRevision != bindingRevision || previous.size() != size()) return;
        for (int i = 0; i < size(); i++) if (!at(i).samePlace(previous.at(i))) return;
        // A status response may still be in flight when the user confirms the displayed marker.
        if (at(evidencePosition) != null && !java.util.Objects.equals(
                at(evidencePosition).marker(), previous.at(evidencePosition).marker())) return;
        version = previous.version;
    }
}
