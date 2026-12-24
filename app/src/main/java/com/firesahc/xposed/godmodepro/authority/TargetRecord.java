package com.firesahc.xposed.godmodepro.authority;

import com.firesahc.xposed.godmodepro.diagnostics.api.*;
import java.util.UUID;

/** Only scalar observations and known labels cross the target trust boundary. */
final class TargetRecord {
    static DiagnosticEvent checked(DiagnosticEvent e, String source, String scope, String app) {
        DiagnosticCodes.validate(e);
        if (e.role() != DiagnosticRole.TARGET) throw new IllegalArgumentException();
        if (e.ruleRef() != null && !UUID.fromString(e.ruleRef()).toString().equals(e.ruleRef()))
            throw new IllegalArgumentException();
        return e.withSource(source).appRef(app).bootScope(scope).authorityId(scope).build();
    }
}
