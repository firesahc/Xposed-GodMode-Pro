package com.firesahc.xposed.godmodepro.rule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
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
        ElementConditions marker = window().contains();
        return marker != null && marker.descendant() != null
                || this instanceof ElementRule e && e.conditions().descendant() != null;
    }

    default String operationLabel() {
        if (this instanceof WindowRule) return "关闭窗口";
        return ((ElementRule) this).operation().label();
    }

    default String label() {
        if (this instanceof WindowRule && window().title() != null && window().contains() == null)
            return "关闭 · " + window().title().value();
        ElementConditions conditions = this instanceof ElementRule e ? e.conditions() : window().contains();
        String name = elementName(conditions.self());
        if (conditions.descendant() != null) name += " · 含「" + elementName(conditions.descendant()) + "」";
        if (this instanceof ElementRule e) {
            String verb = e.operation() instanceof Remove ? "移除" : "修改";
            if (e.item() == null) return verb + " · " + name;
            return "信息流 · " + verb + (e.target() == Target.ITEM_ROOT ? "整张卡片" : "对应元素") + " · " + name;
        }
        return "关闭 · " + (window().title() == null ? "" : window().title().value() + " · ") + name;
    }

    private static String elementName(ElementSelector s) {
        if (s.text() != null) return s.text().value();
        if (s.description() != null) return s.description().value();
        if (s.resource() != null) return s.resource().substring(s.resource().lastIndexOf('/') + 1);
        return s.viewClass() != null ? s.viewClass() : "元素";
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

    record WindowSelector(Kind kind, String host, String owner, TextCondition title,
                          TextCondition detail, ElementConditions contains) {
        public WindowSelector {
            require(kind != null);
            check(host, 512);
            optional(owner);
            if (kind == Kind.ACTIVITY) require(owner == null && title == null && detail == null);
        }
    }

    record ItemScope(ElementSelector container, String rootClass, Integer viewType) {
        public ItemScope {
            require(container != null);
            optional(rootClass);
        }
    }

    /** Only a specific exact title or a qualified content marker can justify dismissal. */
    record WindowRule(String id, String packageName, WindowSelector window) implements Rule {
        public WindowRule {
            validate(id, packageName, window);
            require(window.kind != Kind.ACTIVITY);
            if (window.title != null) require(!placeholder(window.title.value));
            require(specific(window.title) || window.contains != null && marker(window.contains.self, packageName));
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

    sealed interface ElementOperation permits Remove, Modify {
        String label();
    }

    /** Keep the layout slot with INVISIBLE, or collapse it with GONE. */
    record Remove(boolean invisible) implements ElementOperation {
        @Override public String label() { return invisible ? "移除元素（保留占位）" : "移除元素"; }
    }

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

        @Override public String label() {
            List<String> properties = new ArrayList<>();
            if (width != null) properties.add("宽度");
            if (height != null) properties.add("高度");
            if (alpha != null) properties.add("透明度");
            if (textSize != null) properties.add("字号");
            if (text != null) properties.add("文本");
            if (image != null) properties.add("图片");
            return "修改元素 · " + String.join("、", properties);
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

    static boolean placeholder(String title) {
        String label = title.trim().replaceFirst("[.…]+$", "").trim().toLowerCase(Locale.ROOT);
        return switch (label) {
            case "", "loading", "please wait", "正在载入", "加载中", "正在加载", "请稍候" -> true;
            default -> false;
        };
    }

    private static boolean specific(TextCondition condition) {
        if (condition == null || condition.mode != Mode.EXACT || placeholder(condition.value)) return false;
        return switch (condition.value.toLowerCase(Locale.ROOT)) {
            case "提示", "温馨提示", "通知", "警告", "确认", "确定", "取消", "关闭",
                    "notice", "warning", "alert", "confirm", "ok", "cancel", "close" -> false;
            default -> true;
        };
    }

    private static boolean marker(ElementSelector selector, String pkg) {
        if (selector == null) return false;
        if (specific(selector.text) || specific(selector.description)) return true;
        String resource = selector.resource;
        String prefix = pkg + ":id/";
        if (resource == null || !resource.startsWith(prefix)) return false;
        String name = resource.substring(prefix.length()).toLowerCase(Locale.ROOT);
        return name.matches("[a-z][a-z0-9_]*")
                && !name.matches("((btn|button)_?)?(ok|cancel|close|confirm|dismiss|positive|negative|[0-9]+)?"
                        + "|title|message|content|root|icon|text|dialog|container");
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
