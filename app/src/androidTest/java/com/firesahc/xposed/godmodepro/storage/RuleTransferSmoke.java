package com.firesahc.xposed.godmodepro.storage;

import android.content.Context;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.graphics.Bitmap;

import com.firesahc.xposed.godmodepro.backup.RuleArchive;
import com.firesahc.xposed.godmodepro.backup.RuleArchiveCodec;
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner;
import com.firesahc.xposed.godmodepro.preview.PreviewRegion;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.storage.RuleManager.Entry;
import com.firesahc.xposed.godmodepro.storage.RuleStorageService.Request;
import com.firesahc.xposed.godmodepro.storage.RuleStorageService.Store;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** A disposable database, never the manager's singleton or its rule files. */
public final class RuleTransferSmoke {
    private static final String A = "test.transfer.alpha";
    private static final String B = "test.transfer.beta";

    public static void verify(Context context) throws Exception {
        String name = "transfer-smoke-" + UUID.randomUUID() + ".db";
        Rule existing = rule("test.transfer.legacy", id(), "Existing dialog");
        try {
            createVersionOne(context, name, existing);
            try (Store store = new Store(context, name)) {
                check(store.list().equals(List.of(new Entry(existing, false))), "upgrade lost rule or state");
                check(store.pending().isEmpty(), "upgrade queued an import");
                verifyImport(store, existing);
            }
            try (Store reopened = new Store(context, name)) {
                check(reopened.pending().size() == 2, "refresh lost on restart");
                for (var job : reopened.pending()) reopened.acknowledge(job);
                check(reopened.pending().isEmpty(), "refresh acknowledgement ignored");
            }
        } finally {
            context.deleteDatabase(name);
        }
        isolated(context, RuleTransferSmoke::verifyUndoReplay);
        isolated(context, RuleTransferSmoke::verifyPendingUnion);
        isolated(context, RuleTransferSmoke::verifyBatch);
        isolated(context, RuleTransferSmoke::verifyExportSnapshot);
        isolated(context, store -> verifyPictures(context, store));
        isolated(context, store -> verifyCaptureRace(context, store, true));
        isolated(context, store -> verifyCaptureRace(context, store, false));
    }

    private interface Scenario { void run(Store store) throws Exception; }

    private static void isolated(Context context, Scenario scenario) throws Exception {
        String name = "transfer-smoke-" + id() + ".db";
        try (Store store = new Store(context, name)) {
            scenario.run(store);
        } finally {
            context.deleteDatabase(name);
        }
    }

