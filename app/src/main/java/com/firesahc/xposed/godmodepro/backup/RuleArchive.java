package com.firesahc.xposed.godmodepro.backup;

import com.firesahc.xposed.godmodepro.preview.PreviewRegion;
import com.firesahc.xposed.godmodepro.rule.Rule;

import java.io.File;
import java.util.List;

/** Each row owns its preview. Only V1 could omit an existing preview during export. */
public record RuleArchive(List<App> apps, List<String> warnings, boolean legacy) {
    public RuleArchive(List<App> apps, List<String> warnings) {
        this(apps, warnings, false);
    }

    public RuleArchive {
        apps = List.copyOf(apps);
        warnings = List.copyOf(warnings);
    }

    public record App(String packageName, List<Row> rows) {
        public App { rows = List.copyOf(rows); }
    }

    public record Row(Rule rule, boolean enabled, Picture picture) {}

    public record Picture(File file, PreviewRegion region) {}
}
