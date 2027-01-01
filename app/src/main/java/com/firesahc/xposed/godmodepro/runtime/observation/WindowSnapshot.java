package com.firesahc.xposed.godmodepro.runtime.observation;

import com.firesahc.xposed.godmodepro.rule.Rule;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** One local observation. Index zero is structural only. A missing field is unknown, "" is known empty. */
public record WindowSnapshot(String packageName, Rule.Kind kind, String host, String owner,
                             String title, String detail, List<Node> nodes, boolean complete) {
    public static final int MAX_NODES = 2048;

    public record Node(int parentIndex, int childIndex, String viewClass, String resource,
                       String text, String description, Integer viewType, boolean itemRoot, boolean listContainer) {
        public Node(int parentIndex, int childIndex, String viewClass, String resource,
                    String text, String description, Integer viewType, boolean itemRoot) {
            this(parentIndex, childIndex, viewClass, resource, text, description, viewType, itemRoot, false);
        }

        public Node {
            text = observedText(text);
            description = observedText(description);
        }
    }

    public WindowSnapshot {
        title = observedText(title);
        detail = observedText(detail);
        nodes = Collections.unmodifiableList(new ArrayList<>(nodes));
        if (nodes.size() > MAX_NODES || (complete && nodes.isEmpty()))
            throw new IllegalArgumentException("Invalid observation size");
        for (int i = 0; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            if (i == 0 ? node.parentIndex != -1
                    : node.parentIndex < 0 || node.parentIndex >= i || node.childIndex < 0)
                throw new IllegalArgumentException("Invalid observation ancestry");
        }
    }

    /** Structural boundaries only. A list may be empty or lack observable holders. */
    public static boolean[] listContainers(List<Node> nodes) {
        boolean[] lists = new boolean[nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            if (node.listContainer()) lists[i] = true;
            if (i > 0 && node.itemRoot()) lists[node.parentIndex()] = true;
        }
        return lists;
    }

    private static String observedText(String text) {
        return text == null || text.length() > 256 ? null : text.trim();
    }

    public enum State { VISIBLE, MODULE_HIDDEN, HOST_HIDDEN, DETACHED, OVERLAY, SENSITIVE }

    /** Classify before reading any content. Only explicit, trusted window evidence belongs in title/detail. */
    public interface Source<T> {
        State state(T value);
        String viewClass(T value);
        int childCount(T value);
        T childAt(T value, int index);
        default String title() { return null; }
        default String detail() { return null; }
        default String resource(T value) { return null; }
        default String text(T value) { return null; }
        default String description(T value) { return null; }
        default Integer viewType(T value) { return null; }
        default boolean itemRoot(T value) { return false; }
        default boolean listContainer(T value) { return false; }
    }

    /** Pending siblings are fetched lazily, even for a very wide host tree. */
    private record Pending<T>(T parent, int parentIndex, int childIndex, int count) {}

    public static <T> WindowSnapshot capture(String packageName, Rule.Kind kind, String host,
                                             String owner, T root, Source<T> source) {
        List<Node> nodes = new ArrayList<>();
        ArrayDeque<Pending<T>> pending = new ArrayDeque<>();
        String title = null, detail = null;
        boolean complete = false;
        try {
            T value = Objects.requireNonNull(root);
            int parentIndex = -1, childIndex = -1;
            for (int visited = 1; ; visited++) {
                State state = Objects.requireNonNull(source.state(value));
                if (state == State.VISIBLE || state == State.MODULE_HIDDEN) {
                    int index = nodes.size();
                    nodes.add(new Node(parentIndex, childIndex, source.viewClass(value),
                            source.resource(value), source.text(value), source.description(value),
                            source.viewType(value), source.itemRoot(value), source.listContainer(value)));
                    int count = source.childCount(value);
                    if (count < 0) break;
                    if (count > 0) pending.push(new Pending<>(value, index, 0, count));
                }
                if (pending.isEmpty()) {
                    if (!nodes.isEmpty()) {
                        title = source.title();
                        detail = source.detail();
                        complete = true;
                    }
                    break;
                }
                if (visited == MAX_NODES) break;
                Pending<T> next = pending.pop();
                parentIndex = next.parentIndex;
                childIndex = next.childIndex;
                if (childIndex + 1 < next.count)
                    pending.push(new Pending<>(next.parent, parentIndex, childIndex + 1, next.count));
                value = Objects.requireNonNull(source.childAt(next.parent, childIndex));
            }
        } catch (RuntimeException ignored) {
            // A disappearing child or throwing accessor leaves a partial observation.
        }
        return new WindowSnapshot(packageName, kind, host, owner, title, detail, nodes, complete);
    }
}
