package com.firesahc.xposed.godmodepro.manager.control;

import android.content.Context;
import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt;

/** Manager-local receipt, derived only from the authority reply or an uncertain dispatch. */
public record CommitFeedback(boolean undo, CommitReceipt.Reason reason) {
    public String text(Context context) {
        return context.getString(switch (reason) {
            case APPLIED -> undo ? R.string.notice_undo : R.string.notice_save;
            case CONFLICT -> R.string.notice_conflict;
            case NO_UNDO -> R.string.notice_no_undo;
            case UNAVAILABLE -> R.string.notice_unavailable;
            case UNCONFIRMED -> R.string.notice_unconfirmed;
        });
    }
}
