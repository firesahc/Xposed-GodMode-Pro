package com.firesahc.xposed.godmodepro.backup;

import com.firesahc.xposed.godmodepro.preview.PreviewRegion;
import com.firesahc.xposed.godmodepro.rule.Rule;

import java.io.File;
import java.util.List;

/** Ordered rules and optional previews held in the operation's private directory. */
public record RuleArchive(List<App> apps, boolean includesPreviews, List<String> warnings) {
    public RuleArchive {
        apps = List.copyOf(apps);
        warnings = List.copyOf(warnings);
    }

    public record App(String packageName, boolean full, List<Row> rows) {
        public App { rows = List.copyOf(rows); }
    }

    public record Row(Rule rule, boolean enabled, Picture picture) {}

    public record Picture(File file, PreviewRegion region) {}
}
