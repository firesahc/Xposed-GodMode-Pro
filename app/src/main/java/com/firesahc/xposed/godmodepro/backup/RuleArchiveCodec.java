package com.firesahc.xposed.godmodepro.backup;

import com.firesahc.xposed.godmodepro.backup.RuleArchive.App;
import com.firesahc.xposed.godmodepro.backup.RuleArchive.Picture;
import com.firesahc.xposed.godmodepro.backup.RuleArchive.Row;
import com.firesahc.xposed.godmodepro.preview.PreviewRegion;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;

/** The archive version is independent of the rule schema and the Binder protocol. */
public final class RuleArchiveCodec {
    public static final int MAX_ZIP_BYTES = 128 * 1024 * 1024;
    public static final int MAX_APPS = 512;
    public static final int MAX_RULES = 4096;
    public static final int MAX_PREVIEW_BYTES = 512 * 1024;
    private static final int MAX_ENTRIES = 5000;
    private static final int MANIFEST_BYTES = 1024 * 1024;
    private static final int APP_BYTES = 256 * 1024;
    private static final String MANIFEST = "manifest.json";
    private static final String FORMAT = "godmode-pro-rules";
    private static final int VERSION = 2;

    public static final class Unsupported extends IOException {
        private Unsupported() { super("Unsupported archive format or schema"); }
    }

    public static final class InvalidPreview extends IOException {
        public InvalidPreview() { super("Missing or invalid rule preview"); }
        private InvalidPreview(Exception cause) { super("Cannot read rule preview", cause); }
    }

    private RuleArchiveCodec() {}

    private static String index(int i) { return String.format(Locale.ROOT, "%04d", i + 1); }
    private static String rules(int i) { return "rules/" + index(i) + ".json"; }
    private static String pictures(int i) { return "previews/" + index(i) + "/"; }

    private static void check(boolean ok) throws IOException {
        if (!ok) throw new IOException("Invalid or oversized rule archive");
    }

    private static void checkPackage(Set<String> seen, String pkg) throws IOException {
        check(pkg.length() <= 255 && pkg.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")
                && seen.add(pkg));
    }

