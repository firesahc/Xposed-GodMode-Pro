package com.firesahc.xposed.godmodepro.storage;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes.Code;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;
import com.firesahc.xposed.godmodepro.ipc.Discovery;
import com.firesahc.xposed.godmodepro.ipc.IStorageV2;
import com.firesahc.xposed.godmodepro.preview.PreviewRegion;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Runs under this app's UID. Only the system authority can use the remote interface. */
public final class RuleStorageService extends Service {
    // UI and service share one helper for the lifetime of the manager process.
    // Concurrent first opens must not race through the same schema upgrade twice.
    private static Store shared;
    static synchronized Store store(Context context) {
        if (shared == null) shared = new Store(context.getApplicationContext());
        return shared;
    }

    private final IStorageV2.Stub binder = new IStorageV2.Stub() {
        @Override public Bundle transactRules(String appId, String requestId, String addRule,
                                               String removeId) {
            if (Binder.getCallingUid() != Process.SYSTEM_UID) {
                throw new SecurityException("Only system_server can access rule storage");
            }
            try {
                return store(RuleStorageService.this).transact(new Request(appId, requestId, addRule, removeId));
            } catch (RuleCodec.Failure failure) {
                throw new IllegalStateException(failure.reason().name(), failure);
            } catch (IllegalStateException failure) {
                throw failure;
            } catch (RuntimeException failure) {
                throw new IllegalStateException("Rule storage failed", failure);
            }
        }
    };

    @Override public IBinder onBind(Intent intent) {
        return intent != null && Discovery.STORAGE_ACTION.equals(intent.getAction()) ? binder : null;
    }

    record Request(String app, String id, String add, String remove) {
        Request {
            if (app == null || app.length() > 255 ||
                    !app.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")) {
                throw new IllegalStateException("Invalid target package");
            }
            if (id == null) {
                if (add != null || remove != null) throw new IllegalStateException("Missing request ID");
            } else {
                checkId(id);
                if ((add == null) == (remove == null)) {
                    throw new IllegalStateException("Expected exactly one mutation");
                }
                if (remove != null) checkId(remove);
                if (add != null && !app.equals(ActiveRules.decode(add).packageName())) {
                    throw new IllegalStateException("Rule belongs to another package");
                }
            }
        }

        private static void checkId(String value) {
            if (value.length() != 36 || !UUID.fromString(value).toString().equals(value)) {
                throw new IllegalStateException("Invalid ID");
            }
        }

        // Store only a fingerprint in receipts, so undo does not retain deleted window text.
        byte[] fingerprint() {
            String operation = app + (add == null ? "-" + remove : "+" + add);
            try {
                return MessageDigest.getInstance("SHA-256").digest(operation.getBytes(StandardCharsets.UTF_8));
            } catch (NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }

        String apply(ArrayList<String> rules, byte[] previous) {
            boolean replay = previous != null;
            if (replay && !Arrays.equals(previous, fingerprint())) {
                throw new IllegalStateException("Request ID reused for a different operation");
            }
            // Validate the entire prospective snapshot, including disabled rules, before mutation.
            List<String> candidate = rules;
            if (add != null && !replay) {
                candidate = new ArrayList<>(rules);
                candidate.add(add);
            }
            List<Rule> decoded = ActiveRules.decodeSnapshot(app, candidate);
            if (id == null) return "";
            if (add != null) {
                if (replay) return ActiveRules.decode(add).id();
                rules.add(add);
                return decoded.get(decoded.size() - 1).id();
            }
            if (!replay) {
                int index = 0;
                while (index < decoded.size() && !decoded.get(index).id().equals(remove)) index++;
                if (index == decoded.size()) throw new IllegalStateException("Rule not found");
                rules.remove(index);
            }
            return remove;
        }
    }

    static final class Store extends SQLiteOpenHelper {
        private Store(Context context) {
            super(context, "rules-v" + RuleCodec.SCHEMA + ".db", null, 1, db -> {
                // Do not let the default corruption handler erase rules and return a blank database.
                throw new IllegalStateException("Rule database is corrupt");
            });
        }

