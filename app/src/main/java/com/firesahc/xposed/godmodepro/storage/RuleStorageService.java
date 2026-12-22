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

import com.firesahc.xposed.godmodepro.ipc.IStorage;
import com.firesahc.xposed.godmodepro.rule.RuleDefinition;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

/** Runs under this app's UID. Only the system authority can access the database. */
public final class RuleStorageService extends Service {
    private Store store;
    private final IStorage.Stub binder = new IStorage.Stub() {
        @Override public Bundle transactRules(String appId, String requestId, String addRule,
                                               String removeId) {
            if (Binder.getCallingUid() != Process.SYSTEM_UID) {
                throw new SecurityException("Only system_server can access rule storage");
            }
            try {
                return store.transact(new Request(appId, requestId, addRule, removeId));
            } catch (IllegalStateException failure) {
                throw failure;
            } catch (RuntimeException failure) {
                throw new IllegalStateException("Rule storage failed", failure);
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        store = new Store(this);
    }

    @Override public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override public void onDestroy() {
        store.close();
        super.onDestroy();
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
                if (add != null && !app.equals(RuleDefinition.decode(add).packageName())) {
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
            RuleDefinition next = add == null ? null : RuleDefinition.decode(add);
            int total = 0;
            int deletion = -1;
            for (int i = 0; i < rules.size(); i++) {
                String encoded = rules.get(i);
                RuleDefinition existing = RuleDefinition.decode(encoded);
                if (!app.equals(existing.packageName())) throw new IllegalStateException("Invalid stored rule");
                if (!replay && next != null && (next.id().equals(existing.id()) ||
                        (next.window().equals(existing.window()) &&
                                Objects.equals(next.element(), existing.element())))) {
                    throw new IllegalStateException("Duplicate rule");
                }
                if (existing.id().equals(remove)) deletion = i;
                total += encoded.length();
            }
            if (!replay && add != null) total += add.length();
            if (total > 64_000) throw new IllegalStateException("Rule snapshot exceeds IPC limit");
            if (!replay && id != null) {
                if (add != null) {
                    rules.add(add);
                } else {
                    if (deletion < 0) throw new IllegalStateException("Rule not found");
                    rules.remove(deletion);
                }
            }
            if (id == null) return "";
            return next != null ? next.id() : remove;
        }
    }

    private static final class Store extends SQLiteOpenHelper {
        Store(Context context) {
            super(context, "rules.db", null, 1, db -> {
                // Do not let the default corruption handler erase rules and return a blank database.
                throw new IllegalStateException("Rule database is corrupt");
            });
        }

        @Override public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE snapshots (app TEXT PRIMARY KEY NOT NULL, payload TEXT NOT NULL)");
            db.execSQL("CREATE TABLE receipts (request TEXT PRIMARY KEY NOT NULL, fingerprint BLOB NOT NULL)");
        }

        @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            throw new IllegalStateException("Unsupported storage upgrade");
        }

        Bundle transact(Request request) {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                ArrayList<String> rules = new ArrayList<>();
                // RuleDefinition encodes canonical URL-safe Base64. A newline cannot occur in a rule.
                try (Cursor cursor = db.rawQuery("SELECT payload FROM snapshots WHERE app=?",
                        new String[]{request.app()})) {
                    if (cursor.moveToFirst()) {
                        rules.addAll(Arrays.asList(cursor.getString(0).split("\n", -1)));
                    }
                }
                byte[] previous = null;
                if (request.id() != null) {
                    try (Cursor cursor = db.rawQuery("SELECT fingerprint FROM receipts WHERE request=?",
                            new String[]{request.id()})) {
                        if (cursor.moveToFirst()) previous = cursor.getBlob(0);
                    }
                }
                String affected = request.apply(rules, previous);
                if (request.id() != null && previous == null) {
                    if (rules.isEmpty()) {
                        db.delete("snapshots", "app=?", new String[]{request.app()});
                    } else {
                        db.execSQL("INSERT OR REPLACE INTO snapshots VALUES (?, ?)",
                                new Object[]{request.app(), String.join("\n", rules)});
                    }
                    db.execSQL("INSERT INTO receipts VALUES (?, ?)",
                            new Object[]{request.id(), request.fingerprint()});
                    db.execSQL("DELETE FROM receipts WHERE rowid IN " +
                            "(SELECT rowid FROM receipts ORDER BY rowid DESC LIMIT -1 OFFSET 512)");
                }
                // On replay, report the original affected ID but always return the latest snapshot.
                Bundle response = new Bundle();
                response.putStringArrayList("rules", rules);
                response.putString("affected", affected);
                db.setTransactionSuccessful();
                return response;
            } finally {
                db.endTransaction();
            }
        }
    }
}
