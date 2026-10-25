package com.daniel.health.morrow.ui;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.daniel.health.morrow.data.CommunityWorkoutState;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** The recipient's personal plan; other people's exercise calories are never used. */
public final class CommunityWorkoutView extends LinearLayout {
    public CommunityWorkoutView(Context context,CommunityWorkoutState state,boolean onlyPlan,
            java.util.function.Consumer<CommunityWorkoutState.Item> confirm,Runnable recordWeight){
        super(context);setOrientation(VERTICAL);setTag("community-workout");int pad=dp(context,14);
        setPadding(pad,pad,pad,pad);setBackground(round(context,WHITE,20,LINE));
        LinearLayout heading=row(context);heading.addView(text(context,onlyPlan?"오늘의 운동":"커뮤니티에서 담은 운동",17,INK,true),new LayoutParams(0,-2,1));
        long finished=state.items.stream().filter(item->item.completed).count();heading.addView(text(context,finished+"/"+state.items.size(),12,BLUE,true));addView(heading);
        for(CommunityWorkoutState.Item item:state.items){
            LinearLayout line=row(context);line.setTag("community-workout-item-"+item.id);line.setPadding(0,dp(context,6),0,dp(context,6));
            LinearLayout words=column(context);words.setGravity(Gravity.CENTER_VERTICAL);words.setMinimumHeight(dp(context,48));
            words.addView(text(context,item.name,14,item.completed?MUTED:INK,true));
            add(words,text(context,item.minutes+"분"+(item.completed?" · "+item.calories+" kcal · 완료":state.busyId==item.id?" · 확인 중":""),11,MUTED,false),4);
            line.addView(words,new LayoutParams(0,-2,1));CompletionCheck check=new CompletionCheck(context,item.completed);
            check.setTag("community-workout-complete-"+item.id);check.setEnabled(!state.busy && !item.completed);
            check.setContentDescription(item.name+", "+item.minutes+"분, "+(item.completed?"완료":"운동 완료 확인"));
            check.setOnClickListener(v->confirm.accept(item));line.addView(check,new LayoutParams(dp(context,48),dp(context,48)));add(this,line,8);
        }
        if(!state.items.isEmpty())add(this,text(context,"완료를 확인하면 내 체중과 운동 기준으로 소모량을 계산해 기록해요.",10,MUTED,false),10);
        if(!state.error.isEmpty())add(this,text(context,state.error,12,0xff9B4033,false),10);
        if(state.weightRequired)add(this,button(context,"체중 기록하기",false,recordWeight),8);
        else if(!state.error.isEmpty())add(this,button(context,"다시 확인",false,state::refresh),8);
    }
}
