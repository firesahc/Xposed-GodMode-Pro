package com.firesahc.xposed.godmodepro.runtime.window;

import android.view.View;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.preview.CapturedPreview;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Target-main-thread authoring state. The editor owns navigation, the binding owns actual
 * effects. Only this session can change the selected instances, draft and preview request.
 */
public final class EditSession implements View.OnAttachStateChangeListener {
    public record Selection(int count, FeedAvailability availability, Rule.ItemScope item,
                            int targetCount, int ambiguousGroups, int attached, int eligible, int incomplete) {
        public boolean feedAvailable() { return item != null; }

        Selection withoutItems() {
            return new Selection(count, FeedAvailability.UNSUPPORTED, null, targetCount, ambiguousGroups, 0, 0, 0);
        }
    }
    private record Scope(Rule.ElementTargetSelector selector, Rule rule, String encoded, Set<View> views, Set<View> witnesses) {}

    private final WindowRuntime runtime;
    private WindowSession window;
    private View selected, descendant, target, container;
    // Slot order belongs to this editor. Only the immutable WindowSelector sorts the conditions.
    private record WindowEvidence(Rule.ElementConditions conditions, View self, View child) {
        boolean affected(Predicate<View> changed) {
            return self != null && (changed.test(self) || child != null && changed.test(child));
        }
    }
    private final List<WindowEvidence> features = new ArrayList<>(Rule.WindowSelector.MAX_FEATURES);
    private Rule.ElementSelector descendantMarker;
    private Selection selection;
    private ElementSelectionOptions options;
    private Scope scope;
    private Rule.ElementOperation operation;
    private String selectionId;
    private WindowBinding preview;
    private CapturedPreview beforePreview;
    private Scope recovery;
    private String ticket;
    private Rule.ElementRule temporary;
    private Scope attempted;
    private boolean stale;

    EditSession(WindowRuntime runtime) { this.runtime = runtime; }

    public View selected() { return selected; }
    public View target() { return target; }
    public boolean imageCapable() {
        return target instanceof android.widget.ImageView && (scope == null
                || scope.views.stream().allMatch(android.widget.ImageView.class::isInstance));
    }
    private static boolean textTarget(View view) {
        return view instanceof TextView label && !(label instanceof android.widget.EditText)
                && !label.onCheckIsTextEditor() && !WindowTree.password(label);
    }

    public boolean textCapable() {
        return textTarget(target) && (scope == null || scope.views.stream().allMatch(EditSession::textTarget));
    }

    private boolean occupied(int slot) { return slot >= 0 && slot < features.size(); }
    boolean hasEvidence() { return !features.isEmpty(); }
    public View evidence(int slot) { return occupied(slot) ? features.get(slot).self : null; }
    public View windowChild(int slot) { return occupied(slot) ? features.get(slot).child : null; }
    public Rule.ElementConditions marker(int slot) { return occupied(slot) ? features.get(slot).conditions : null; }
    public List<Rule.ElementConditions> markers() {
        if (features.isEmpty()) return List.of();
        return features.size() == 1 ? List.of(marker(0)) : List.of(marker(0), marker(1));
    }
    public View descendant() { return descendant; }
    public Rule.ElementSelector descendantMarker() { return descendantMarker; }
    public boolean descendantInvalid() { return descendantMarker != null && descendant == null; }
    public Selection selection() { return selection; }
    public ElementSelectionOptions options() { return options; }
    public String selectionId() { return selectionId; }
    public boolean located() { return scope != null; }
    public Rule.ElementTargetSelector selector() { return scope == null ? null : scope.selector; }
    public Rule draft() { return scope == null ? null : scope.rule; }
    public boolean stale() { return stale; }
    public boolean previewing() { return preview != null && recovery == null; }
    public boolean recovering() { return recovery != null && recovery == scope; }
    public String recoveryTicket() { return recovering() ? ticket : null; }
    public boolean rangePreviewing() { return previewing() && temporary != draft(); }
    public Rule.ElementOperation operation() { return operation; }

    void disableItems() {
        if (options != null && options.item()) invalidate(v -> true);
        else if (selection != null) selection = selection.withoutItems();
    }

