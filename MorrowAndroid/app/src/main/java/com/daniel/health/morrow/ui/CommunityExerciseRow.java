package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Color;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Objects;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** A compact public workout with a small visible add control and a full-size touch target. */
public final class CommunityExerciseRow extends LinearLayout {
    private final FrameLayout addButton;

    public CommunityExerciseRow(Context context,String name,String time,Runnable onAdd){
        super(context);Objects.requireNonNull(onAdd);
        setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);
        setPadding(dp(context,12),dp(context,8),dp(context,8),dp(context,8));
        setMinimumHeight(dp(context,64));setBackground(round(context,BG,12,0));

        LinearLayout words=column(context);
        TextView title=text(context,name,14,INK,true);title.setTag("community-exercise-name");
        words.addView(title);
        TextView duration=text(context,time,11,MUTED,false);duration.setTag("community-exercise-time");
        duration.setMaxLines(1);duration.setEllipsize(TextUtils.TruncateAt.END);add(words,duration,3);
        addView(words,new LayoutParams(0,LayoutParams.WRAP_CONTENT,1));

        addButton=new FrameLayout(context);
        addButton.setContentDescription(name+", "+time+", 내 운동 계획에 담기");
        addButton.setTooltipText("내 운동 계획에 담기");addButton.setFocusable(true);
        addButton.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        addButton.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);info.setClassName("android.widget.Button");
            }
        });
        View circle=new View(context);circle.setBackground(round(context,SOFT,16,0));
        circle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addButton.addView(circle,new FrameLayout.LayoutParams(dp(context,32),dp(context,32),Gravity.CENTER));
        IconView plus=new IconView(context,"plus",BLUE);
        addButton.addView(plus,new FrameLayout.LayoutParams(dp(context,20),dp(context,20),Gravity.CENTER));
        addButton.setBackground(new RippleDrawable(ColorStateList.valueOf(0x163458e5),null,
                round(context,Color.WHITE,24,0)));
        addButton.setOnClickListener(view->onAdd.run());
        LayoutParams action=new LayoutParams(dp(context,48),dp(context,48));action.leftMargin=dp(context,8);
        addView(addButton,action);
    }

    public View addButton(){return addButton;}
}
