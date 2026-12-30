package com.firesahc.xposed.godmodepro.runtime.matching;

import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.IntConsumer;

/** Exhaustive oracle for one validated rule. All indices are local to this observation. */
public final class ReferenceMatcher {
    private ReferenceMatcher() {}

    public enum Status { MATCHED, NOT_MATCHED, INCOMPLETE, AMBIGUOUS, UNAVAILABLE }

    public enum Unit { WINDOW, CONTAINER, CARD, EXCLUDED_CARD }

    /** Excluded cards count towards the observed total but supply no anchor candidates. */
    public record Group(Unit unit, int root, Status status, int candidateCount, List<Integer> targets, int mappedAnchor) {
        public Group(Unit unit, int root, Status status, int candidateCount, List<Integer> targets) {
            this(unit, root, status, candidateCount, targets, -1);
        }

        public Group {
            targets = Collections.unmodifiableList(new ArrayList<>(targets));
        }
    }

    /** Evidence includes ambiguous candidates, but only successful groups contribute targets. */
    public record Summary(List<Integer> targets, int evidenceCount, int ambiguousGroups, boolean incomplete,
                          boolean containerAmbiguous, int attachedItemCount, int eligibleItemCount,
                          int incompleteGroups, List<Integer> mappedAnchors) {
        public Summary {
            mappedAnchors = List.copyOf(mappedAnchors);
            targets = Collections.unmodifiableList(new ArrayList<>(targets));
        }
    }

    /** A matched WindowRule needs no groups. Action eligibility belongs to the executor. */
    public record Result(Status window, List<Group> groups) {
        public Result {
            groups = Collections.unmodifiableList(new ArrayList<>(groups));
        }

        public Summary summary() {
            if (window != Status.MATCHED)
                return new Summary(List.of(), 0, 0, window == Status.INCOMPLETE, false, 0, 0, 0, List.of());
            return summarize(groups);
        }

        private static Summary summarize(List<Group> groups) {
            List<Integer> targets = new ArrayList<>();
            List<Integer> anchors = new ArrayList<>();
            int evidence = 0, ambiguous = 0, attached = 0, eligible = 0, incompleteGroups = 0;
            boolean incomplete = false, containerAmbiguous = false;
            for (Group group : groups) {
                if (group.unit() == Unit.CONTAINER) {
                    containerAmbiguous = group.status() == Status.AMBIGUOUS;
                    incomplete = group.status() == Status.INCOMPLETE;
                    continue;
                }
                if (group.unit() == Unit.CARD || group.unit() == Unit.EXCLUDED_CARD) {
                    attached++;
                    if (group.unit() == Unit.CARD) eligible++;
                    if (group.status() == Status.INCOMPLETE) incompleteGroups++;
                }
                evidence += group.candidateCount();
                // Each matched group owns one distinct card or the single window target.
                if (group.status() == Status.MATCHED) {
                    targets.addAll(group.targets());
                    if (group.mappedAnchor() >= 0) anchors.add(group.mappedAnchor());
                }
                if (group.status() == Status.AMBIGUOUS) ambiguous++;
                if (group.status() == Status.INCOMPLETE) incomplete = true;
            }
            return new Summary(targets, evidence, ambiguous, incomplete,
                    containerAmbiguous, attached, eligible, incompleteGroups, anchors);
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
        ActiveRules.validate(selector);
        Status window = matchWindow(packageName, selector.window(), false, snapshot, null);
        if (window != Status.MATCHED) return new Result(window, List.of()).summary();
        return matchElement(selector, snapshot);
    }

    /** Locate targets using only the element selector after the caller validates window scope. */
    public static Summary matchElement(ElementTargetSelector selector, WindowSnapshot snapshot) {
        return matchElement(selector, snapshot, null);
    }

    static Summary matchElement(ElementTargetSelector selector, WindowSnapshot snapshot, ResourceIndex index) {
        // No Result escapes this L2-only query. Consume the groups directly without a defensive copy.
        return Result.summarize(matchElement(selector, snapshot.nodes(), index));
    }

    private static List<Group> matchElement(ElementTargetSelector element, List<Node> nodes,
                                            ResourceIndex index) {
        if (element.item() == null) {
            Candidates candidates = scan(nodes, element.element(), index);
            return List.of(candidates.finish(Unit.WINDOW, 0, element.target()));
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

    public static Status containerStatus(ElementSelector container, WindowSnapshot snapshot) {
        if (!snapshot.complete()) return Status.INCOMPLETE;
        return matchContainer(snapshot.nodes(), container, null).status();
    }

    private static Group matchContainer(List<Node> nodes, ElementSelector selector, ResourceIndex index) {
        Group match = scan(nodes, selector, index).finish(Unit.CONTAINER, 0, Target.ELEMENT);
        if (match.status() != Status.MATCHED) return match;
        // A unique ID or window path can identify the same slot after an outer card is
        // rebound. A single ItemScope cannot identify the owner of a nested list.
        for (int i = match.targets().get(0); i > 0; i = nodes.get(i).parentIndex()) {
            if (nodes.get(i).itemRoot()) return new Group(Unit.CONTAINER, 0, Status.UNAVAILABLE, 0, List.of());
        }
        return match;
    }

    private static List<Group> matchItems(List<Node> nodes, ElementTargetSelector rule, ResourceIndex index) {
        ItemScope scope = rule.item();
        Group container = matchContainer(nodes, scope.container(), index);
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
                Status eligible = and(same(scope.rootClass(), node.viewClass()),
                        same(scope.viewType(), node.viewType()));
                items[i] = new Candidates();
                if (eligible == Status.MATCHED) nearestItem[i] = i;
                else items[i].excluded = eligible;
                // A card root is only an action target, never its own anchor.
                continue;
            }
            if (containerRoot[i] && !node.itemRoot()) continue;
            int root = node.itemRoot() ? i : nearestItem[node.parentIndex()];
            nearestItem[i] = root;
            if (items[root] != null) {
                items[root].add(i, matchNode(nodes, i, root, rule.element()));
            }
        }
        for (int i = 1; i < items.length; i++) {
            if (items[i] != null) groups.add(items[i].finish(Unit.CARD, i, rule.target()));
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
        int count;
        int first;
        Status excluded;
        boolean incomplete;

        void add(int index, Status status) {
            if (status == Status.MATCHED) {
                if (count == 0) first = index;
                count++;
            }
            if (status == Status.INCOMPLETE) incomplete = true;
        }

        Status existence() {
            if (count > 0) return Status.MATCHED;
            return incomplete ? Status.INCOMPLETE : Status.NOT_MATCHED;
        }

        Group finish(Unit unit, int root, Target target) {
            if (excluded != null) return new Group(Unit.EXCLUDED_CARD, root, excluded, 0, List.of());
            if (incomplete) return new Group(unit, root, Status.INCOMPLETE, count, List.of());
            if (count == 0) return new Group(unit, root, Status.NOT_MATCHED, 0, List.of());
            if (count > 1) {
                return new Group(unit, root, Status.AMBIGUOUS, count, List.of());
            }
            if (target == Target.ITEM_ROOT) return new Group(unit, root, Status.MATCHED, count, List.of(root), first);
            return new Group(unit, root, Status.MATCHED, count, List.of(first));
        }
    }
}
