package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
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
    private final WindowSnapshot snapshot;
    private final int root;

    public record Entry<T>(T view, T parent, Node node, boolean feedAvailable, int index) {
        boolean samePlace(Entry<T> other) {
            return view == other.view && parent == other.parent && node.childIndex() == other.node.childIndex()
                    && java.util.Objects.equals(node.resource(), other.node.resource())
                    && java.util.Objects.equals(node.viewType(), other.node.viewType());
        }
    }

    ElementSequence(long bindingRevision, WindowSnapshot snapshot, int root) {
        this.bindingRevision = bindingRevision;
        this.snapshot = snapshot;
        this.root = root;
    }

    static <T> ElementSequence<T> incomplete(long revision) {
        return new ElementSequence<>(revision, null, 0);
    }

    void add(T view, T parent, int index, boolean feedAvailable) {
        entries.add(new Entry<>(view, parent, snapshot.nodes().get(index), feedAvailable, index));
    }

    /** Use the same observation for the displayed node, its parent and the unfiltered path. */
    public Rule.ElementSelector condition(int position, ElementSelectionOptions options) {
        var entry = at(position);
        return entry == null ? null : RuleCapture.condition(snapshot, entry.index(), root, options);
    }

    public boolean complete() { return snapshot != null && snapshot.complete(); }
    public int size() { return entries.size(); }
    public long version() { return version; }
    public long bindingRevision() { return bindingRevision; }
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
        if (!complete() || previous == null || !previous.complete() || previous.root != root
                || previous.bindingRevision != bindingRevision || previous.size() != size()) return;
        for (int i = 0; i < size(); i++) if (!at(i).samePlace(previous.at(i))) return;
        // A status response may still be in flight when the user confirms the displayed marker.
        if (at(evidencePosition) != null && !at(evidencePosition).node().equals(previous.at(evidencePosition).node())) return;
        version = previous.version;
    }
}
