package com.daniel.health.morrow.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.R;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Detached synthetic cards only. No session, network, location, database or health records. */
@RunWith(AndroidJUnit4.class)
public final class CommunitySocialLayoutTest {
    @Before public void requireIsolatedBuild(){
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e",context.getPackageName());
        assertEquals("http://10.0.2.2:18090/",BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
    }
    @Test public void nonparticipantDoesNotSeeAnInventedZeroProgressOrPrivateRecordSummary(){main(()->{
        JsonObject source=challenge();source.addProperty("joined",false);source.addProperty("completedDays",2);
        CommunityChallengeCard card=card(context(1f),source,false,()->{});layout(card);
        assertEquals("Any activity may count, not cardio only", "운동", ((TextView)tag(card,"community-challenge-topic")).getText().toString());
        assertNull(card.findViewWithTag("community-challenge-progress-ACTIVE_THREE_DAYS"));
        assertNull(card.findViewWithTag("community-challenge-gauge-ACTIVE_THREE_DAYS"));
        assertEquals("참여하기",((TextView)tag(card,"community-challenge-join-ACTIVE_THREE_DAYS")).getText().toString());
        assertFalse(text(card).contains("내 진행도"));assertTextFits(card);
    });}
    @Test public void joinedCardShowsDaysInsteadOfWeightOrCalorieCompetition(){main(()->{
        CommunityChallengeCard card=card(context(1f),challenge(),false,()->{});layout(card);
        assertEquals("2 / 3일",((TextView)tag(card,"community-challenge-progress-ACTIVE_THREE_DAYS")).getText().toString());
        assertEquals("주간 목표 67% 달성",tag(card,"community-challenge-gauge-ACTIVE_THREE_DAYS").getContentDescription().toString());
        assertNull(card.findViewWithTag("community-challenge-join-ACTIVE_THREE_DAYS"));
        assertFalse("Participation status must not hide a cancellation action",tag(card,"community-challenge-status-ACTIVE_THREE_DAYS").isClickable());
        assertTrue(tag(card,"community-challenge-cancel-ACTIVE_THREE_DAYS").isClickable());
        assertTrue(text(card).contains("앱 기록 연결"));assertFalse(text(card).contains("kcal"));assertFalse(text(card).contains("kg"));assertFalse(text(card).contains("순위"));assertTextFits(card);
    });}
    @Test public void narrow320DpLargeFontPreservesFullTitleActionAndDayCount(){main(()->{
        JsonObject source=challenge();source.addProperty("title","이번 주, 하루에 10분씩 편안한 속도로 운동하는 실천을 3일 함께 해요");
        CommunityChallengeCard card=card(context(1.8f),source,false,()->{});layout(card);
        TextView action=(TextView)tag(card,"community-challenge-cancel-ACTIVE_THREE_DAYS");
        assertTrue(action.getHeight()>=DesignUi.dp(card.getContext(),48));assertTrue(action.isClickable());assertTrue(action.isFocusable());
        assertEquals(1.8f,action.getResources().getConfiguration().fontScale,.001f);assertTextFits(card);
    });}
    @Test public void renderingDoesNotJoinAndOnlyTheExplicitActionRunsTheCallback(){main(()->{
        AtomicInteger calls=new AtomicInteger();JsonObject source=challenge();source.addProperty("joined",false);
        CommunityChallengeCard card=card(context(1f),source,false,calls::incrementAndGet);layout(card);assertEquals(0,calls.get());
        tag(card,"community-challenge-join-ACTIVE_THREE_DAYS").performClick();assertEquals(1,calls.get());
        CommunityChallengeCard pending=card(context(1f),source,true,calls::incrementAndGet);layout(pending);
        assertFalse(tag(pending,"community-challenge-join-ACTIVE_THREE_DAYS").isEnabled());assertEquals(1,calls.get());
    });}
    private static CommunityChallengeCard card(Context context,JsonObject source,boolean busy,Runnable action){return new CommunityChallengeCard(context,source,busy,action);}
    private static JsonObject challenge(){return JsonParser.parseString("{code:'ACTIVE_THREE_DAYS',title:'이번 주 10분 운동 3일',description:'내가 할 수 있는 운동을 하루 10분 이상, 서로 다른 3일 기록해 보세요.',topic:'CARDIO',targetDays:3,minimumMinutes:10,joined:true,completedDays:2,participantCount:12,completed:false,recordLinked:true}").getAsJsonObject();}
    private static Context context(float scale){Context target=InstrumentationRegistry.getInstrumentation().getTargetContext();ContextThemeWrapper context=new ContextThemeWrapper(target,R.style.Theme_Morrow);Configuration config=new Configuration(target.getResources().getConfiguration());config.fontScale=scale;context.applyOverrideConfiguration(config);return context;}
    private static void main(Runnable action){InstrumentationRegistry.getInstrumentation().runOnMainSync(action);}
    private static void layout(View view){int width=DesignUi.dp(view.getContext(),320);view.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));view.layout(0,0,width,view.getMeasuredHeight());}
    private static View tag(View view,String value){View found=view.findViewWithTag(value);assertNotNull(value,found);return found;}
    private static String text(View view){StringBuilder value=new StringBuilder();if(view instanceof TextView)value.append(((TextView)view).getText());if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)value.append(' ').append(text(((ViewGroup)view).getChildAt(i)));return value.toString();}
    private static void assertTextFits(View view){
        if(view instanceof TextView&&view.getVisibility()==View.VISIBLE){TextView text=(TextView)view;Layout layout=text.getLayout();assertNotNull(text.getText().toString(),layout);int width=text.getWidth()-text.getCompoundPaddingLeft()-text.getCompoundPaddingRight();for(int i=0;i<layout.getLineCount();i++)assertTrue("Horizontal clipping: "+text.getText(),layout.getLineMax(i)<=width+1);assertTrue("Vertical clipping: "+text.getText(),layout.getHeight()<=text.getHeight()-text.getCompoundPaddingTop()-text.getCompoundPaddingBottom()+1);}
        if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)assertTextFits(((ViewGroup)view).getChildAt(i));
    }
}
