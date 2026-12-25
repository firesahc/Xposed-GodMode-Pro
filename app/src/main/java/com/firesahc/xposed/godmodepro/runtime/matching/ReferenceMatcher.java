package com.firesahc.xposed.godmodepro.runtime.matching;

import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;

/** Exhaustive oracle for one validated rule. All indices are local to this observation. */
public final class ReferenceMatcher {
    private ReferenceMatcher() {}

    public enum Status { MATCHED, NOT_MATCHED, INCOMPLETE, AMBIGUOUS, UNAVAILABLE }

    /** Root 0 denotes the whole window, including failure to locate a unique list. */
    public record Group(int root, Status status, int candidateCount, List<Integer> targets) {
        public Group {
            targets = Collections.unmodifiableList(new ArrayList<>(targets));
        }
    }

    /** Evidence includes ambiguous candidates, but only successful groups contribute targets. */
    public record Summary(List<Integer> targets, int evidenceCount, int ambiguousGroups, boolean incomplete) {
        public Summary {
            targets = Collections.unmodifiableList(new ArrayList<>(targets));
        }
    }

    /** A matched WindowRule needs no groups. Action eligibility belongs to the executor. */
    public record Result(Status window, List<Group> groups) {
        public Result {
            groups = Collections.unmodifiableList(new ArrayList<>(groups));
        }

        public Summary summary() {
            if (window != Status.MATCHED) return new Summary(List.of(), 0, 0, window == Status.INCOMPLETE);
            Set<Integer> targets = new LinkedHashSet<>();
            int evidence = 0, ambiguous = 0;
            boolean incomplete = false;
            for (Group group : groups) {
                evidence += group.candidateCount();
                if (group.status() == Status.MATCHED) targets.addAll(group.targets());
                if (group.status() == Status.AMBIGUOUS) ambiguous++;
                if (group.status() == Status.INCOMPLETE) incomplete = true;
            }
            return new Summary(new ArrayList<>(targets), evidence, ambiguous, incomplete);
        }
    }

    public static Result evaluate(Rule rule, WindowSnapshot snapshot) {
        return evaluate(rule, snapshot, null);
    }

    interface ResourceIndex {
        void visit(String resource, IntConsumer visitor);
    }

    static Result evaluate(Rule rule, WindowSnapshot snapshot, ResourceIndex index) {
        Status window = matchWindow(rule.packageName(), rule.window(), rule instanceof WindowRule, snapshot, index);
        if (window != Status.MATCHED || !(rule instanceof ElementRule targetRule)) {
            return new Result(window, List.of());
        }
        return new Result(window, matchElement(targetRule.selector(), snapshot.nodes(), index));
    }

    /** Authoring runs the same admission and scope checks before an operation has been chosen. */
    public static Summary locate(String packageName, ElementTargetSelector selector, WindowSnapshot snapshot) {
        ActiveRules.validate(packageName, selector);
        Status window = matchWindow(packageName, selector.window(), false, snapshot, null);
        if (window != Status.MATCHED) return new Result(window, List.of()).summary();
        return matchElement(selector, snapshot);
    }

    /** Locate targets using only the element selector after the caller validates window scope. */
    public static Summary matchElement(ElementTargetSelector selector, WindowSnapshot snapshot) {
        return new Result(Status.MATCHED, matchElement(selector, snapshot.nodes(), null)).summary();
    }

    static Summary matchElement(ElementTargetSelector selector, WindowSnapshot snapshot, ResourceIndex index) {
        return new Result(Status.MATCHED, matchElement(selector, snapshot.nodes(), index)).summary();
    }

    private static List<Group> matchElement(ElementTargetSelector element, List<Node> nodes,
                                            ResourceIndex index) {
        if (element.item() == null) {
            Candidates candidates = scan(nodes, element.element(), index);
            return List.of(candidates.finish(0, element.cardinality(), element.target()));
        }
        return matchItems(nodes, element, index);
    }

    private static Status matchWindow(String packageName, WindowSelector window, boolean closing,
                                      WindowSnapshot snapshot, ResourceIndex index) {
        if (snapshot.kind() == null) return Status.UNAVAILABLE;
        if (!packageName.equals(snapshot.packageName()) || window.kind() != snapshot.kind()) {
            return Status.NOT_MATCHED;
        }
        Status status = and(same(window.host(), snapshot.host()), same(window.owner(), snapshot.owner()));
        status = and(status, text(window.title(), snapshot.title()));
        status = and(status, text(window.detail(), snapshot.detail()));
        if (status == Status.NOT_MATCHED) return status;
        if (!snapshot.complete()) return Status.INCOMPLETE;
        if (closing) {
            // An explicitly absent title permits menu evidence. An unreadable one may be loading.
            String title = snapshot.title();
            if (title == null) return Status.INCOMPLETE;
            if (!title.isEmpty() && Rule.placeholder(title)) return Status.NOT_MATCHED;
        }
        if (window.contains() != null) {
            Candidates evidence = scan(snapshot.nodes(), window.contains(), index);
            status = and(status, evidence.existence());
        }
        return status;
    }