    public static void write(File zip, RuleArchive archive) throws IOException {
        List<App> apps = archive.apps();
        check(!apps.isEmpty() && apps.size() <= MAX_APPS);
        Set<String> seen = new HashSet<>();
        int count = 0;
        try (var out = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(zip)))) {
            JSONArray catalog = new JSONArray();
            int remaining = MAX_ZIP_BYTES;
            for (int i = 0; i < apps.size(); i++) {
                App app = apps.get(i);
                checkPackage(seen, app.packageName());
                count += app.rows().size();
                check(!app.rows().isEmpty() && count <= MAX_RULES);
                catalog.put(new JSONObject().put("packageName", app.packageName()));
                List<String> encoded = new ArrayList<>();
                JSONArray rows = new JSONArray();
                for (Row row : app.rows()) {
                    String code = RuleCodec.encode(row.rule());
                    encoded.add(code);
                    JSONObject object = new JSONObject().put("rule", code).put("enabled", row.enabled());
                    Picture p = row.picture();
                    if (p != null) {
                        checkPreview(row.rule(), p);
                        PreviewRegion r = p.region();
                        object.put("preview", new JSONObject().put("kind", r.kind().name())
                                .put("left", r.left()).put("top", r.top())
                                .put("right", r.right()).put("bottom", r.bottom()));
                        long bytes = p.file().length();
                        check(bytes > 0 && bytes <= MAX_PREVIEW_BYTES && bytes <= remaining);
                        remaining -= (int) bytes;
                        out.putNextEntry(new ZipEntry(pictures(i) + row.rule().id() + ".webp"));
                        try (var in = new FileInputStream(p.file())) { copy(in, out, bytes); }
                        out.closeEntry();
                    }
                    rows.put(object);
                }
                ActiveRules.decodeSnapshot(app.packageName(), encoded);
                remaining -= json(out, rules(i), new JSONObject().put("rows", rows), Math.min(APP_BYTES, remaining));
            }
            json(out, MANIFEST, new JSONObject().put("format", FORMAT).put("version", VERSION)
                    .put("schema", RuleCodec.SCHEMA).put("apps", catalog), Math.min(MANIFEST_BYTES, remaining));
        } catch (JSONException | IllegalArgumentException e) {
            throw new IOException("Invalid rule export", e);
        }
        check(zip.length() <= MAX_ZIP_BYTES);
    }

    private static int json(ZipOutputStream out, String name, JSONObject value, int limit) throws IOException {
        byte[] bytes = value.toString().getBytes(StandardCharsets.UTF_8);
        check(bytes.length <= limit);
        out.putNextEntry(new ZipEntry(name));
        out.write(bytes);
        out.closeEntry();
        return bytes.length;
    }

    public static RuleArchive read(File zip, File freshDir) throws IOException {
        check(zip.length() > 0 && zip.length() <= MAX_ZIP_BYTES);
        Files.createDirectories(freshDir.toPath());
        String[] children = freshDir.list();
        check(children != null && children.length == 0);
        try (ZipFile file = new ZipFile(zip)) {
            Set<String> names = entries(file);
            check(names.remove(MANIFEST));
            JSONObject manifest = json(file, MANIFEST);
            boolean legacy = Integer.valueOf(1).equals(manifest.opt("version"));
            if (!FORMAT.equals(manifest.opt("format")) || (!legacy && !Integer.valueOf(VERSION).equals(manifest.opt("version")))
                    || !Integer.valueOf(RuleCodec.SCHEMA).equals(manifest.opt("schema"))) throw new Unsupported();
            if (!legacy) check(!manifest.has("includesPreviews"));
            boolean previews = !legacy || (Boolean) manifest.get("includesPreviews");
            JSONArray catalog = manifest.getJSONArray("apps");
            check(catalog.length() > 0 && catalog.length() <= MAX_APPS);
            Set<String> seen = new HashSet<>();
            List<App> apps = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            int count = 0;
            for (int i = 0; i < catalog.length(); i++) {
                JSONObject descriptor = catalog.getJSONObject(i);
                String pkg = (String) descriptor.get("packageName");
                checkPackage(seen, pkg);
                int expected = 0;
                if (legacy) {
                    check(descriptor.get("full") instanceof Boolean);
                    expected = (Integer) descriptor.get("ruleCount");
                    check(expected > 0 && expected <= MAX_RULES - count);
                    count += expected;
                } else check(!descriptor.has("full") && !descriptor.has("ruleCount"));
                check(names.remove(rules(i)));
                String prefix = pictures(i);
                try {
                    JSONArray rows = json(file, rules(i)).getJSONArray("rows");
                    if (legacy) check(rows.length() == expected);
                    else {
                        check(rows.length() > 0 && rows.length() <= MAX_RULES - count);
                        count += rows.length();
                    }
                    List<String> encoded = new ArrayList<>();
                    for (int j = 0; j < rows.length(); j++) {
                        JSONObject row = rows.getJSONObject(j);
                        encoded.add((String) row.get("rule"));
                        if (!(row.get("enabled") instanceof Boolean)) throw new IllegalArgumentException();
                    }
                    List<Rule> decoded = ActiveRules.decodeSnapshot(pkg, encoded);
                    List<Row> result = new ArrayList<>();
                    for (int j = 0; j < rows.length(); j++) {
                        JSONObject row = rows.getJSONObject(j);
                        Rule rule = decoded.get(j);
                        Picture picture = null;
                        if (row.has("preview")) {
                            String name = prefix + rule.id() + ".webp";
                            if (!previews || !names.remove(name)) throw new InvalidPreview();
                            picture = picture(file, name, row, freshDir, rule);
                        }
                        result.add(new Row(rule, (Boolean) row.get("enabled"), picture));
                    }
                    apps.add(new App(pkg, result));
                } catch (JSONException | ClassCastException | IllegalArgumentException invalid) {
                    warnings.add("INVALID_APP:" + pkg);
                    if (previews) names.removeIf(name -> name.startsWith(prefix));
                }
            }
            check(names.isEmpty() && !apps.isEmpty());
            return new RuleArchive(apps, warnings, legacy);
        } catch (JSONException | IllegalArgumentException | ClassCastException invalid) {
            throw new IOException("Invalid rule archive", invalid);
        }
    }

    private static Set<String> entries(ZipFile file) throws IOException {
        check(file.size() <= MAX_ENTRIES);
        Set<String> names = new HashSet<>();
        long remaining = MAX_ZIP_BYTES;
        var entries = file.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String name = entry.getName();
            check(names.add(name));
            int limit;
            if (MANIFEST.equals(name)) limit = MANIFEST_BYTES;
            else if (name.matches("rules/[0-9]{4}\\.json")) limit = APP_BYTES;
            else {
                check(name.matches("previews/[0-9]{4}/[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.webp"));
                limit = MAX_PREVIEW_BYTES;
            }
            check(entry.getSize() >= 0 && entry.getSize() <= limit && entry.getSize() <= remaining);
            remaining -= entry.getSize();
        }
        return names;
    }

    private static Picture picture(ZipFile file, String name, JSONObject row, File dir, Rule rule) throws IOException {
        ZipEntry entry = file.getEntry(name);
        if (entry == null || entry.getSize() == 0) throw new InvalidPreview();
        try {
            JSONObject p = row.getJSONObject("preview");
            PreviewRegion region = new PreviewRegion(PreviewRegion.Kind.valueOf((String) p.get("kind")),
                    number(p, "left"), number(p, "top"), number(p, "right"), number(p, "bottom"));
            File target = File.createTempFile("preview-", ".webp", dir);
            try (var out = new FileOutputStream(target)) { extract(file, entry, out); }
            Picture result = new Picture(target, region);
            checkPreview(rule, result);
            return result;
        } catch (JSONException | ClassCastException | IllegalArgumentException | ZipException invalid) {
            throw new InvalidPreview(invalid);
        }
    }

    // Pixel decoding is performed by the manager. Reject mismatched or truncated containers here.
    private static void checkPreview(Rule rule, Picture picture) throws IOException {
        var region = picture.region();
        if (region == null || (region.kind() != PreviewRegion.Kind.TARGET
                && (region.kind() == PreviewRegion.Kind.WINDOW) != rule.closesWindow())) throw new InvalidPreview();
        File file = picture.file();
        if (file == null || !file.isFile() || file.length() <= 12 || file.length() > MAX_PREVIEW_BYTES)
            throw new InvalidPreview();
        try (var input = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (input.readInt() != 0x52494646 || Integer.reverseBytes(input.readInt()) != file.length() - 8
                    || input.readInt() != 0x57454250) throw new InvalidPreview();
        }
    }

    private static float number(JSONObject object, String key) throws JSONException {
        return ((Number) object.get(key)).floatValue();
    }

    private static JSONObject json(ZipFile file, String name) throws IOException, JSONException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        extract(file, file.getEntry(name), out);
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString();
        // No field in this format needs escapes or non-ASCII input. Bound nesting before recursive JSON parsing.
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') quoted = !quoted;
            if (c == '\\' || c == '\'' || c == '/' || c == '#' || c == 0) throw new JSONException("Unexpected character");
            if (!quoted && (c == '[' || c == '{') && ++depth > 5) throw new JSONException("Too deep");
            if (!quoted && (c == ']' || c == '}') && --depth < 0) throw new JSONException("Unbalanced");
        }
        JSONTokener input = new JSONTokener(text);
        JSONObject object = new JSONObject(input);
        if (input.nextClean() != 0) throw new JSONException("Trailing data");
        return object;
    }

    private static void extract(ZipFile file, ZipEntry entry, OutputStream out) throws IOException {
        try (InputStream in = file.getInputStream(entry)) {
            if (copy(in, out, entry.getSize()) != entry.getCrc()) throw new ZipException("CRC mismatch");
        }
    }

    private static long copy(InputStream in, OutputStream out, long remaining) throws IOException {
        CRC32 crc = new CRC32();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            remaining -= n;
            check(remaining >= 0);
            out.write(buffer, 0, n);
            crc.update(buffer, 0, n);
        }
        if (remaining != 0) throw new ZipException("Incomplete entry");
        return crc.getValue();
    }
}