        @Override public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE snapshots (app TEXT PRIMARY KEY NOT NULL, payload TEXT NOT NULL)");
            db.execSQL("CREATE TABLE receipts (request TEXT PRIMARY KEY NOT NULL, fingerprint BLOB NOT NULL)");
            createOverrides(db);
            createPreviews(db);
        }

        // Presence also protects a manually managed rule from a racing editor undo,
        // even after a disable/enable cycle. No metadata is sent to injected processes.
        private static void createOverrides(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE overrides (app TEXT NOT NULL, id TEXT NOT NULL, " +
                    "enabled INTEGER NOT NULL CHECK(enabled IN (0,1)), PRIMARY KEY(app,id))");
        }

        private static void createPreviews(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE previews (app TEXT NOT NULL, id TEXT NOT NULL, " +
                    "webp BLOB NOT NULL CHECK(length(webp) BETWEEN 1 AND " + RuleManager.MAX_PREVIEW_BYTES +
                    "), kind TEXT NOT NULL, x0 REAL NOT NULL, y0 REAL NOT NULL, " +
                    "x1 REAL NOT NULL, y1 REAL NOT NULL, PRIMARY KEY(app,id))");
        }

        @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            throw new IllegalStateException("Unsupported storage upgrade");
        }

        boolean attachPreview(Rule rule, byte[] webp, PreviewRegion region) {
            SQLiteDatabase db = getWritableDatabase();
            String app = rule.packageName();
            db.beginTransaction();
            try {
                // Match the full immutable definition under the same lock as delete and undo.
                if (!ActiveRules.decodeSnapshot(app, read(db, app)).contains(rule)) return false;
                db.execSQL("INSERT OR REPLACE INTO previews(app,id,webp,kind,x0,y0,x1,y1) VALUES (?,?,?,?,?,?,?,?)",
                        new Object[]{app, rule.id(), webp, region.kind().name(),
                                region.left(), region.top(), region.right(), region.bottom()});
                db.setTransactionSuccessful();
                return true;
            } finally {
                db.endTransaction();
            }
        }

