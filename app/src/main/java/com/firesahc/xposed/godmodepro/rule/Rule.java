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
    enum Cardinality { UNIQUE, ALL }
    enum Target { ELEMENT, ITEM_ROOT }

    String id();
    String packageName();
    WindowSelector window();

    default boolean closesWindow() { return this instanceof WindowRule; }

    default String operationLabel() {
        if (this instanceof WindowRule) return "关闭窗口";
        return ((ElementRule) this).operation().label();
    }

    default String label() {
        if (this instanceof WindowRule && window().title() != null && window().contains() == null)
            return "关闭 · " + window().title().value();
        ElementSelector s = this instanceof ElementRule e ? e.element() : window().contains();
        String name = s.text() != null ? s.text().value()
                : s.description() != null ? s.description().value()
                : s.resource() != null ? s.resource().substring(s.resource().lastIndexOf('/') + 1)
                : s.viewClass() != null ? s.viewClass() : "元素";
        if (this instanceof ElementRule e) {
            String verb = e.operation() instanceof Remove ? "移除" : "修改";
            return verb + (e.cardinality() == Cardinality.ALL ? "全部 · " : " · ") + name;
        }
        return "关闭 · " + (window().title() == null ? "" : window().title().value() + " · ") + name;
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
                          TextCondition detail, ElementSelector contains) {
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
            require(specific(window.title) || marker(window.contains, packageName));
        }
    }

    /** A null item scope means the entire window. Target resolves the node before any operation. */
    record ElementTargetSelector(WindowSelector window, ItemScope item, ElementSelector element,
                                 Cardinality cardinality, Target target) {
        public ElementTargetSelector {
            require(window != null && element != null && cardinality != null && target != null);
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
                  Integer xOffset, Integer yOffset, String text, String image) implements ElementOperation {
        public Modify {
            require(width != null || height != null || alpha != null || textSize != null
                    || xOffset != null || yOffset != null || text != null || image != null);
            require(width == null || width >= 0 && width <= 8192);
            require(height == null || height >= 0 && height <= 8192);
            require(alpha == null || alpha >= 0f && alpha <= 1f);
            if (alpha != null && alpha == 0f) alpha = 0f; // canonicalize negative zero
            require(textSize == null || textSize > 0f && textSize <= 512f);
            require(xOffset == null || xOffset >= -8192 && xOffset <= 8192);
            require(yOffset == null || yOffset >= -8192 && yOffset <= 8192);
            require(text == null || text.length() <= 512);
            if (image != null) RuleImage.validate(image);
        }

        @Override public String label() {
            List<String> properties = new ArrayList<>();
            if (width != null) properties.add("宽度");
            if (height != null) properties.add("高度");
            if (alpha != null) properties.add("透明度");
            if (textSize != null) properties.add("字号");
            if (xOffset != null || yOffset != null) properties.add("位置");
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
                           ElementSelector element, Cardinality cardinality, Target target) {
            this(id, packageName, new ElementTargetSelector(window, item, element, cardinality, target),
                    new Remove(false));
        }

        @Override public WindowSelector window() { return selector.window(); }
        public ItemScope item() { return selector.item(); }
        public ElementSelector element() { return selector.element(); }
        public Cardinality cardinality() { return selector.cardinality(); }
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