    private static Candidates scan(List<Node> nodes, ElementSelector selector, ResourceIndex index) {
        Candidates candidates = new Candidates();
        if (index == null || selector.resource() == null) {
            for (int i = 1; i < nodes.size(); i++) {
                candidates.add(i, matchNode(nodes, i, 0, selector));
            }
        } else {
            index.visit(selector.resource(), i -> candidates.add(i, matchNode(nodes, i, 0, selector)));
        }
        return candidates;
    }

    private static List<Group> matchItems(List<Node> nodes, ElementTargetSelector rule, ResourceIndex index) {
        ItemScope scope = rule.item();
        Group container = scan(nodes, scope.container(), index).finish(0, Cardinality.UNIQUE, Target.ELEMENT);
        if (container.status() != Status.MATCHED) return List.of(container);
        int list = container.targets().get(0);
        List<Group> groups = new ArrayList<>();
        // A nested container and its descendants cannot supply evidence for an outer item.
        boolean[] containerRoot = new boolean[nodes.size()];
        for (int i = 1; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            if (node.itemRoot()) containerRoot[node.parentIndex()] = true;
        }
        int[] nearestItem = new int[nodes.size()];
        Candidates[] items = new Candidates[nodes.size()];
        for (int i = 1; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            if (node.itemRoot() && node.parentIndex() == list) {
                items[i] = new Candidates();
                Status eligible = and(same(scope.rootClass(), node.viewClass()),
                        same(scope.viewType(), node.viewType()));
                if (eligible != Status.MATCHED) {
                    items[i].incomplete = eligible == Status.INCOMPLETE;
                    continue;
                }
            }
            if (containerRoot[i] && !node.itemRoot()) continue;
            int root = node.itemRoot() ? i : nearestItem[node.parentIndex()];
            nearestItem[i] = root;
            if (items[root] != null) {
                items[root].add(i, matchNode(nodes, i, root, rule.element()));
            }
        }
        for (int i = 1; i < items.length; i++) {
            if (items[i] != null) groups.add(items[i].finish(i, rule.cardinality(), rule.target()));
        }
        return groups;
    }

    private static Status matchNode(List<Node> nodes, int index, int root, ElementSelector selector) {
        Node node = nodes.get(index);
        if (selector.path() != null) {
            int cursor = index;
            List<Integer> path = selector.path();
            for (int i = path.size() - 1; i >= 0; i--) {
                if (cursor == root || nodes.get(cursor).childIndex() != path.get(i)) {
                    return Status.NOT_MATCHED;
                }
                cursor = nodes.get(cursor).parentIndex();
            }
            if (cursor != root) return Status.NOT_MATCHED;
        }
        Status status = same(selector.viewClass(), node.viewClass());
        status = and(status, same(selector.parentClass(), nodes.get(node.parentIndex()).viewClass()));
        status = and(status, same(selector.resource(), node.resource()));
        status = and(status, text(selector.text(), node.text()));
        return and(status, text(selector.description(), node.description()));
    }

    private static <T> Status same(T expected, T actual) {
        if (expected == null) return Status.MATCHED;
        if (actual == null) return Status.INCOMPLETE;
        return expected.equals(actual) ? Status.MATCHED : Status.NOT_MATCHED;
    }

    private static Status text(TextCondition expected, String actual) {
        if (expected == null) return Status.MATCHED;
        if (actual == null) return Status.INCOMPLETE;
        return expected.matches(actual) ? Status.MATCHED : Status.NOT_MATCHED;
    }

    // A known mismatch excludes this node even if another required field was unreadable.
    private static Status and(Status a, Status b) {
        if (a == Status.NOT_MATCHED || b == Status.NOT_MATCHED) return Status.NOT_MATCHED;
        if (a == Status.INCOMPLETE || b == Status.INCOMPLETE) return Status.INCOMPLETE;
        return Status.MATCHED;
    }

    private static final class Candidates {
        final List<Integer> hits = new ArrayList<>();
        boolean incomplete;

        void add(int index, Status status) {
            if (status == Status.MATCHED) hits.add(index);
            if (status == Status.INCOMPLETE) incomplete = true;
        }

        Status existence() {
            if (!hits.isEmpty()) return Status.MATCHED;
            return incomplete ? Status.INCOMPLETE : Status.NOT_MATCHED;
        }

        Group finish(int root, Cardinality cardinality, Target target) {
            int count = hits.size();
            if (incomplete) return new Group(root, Status.INCOMPLETE, count, List.of());
            if (count == 0) return new Group(root, Status.NOT_MATCHED, 0, List.of());
            if (cardinality == Cardinality.UNIQUE && count > 1) {
                return new Group(root, Status.AMBIGUOUS, count, List.of());
            }
            return new Group(root, Status.MATCHED, count, target == Target.ITEM_ROOT ? List.of(root) : hits);
        }
    }
}
