package com.daniel.health.morrow.ui;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.util.function.IntConsumer;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** A compact selectable list, also used for catalog results and account actions. */
public final class ChoiceSheet {
    private ChoiceSheet() { }
    public static BottomSheetDialog show(Context context, String title, String subtitle,
                                         String[] labels, int selected, IntConsumer changed) {
        LinearLayout list = column(context);
        BottomSheetDialog[] dialog = new BottomSheetDialog[1];
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            String[] parts = labels[i].split("\\n", 2);
            LinearLayout cell = row(context); cell.setGravity(Gravity.CENTER_VERTICAL);
            cell.setMinimumHeight(dp(context, 58)); cell.setPadding(dp(context, 16), dp(context, 14), dp(context, 12), dp(context, 14));
            cell.setBackground(round(context, i == selected ? SOFT : BG, 14, 0));
            LinearLayout copy = column(context); copy.addView(text(context, parts[0], 15, i == selected ? BLUE : INK, true));
            if (parts.length > 1) add(copy, text(context, parts[1], 12, MUTED, false), 5);
            cell.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
            IconView icon = new IconView(context, i == selected ? "check" : "arrow", i == selected ? BLUE : MUTED);
            cell.addView(icon, new LinearLayout.LayoutParams(dp(context, 19), dp(context, 19)));
            cell.setTag("choice-index-" + i); cell.setContentDescription(labels[i] + (i == selected ? ", 선택됨" : ""));
            cell.setFocusable(true); cell.setSelected(i == selected);
            cell.setOnClickListener(view -> { dialog[0].dismiss(); changed.accept(index); });
            add(list, cell, i == 0 ? 0 : 8);
        }
        dialog[0] = SheetSupport.open(context, title, subtitle, list); return dialog[0];
    }
}
