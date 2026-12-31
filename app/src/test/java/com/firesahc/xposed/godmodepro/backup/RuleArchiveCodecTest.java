package com.firesahc.xposed.godmodepro.backup;

import com.firesahc.xposed.godmodepro.backup.RuleArchive.App;
import com.firesahc.xposed.godmodepro.backup.RuleArchive.Picture;
import com.firesahc.xposed.godmodepro.backup.RuleArchive.Row;
import com.firesahc.xposed.godmodepro.preview.PreviewRegion;
import com.firesahc.xposed.godmodepro.rule.Rule.*;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class RuleArchiveCodecTest {
    @org.junit.Rule public TemporaryFolder temp = new TemporaryFolder();

    private static Row row(String pkg, int index, boolean enabled, Picture preview) {
        var window = new WindowSelector(Kind.DIALOG, pkg + "/.Main", null,
                new TextCondition(Mode.EXACT, "版本更新 " + index), null, null);
        return new Row(new WindowRule(new UUID(0, index).toString(), pkg, window), enabled, preview);
    }

    private static RuleArchive archive(Picture picture) {
        return new RuleArchive(List.of(
                new App("com.first", true, List.of(row("com.first", 2, false, picture),
                        row("com.first", 1, true, null))),
                new App("com.next", false, List.of(row("com.next", 2, true, null)))),
                picture != null, List.of());
    }

    private Picture picture() throws IOException {
        File file = temp.newFile();
        Files.write(file.toPath(), new byte[]{5, 4, 3});
        return new Picture(file, new PreviewRegion(PreviewRegion.Kind.CONTEXT, .2f, 0, .75f, 1));
    }

    private File write(RuleArchive archive) throws IOException {
        File zip = temp.newFile();
        RuleArchiveCodec.write(zip, archive);
        return zip;
    }

    private RuleArchive read(File zip) throws IOException {
        return RuleArchiveCodec.read(zip, temp.newFolder());
    }

    private Map<String, byte[]> contents(RuleArchive archive) throws IOException {
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (ZipFile file = new ZipFile(write(archive))) {
            for (ZipEntry entry : Collections.list(file.entries())) {
                try (InputStream in = file.getInputStream(entry)) {
                    result.put(entry.getName(), in.readAllBytes());
                }
            }
        }
        return result;
    }

    private File repack(Map<String, byte[]> entries) throws IOException {
        File file = temp.newFile();
        try (var out = new ZipOutputStream(new FileOutputStream(file))) {
            for (var entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return file;
    }

    @Test public void fixedV1FixturePreservesReplacementImageEvenWithoutPreviews() throws Exception {
        // Hand-written V1 catalog and schema 7 payloads, independent of both production writers.
        String modify = "BwMAJDAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMQALY29tLmZpeHR1cmUACEFD"
                + "VElWSVRZABFjb20uZml4dHVyZS8uTWFpbgAAAAAAAQAJSW1hZ2VWaWV3AQATY29tLmZpeHR1cmU6"
                + "aWQvaWNvbgAAAAAAAAdFTEVNRU5UAAAAAAABAGBpVkJPUncwS0dnb0FBQUFOU1VoRVVnQUFBQUVB"
                + "QUFBQkNBWUFBQUFmRmNTSkFBQUFEVWxFUVZSNG5HTmdZR0JnQUFBQUJRQUJwZlpGUUFBQUFBQkpSVTVFcmtKZ2dnPT0";
        String dismiss = "BwEAJDAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMgALY29tLmZpeHR1cmUABkRJ"
                + "QUxPRwARY29tLmZpeHR1cmUvLk1haW4AAQAFRVhBQ1QAEFVwZGF0ZSBhdmFpbGFibGUAAA";
        String manifest = """
                {"format":"godmode-pro-rules","version":1,"schema":7,"includesPreviews":false,
                 "apps":[{"packageName":"com.fixture","full":true,"ruleCount":2}]}
                """;
        String app = """
                {"rows":[{"rule":"%s","enabled":true},{"rule":"%s","enabled":false}]}
                """.formatted(modify, dismiss);
        RuleArchive imported = read(repack(Map.of("manifest.json", manifest.getBytes(UTF_8),
                "rules/0001.json", app.getBytes(UTF_8))));

        String png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJ"
                + "AAAADUlEQVR4nGNgYGBgAAAABQABpfZFQAAAAABJRU5ErkJggg==";
        String pkg = "com.fixture";
        String host = "com.fixture/.Main";
        var icon = new ElementRule(new UUID(0, 1).toString(), pkg,
                new WindowSelector(Kind.ACTIVITY, host, null, null, null, null), null,
                new ElementSelector("ImageView", "com.fixture:id/icon", null, null, null, null), Target.ELEMENT)
                .withOperation(new Modify(null, null, null, null, null, png));
        var dialog = new WindowRule(new UUID(0, 2).toString(), pkg, new WindowSelector(Kind.DIALOG, host,
                null, new TextCondition(Mode.EXACT, "Update available"), null, null));
        var expected = new RuleArchive(List.of(new App(pkg, true, List.of(
                new Row(icon, true, null), new Row(dialog, false, null)))), false, List.of());
        assertEquals(expected, imported);
        Map<String, byte[]> exported = contents(imported);
        assertEquals(Set.of("manifest.json", "rules/0001.json"), exported.keySet());
        var rows = new JSONObject(new String(exported.get("rules/0001.json"), UTF_8)).getJSONArray("rows");
        assertEquals(modify, rows.getJSONObject(0).getString("rule"));
        assertEquals(dismiss, rows.getJSONObject(1).getString("rule"));
        assertEquals(expected, read(repack(exported)));
    }

    @Test public void roundTripOrderScopeEnabledAndPreview() throws Exception {
        assertEquals(archive(null), read(write(archive(null))));
        Picture original = picture();
        RuleArchive source = archive(original);
        File dir = temp.newFolder();
        RuleArchive saved = RuleArchiveCodec.read(write(source), dir);
        assertTrue(saved.warnings().isEmpty());
        assertTrue(saved.includesPreviews());
        assertEquals(source.apps().get(1), saved.apps().get(1));
        Picture restored = saved.apps().get(0).rows().get(0).picture();
        assertEquals(dir, restored.file().getParentFile());
        assertEquals(original.region(), restored.region());
        assertArrayEquals(Files.readAllBytes(original.file().toPath()), Files.readAllBytes(restored.file().toPath()));
        assertEquals(archive(null), read(write(new RuleArchive(source.apps(), false, List.of()))));
    }

    @Test public void missingOrInvalidOptionalPreviewKeepsRules() throws Exception {
        Map<String, byte[]> entries = contents(archive(picture()));
        String key = "rules/0001.json";
        JSONObject app = new JSONObject(new String(entries.get(key), UTF_8));
        app.getJSONArray("rows").getJSONObject(0).getJSONObject("preview").put("right", -1);
        Map<String, byte[]> badRegion = new HashMap<>(entries);
        badRegion.put(key, app.toString().getBytes(UTF_8));
        entries.keySet().removeIf(name -> name.startsWith("previews/"));
        for (var invalid : List.of(entries, badRegion)) {
            RuleArchive result = read(repack(invalid));
            assertEquals(archive(null).apps(), result.apps());
            assertEquals(List.of("INVALID_PREVIEW:com.first"), result.warnings());
        }
    }

    @Test public void invalidDisabledRowExcludesEntireAppAndNoValidAppFails() throws Exception {
        Map<String, byte[]> entries = contents(archive(picture()));
        String key = "rules/0001.json";
        JSONObject app = new JSONObject(new String(entries.get(key), UTF_8));
        var rows = app.getJSONArray("rows");
        rows.getJSONObject(0).put("rule", rows.getJSONObject(1).get("rule"));
        entries.put(key, app.toString().getBytes(UTF_8));
        RuleArchive result = read(repack(entries));
        assertEquals(List.of(archive(null).apps().get(1)), result.apps());
        assertEquals(List.of("INVALID_APP:com.first"), result.warnings());
        entries.put("rules/0002.json", entries.get(key));
        assertThrows(IOException.class, () -> read(repack(entries)));
    }

    @Test public void malformedCatalogAndUnsupportedVersionsFail() throws Exception {
        Map<String, byte[]> entries = contents(archive(null));
        String key = "manifest.json";
        String original = new String(entries.get(key), UTF_8);
        for (String field : List.of("version", "format", "schema", "includesPreviews")) {
            entries.put(key, new JSONObject(original).put(field, "1").toString().getBytes(UTF_8));
            assertThrows(IOException.class, () -> read(repack(entries)));
        }
        entries.put(key, new JSONObject(original).put("schema", 6).toString().getBytes(UTF_8));
        assertThrows(RuleArchiveCodec.Unsupported.class, () -> read(repack(entries)));
        JSONObject duplicate = new JSONObject(original);
        duplicate.getJSONArray("apps").getJSONObject(1).put("packageName", "com.first");
        entries.put(key, duplicate.toString().getBytes(UTF_8));
        assertThrows(IOException.class, () -> read(repack(entries)));
        JSONObject invalidPackage = new JSONObject(original);
        invalidPackage.getJSONArray("apps").getJSONObject(1).put("packageName", "android");
        entries.put(key, invalidPackage.toString().getBytes(UTF_8));
        assertThrows(IOException.class, () -> read(repack(entries)));
        entries.put(key, original.getBytes(UTF_8));
        entries.remove("rules/0002.json");
        assertThrows(IOException.class, () -> read(repack(entries)));
    }

    @Test public void truncatedFullPackageCannotBeUsedForRestore() throws Exception {
        Map<String, byte[]> entries = contents(archive(null));
        String key = "rules/0001.json";
        JSONObject changed = new JSONObject(new String(entries.get(key), UTF_8));
        changed.getJSONArray("rows").remove(1);
        entries.put(key, changed.toString().getBytes(UTF_8));
        assertThrows(IOException.class, () -> read(repack(entries)));
    }

    @Test public void rejectsUnknownPathsOversizeAndTruncation() throws Exception {
        Map<String, byte[]> entries = contents(archive(null));
        for (String invalid : List.of("../bad", "/bad", "rules\\0001.json", "rules/0003.json",
                "previews/0001/00000000-0000-0000-0000-000000000002.webp")) {
            entries.put(invalid, new byte[1]);
            assertThrows(IOException.class, () -> read(repack(entries)));
            entries.remove(invalid);
        }
        File file = repack(entries);
        try (var raw = new RandomAccessFile(file, "rw")) { raw.setLength(raw.length() - 4); }
        assertThrows(IOException.class, () -> read(file));
        entries.put("rules/0001.json", new byte[256 * 1024 + 1]);
        assertThrows(IOException.class, () -> read(repack(entries)));
    }

    @Test public void maximumApplicationAndRuleCountRoundTripsWithoutImages() throws Exception {
        List<App> apps = new ArrayList<>();
        for (int i = 0; i < RuleArchiveCodec.MAX_APPS; i++) {
            String pkg = "com.sample" + i;
            List<Row> rows = new ArrayList<>();
            for (int j = 0; j < RuleArchiveCodec.MAX_RULES / RuleArchiveCodec.MAX_APPS; j++)
                rows.add(row(pkg, j, j % 2 == 0, null));
            apps.add(new App(pkg, true, rows));
        }
        RuleArchive archive = new RuleArchive(apps, false, List.of());
        assertEquals(archive, read(write(archive)));
        apps.add(new App("test.extra", false, List.of(row("test.extra", 1, true, null))));
        assertThrows(IOException.class, () -> write(new RuleArchive(apps, false, List.of())));
    }

    @Test public void writerRequiresCompleteValidSnapshots() {
        Row first = row("com.first", 1, true, null);
        var app = new App("com.first", true, List.of(first, new Row(first.rule(), false, null)));
        assertThrows(IOException.class, () -> write(new RuleArchive(List.of(app), false, List.of())));
        assertThrows(IOException.class, () -> write(new RuleArchive(List.of(), false, List.of())));
    }
}
