package com.firesahc.xposed.godmodepro.diagnostics.store;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.LogPolicy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** Default smoke uses isolated data. The opt-in injected case writes and undoes one test-host rule. */
public final class DiagnosticSmoke extends Instrumentation {
    private boolean overlay, injectedWindow;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        overlay = arguments != null && "true".equals(arguments.getString("overlay"));
        injectedWindow = arguments != null && "true".equals(arguments.getString("injectedWindow"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            if (injectedWindow) {
                com.firesahc.xposed.godmodepro.manager.control.InjectedWindowSmoke.verify(getTargetContext());
                result.putString("injectedWindow", "passed");
                finish(Activity.RESULT_OK, result);
                return;
            }
            Path root = Files.createTempDirectory(getTargetContext().getCacheDir().toPath(), "log-test-");
            try { verify(root); }
            finally {
                try (var files = Files.walk(root)) {
                    for (Path path : files.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.delete(path);
                }
            }
            com.firesahc.xposed.godmodepro.runtime.window.ElementEffectsSmoke.verify(this);
            result.putString("effects", "passed");
            if (overlay) {
                com.firesahc.xposed.godmodepro.manager.overlay.OverlaySmoke.verify(this);
                result.putString("overlay", "passed");
            }
            com.firesahc.xposed.godmodepro.manager.control.PreviewAttachmentSmoke.verify(getTargetContext());
            com.firesahc.xposed.godmodepro.storage.RuleTransferSmoke.verify(getTargetContext());
            result.putString("transfer", "passed");
            result.putString("diagnostics", "passed");
            finish(Activity.RESULT_OK, result);
        } catch (Exception | AssertionError failure) {
            android.util.Log.e("DiagnosticSmoke", "Instrumentation failed", failure);
            result.putString("diagnostics", failure.getClass().getSimpleName());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void verify(Path root) throws Exception {
        try (var sink = new LogDiagnosticSink(root)) {
            var policy = new LogPolicy(sink.writer().generation(), 1, 2, "", 0);
            sink.update(policy);
            for (var role : DiagnosticRole.values()) {
                var event = DiagnosticEvent.builder(DiagnosticCodes.Code.MODULE_INIT, DiagnosticLevel.INFO, role, "test")
                        .appRef("private.marker").wallTimeMs(System.currentTimeMillis()).build();
                if (sink.offer(List.of(event), policy, 256) != LogPolicy.ACCEPTED) throw new AssertionError();
            }
            if (!sink.checkpoint(policy.generation(), 1).get(10, TimeUnit.SECONDS)) throw new AssertionError();
            for (var lane : LogPartition.values()) {
                try (var files = Files.list(root.resolve(lane.directory()))) {
                    var lines = Files.readAllLines(files.findFirst().orElseThrow());
                    var row = new JSONObject(lines.get(0));
                    if (lines.size() != 1 || lines.get(0).contains("private.marker")
                            || !row.getString("source").equals(lane.name())
                            || !row.getString("generation").equals(Long.toString(policy.generation())))
                        throw new AssertionError();
                }
            }
            DiagnosticsStore.finishClear(root.toFile(), sink,
                    () -> new LogPolicy(sink.writer().generation(), 2, 2, "", 0));
            if (sink.writer().generation() == policy.generation() || Files.exists(root.resolve("clear.pending")))
                throw new AssertionError();
        }
    }
}