    public boolean needsPreview() {
        return needsPreview(options, operation);
    }

    static boolean needsPreview(ElementSelectionOptions options, Rule.ElementOperation operation) {
        return operation != null && options != null && (options.item() || operation instanceof Rule.Modify);
    }

    /** A new operation changes no selection evidence. Rejected values leave the old draft intact. */
    public void configure(Rule.ElementOperation next) {
        if (stale || selection == null || previewing() || recovering()) throw new IllegalArgumentException();
        if (next instanceof Rule.Modify m && m.image() != null && !imageCapable())
            throw new IllegalArgumentException("Unsupported image target");
        if (next instanceof Rule.Modify m && (m.text() != null || m.textSize() != null) && !textCapable())
            throw new IllegalArgumentException("Unsupported text target");
        if (scope != null) scope = elementScope(scope.selector, scope.views, scope.witnesses, next);
        operation = next;
    }

    private Scope elementScope(Rule.ElementTargetSelector selector, Set<View> views,
                               Set<View> witnesses, Rule.ElementOperation action) {
        if (action == null) return new Scope(selector, null, null, views, witnesses);
        var rule = new Rule.ElementRule(selectionId, runtime.packageName(), selector, action);
        return new Scope(selector, rule, RuleCodec.encode(ActiveRules.validate(rule)), views, witnesses);
    }

    public void attach(WindowSession session) {
        reset();
        window = session;
    }

    public void reset() {
        window = null;
        releaseEvidence();
        clearSelection();
        stale = false;
    }

    // Losing an instance invalidates only its slot. Never silently broaden the authored scope.
    public boolean evidenceInvalid(int slot) { return occupied(slot) && evidence(slot) == null; }
    public boolean evidenceInvalid() {
        for (WindowEvidence feature : features) if (feature.self == null) return true;
        return false;
    }

    private boolean watches(View view) {
        if (view == selected || view == descendant) return true;
        for (WindowEvidence feature : features)
            if (view == feature.self || view == feature.child) return true;
        return false;
    }

    // A view may be a window child, another feature's anchor, and an element at once.
    private void watch(View view) {
        if (view != null && !watches(view)) view.addOnAttachStateChangeListener(this);
    }

    private void unwatch(View view) {
        if (view != null && !watches(view)) view.removeOnAttachStateChangeListener(this);
    }

    private void replaceEvidence(int slot, WindowEvidence next) {
        WindowEvidence old = occupied(slot) ? features.get(slot) : null;
        if (next == null) features.remove(slot);
        else {
            watch(next.self);
            watch(next.child);
            if (old == null) features.add(next);
            else features.set(slot, next);
        }
        if (old != null) {
            unwatch(old.self);
            unwatch(old.child);
        }
        scope = null;
    }

    private void loseEvidence(int slot) {
        replaceEvidence(slot, new WindowEvidence(marker(slot), null, null));
    }

    public boolean releaseEvidence(int slot) {
        if (!occupied(slot) || selected != null || previewing()) return false;
        replaceEvidence(slot, null);
        return true;
    }

    public void releaseEvidence() {
        while (hasEvidence()) replaceEvidence(features.size() - 1, null);
    }

    public void clearSelection() {
        loseDescendant();
        descendantMarker = null;
        View old = selected;
        selected = target = container = null;
        unwatch(old);
        selection = null;
        options = null;
        operation = null;
        selectionId = null;
        scope = attempted = null;
        cancelPreview();
    }

    private void loseDescendant() {
        View old = descendant;
        descendant = null;
        unwatch(old);
        scope = null;
    }

    public boolean clearDescendant() {
        if (!canChooseChild()) return false;
        loseDescendant();
        descendantMarker = null;
        return select(selected, options);
    }

    private boolean canChooseChild() {
        return selected != null && options != null && !stale && !previewing();
    }

    public ElementSequence<View> descendants(View parent) {
        if (parent == null || previewing() || selected != null && (selected != parent || !canChooseChild()))
            return ElementSequence.incomplete(0);
        WindowTree tree = observe();
        if (tree == null) return ElementSequence.incomplete(0);
        long revision = window.bindingRevision();
        int root = tree.index(parent);
        if (root < 1) return ElementSequence.incomplete(revision);
        var sequence = tree.elements(revision, root);
        return window != null && !stale && window.bindingRevision() == revision
                ? sequence : ElementSequence.incomplete(revision);
    }

