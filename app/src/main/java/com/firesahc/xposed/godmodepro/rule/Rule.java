package com.firesahc.xposed.godmodepro.rule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Null conditions are omitted. Runtime observations never belong in a rule. */
public sealed interface Rule permits Rule.WindowRule, Rule.ElementRule {
    enum Kind { ACTIVITY, DIALOG, POPUP }
    enum Mode { EXACT, CONTAINS, PREFIX, SUFFIX }
    enum Target { ELEMENT, ITEM_ROOT }

    String id();
    String packageName();
    WindowSelector window();

    default boolean closesWindow() { return this instanceof WindowRule; }

    default boolean hasDescendantConditions() {
        for (ElementConditions feature : window().features()) {
            if (feature.descendant() != null) return true;
        }
        return this instanceof ElementRule e && e.conditions().descendant() != null;
    }

    record TextCondition(Mode mode, String value) {
        public TextCondition {
            require(mode != null && value != null);
            value = value.trim();
            check(value, 256);
        }

        /** Callers must distinguish unreadable observations before testing a predicate. */
        public boolean matches(String observed) {
            String actual = observed.trim();
            return switch (mode) {
                case EXACT -> actual.equals(value);
                case CONTAINS -> actual.contains(value);
                case PREFIX -> actual.startsWith(value);
                case SUFFIX -> actual.endsWith(value);
            };
        }
    }

    record ElementSelector(String viewClass, String resource, TextCondition text,
                           TextCondition description, List<Integer> path, String parentClass) {
        private boolean hasConstraintBeyondType() {
            return resource != null || text != null || description != null || parentClass != null || path != null;
        }

        public ElementSelector {
            optional(viewClass);
            optional(resource);
            optional(parentClass);
            require(viewClass != null || resource != null || text != null || description != null
                    || path != null || parentClass != null);
            if (path != null) {
                require(!path.isEmpty() && path.size() <= 64);
                for (Integer index : path) require(index != null && index >= 0 && index <= 65535);
                path = Collections.unmodifiableList(new ArrayList<>(path));
            }
        }
    }

    /** Conjunction is unordered. Both equality and encoding use the same full structural order. */
    record WindowSelector(Kind kind, String host, String owner, List<ElementConditions> features) {
        public static final int MAX_FEATURES = 2;
        private static final Comparator<String> STRING = Comparator.nullsFirst(Comparator.naturalOrder());
        private static final Comparator<TextCondition> TEXT = Comparator.nullsFirst(
                Comparator.comparing((TextCondition c) -> c.mode().name()).thenComparing(TextCondition::value));
        private static final Comparator<ElementSelector> NODE = Comparator
                .comparing(ElementSelector::viewClass, STRING)
                .thenComparing(ElementSelector::resource, STRING)
                .thenComparing(ElementSelector::text, TEXT)
                .thenComparing(ElementSelector::description, TEXT)
                .thenComparing(ElementSelector::path, Comparator.nullsFirst(WindowSelector::comparePath))
                .thenComparing(ElementSelector::parentClass, STRING);
        private static final Comparator<ElementConditions> ORDER = Comparator
                .comparing(ElementConditions::self, NODE)
                .thenComparing(ElementConditions::descendant, Comparator.nullsFirst(NODE));

        private static int comparePath(List<Integer> a, List<Integer> b) {
            for (int i = 0; i < Math.min(a.size(), b.size()); i++) {
                int order = Integer.compare(a.get(i), b.get(i));
                if (order != 0) return order;
            }
            return Integer.compare(a.size(), b.size());
        }

        public WindowSelector {
            require(kind != null);
            check(host, 512);
            optional(owner);
            if (kind == Kind.ACTIVITY) require(owner == null);
            require(features != null && features.size() <= MAX_FEATURES);
            var copy = new ArrayList<>(features);
            for (ElementConditions feature : copy) {
                require(feature != null && (feature.self.hasConstraintBeyondType() || feature.descendant != null));
            }
            if (copy.size() == 2) {
                require(!copy.get(0).equals(copy.get(1)));
                copy.sort(ORDER);
            }
            features = Collections.unmodifiableList(copy);
        }

        /** Static qualification only. A live observation must still supply two distinct anchors. */
        public boolean permitsDismissal(String packageName) {
            if (kind == Kind.ACTIVITY || features.size() != MAX_FEATURES) return false;
            String prefix = packageName + ":id/";
            boolean content = false;
            for (ElementConditions feature : features) {
                ElementSelector node = feature.self;
                if (exact(node.text) || exact(node.description)) {
                    content = true;
                } else if (node.resource == null || !node.resource.startsWith(prefix)
                        || node.resource.length() == prefix.length()
                        || node.resource.indexOf('/', prefix.length()) >= 0) {
                    return false;
                }
            }
            return content;
        }

