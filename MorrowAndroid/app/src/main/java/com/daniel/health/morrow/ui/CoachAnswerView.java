package com.daniel.health.morrow.ui;

import android.content.Context;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.daniel.health.morrow.data.ReplyBlocks;
import com.daniel.health.morrow.data.ExerciseGuides;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Selectable native text and compact cards, not a WebView or generated HTML. */
public final class CoachAnswerView extends LinearLayout {
    public CoachAnswerView(Context context, String content) {
        this(context, content, null, null);
    }
    public CoachAnswerView(Context context, String content, ExerciseGuides guides, Runnable retryGuides) {
        super(context); setOrientation(VERTICAL);
        setPadding(dp(context,16),dp(context,16),dp(context,16),dp(context,16));
        setBackground(round(context,WHITE,18,LINE));
        for(ReplyBlocks.Block block:ReplyBlocks.parse(content)) {
            boolean heading=block.kind.equals("heading"), item=block.kind.equals("item"), table=block.kind.equals("table");
            TextView text=text(context,(item?"•  ":"")+block.text,heading?16:14,INK,heading);
            text.setTextIsSelectable(true);
            if(heading) {text.setPadding(0,dp(context,5),0,dp(context,3)); androidx.core.view.ViewCompat.setAccessibilityHeading(text,true);}
            if(item || table) {text.setBackground(round(context,BG,10,0));text.setPadding(dp(context,12),dp(context,10),dp(context,12),dp(context,10));}
            add(this,text,getChildCount()==0?0:8);
        }
        if (guides != null && (guides.status == ExerciseGuides.Status.READY
                || guides.status == ExerciseGuides.Status.UNAVAILABLE))
            addView(new ExerciseGuidesView(context, guides, retryGuides));
    }
}