    public ElementSelectionOptions evidenceOptions(int slot, boolean child, ElementSequence.Entry<View> entry) {
        var saved = child ? descendantMarker : marker(slot) == null ? null : marker(slot).self();
        return evidenceOptions(entry, child, child ? descendant : evidence(slot), saved);
    }

    public static ElementSelectionOptions evidenceOptions(ElementSequence.Entry<View> entry, boolean child,
                                                           View pinned, Rule.ElementSelector saved) {
        if (saved != null && entry.view() == pinned)
            return new ElementSelectionOptions(saved.text(), saved.description(), saved.parentClass() != null,
                    saved.path() != null, ElementSelectionOptions.Mode.UNIQUE, true, true);
        return RuleCapture.evidenceOptions(entry.node(), child);
    }

    public boolean confirmDescendant(View view, Rule.ElementSelector condition) {
        if (!canChooseChild()) return false;
        WindowTree tree = observe();
        return tree != null && matches(tree, view, tree.index(selected), condition) && pinDescendant(view, condition);
    }

    public boolean confirmWindowEvidence(int slot, View parent, Rule.ElementSelector self,
                                         View child, Rule.ElementSelector inner) {
        if (slot < 0 || slot > features.size() || slot >= Rule.WindowSelector.MAX_FEATURES
                || selected != null || previewing() || parent == null || self == null || (child == null) != (inner == null))
            return false;
        var candidate = new WindowEvidence(new Rule.ElementConditions(self, inner), parent, child);
        WindowTree tree = observe();
        if (!matchesWindowEvidence(tree, candidate)) return false;
        // Validate both choices against one observation before committing the replacement.
        for (int i = 0; i < features.size(); i++) {
            if (i == slot) continue;
            WindowEvidence other = features.get(i);
            if (parent == other.self || candidate.conditions.equals(other.conditions)) return false;
            if (other.self != null && !matchesWindowEvidence(tree, other)) {
                loseEvidence(i);
                return false;
            }
        }
        if (stale) return false;
        replaceEvidence(slot, candidate);
        return true;
    }

    private boolean matchesWindowEvidence(WindowTree tree, WindowEvidence evidence) {
        return evidence.self != null && matches(tree, evidence.self, 0, evidence.conditions.self())
                && (evidence.conditions.descendant() == null || evidence.child != null
                && matches(tree, evidence.child, tree.index(evidence.self), evidence.conditions.descendant()));
    }

    private boolean pinDescendant(View candidate, Rule.ElementSelector expected) {
        View previous = descendant;
        Rule.ElementSelector previousCondition = descendantMarker;
        replaceDescendant(candidate, expected);
        if (select(selected, options)) return true;
        // A second observation may race a rebind. Never substitute a failed choice for a confirmed one.
        if (canChooseChild()) {
            replaceDescendant(previous, previousCondition);
            select(selected, options);
        }
        return false;
    }

    private void replaceDescendant(View candidate, Rule.ElementSelector expected) {
        loseDescendant();
        watch(candidate);
        descendant = candidate;
        descendantMarker = expected;
    }

    private WindowTree observe() {
        WindowSession current = window;
        if (current == null || stale) return null;
        long revision = current.bindingRevision();
        WindowTree tree = runtime.inspect(current);
        if (stale || current != window || current.bindingRevision() != revision || tree == null
                || !tree.snapshot().complete() || !runtime.packageName().equals(tree.snapshot().packageName())) return null;
        return tree;
    }

    private WindowTree inspect() {
        if (descendantInvalid()) return null;
        WindowTree tree = observe();
        if (tree == null) return null;
        for (int i = 0; i < features.size(); i++) {
            if (evidence(i) != null && !matchesWindowEvidence(tree, features.get(i))) loseEvidence(i);
        }
        if (descendant != null && !matches(tree, descendant, tree.index(selected), descendantMarker))
            loseDescendant();
        return evidenceInvalid() || descendantInvalid() ? null : tree;
    }