        RuleManager.Preview preview(Rule rule) {
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT webp,kind,x0,y0,x1,y1 FROM previews WHERE app=? AND id=?",
                    new String[]{rule.packageName(), rule.id()})) {
                if (!cursor.moveToFirst()) return null;
                try {
                    PreviewRegion region = new PreviewRegion(PreviewRegion.Kind.valueOf(cursor.getString(1)),
                            cursor.getFloat(2), cursor.getFloat(3), cursor.getFloat(4), cursor.getFloat(5));
                    return new RuleManager.Preview(cursor.getBlob(0), region);
                } catch (IllegalArgumentException invalidRegion) {
                    return null;
                }
            }
        }

        // Use the covering primary key index only. The album loads pixels for visible cards.
        private static Set<String> previewIds(SQLiteDatabase db, String app) {
            Set<String> ids = new HashSet<>();
            try (Cursor cursor = db.rawQuery("SELECT id FROM previews WHERE app=?", new String[]{app})) {
                while (cursor.moveToNext()) ids.add(cursor.getString(0));
            }
            return ids;
        }

        private static void deletePreview(SQLiteDatabase db, String app, String id) {
            db.delete("previews", "app=? AND id=?", new String[]{app, id});
        }

        private static Map<String, Boolean> overrides(SQLiteDatabase db, String app) {
            Map<String, Boolean> states = new HashMap<>();
            try (Cursor cursor = db.rawQuery("SELECT id, enabled FROM overrides WHERE app=?", new String[]{app})) {
                while (cursor.moveToNext()) states.put(cursor.getString(0), cursor.getInt(1) == 1);
            }
            return states;
        }

        private static ArrayList<String> read(SQLiteDatabase db, String app) {
            try (Cursor cursor = db.rawQuery("SELECT payload FROM snapshots WHERE app=?", new String[]{app})) {
                return cursor.moveToFirst() ? split(cursor.getString(0)) : new ArrayList<>();
            }
        }

        private static ArrayList<String> split(String payload) {
            // Canonical encoded rules never contain a newline.
            return new ArrayList<>(Arrays.asList(payload.split("\n", -1)));
        }

        private static void write(SQLiteDatabase db, String app, List<String> rules) {
            if (rules.isEmpty()) {
                db.delete("snapshots", "app=?", new String[]{app});
            } else {
                db.execSQL("INSERT OR REPLACE INTO snapshots VALUES (?, ?)",
                        new Object[]{app, String.join("\n", rules)});
            }
        }

        List<RuleManager.Entry> list() {
            List<RuleManager.Entry> entries = new ArrayList<>();
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransactionNonExclusive();
            try (Cursor cursor = db.rawQuery("SELECT app, payload FROM snapshots ORDER BY app", null)) {
                while (cursor.moveToNext()) {
                    String app = cursor.getString(0);
                    Map<String, Boolean> states = overrides(db, app);
                    Set<String> previews = previewIds(db, app);
                    for (Rule rule : ActiveRules.decodeSnapshot(app, split(cursor.getString(1))))
                        entries.add(new RuleManager.Entry(rule, states.getOrDefault(rule.id(), true),
                                previews.contains(rule.id())));
                }
                db.setTransactionSuccessful();
                return entries;
            } finally {
                db.endTransaction();
            }
        }

        void change(RuleManager.Entry entry, Boolean enabled) {
            SQLiteDatabase db = getWritableDatabase();
            String app = entry.rule().packageName();
            String id = entry.rule().id();
            db.beginTransaction();
            try {
                ArrayList<String> rules = read(db, app);
                entry.verify(rules, overrides(db, app));
                if (enabled == null) {
                    rules.remove(RuleCodec.encode(entry.rule()));
                    write(db, app, rules);
                    deletePreview(db, app, id);
                    db.delete("overrides", "app=? AND id=?", new String[]{app, id});
                } else {
                    db.execSQL("INSERT OR REPLACE INTO overrides VALUES (?, ?, ?)",
                            new Object[]{app, id, enabled ? 1 : 0});
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }

        Bundle transact(Request request) {
            try {
                return execute(request);
            } catch (RuntimeException failure) {
                String trace = request.id();
                String rule = request.remove();
                DiagnosticRuntime.emit(Code.STORAGE_FAILED, DiagnosticLevel.ERROR, DiagnosticRole.MANAGER,
                        request.app(), b -> b.traceRef(trace).ruleRef(rule)
                                .phase(trace == null ? "LOAD" : rule == null ? "SAVE" : "UNDO"));
                throw failure;
            }
        }

        private Bundle execute(Request request) {
            Bundle response;
            String affected;
            boolean replay;
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                ArrayList<String> rules = read(db, request.app());
                Map<String, Boolean> states = overrides(db, request.app());
                if (request.remove() != null && states.containsKey(request.remove()))
                    throw new IllegalStateException("Managed rule cannot be undone");
                byte[] previous = null;
                if (request.id() != null) {
                    try (Cursor cursor = db.rawQuery("SELECT fingerprint FROM receipts WHERE request=?",
                            new String[]{request.id()})) {
                        if (cursor.moveToFirst()) previous = cursor.getBlob(0);
                    }
                }
                replay = previous != null;
                affected = request.apply(rules, previous);
                if (request.id() != null && !replay) {
                    write(db, request.app(), rules);
                    if (request.remove() != null) deletePreview(db, request.app(), request.remove());
                    db.execSQL("INSERT INTO receipts VALUES (?, ?)",
                            new Object[]{request.id(), request.fingerprint()});
                    db.execSQL("DELETE FROM receipts WHERE rowid IN " +
                            "(SELECT rowid FROM receipts ORDER BY rowid DESC LIMIT -1 OFFSET 512)");
                }
                // On replay, report the original affected ID but always return the latest snapshot.
                response = new Bundle();
                if (!states.isEmpty())
                    rules.removeIf(encoded -> !RuleManager.Entry.read(request.app(), encoded, states).enabled());
                response.putStringArrayList("rules", rules);
                response.putString("affected", affected);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            String trace = request.id();
            if (trace != null) {
                String phase = request.add() == null ? "UNDO" : "SAVE";
                DiagnosticRuntime.emit(replay ? Code.STORAGE_REPLAYED : Code.STORAGE_COMMITTED,
                        DiagnosticLevel.INFO, DiagnosticRole.MANAGER, request.app(),
                        b -> b.traceRef(trace).ruleRef(affected).phase(phase));
            }
            return response;
        }
    }
}
