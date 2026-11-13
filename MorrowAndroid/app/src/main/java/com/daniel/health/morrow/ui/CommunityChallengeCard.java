package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.gson.JsonObject;
import static com.daniel.health.morrow.data.Jsons.*;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Render-only public challenge card. No gateway, account access, publication or health writes. */
public final class CommunityChallengeCard extends LinearLayout {
    public CommunityChallengeCard(Context context,JsonObject challenge,boolean busy,Runnable action){
        this(context,challenge,busy,action,null);
    }
    public CommunityChallengeCard(Context context,JsonObject challenge,boolean busy,Runnable action,Runnable openRecords){
        super(context);setOrientation(VERTICAL);setPadding(d(16),d(16),d(16),d(16));setBackground(round(context,WHITE,18,0));
        String code=str(challenge,"code");setTag("community-challenge-"+code);boolean joined=bool(challenge,"joined");
        LinearLayout heading=row(context);TextView label=text(context,"ACTIVE_THREE_DAYS".equals(code)?"운동":topic(str(challenge,"topic")),10,BLUE,true);label.setTag("community-challenge-topic");label.setPadding(d(8),d(5),d(8),d(5));label.setBackground(round(context,SOFT,8,0));heading.addView(label);TextView count=text(context,integer(num(challenge,"participantCount"))+"명 참여",11,MUTED,false);count.setGravity(Gravity.END);heading.addView(count,new LayoutParams(0,-2,1));addView(heading);
        TextView title=text(context,str(challenge,"title"),18,INK,true);title.setTag("community-challenge-title");add(this,title,12);
        String description=str(challenge,"description");if(!description.isEmpty())add(this,text(context,description,13,MUTED,false),7);
        if(joined){int goal=Math.max(1,(int)num(challenge,"targetDays")),done=Math.max(0,Math.min(goal,(int)num(challenge,"completedDays")));LinearLayout progress=row(context);progress.addView(text(context,"내 진행도",12,INK,true),new LayoutParams(0,-2,1));TextView tally=text(context,done+" / "+goal+"일",13,BLUE,true);tally.setTag("community-challenge-progress-"+code);progress.addView(tally);add(this,progress,16);View gauge=new Progress(context,done/(float)goal);gauge.setTag("community-challenge-gauge-"+code);add(this,gauge,8);gauge.getLayoutParams().height=d(7);add(this,text(context,"앱 기록 연결 · 내 진행도는 나에게만 보여요",10,MUTED,false),9);}
        if(joined){
            TextView state=text(context,bool(challenge,"completed")?"달성 완료":"참여 중",11,BLUE,true);
            state.setTag("community-challenge-status-"+code);state.setPadding(d(8),d(5),d(8),d(5));
            state.setBackground(round(context,SOFT,8,0));LayoutParams status=new LayoutParams(-2,-2);status.topMargin=d(12);addView(state,status);
            LinearLayout actions=row(context);
            if(openRecords!=null){TextView records=text(context,"이번 주 기록 보기",12,BLUE,true);records.setTag("community-challenge-records-"+code);records.setMinimumHeight(d(48));records.setGravity(Gravity.CENTER_VERTICAL);records.setFocusable(true);records.setOnClickListener(v->openRecords.run());actions.addView(records,new LayoutParams(0,-2,1));}
            TextView cancel=text(context,busy?"변경 중…":"참여 취소",12,MUTED,false);cancel.setTag("community-challenge-cancel-"+code);cancel.setMinimumHeight(d(48));cancel.setGravity(Gravity.CENTER);cancel.setPadding(d(8),0,d(8),0);cancel.setFocusable(true);cancel.setEnabled(!busy);cancel.setContentDescription(str(challenge,"title")+", 참여 취소");cancel.setOnClickListener(v->action.run());actions.addView(cancel,new LayoutParams(-2,-2));add(this,actions,2);
        }else{
            ActionButton button=button(context,busy?"참여 확인 중…":"참여하기",true,action);button.setTag("community-challenge-join-"+code);button.setEnabled(!busy);add(this,button,14);
        }
    }
    private int d(int value){return dp(getContext(),value);}
    private static String topic(String code){if("MEAL".equals(code))return "식사";if("CARDIO".equals(code))return "유산소";if("STRENGTH".equals(code))return "근력";if("FLEXIBILITY".equals(code))return "스트레칭";if("RECOVERY".equals(code))return "휴식";return "실천";}
    private static final class Progress extends View {
        private final float progress;private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Progress(Context context,float value){super(context);progress=Math.max(0,Math.min(1,value));setContentDescription("주간 목표 "+Math.round(progress*100)+"% 달성");}
        @Override protected void onDraw(Canvas canvas){float radius=getHeight()/2f;paint.setColor(LINE);canvas.drawRoundRect(0,0,getWidth(),getHeight(),radius,radius,paint);paint.setColor(BLUE);canvas.drawRoundRect(0,0,getWidth()*progress,getHeight(),radius,radius,paint);}
    }
}