    private static void createVersionOne(Context context, String name, Rule existing) {
        try (SQLiteDatabase db = context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)) {
            db.execSQL("CREATE TABLE snapshots (app TEXT PRIMARY KEY NOT NULL, payload TEXT NOT NULL)");
            db.execSQL("CREATE TABLE receipts (request TEXT PRIMARY KEY NOT NULL, fingerprint BLOB NOT NULL)");
            db.execSQL("CREATE TABLE overrides (app TEXT NOT NULL, id TEXT NOT NULL, " +
                    "enabled INTEGER NOT NULL CHECK(enabled IN (0,1)), PRIMARY KEY(app,id))");
            db.execSQL("CREATE TABLE previews (app TEXT NOT NULL, id TEXT NOT NULL, " +
                    "webp BLOB NOT NULL CHECK(length(webp) BETWEEN 1 AND 524288), kind TEXT NOT NULL, " +
                    "x0 REAL NOT NULL, y0 REAL NOT NULL, x1 REAL NOT NULL, y1 REAL NOT NULL, PRIMARY KEY(app,id))");
            db.execSQL("INSERT INTO snapshots VALUES (?,?)", new Object[]{existing.packageName(), RuleCodec.encode(existing)});
            db.execSQL("INSERT INTO overrides VALUES (?,?,0)", new Object[]{existing.packageName(), existing.id()});
            db.setVersion(1);
        }
    }

    private static void verifyImport(Store store, Rule existing) throws Exception {
        Rule a = rule(A, id(), "Imported dialog");
        Rule b = rule(B, id(), "Disabled dialog");
        RuleArchive archive = new RuleArchive(List.of(app(a, true), app(b, false)), List.of());
        List<Entry> baseline = store.list();
        Set<String> selected = Set.of(A + "/" + a.id(), B + "/" + b.id());
        var plan = RuleImportPlanner.plan(baseline, archive, selected, true);
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("CREATE TRIGGER reject_second BEFORE INSERT ON pending_refresh " +
                "WHEN EXISTS (SELECT 1 FROM pending_refresh) BEGIN SELECT RAISE(ABORT,'second package'); END");
        try {
            store.importRules(plan);
            throw new AssertionError("injected failure ignored");
        } catch (SQLiteException expected) {
            check(expected.getMessage().contains("second package"), "unexpected SQL failure");
        } finally {
            db.execSQL("DROP TRIGGER reject_second");
        }
        check(store.list().equals(baseline) && store.pending().isEmpty(), "partial import after failure");
        check(DatabaseUtils.queryNumEntries(db, "overrides") == 1
                && DatabaseUtils.queryNumEntries(db, "capture_tokens") == 0, "orphan metadata after rollback");

        Rule old = rule(A, a.id(), "Concurrent edit");
        Request save = new Request(A, id(), RuleCodec.encode(old), null);
        store.transact(save);
        check(DatabaseUtils.queryNumEntries(db, "capture_tokens") == 1, "missing editor capture token");
        try {
            store.importRules(plan);
            throw new AssertionError("stale plan committed");
        } catch (RuleImportPlanner.Stale expected) {
            check(store.list().contains(new Entry(old, true)) && store.pending().isEmpty(), "stale plan mutated data");
        }
        store.importRules(RuleImportPlanner.plan(store.list(), archive, selected, true));
        List<Entry> imported = List.of(new Entry(a, true), new Entry(b, false), new Entry(existing, false));
        check(store.list().equals(imported), "replace or scope mismatch");
        check(store.pending().size() == 2, "missing package refresh");
        for (var job : store.pending()) {
            check(job.ids().equals(List.of(job.app().equals(A) ? a.id() : b.id())), "wrong affected IDs");
        }
        check(List.of(RuleCodec.encode(a)).equals(store.transact(save).getStringArrayList("rules")),
                "replayed save did not return current snapshot");
        check(store.transact(new Request(B, null, null, null)).getStringArrayList("rules").isEmpty(),
                "disabled rule published");
        try {
            store.transact(new Request(A, id(), null, old.id()));
            throw new AssertionError("old undo removed imported rule");
        } catch (IllegalStateException expected) {
            check(store.list().equals(imported), "undo changed imported data");
        }

        // Restoring the original definition must not restore its old capture permission.
        var previous = store.pending().stream().filter(job -> job.app().equals(A)).findFirst().orElseThrow();
        RuleArchive restore = new RuleArchive(List.of(app(old, true)), List.of());
        store.importRules(RuleImportPlanner.plan(store.list(), restore, Set.of(A + "/" + old.id()), true));
        store.acknowledge(previous);
        check(store.pending().stream().anyMatch(job -> job.app().equals(A) && !job.token().equals(previous.token())),
                "old acknowledgement dropped newer refresh");
        check(store.list().contains(new Entry(old, true)), "definition not restored");
        check(!store.attachPreview(old, webp(0xff000000), PreviewRegion.WINDOW, save.id()),
                "late preview attached to restored rule");
    }

    private static void verifyUndoReplay(Store store) throws Exception {
        Rule old = rule(A, id(), "Editor save");
        store.transact(new Request(A, id(), RuleCodec.encode(old), null));
        Request undo = new Request(A, id(), null, old.id());
        store.transact(undo);
        check(store.list().isEmpty(), "first undo failed");
        Rule restored = rule(A, old.id(), "Restored after undo");
        store.importRules(plan(store, false, row(restored, null)));
        var replay = store.transact(undo);
        check(old.id().equals(replay.getString("affected"))
                        && List.of(RuleCodec.encode(restored)).equals(replay.getStringArrayList("rules")),
                "undo replay lost its receipt or returned a stale snapshot");
        try {
            store.transact(new Request(A, id(), null, old.id()));
            throw new AssertionError("new undo accepted for restored rule");
        } catch (IllegalStateException expected) {
            check(store.list().equals(List.of(new Entry(restored, true))), "restored rule removed");
        }
    }

    private static void verifyPendingUnion(Store store) throws Exception {
        Rule a = rule(A, id(), "Offline first");
        Rule b = rule(A, id(), "Offline second");
        store.importRules(plan(store, false, row(a, null)));
        var previous = store.pending().get(0);
        store.importRules(plan(store, false, row(b, null)));
        store.acknowledge(previous);
        var jobs = store.pending();
        check(jobs.size() == 1 && !previous.token().equals(jobs.get(0).token())
                        && jobs.get(0).ids().size() == 2 && jobs.get(0).ids().containsAll(List.of(a.id(), b.id())),
                "late acknowledgement lost earlier offline changes");
        store.acknowledge(jobs.get(0));
        check(store.pending().isEmpty(), "current acknowledgement left older changes");
    }

    private static void verifyBatch(Store store) {
        Rule first = rule(A, id(), "First");
        Rule second = rule(A, id(), "Second");
        Rule other = rule(B, first.id(), "Unrelated");
        Request save = new Request(A, id(), RuleCodec.encode(first), null);
        store.transact(save);
        check(store.attachPreview(first, webp(0xff0000ff), PreviewRegion.WINDOW, save.id()), "fixture preview");
        store.transact(new Request(A, id(), RuleCodec.encode(second), null));
        List<Entry> album = store.list();
        store.transact(new Request(B, id(), RuleCodec.encode(other), null));
        List<Entry> before = store.list();
        SQLiteDatabase db = store.getWritableDatabase();

        // Failure after modifying multiple rules must also roll back pictures, capture tokens and refreshes.
        db.execSQL("CREATE TRIGGER reject_batch BEFORE INSERT ON pending_refresh " +
                "BEGIN SELECT RAISE(ABORT,'batch refresh'); END");
        try {
            store.change(album, null, true);
            throw new AssertionError("batch failure ignored");
        } catch (SQLiteException expected) {
            check(expected.getMessage().contains("batch refresh"), "unexpected batch failure");
        } finally {
            db.execSQL("DROP TRIGGER reject_batch");
        }
        check(before.equals(store.list()) && store.pending().isEmpty(), "partial batch after rollback");
        check(DatabaseUtils.queryNumEntries(db, "capture_tokens") == 2, "batch rollback lost capture");

        check(store.change(album, false, true) == 2, "wrong disable count");
        check(store.list().equals(List.of(new Entry(first, false, true), new Entry(second, false),
                new Entry(other, true))), "disable changed unrelated rule, image or order");
        var disabled = store.pending();
        check(disabled.size() == 1 && A.equals(disabled.get(0).app())
                && new HashSet<>(disabled.get(0).ids()).equals(Set.of(first.id(), second.id())), "wrong batch refresh");
        store.acknowledge(disabled.get(0));

        var off = List.of(new Entry(first, false, true), new Entry(second, false));
        check(store.change(off, false, true) == 0 && store.pending().isEmpty(), "no-op queued a refresh");
        try {
            store.change(List.of(off.get(0), new Entry(other, true)), null, false);
            throw new AssertionError("cross-package change accepted");
        } catch (IllegalArgumentException expected) {
            check(store.list().size() == 3 && store.pending().isEmpty(), "cross-package deletion changed data");
        }
        check(store.change(List.of(off.get(1)), true, false) == 1, "wrong enable count");
        var current = store.list();
        try {
            store.change(off, null, false);
            throw new AssertionError("stale partial selection accepted");
        } catch (RuleImportPlanner.Stale expected) {
            check(current.equals(store.list()), "stale selection removed valid sibling");
        }
        Rule added = rule(A, id(), "New after select all");
        store.transact(new Request(A, id(), RuleCodec.encode(added), null));
        try {
            store.change(current.subList(0, 2), null, true);
            throw new AssertionError("stale select all accepted");
        } catch (RuleImportPlanner.Stale expected) {
            check(store.list().size() == 4, "changed album partially deleted");
        }
        check(store.change(current.subList(0, 2), null, false) == 2, "wrong partial delete count");
        check(store.list().equals(List.of(new Entry(added, true), new Entry(other, true))),
                "partial delete affected new or unrelated rule");
        check(DatabaseUtils.queryNumEntries(db, "previews") == 0, "deleted rule leaked preview");
        store.change(List.of(new Entry(added, true)), null, true);
        check(store.list().equals(List.of(new Entry(other, true))), "delete all crossed package boundary");
    }

    private static void verifyExportSnapshot(Store store) throws Exception {
        Rule a = rule(A, id(), "First");
        Rule b = rule(A, id(), "Second");
        Rule ignored = rule(A, id(), "Not selected");
        Rule c = rule(B, a.id(), "Same UUID in another package");
        var save = new Request(A, id(), RuleCodec.encode(a), null);
        store.transact(save);
        for (Rule rule : List.of(b, ignored, c))
            store.transact(new Request(rule.packageName(), id(), RuleCodec.encode(rule), null));
        byte[] pixels = webp(0xffabcdef);
        var noPicture = new Entry(a, true);
        check(store.attachPreview(a, pixels, PreviewRegion.WINDOW, save.id()), "export preview fixture");
        expectStaleExport(store, noPicture);
        var enabled = new Entry(a, true, true);
        store.change(List.of(enabled), false, false);
        expectStaleExport(store, enabled);
        var disabled = new Entry(a, false, true);
        var second = new Entry(b, true);
        var other = new Entry(c, true);
        var selection = List.of(second, disabled, other);
        List<Entry> exported = new ArrayList<>();
        store.exportSnapshot(selection, (entry, image) -> {
            exported.add(entry);
            if (entry.equals(disabled)) {
                check(image != null && PreviewRegion.WINDOW.equals(image.region()) && Arrays.equals(pixels, image.webp()),
                        "export lost preview or region");
            } else check(image == null, "preview crossed package or UUID");
        });
        check(exported.equals(List.of(disabled, second, other)), "export changed scope, states or album order");
        try {
            store.exportSnapshot(selection, (entry, image) -> { throw new IOException("sink failure"); });
            throw new AssertionError("export sink failure ignored");
        } catch (IOException expected) {
            check("sink failure".equals(expected.getMessage()) && !store.getReadableDatabase().inTransaction(),
                    "failed export retained transaction");
        }
        Rule changed = rule(A, b.id(), "New definition");
        store.importRules(plan(store, true, row(changed, null)));
        expectStaleExport(store, second);
        store.change(List.of(disabled), null, false);
        expectStaleExport(store, disabled);
    }

    private static void expectStaleExport(Store store, Entry old) throws IOException {
        try {
            store.exportSnapshot(List.of(old), (entry, image) -> {
                throw new AssertionError("stale export delivered a mismatched row");
            });
            throw new AssertionError("stale export accepted");
        } catch (RuleImportPlanner.Stale expected) {
            check(!store.getReadableDatabase().inTransaction(), "stale export retained transaction");
        }
    }

    private static void verifyPictures(Context context, Store store) throws Exception {
        Rule a = rule(A, id(), "First dialog");
        Rule b = rule(A, id(), "Second dialog");
        File file = File.createTempFile("import-preview-", ".webp", context.getCacheDir());
        try {
            byte[] first = webp(0xff0000ff);
            Files.write(file.toPath(), first);
            // Exercise the Android platform JSON implementation, not just the host JVM dependency.
            File zip = File.createTempFile("archive-", ".zip", context.getCacheDir());
            File dir = Files.createTempDirectory(context.getCacheDir().toPath(), "archive-").toFile();
            try {
                var app = new RuleArchive.App(A, List.of(row(a, file), row(b, file)));
                RuleArchiveCodec.write(zip, new RuleArchive(List.of(app), List.of()));
                var archive = RuleArchiveCodec.read(zip, dir);
                store.importRules(RuleImportPlanner.plan(store.list(), archive,
                        Set.of(A + "/" + a.id(), A + "/" + b.id()), false));
            } finally {
                Files.deleteIfExists(zip.toPath());
                File[] files = dir.listFiles();
                if (files != null) for (File image : files) Files.deleteIfExists(image.toPath());
                Files.deleteIfExists(dir.toPath());
            }
            assertImage(store, a, first);
            assertImage(store, b, first);
            var jobs = store.pending();
            check(jobs.size() == 1 && jobs.get(0).ids().size() == 2
                            && jobs.get(0).ids().containsAll(List.of(a.id(), b.id())),
                    "same-package changes did not share a refresh");
            store.acknowledge(jobs.get(0));

            byte[] second = webp(0xffff0000);
            Files.write(file.toPath(), second);
            var pictures = plan(store, true, row(a, file), row(b, null));
            check(pictures.changes() == 0 && pictures.pictures() == 0, "image-only change scheduled");
            store.importRules(pictures);
            assertImage(store, a, first);
            assertImage(store, b, first);
            check(store.pending().isEmpty(), "picture-only import refreshed runtime");

            Rule alias = rule(A, id(), "First dialog");
            var toggle = new RuleArchive.Row(alias, false, row(alias, file).picture());
            check(store.importRules(plan(store, true, toggle)) == 1, "state change did not carry image");
            check(store.list().equals(List.of(new Entry(a, false, true), new Entry(b, true, true))),
                    "state change lost local identity or sibling");
            assertImage(store, a, second);
            assertImage(store, b, first);
            var job = store.pending().get(0);
            check(job.ids().equals(List.of(a.id())), "refresh used archive identity");
            store.acknowledge(job);
            store.importRules(plan(store, true, row(a, null)));
            check(store.preview(a) == null, "state change retained stale image");
            assertImage(store, b, first);

            Rule changed = rule(A, b.id(), "Different definition");
            store.importRules(plan(store, true, row(changed, null)));
            check(store.list().equals(List.of(new Entry(a, true), new Entry(changed, true)))
                    && DatabaseUtils.queryNumEntries(store.getReadableDatabase(), "previews") == 0,
                    "overwriting a definition lost a sibling or retained a stale image");
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static void verifyCaptureRace(Context context, Store store, boolean editorFirst) throws Exception {
        Rule a = rule(A, id(), "Pending capture");
        Request save = new Request(A, id(), RuleCodec.encode(a), null);
        store.transact(save);
        byte[] editor = webp(0xff0000ff);
        byte[] imported = webp(0xffff0000);
        File file = File.createTempFile("merge-preview-", ".webp", context.getCacheDir());
        try {
            Files.write(file.toPath(), imported);
            var merge = plan(store, false, row(a, file));
            check(merge.changes() == 0 && merge.pictures() == 0, "preview should not be backfilled");
            store.importRules(merge);
            check(store.preview(a) == null && store.pending().isEmpty(), "backfill changed the database");

            var toggle = plan(store, true, new RuleArchive.Row(a, false, row(a, file).picture()));
            if (editorFirst) {
                check(store.attachPreview(a, editor, PreviewRegion.WINDOW, save.id()), "editor capture rejected");
                try {
                    store.importRules(toggle);
                    throw new AssertionError("overwrite ignored a new local preview");
                } catch (RuleImportPlanner.Stale expected) {
                    check(store.pending().isEmpty() && store.list().get(0).enabled(), "stale overwrite changed state");
                }
            } else {
                store.importRules(toggle);
                check(!store.attachPreview(a, editor, PreviewRegion.WINDOW, save.id()), "late capture replaced import");
                check(!store.list().get(0).enabled() && store.pending().size() == 1, "missing state change");
            }
            assertImage(store, a, editorFirst ? editor : imported);
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static RuleArchive.Row row(Rule rule, File image) {
        return new RuleArchive.Row(rule, true,
                image == null ? null : new RuleArchive.Picture(image, PreviewRegion.WINDOW));
    }

    private static RuleImportPlanner.Plan plan(Store store, boolean replace, RuleArchive.Row... rows) {
        var app = new RuleArchive.App(A, List.of(rows));
        var keys = new HashSet<String>();
        for (var row : rows) keys.add(A + "/" + row.rule().id());
        return RuleImportPlanner.plan(store.list(), new RuleArchive(List.of(app), List.of()),
                keys, replace);
    }

    private static void assertImage(Store store, Rule rule, byte[] expected) {
        var image = store.preview(rule);
        check(image != null && PreviewRegion.WINDOW.equals(image.region()) && Arrays.equals(image.webp(), expected),
                "wrong preview or region");
    }

    private static byte[] webp(int color) {
        Bitmap pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        try {
            pixel.eraseColor(color);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            check(pixel.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, bytes), "fixture encoding failed");
            return bytes.toByteArray();
        } finally {
            pixel.recycle();
        }
    }

    private static RuleArchive.App app(Rule rule, boolean enabled) {
        return new RuleArchive.App(rule.packageName(), List.of(new RuleArchive.Row(rule, enabled, null)));
    }

    private static Rule rule(String app, String id, String title) {
        return new Rule.WindowRule(id, app, new Rule.WindowSelector(Rule.Kind.DIALOG, app + "/.Main", null,
                List.of(
                        new Rule.ElementConditions(new Rule.ElementSelector("Label", null,
                                new Rule.TextCondition(Rule.Mode.EXACT, title), null, null, null), null),
                        new Rule.ElementConditions(new Rule.ElementSelector("Button", null,
                                new Rule.TextCondition(Rule.Mode.EXACT, "OK"), null, null, null), null))));
    }

    private static String id() { return UUID.randomUUID().toString(); }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
