package com.daniel.health.morrow.ui;

import android.app.Dialog;
import android.content.Context;
import com.daniel.health.morrow.R;

/** Mission-specific copy over the shared custom centered confirmation. */
public final class MissionCompletionDialog {
    private MissionCompletionDialog() { }

    public static Dialog show(Context context, String missionTitle, Runnable confirm) {
        return CompletionDialog.show(context, "mission-completion", context.getString(R.string.mission_confirm_title),
                missionTitle, context.getString(R.string.mission_confirm_cancel), context.getString(R.string.mission_confirm_action),
                "미션 완료 확인 닫기", confirm);
    }
}