    private boolean matches(WindowTree tree, View candidate, int root, Rule.ElementSelector expected) {
        return tree != null && ReferenceMatcher.matchesEvidence(tree.snapshot(), tree.index(candidate), root, expected)
                && (previewing() || candidate.isShown() && candidate.getGlobalVisibleRect(visible));
    }

    private final android.graphics.Rect visible = new android.graphics.Rect();

    public record WindowInfo(Rule.WindowSelector selector) {
        public static WindowInfo from(Rule.WindowSelector selector) { return new WindowInfo(selector); }
    }

    /** Window editing has no element draft and does not require dismissal eligibility. */
    public WindowInfo windowInfo() {
        WindowTree tree = inspect();
        return WindowInfo.from(RuleCapture.window(tree == null ? null : tree.snapshot(), markers()));
    }

    public void returnToWindow() {
        clearSelection();
        if (window != null) stale = false;
    }

    public boolean permitsDismissal(Rule.WindowSelector selector) {
        return window != null && window.canClose() && !evidenceInvalid() && selector != null
                && selector.permitsDismissal(runtime.packageName());
    }

    public boolean captureWindow() {
        clearSelection();
        if (window == null || !window.canClose()) return false;
        WindowTree tree = inspect();
        if (tree == null) return false;
        try {
            Rule rule = RuleCapture.close(tree.snapshot(), markers());
            if (rule == null) return false;
            scope = new Scope(null, rule, RuleCodec.encode(rule), Set.of(), Set.of());
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public boolean select(View view, ElementSelectionOptions requested) {
        if (requested != null && view != selected) return false;
        return select(view, requested, null, null);
    }

    public boolean changeMode(ElementSelectionOptions.Mode mode) {
        if (selection == null || selected == null || stale || previewing()) return false;
        if (options.mode() == mode) return true;
        return select(selected, options, null, mode);
    }

    private boolean select(View view, ElementSelectionOptions requested, String restoredId, ElementSelectionOptions.Mode next) {
        if (view == null || stale || previewing()) return false;
        if (view != selected) {
            clearSelection();
            watch(view);
            selected = view;
            selectionId = restoredId == null ? UUID.randomUUID().toString() : restoredId;
        }
        boolean remap = next != null && next != ElementSelectionOptions.Mode.UNIQUE && options.item();
        Scope previous = scope;
        scope = null;
        WindowTree tree = inspect();
        if (tree == null || selected != view) return false;
        int index = tree.index(view);
        if (index < 1) return false;
        try {
            var snapshot = tree.snapshot();
            int root = RuleCapture.itemRoot(snapshot, index);
            var feed = runtime.itemsEnabled() ? RuleCapture.feed(snapshot, index, root)
                    : new RuleCapture.Feed(FeedAvailability.UNSUPPORTED, null);
            if (next != null) {
                Rule.TextCondition automatic = null;
                if (next == ElementSelectionOptions.Mode.UNIQUE) {
                    var initial = RuleCapture.select(snapshot, index, markers(), null, null, descendantMarker).selector();
                    if (initial != null) automatic = initial.conditions().self().text();
                }
                requested = options.switchTo(next, automatic);
                operation = null;
            }
            boolean inFeed = requested != null && requested.item();
            if (inFeed && feed.item() == null) return false;
            View list = inFeed ? tree.view(snapshot.nodes().get(root).parentIndex()) : null;
            RuleCapture.Draft result;
            if (remap) {
                if (list != container || options.itemRoot() && tree.view(root) != target) return false;
                if (previous == null) {
                    // Keep an unfinished choice editable without silently capturing new conditions.
                    options = requested;
                    target = requested.itemRoot() ? tree.view(root) : view;
                    return true;
                }
                result = RuleCapture.retarget(snapshot, index, previous.selector,
                        requested.itemRoot() ? Rule.Target.ITEM_ROOT : Rule.Target.ELEMENT);
                if (result.selector() == null) return false;
                Set<View> anchors = options.itemRoot() ? previous.witnesses : previous.views;
                if (!anchors.equals(instances(tree, requested.itemRoot()
                        ? result.summary().mappedAnchors() : result.targets()))) return false;
                feed = new RuleCapture.Feed(feed.availability(), previous.selector.item());
            } else {
                result = RuleCapture.select(snapshot, index, markers(), requested, feed, descendantMarker);
            }
            container = list;
            target = inFeed && requested.itemRoot() ? tree.view(root) : view;
            if (result.selector() != null) {
                Set<View> views = instances(tree, result.targets());
                Set<View> witnesses = result.selector().target() == Rule.Target.ITEM_ROOT
                        ? instances(tree, result.summary().mappedAnchors())
                        : Set.of();
                scope = elementScope(result.selector(), views, witnesses, operation);
            }
            var stats = result.summary();
            selection = new Selection(result.count(), feed.availability(), feed.item(),
                    result.targets().size(), result.ambiguousGroups(), stats == null ? 0 : stats.attachedItemCount(),
                    stats == null ? 0 : stats.eligibleItemCount(), stats == null ? 0 : stats.incompleteGroups());
            options = requested;
            if (options == null) {
                Rule.ElementSelector initial = result.selector() == null ? null : result.selector().conditions().self();
                options = ElementSelectionOptions.unique(initial == null ? null : initial.text());
            }
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static Set<View> instances(WindowTree tree, List<Integer> indices) {
        Set<View> views = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int index : indices) views.add(tree.view(index));
        if (views.size() != indices.size()) throw new IllegalArgumentException("Duplicate instance");
        return views;
    }

    // The matcher has already excluded incomplete observations. A new unambiguous card
    // contributes exactly one anchor and one evidence candidate. Never adopt these new instances.
    static <T> boolean onlyAdded(Set<T> original, Set<T> anchors, Set<T> actual, Set<T> mapped,
                                 int evidenceDelta, int ambiguityDelta) {
        int added = actual.size() - original.size();
        return added > 0 && ambiguityDelta == 0 && evidenceDelta == added
                && anchors.size() == original.size() && mapped.size() == actual.size()
                && actual.containsAll(original) && mapped.containsAll(anchors);
    }

    private boolean sameSource(WindowTree tree) {
        if (tree == null || !tree.snapshot().complete() || stale || window == null || selected == null
                || !window.root().isShown() || window.root().getWindowVisibility() != View.VISIBLE
                || evidenceInvalid() || descendantInvalid()) return false;
        int index = tree.index(selected);
        if (index < 0) return false;
        int root = RuleCapture.itemRoot(tree.snapshot(), index);
        return root > 0 && tree.view(root) == target
                && tree.view(tree.snapshot().nodes().get(root).parentIndex()) == container
                && features.stream().allMatch(feature -> matchesWindowEvidence(tree, feature))
                && (descendant == null || matches(tree, descendant, index, descendantMarker));
    }

    boolean expanded(WindowBinding binding, WindowTree tree, RuleIndex.Plan plan) {
        Scope original = scope;
        return preview == binding && original != null && attempted != original && temporary == original.rule
                && options.itemRoot() && operation instanceof Rule.Remove r && !r.invisible()
                && sameSource(tree) && original == scope
                && onlyAdded(original.views, original.witnesses, instances(tree, plan.previewTargets()),
                    instances(tree, plan.previewAnchors()), plan.previewEvidenceCount() - selection.count,
                    plan.previewAmbiguousGroups() - selection.ambiguousGroups);
    }

    boolean beginRecovery(WindowBinding binding) {
        if (preview != binding || scope == null || temporary != scope.rule) return false;
        attempted = recovery = scope;
        temporary = null;
        CapturedPreview image = takeImage();
        if (image != null) image.image().recycle();
        return true;
    }

    void finishRecovery(WindowBinding binding, WindowTree tree, RuleIndex.Plan plan) {
        if (preview != binding || !recovering()) return;
        boolean restored = plan != null && sameSource(tree) && recovering()
                && selection.count == plan.previewEvidenceCount()
                && selection.ambiguousGroups == plan.previewAmbiguousGroups()
                && scope.views.equals(instances(tree, plan.previewTargets()))
                && scope.witnesses.equals(instances(tree, plan.previewAnchors()));
        preview = null;
        if (restored) ticket = UUID.randomUUID().toString();
        else {
            recovery = null;
            stale = true;
            clearSelection();
        }
    }

    public boolean valid() {
        Scope expected = scope;
        if (expected == null || window == null || !window.root().isShown()
                || window.root().getWindowVisibility() != View.VISIBLE) return false;
        // Only status may tolerate a pending observation. capture() still requires previewing().
        if (recovering() && ticket == null) return preview != null && preview.restoring(this);
        WindowTree tree = inspect();
        if (tree == null || scope != expected) return false;
        if (expected.rule instanceof Rule.WindowRule) {
            return window.canClose() && RuleCapture.matches(expected.rule, tree.snapshot(), -1) && scope == expected;
        }
        if (preview != null && !preview.isPreviewing(temporary)) return false;
        if (scope != expected) return false;
        var summary = ReferenceMatcher.locate(runtime.packageName(), expected.selector, tree.snapshot());
        // status/capture can arrive before pre-draw. Only the binding may roll back effects.
        if (previewing() && !summary.incomplete() && summary.targets().size() > expected.views.size()) {
            preview.recheckExpansion();
            return scope == expected && recovering();
        }
        if (summary.incomplete() || summary.evidenceCount() != selection.count
                || summary.ambiguousGroups() != selection.ambiguousGroups) return false;
        if (expected.selector.item() != null) {
            int index = tree.index(selected);
            int root = RuleCapture.itemRoot(tree.snapshot(), index);
            if (root == 0 || tree.view(tree.snapshot().nodes().get(root).parentIndex()) != container
                    || (options.itemRoot() && tree.view(root) != target)) return false;
        }
        if (!expected.witnesses.isEmpty()) {
            var hits = summary.mappedAnchors();
            if (!expected.witnesses.equals(instances(tree, hits))) return false;
        }
        return expected.views.equals(instances(tree, summary.targets())) && scope == expected;
    }

    // A one-shot picker may outlive the grant. Never retain a live View, preview or authorization.
    private record SavedEvidence(Rule.ElementConditions marker, WeakReference<View> self, WeakReference<View> child) {}
    public record Bookmark(long windowId, long revision, String id, WeakReference<View> selected,
                           List<SavedEvidence> evidence, WeakReference<View> container,
                           WeakReference<View> descendant, Rule.ElementSelector descendantMarker,
                           ElementSelectionOptions options, Rule.ElementOperation operation,
                           Rule.ElementTargetSelector selector, Selection selection,
                           List<WeakReference<View>> targets, List<WeakReference<View>> witnesses) {}

    private static List<WeakReference<View>> references(Set<View> views) {
        var result = new ArrayList<WeakReference<View>>(views.size());
        for (View view : views) result.add(new WeakReference<>(view));
        return result;
    }

    public Bookmark bookmark() {
        if (window == null || selected == null || stale || previewing() || evidenceInvalid() || descendantInvalid()) return null;
        List<SavedEvidence> saved = new ArrayList<>(features.size());
        for (WindowEvidence feature : features) saved.add(new SavedEvidence(feature.conditions,
                new WeakReference<>(feature.self), new WeakReference<>(feature.child)));
        return new Bookmark(window.id(), window.bindingRevision(), selectionId,
                new WeakReference<>(selected), Collections.unmodifiableList(saved), new WeakReference<>(container),
                new WeakReference<>(descendant), descendantMarker, options, operation,
                selector(), selection, scope == null ? List.of() : references(scope.views),
                scope == null ? List.of() : references(scope.witnesses));
    }

    private static boolean sameViews(List<WeakReference<View>> before, Set<View> after) {
        if (before.size() != after.size()) return false;
        for (var ref : before) if (!after.contains(ref.get())) return false;
        return true;
    }

    /** Called on a fresh, foreground-authorized editor. Rebuild the selector from live evidence. */
    public boolean restore(Bookmark saved) {
        View view = saved.selected.get();
        if (window == null || window.id() != saved.windowId || window.bindingRevision() != saved.revision
                || view == null || !view.isAttachedToWindow()) return false;
        for (SavedEvidence feature : saved.evidence) {
            View pinned = feature.self.get();
            View child = feature.child.get();
            if (pinned == null || feature.marker.descendant() != null && child == null) return false;
            replaceEvidence(features.size(), new WindowEvidence(feature.marker, pinned, child));
        }
        if (!select(view, saved.options, saved.id, null)) return false;
        if (saved.descendantMarker != null) {
            View child = saved.descendant.get();
            if (child == null || !canChooseChild() || !pinDescendant(child, saved.descendantMarker)) return false;
        }
        if (container != saved.container.get() || !Objects.equals(saved.selector, selector()) || !saved.selection.equals(selection)
                || window == null || window.bindingRevision() != saved.revision) return false;
        if (scope != null && (!sameViews(saved.targets, scope.views)
                || !sameViews(saved.witnesses, scope.witnesses))) return false;
        configure(saved.operation);
        return !located() || valid();
    }

    public String capture() {
        if (draft() == null || needsPreview() && !previewing()) return null;
        try {
            Scope expected = scope;
            if (valid() && scope == expected && (!needsPreview() || previewing())) return expected.encoded;
            if (recovering()) return null;
        } catch (RuntimeException ignored) {
            // Host access may fail during teardown. Never submit an unverified draft.
        }
        cancelPreview();
        return null;
    }

    public boolean preview(CapturedPreview image) {
        return startPreview(null, image);
    }

    public boolean previewRange(String token, CapturedPreview image) {
        if (token == null || !token.equals(recoveryTicket())) {
            if (image != null) image.image().recycle();
            return false;
        }
        return startPreview(token, image);
    }

    private boolean startPreview(String token, CapturedPreview image) {
        if (previewing() || recovering() != (token != null)) {
            if (image != null) image.image().recycle();
            return false;
        }
        beforePreview = image;
        boolean applied = false;
        try {
            Scope expected = scope;
            WindowBinding binding = runtime.binding(window);
            if (binding == null || expected == null || !valid() || !(expected.rule instanceof Rule.ElementRule rule)) return false;
            if (token != null && !token.equals(recoveryTicket())) return false;
            recovery = null;
            ticket = null;
            temporary = token == null ? rule : new Rule.ElementRule(rule.id(), rule.packageName(),
                    rule.selector(), new Rule.Remove(true));
            preview = binding;
            // A refused preview is already rolled back by the binding.
            if (!binding.preview(expected.views, temporary, this)) {
                preview = null;
                return false;
            }
            applied = scope == expected && preview == binding;
            return applied;
        } finally {
            if (!applied) cancelPreview();
        }
    }

    public CapturedPreview takeImage() {
        CapturedPreview image = beforePreview;
        beforePreview = null;
        return image;
    }

    public void cancelPreview() {
        recovery = null;
        ticket = null;
        temporary = null;
        WindowBinding old = preview;
        preview = null;
        CapturedPreview image = takeImage();
        try {
            if (image != null) image.image().recycle();
        } finally {
            if (old != null) old.cancelPreview();
        }
    }

    /** A layout callback may only invalidate. The binding drops its preview on the same stack. */
    WindowBinding invalidate(Predicate<View> affected) {
        boolean lostPin = false;
        for (int i = 0; i < features.size(); i++) {
            if (features.get(i).affected(affected)) {
                lostPin = true;
                loseEvidence(i);
            }
        }
        if (!(selected != null && affected.test(selected) || lostPin || descendant != null && affected.test(descendant)
                || scope != null && (scope.views.stream().anyMatch(affected)
                || scope.witnesses.stream().anyMatch(affected)))) return null;
        WindowBinding old = preview;
        preview = null;
        stale = true;
        clearSelection();
        return old;
    }

    void detached(WindowSession session) {
        if (window != session) return;
        preview = null; // The detached binding is being disposed by WindowRuntime.
        reset();
        stale = true;
    }

    @Override public void onViewAttachedToWindow(View v) {}
    @Override public void onViewDetachedFromWindow(View v) {
        if (watches(v)) {
            stale = true;
            for (int i = 0; i < features.size(); i++)
                if (v == evidence(i) || v == windowChild(i)) loseEvidence(i);
            clearSelection();
        }
    }
}
