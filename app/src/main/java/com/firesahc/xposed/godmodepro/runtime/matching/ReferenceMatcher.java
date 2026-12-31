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
        return new Result(window, matchElement(targetRule.item(), targetRule.conditions(), targetRule.target(),
                snapshot.nodes(), index));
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
        return Result.summarize(matchElement(selector.item(), selector.conditions(), selector.target(),
                snapshot.nodes(), index));
    }

    private static List<Group> matchElement(ItemScope item, ElementConditions conditions, Target target,
                                            List<Node> nodes, ResourceIndex index) {
        if (item != null) return matchItems(nodes, item, conditions, target, index);
        return List.of(scan(nodes, conditions, index).finish(Unit.WINDOW, 0, target));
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

    private static Candidates scan(List<Node> nodes, ElementConditions conditions, ResourceIndex index) {
        return scan(nodes, conditions.self(), index, evidenceByRoot(nodes, conditions.descendant()));
    }

    private static Candidates scan(List<Node> nodes, ElementSelector selector, ResourceIndex index) {
        return scan(nodes, selector, index, null);
    }

    private static Candidates scan(List<Node> nodes, ElementSelector selector, ResourceIndex index,
                                   Status[] evidence) {
        Candidates candidates = new Candidates();
        IntConsumer visit = i -> candidates.add(i, matchCandidate(nodes, i, 0, selector, evidence));
        if (index == null || selector.resource() == null) {
            for (int i = 1; i < nodes.size(); i++) visit.accept(i);
        } else {
            index.visit(selector.resource(), visit);
        }
        return candidates;
    }

    private static Status matchCandidate(List<Node> nodes, int index, int scopeRoot, ElementSelector self,
                                         Status[] evidence) {
        Status status = matchNode(nodes, index, scopeRoot, self);
        return evidence == null ? status : and(status, evidence[index]);
    }

    private static boolean[] listContainers(List<Node> nodes) {
        boolean[] lists = new boolean[nodes.size()];
        for (int i = 1; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            if (node.listContainer()) lists[i] = true;
            if (node.itemRoot()) lists[node.parentIndex()] = true;
        }
        return lists;
    }

    /** Index zero is the entire window. Other roots must own their evidence locally. */
    public static boolean[] descendants(WindowSnapshot snapshot, int root) {
        var nodes = snapshot.nodes();
        boolean[] result = new boolean[nodes.size()];
        if (!snapshot.complete() || root < 0 || root >= nodes.size()) return result;
        boolean[] lists = root == 0 ? null : listContainers(nodes);
        for (int i = root + 1; i < nodes.size(); i++) {
            int parent = nodes.get(i).parentIndex();
            result[i] = root == 0 || !lists[i] && !lists[parent] && (parent == root || result[parent]);
        }
        return result;
    }

    public static boolean within(WindowSnapshot snapshot, int index, int root) {
        return index > root && index < snapshot.nodes().size() && root >= 0 && descendants(snapshot, root)[index];
    }

    public static boolean matchesEvidence(WindowSnapshot snapshot, int index, int root, ElementSelector condition) {
        return condition != null && within(snapshot, index, root)
                && matchNode(snapshot.nodes(), index, root, condition) == Status.MATCHED;
    }

    /** Parents precede children. Fold evidence upward once, counting each target only once.
     * A relative path instead identifies a single possible owner, at most 64 edges away. */
    private static Status[] evidenceByRoot(List<Node> nodes, ElementSelector condition) {
        if (condition == null) return null;
        boolean[] lists = listContainers(nodes);
        Status[] evidence = new Status[nodes.size()];
        java.util.Arrays.fill(evidence, Status.NOT_MATCHED);
        for (int i = nodes.size() - 1; i > 0; i--) {
            if (lists[i]) continue;
            int parent = nodes.get(i).parentIndex();
            if (condition.path() == null) {
                if (lists[parent]) continue;
                Status local = matchNode(nodes, i, 0, condition);
                evidence[parent] = or(evidence[parent], or(local, evidence[i]));
            } else {
                int root = pathRoot(nodes, i, condition.path(), lists);
                if (root > 0) evidence[root] = or(evidence[root], matchFields(nodes, i, condition));
            }
        }
        return evidence;
    }

    private static Status or(Status a, Status b) {
        if (a == Status.MATCHED || b == Status.MATCHED) return Status.MATCHED;
        if (a == Status.INCOMPLETE || b == Status.INCOMPLETE) return Status.INCOMPLETE;
        return Status.NOT_MATCHED;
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

    private static List<Group> matchItems(List<Node> nodes, ItemScope scope, ElementConditions conditions,
                                          Target target, ResourceIndex index) {
        Group container = matchContainer(nodes, scope.container(), index);
        if (container.status() != Status.MATCHED) return List.of(container);
        Status[] evidence = evidenceByRoot(nodes, conditions.descendant());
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
                items[root].add(i, matchCandidate(nodes, i, root, conditions.self(), evidence));
            }
        }
        for (int i = 1; i < items.length; i++) {
            if (items[i] != null) groups.add(items[i].finish(Unit.CARD, i, target));
        }
        return groups;
    }

    private static int pathRoot(List<Node> nodes, int cursor, List<Integer> path, boolean[] lists) {
        for (int i = path.size() - 1; i >= 0; i--) {
            if (cursor == 0 || nodes.get(cursor).childIndex() != path.get(i)) return -1;
            cursor = nodes.get(cursor).parentIndex();
            if (lists != null && lists[cursor]) return -1;
        }
        return cursor;
    }

    private static Status matchNode(List<Node> nodes, int index, int root, ElementSelector selector) {
        if (selector.path() != null && pathRoot(nodes, index, selector.path(), null) != root)
            return Status.NOT_MATCHED;
        return matchFields(nodes, index, selector);
    }

    private static Status matchFields(List<Node> nodes, int index, ElementSelector selector) {
        Node node = nodes.get(index);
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
