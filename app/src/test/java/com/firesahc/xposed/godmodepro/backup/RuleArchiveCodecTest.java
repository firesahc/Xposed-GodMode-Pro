package com.firesahc.xposed.godmodepro.backup;

import com.firesahc.xposed.godmodepro.rule.Rule;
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
                java.util.List.of(
                        new Rule.ElementConditions(new Rule.ElementSelector("Label", null,
                                new Rule.TextCondition(Rule.Mode.EXACT, "版本更新 " + index), null, null, null), null),
                        new Rule.ElementConditions(new Rule.ElementSelector("Button", null,
                                new Rule.TextCondition(Rule.Mode.EXACT, "OK"), null, null, null), null)));
        return new Row(new WindowRule(new UUID(0, index).toString(), pkg, window), enabled, preview);
    }

    private static RuleArchive archive(Picture picture) {
        return new RuleArchive(List.of(
                new App("com.first", List.of(row("com.first", 2, false, picture),
                        row("com.first", 1, true, null))),
                new App("com.next", List.of(row("com.next", 2, true, null)))), List.of());
    }

    private Picture picture() throws IOException {
        File file = temp.newFile();
        Files.write(file.toPath(), Base64.getDecoder().decode("UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA"));
        return new Picture(file, PreviewRegion.WINDOW);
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
        // Hand-written V1 catalog and schema 8 payloads, independent of both production writers.
        String modify = "CAMAJDAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMQALY29tLmZpeHR1cmUACEFD"
                + "VElWSVRZABFjb20uZml4dHVyZS8uTWFpbgAAAAEACUltYWdlVmlldwEAE2NvbS5maXh0dXJlOmlk"
                + "L2ljb24AAAAAAAAHRUxFTUVOVAAAAAAAAQBgaVZCT1J3MEtHZ29BQUFBTlNVaEVVZ0FBQUFFQUFB"
                + "QUJDQVlBQUFBZkZjU0pBQUFBRFVsRVFWUjRuR05nWUdCZ0FBQUFCUUFCcGZaRlFBQUFBQUJKUlU1"
                + "RXJrSmdnZz09";
        String dismiss = "CAEAJDAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMgALY29tLmZpeHR1cmUABkRJ"
                + "QUxPRwARY29tLmZpeHR1cmUvLk1haW4AAgEABkJ1dHRvbgABAAVFWEFDVAACT0sAAAAAAQAFTGFi"
                + "ZWwAAQAFRVhBQ1QAEFVwZGF0ZSBhdmFpbGFibGUAAAAA";
        String manifest = """
                {"format":"godmode-pro-rules","version":1,"schema":8,"includesPreviews":false,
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
                new WindowSelector(Kind.ACTIVITY, host, null, java.util.List.of()), null,
                new ElementSelector("ImageView", "com.fixture:id/icon", null, null, null, null), Target.ELEMENT)
                .withOperation(new Modify(null, null, null, null, null, png));
        var dialog = new WindowRule(new UUID(0, 2).toString(), pkg, new WindowSelector(Kind.DIALOG, host,
                null, java.util.List.of(
                        new Rule.ElementConditions(new Rule.ElementSelector("Label", null,
                                new Rule.TextCondition(Rule.Mode.EXACT, "Update available"), null, null, null), null),
                        new Rule.ElementConditions(new Rule.ElementSelector("Button", null,
                                new Rule.TextCondition(Rule.Mode.EXACT, "OK"), null, null, null), null))));
        var expected = new RuleArchive(List.of(new App(pkg, List.of(
                new Row(icon, true, null), new Row(dialog, false, null)))), List.of());
        assertEquals(new RuleArchive(expected.apps(), List.of(), true), imported);
        Map<String, byte[]> exported = contents(imported);
        assertEquals(Set.of("manifest.json", "rules/0001.json"), exported.keySet());
        JSONObject header = new JSONObject(new String(exported.get("manifest.json"), UTF_8));
        assertEquals(2, header.getInt("version"));
        assertEquals(8, header.getInt("schema"));
        assertFalse(header.has("includesPreviews"));
        var descriptor = header.getJSONArray("apps").getJSONObject(0);
        assertEquals(1, descriptor.length());
        assertTrue(descriptor.has("packageName"));
        var rows = new JSONObject(new String(exported.get("rules/0001.json"), UTF_8)).getJSONArray("rows");
        assertEquals(modify, rows.getJSONObject(0).getString("rule"));
        assertEquals(dismiss, rows.getJSONObject(1).getString("rule"));
        assertEquals(expected, read(repack(exported)));
    }

    @Test public void roundTripOrderEnabledAndPreview() throws Exception {
        assertEquals(archive(null), read(write(archive(null))));
        Picture original = picture();
        RuleArchive source = archive(original);
        File dir = temp.newFolder();
        RuleArchive saved = RuleArchiveCodec.read(write(source), dir);
        assertTrue(saved.warnings().isEmpty());
        assertFalse(saved.legacy());
        assertFalse(saved.apps().get(0).rows().get(0).enabled());
        assertEquals(source.apps().get(0).rows().get(1), saved.apps().get(0).rows().get(1));
        assertEquals(source.apps().get(1), saved.apps().get(1));
        Picture restored = saved.apps().get(0).rows().get(0).picture();
        assertEquals(dir, restored.file().getParentFile());
        assertEquals(original.region(), restored.region());
        assertArrayEquals(Files.readAllBytes(original.file().toPath()), Files.readAllBytes(restored.file().toPath()));
        assertNotNull(read(write(saved)).apps().get(0).rows().get(0).picture());
    }

    private static void makeV1(Map<String, byte[]> entries) {
        String manifest = """
                {"format":"godmode-pro-rules","version":1,"schema":8,"includesPreviews":true,
                "apps":[{"packageName":"com.first","full":true,"ruleCount":2},
                        {"packageName":"com.next","full":false,"ruleCount":1}]}
                """;
        entries.put("manifest.json", manifest.getBytes(UTF_8));
    }

    @Test public void declaredPreviewCannotDisappearOrChangeKindInEitherVersion() throws Exception {
        for (boolean legacy : List.of(false, true)) {
            Map<String, byte[]> entries = contents(archive(picture()));
            if (legacy) makeV1(entries);
            RuleArchive restored = read(repack(entries));
            assertEquals(legacy, restored.legacy());
            assertNotNull(restored.apps().get(0).rows().get(0).picture());

            String key = "rules/0001.json";
            JSONObject app = new JSONObject(new String(entries.get(key), UTF_8));
            var preview = app.getJSONArray("rows").getJSONObject(0).getJSONObject("preview");
            preview.put("right", -1);
            var damaged = new HashMap<>(entries);
            damaged.put(key, app.toString().getBytes(UTF_8));
            assertThrows(RuleArchiveCodec.InvalidPreview.class, () -> read(repack(damaged)));
            preview.put("right", 1).put("kind", "CONTEXT");
            damaged.put(key, app.toString().getBytes(UTF_8));
            assertThrows(RuleArchiveCodec.InvalidPreview.class, () -> read(repack(damaged)));

            String name = entries.keySet().stream().filter(n -> n.endsWith(".webp")).findFirst().orElseThrow();
            var bytes = entries.remove(name);
            assertThrows(RuleArchiveCodec.InvalidPreview.class, () -> read(repack(entries)));
            for (byte[] invalid : List.of(new byte[0], new byte[48], Arrays.copyOf(bytes, bytes.length - 1))) {
                entries.put(name, invalid);
                assertThrows(RuleArchiveCodec.InvalidPreview.class, () -> read(repack(entries)));
            }
        }
    }

    @Test public void writerNeverDropsUnreadableImages() throws Exception {
        Picture preview = picture();
        Files.write(preview.file().toPath(), new byte[0]);
        assertThrows(RuleArchiveCodec.InvalidPreview.class, () -> write(archive(preview)));
        Files.delete(preview.file().toPath());
        assertThrows(RuleArchiveCodec.InvalidPreview.class, () -> write(archive(preview)));
    }

    @Test public void contextCropAndTargetFallbackRemainDistinct() throws Exception {
        String pkg = "com.first";
        var element = new ElementRule(new UUID(0, 3).toString(), pkg,
                new WindowSelector(Kind.ACTIVITY, pkg + "/.Main", null, java.util.List.of()), null,
                new ElementSelector("ImageView", pkg + ":id/icon", null, null, null, null), Target.ELEMENT);
        var file = picture().file();
        for (var region : List.of(PreviewRegion.TARGET, new PreviewRegion(PreviewRegion.Kind.CONTEXT, .2f, 0, .75f, 1))) {
            var row = new Row(element, false, new Picture(file, region));
            var archive = new RuleArchive(List.of(new App(pkg, List.of(row))), List.of());
            var restored = read(write(archive)).apps().get(0).rows().get(0);
            assertEquals(region, restored.picture().region());
            assertEquals(element, restored.rule());
            assertFalse(restored.enabled());
        }
    }

    @Test public void legacyFlagsAreValidatedOnlyOnV1AndNeverAffectV2() throws Exception {
        var entries = contents(archive(picture()));
        String key = "manifest.json";
        String header = new String(entries.get(key), UTF_8);
        for (String field : List.of("full", "ruleCount")) {
            var invalid = new JSONObject(header);
            invalid.getJSONArray("apps").getJSONObject(0).put(field, true);
            entries.put(key, invalid.toString().getBytes(UTF_8));
            assertThrows(IOException.class, () -> read(repack(entries)));
        }
        makeV1(entries);
        var legacy = new JSONObject(new String(entries.get(key), UTF_8));
        legacy.put("includesPreviews", false);
        entries.put(key, legacy.toString().getBytes(UTF_8));
        assertThrows(RuleArchiveCodec.InvalidPreview.class, () -> read(repack(entries)));
        legacy.getJSONArray("apps").getJSONObject(0).put("full", "true");
        entries.put(key, legacy.toString().getBytes(UTF_8));
        assertThrows(IOException.class, () -> read(repack(entries)));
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
        entries.put(key, new JSONObject(original).put("version", 3).toString().getBytes(UTF_8));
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

    @Test public void v1CountIsCheckedButV2OnlyCarriesActualRows() throws Exception {
        Map<String, byte[]> entries = contents(archive(null));
        String key = "rules/0001.json";
        JSONObject changed = new JSONObject(new String(entries.get(key), UTF_8));
        changed.getJSONArray("rows").remove(1);
        entries.put(key, changed.toString().getBytes(UTF_8));
        assertEquals(1, read(repack(entries)).apps().get(0).rows().size());
        makeV1(entries);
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
            apps.add(new App(pkg, rows));
        }
        RuleArchive archive = new RuleArchive(apps, List.of());
        assertEquals(archive, read(write(archive)));
        apps.add(new App("test.extra", List.of(row("test.extra", 1, true, null))));
        assertThrows(IOException.class, () -> write(new RuleArchive(apps, List.of())));
    }

    @Test public void writerRequiresCompleteValidSnapshots() {
        Row first = row("com.first", 1, true, null);
        var app = new App("com.first", List.of(first, new Row(first.rule(), false, null)));
        assertThrows(IOException.class, () -> write(new RuleArchive(List.of(app), List.of())));
        assertThrows(IOException.class, () -> write(new RuleArchive(List.of(), List.of())));
    }
}
