package com.daniel.health.morrow.ui;

import android.content.Context;
import android.widget.LinearLayout;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Plain-language confirmation without platform dialog chrome. */
public final class ConfirmSheet {
    private ConfirmSheet() { }
    public static BottomSheetDialog show(Context context, String title, String message,
                                         String positive, String negative, boolean destructive, Runnable confirm) {
        return show(context, title, message, positive, negative, destructive, confirm, () -> { });
    }
    public static BottomSheetDialog show(Context context, String title, String message,
                                         String positive, String negative, boolean destructive, Runnable confirm, Runnable decline) {
        LinearLayout body = column(context);
        body.addView(text(context, message, 15, MUTED, false));
        BottomSheetDialog[] dialog = new BottomSheetDialog[1];
        ActionButton action = button(context, positive, true, () -> { dialog[0].dismiss(); confirm.run(); });
        action.setId(android.R.id.button1);
        if (destructive) action.setTone(0xFFB9444C, WHITE, 0);
        add(body, action, 24);
        if (negative != null && !negative.isEmpty()) {
            ActionButton cancel = button(context, negative, false, () -> { dialog[0].dismiss(); decline.run(); });
            cancel.setId(android.R.id.button2); add(body, cancel, 6);
        }
        dialog[0] = SheetSupport.open(context, title, null, body); return dialog[0];
    }
    public static BottomSheetDialog info(Context context, String title, String message, String close) {
        return show(context, title, message, close, null, false, () -> { });
    }
}
