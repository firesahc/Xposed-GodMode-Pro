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
    public enum Kind { ADD, SAME, STATE, CONFLICT, DUPLICATE, DELETE }
    public record Item(String key, Row incoming, Rule original, Kind kind, boolean applied) {}
    public record Batch(String app, List<Row> before, List<Row> after) {}
    public record Plan(List<Batch> batches, List<Item> items, List<String> errors,
                       int changes, int pictures, boolean replace) {}
    public static final class Stale extends IllegalStateException {}

    private static String key(Rule rule) { return rule.packageName() + "/" + rule.id(); }

    public static Plan plan(List<? extends Local> local, RuleArchive archive, Set<String> selected,
                            boolean replace, Set<String> adopt) {
        Map<String,List<Local>> byApp = new HashMap<>();
        for (Local entry : local)
            byApp.computeIfAbsent(entry.rule().packageName(), ignored -> new ArrayList<>()).add(entry);
        List<Batch> batches = new ArrayList<>();
        List<Item> items = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int changes = 0, pictures = 0, matched = 0;
        for (RuleArchive.App app : archive.apps()) {
            String pkg = app.packageName();
            List<Row> chosen = new ArrayList<>();
            for (Row row : app.rows()) if (selected.contains(key(row.rule()))) chosen.add(row);
            if (chosen.isEmpty()) continue;
            matched += chosen.size();
            if (replace && (!app.full() || chosen.size() != app.rows().size()))
                errors.add("PARTIAL:" + pkg);
            Map<String, Local> ids = new LinkedHashMap<>();
            Map<Rule.Behavior, Rule> behaviors = new HashMap<>();
            Map<String, Row> result = new LinkedHashMap<>();
            List<Row> before = new ArrayList<>();
            for (Local entry : byApp.getOrDefault(pkg, List.of())) {
                Rule rule = entry.rule();
                ids.put(rule.id(), entry);
                behaviors.put(rule.behaviorKey(), rule);
                Row saved = new Row(rule, entry.enabled(), null);
                before.add(saved);
                if (!replace) result.put(rule.id(), saved);
            }
            // Release behaviors whose owners will be replaced before resolving other IDs.
            for (Row row : chosen) {
                Local old = ids.get(row.rule().id());
                if (old != null && adopt.contains(key(row.rule())) && !old.rule().equals(row.rule()))
                    behaviors.remove(old.rule().behaviorKey());
            }
            int previous = changes;
            for (Row row : chosen) {
                Rule rule = row.rule();
                String ref = key(rule);
                Local entry = ids.get(rule.id());
                Rule original = entry == null ? null : entry.rule();
                Kind kind;
                if (original == null && !replace && behaviors.containsKey(rule.behaviorKey())) {
                    original = behaviors.get(rule.behaviorKey());
                    kind = Kind.DUPLICATE;
                } else if (original == null) kind = Kind.ADD;
                else if (!original.equals(rule)) kind = Kind.CONFLICT;
                else if (entry.enabled() != row.enabled()) kind = Kind.STATE;
                else kind = Kind.SAME;
                boolean apply = kind == Kind.ADD || ((kind == Kind.STATE || kind == Kind.CONFLICT)
                        && (replace || adopt.contains(ref)));
                items.add(new Item(ref, row, original, kind, apply));
                if (apply) changes++;
                if (kind == Kind.DUPLICATE || (!apply && kind == Kind.CONFLICT)) continue;
                boolean copy = row.picture() != null
                        && (replace || entry == null || !entry.hasPreview() || kind == Kind.CONFLICT);
                if (copy) pictures++;
                result.put(rule.id(), new Row(rule, apply ? row.enabled() : entry.enabled(),
                        copy ? row.picture() : null));
            }
            if (replace) for (Local entry : ids.values()) {
                Rule old = entry.rule();
                if (!result.containsKey(old.id())) {
                    items.add(new Item(key(old), null, old, Kind.DELETE, true));
                    changes++;
                }
            }
            if (previous == changes && !new ArrayList<>(ids.keySet()).equals(new ArrayList<>(result.keySet())))
                changes++; // A full restore can be a pure album reorder.
            List<String> encoded = new ArrayList<>();
            try {
                for (Row row : result.values()) encoded.add(RuleCodec.encode(row.rule()));
                ActiveRules.decodeSnapshot(pkg, encoded);
            } catch (IllegalArgumentException invalid) {
                errors.add((invalid instanceof RuleCodec.Failure f ? f.reason().name() : "INVALID") + ":" + pkg);
            }
            batches.add(new Batch(pkg, List.copyOf(before), List.copyOf(result.values())));
        }
        if (matched != selected.size() || matched == 0) errors.add("SELECTION");
        return new Plan(List.copyOf(batches), List.copyOf(items), List.copyOf(errors), changes, pictures, replace);
    }
}
