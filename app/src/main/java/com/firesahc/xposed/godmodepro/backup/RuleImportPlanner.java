package com.firesahc.xposed.godmodepro.backup;

import com.firesahc.xposed.godmodepro.backup.RuleArchive.Row;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;

import java.util.*;

/** A plan contains only the selected packages. No SQL, file reads or live editor state. */
public final class RuleImportPlanner {
    private RuleImportPlanner() {}

    public interface Local {
        Rule rule();
        boolean enabled();
        boolean hasPreview();
    }
    public enum Kind { ADD, SAME, STATE, CONFLICT, DUPLICATE }
    public record Item(String key, Row incoming, Rule original, Kind kind, boolean applied) {
        public Rule appliedTarget() {
            if (!applied) throw new IllegalStateException("Skipped import");
            return kind == Kind.STATE ? original : incoming.rule();
        }
    }
    public record Batch(String app, List<Row> before, List<Row> after, Set<String> previewIds) {}
    public record Plan(List<Batch> batches, List<Item> items, List<String> errors,
                       int changes, int pictures, boolean replace) {}
    public static final class Stale extends IllegalStateException {}

    private static String key(Rule rule) { return rule.packageName() + "/" + rule.id(); }

    public static Plan plan(List<? extends Local> local, RuleArchive archive, Set<String> selected, boolean replace) {
        Map<String, List<Local>> byApp = new HashMap<>();
        for (Local entry : local)
            byApp.computeIfAbsent(entry.rule().packageName(), ignored -> new ArrayList<>()).add(entry);
        List<Batch> batches = new ArrayList<>();
        List<Item> items = new ArrayList<>();
        Set<String> errors = new LinkedHashSet<>();
        int changes = 0, pictures = 0;
        for (RuleArchive.App app : archive.apps()) {
            String pkg = app.packageName();
            List<Row> chosen = new ArrayList<>();
            Set<String> chosenIds = new HashSet<>();
            for (Row row : app.rows()) {
                if (!selected.contains(key(row.rule()))) continue;
                chosen.add(row);
                chosenIds.add(row.rule().id());
            }
            if (chosen.isEmpty()) continue;

            // Match against the original album only. A replacement cannot free an identity for a later row.
            Map<String, Local> ids = new HashMap<>();
            Map<Rule.Behavior, Local> behaviors = new HashMap<>();
            Set<String> previewIds = new HashSet<>();
            Map<String, Row> result = new LinkedHashMap<>();
            for (Local entry : byApp.getOrDefault(pkg, List.of())) {
                Rule rule = entry.rule();
                ids.put(rule.id(), entry);
                behaviors.put(rule.behaviorKey(), entry);
                if (entry.hasPreview()) previewIds.add(rule.id());
                result.put(rule.id(), new Row(rule, entry.enabled(), null));
            }
            List<Row> before = List.copyOf(result.values());
            for (Row row : chosen) {
                Rule incoming = row.rule();
                Local byId = ids.get(incoming.id());
                Local byBehavior = behaviors.get(incoming.behaviorKey());
                Local match = byId != null ? byId : byBehavior;
                Rule original = match == null ? null : match.rule();
                Kind kind;
                if (match == null) kind = Kind.ADD;
                else if (byId != null && !original.equals(incoming)) kind = Kind.CONFLICT;
                else if (match.enabled() != row.enabled()) kind = Kind.STATE;
                else kind = byId == null ? Kind.DUPLICATE : Kind.SAME;

                boolean apply = kind == Kind.ADD || replace && (kind == Kind.STATE || kind == Kind.CONFLICT);
                // Reject both a split match and two archive rows claiming the same local rule.
                if (replace && byBehavior != null && (byId != null ? byId != byBehavior
                        : chosenIds.contains(byBehavior.rule().id()))) {
                    errors.add("DUPLICATE_BEHAVIOR:" + pkg);
                    apply = false;
                }
                if (apply && archive.legacy() && row.picture() == null && match != null && match.hasPreview()) {
                    errors.add("LEGACY_PREVIEW:" + pkg);
                    apply = false;
                }
                Item item = new Item(key(incoming), row, original, kind, apply);
                items.add(item);
                if (!apply) continue;
                // An equivalent rule with a different UUID keeps its local identity and priority.
                Rule target = item.appliedTarget();
                result.put(target.id(), new Row(target, row.enabled(), row.picture()));
                changes++;
                if (row.picture() != null) pictures++;
            }
            List<String> encoded = new ArrayList<>();
            try {
                for (Row row : result.values()) encoded.add(RuleCodec.encode(row.rule()));
                ActiveRules.decodeSnapshot(pkg, encoded);
            } catch (IllegalArgumentException invalid) {
                errors.add((invalid instanceof RuleCodec.Failure f ? f.reason().name() : "INVALID") + ":" + pkg);
            }
            batches.add(new Batch(pkg, before, List.copyOf(result.values()), Collections.unmodifiableSet(previewIds)));
        }
        if (items.size() != selected.size() || items.isEmpty()) errors.add("SELECTION");
        return new Plan(List.copyOf(batches), List.copyOf(items), List.copyOf(errors), changes, pictures, replace);
    }
}