        private static boolean exact(TextCondition condition) {
            return condition != null && condition.mode == Mode.EXACT;
        }
    }

    record ItemScope(ElementSelector container, String rootClass, Integer viewType) {
        public ItemScope {
            require(container != null);
            optional(rootClass);
        }
    }

    record WindowRule(String id, String packageName, WindowSelector window) implements Rule {
        public WindowRule {
            validate(id, packageName, window);
            require(window.permitsDismissal(packageName));
        }
    }

    /** Conditions on one candidate, independent of search scope and operation target. */
    record ElementConditions(ElementSelector self, ElementSelector descendant) {
        public ElementConditions {
            require(self != null);
            if (descendant != null) {
                require(self.viewClass() != null && descendant.viewClass() != null);
                require(descendant.hasConstraintBeyondType());
            }
        }

        boolean identifiesAnchor() {
            return self.viewClass() != null && (self.hasConstraintBeyondType() || descendant != null);
        }
    }

    /** A null item scope means the entire window. Target maps a unique anchor to the operation node. */
    record ElementTargetSelector(WindowSelector window, ItemScope item, ElementConditions conditions, Target target) {
        public ElementTargetSelector {
            require(window != null && conditions != null && target != null);
            require(item != null || target == Target.ELEMENT);
        }
    }

    sealed interface ElementOperation permits Remove, Modify {}

    /** Keep the layout slot with INVISIBLE, or collapse it with GONE. */
    record Remove(boolean invisible) implements ElementOperation {}

    /** A sparse patch. Layout values are px, text size is sp. Empty text explicitly clears the text. */
    record Modify(Integer width, Integer height, Float alpha, Float textSize,
                  String text, String image) implements ElementOperation {
        public Modify {
            require(width != null || height != null || alpha != null || textSize != null
                    || text != null || image != null);
            require(width == null || width >= 0 && width <= 8192);
            require(height == null || height >= 0 && height <= 8192);
            require(alpha == null || alpha >= 0f && alpha <= 1f);
            if (alpha != null && alpha == 0f) alpha = 0f; // canonicalize negative zero
            require(textSize == null || textSize > 0f && textSize <= 512f);
            require(text == null || text.length() <= 512);
            if (image != null) RuleImage.validate(image);
        }
    }

    record ElementRule(String id, String packageName, ElementTargetSelector selector,
                       ElementOperation operation) implements Rule {
        public ElementRule {
            require(selector != null && operation != null);
            validate(id, packageName, selector.window());
        }

        public ElementRule(String id, String packageName, WindowSelector window, ItemScope item,
                           ElementSelector element, Target target) {
            this(id, packageName, new ElementTargetSelector(window, item, new ElementConditions(element, null), target),
                    new Remove(false));
        }

        @Override public WindowSelector window() { return selector.window(); }
        public ItemScope item() { return selector.item(); }
        public ElementConditions conditions() { return selector.conditions(); }
        public Target target() { return selector.target(); }

        public ElementRule withOperation(ElementOperation next) {
            return new ElementRule(id, packageName, selector, next);
        }
    }

    /** Rule identity is deliberately excluded from semantic duplicate detection. */
    record Behavior(String packageName, WindowSelector window, ElementTargetSelector selector,
                    ElementOperation operation) {}

    default Behavior behaviorKey() {
        if (this instanceof ElementRule r) {
            return new Behavior(r.packageName(), r.window(), r.selector(), r.operation());
        }
        return new Behavior(packageName(), window(), null, null);
    }

    default boolean sameBehavior(Rule other) {
        return other != null && behaviorKey().equals(other.behaviorKey());
    }

    private static void validate(String id, String pkg, WindowSelector window) {
        require(id != null && id.length() == 36 && UUID.fromString(id).toString().equals(id));
        check(pkg, 255);
        require(pkg.indexOf('/') < 0 && window != null && window.host.startsWith(pkg + "/")
                && window.host.length() > pkg.length() + 1
                && window.host.lastIndexOf('/') == pkg.length());
    }

    private static void optional(String value) {
        if (value != null) check(value, 512);
    }

    private static void check(String value, int limit) {
        require(value != null && !value.isEmpty() && value.length() <= limit && value.equals(value.trim()));
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid rule condition");
    }
}
