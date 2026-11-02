package com.daniel.health.morrow.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.LinearLayout;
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

/** Detached synthetic cards only: no session, account, server, location or health records. */
@RunWith(AndroidJUnit4.class)
public final class CommunityGroupLabelTest {
    @Before public void isolatedPreviewOnly(){
        Context target=InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e",target.getPackageName());
        assertEquals("http://10.0.2.2:18090/",BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
    }

    @Test public void ordinaryAndLegacyPostsHaveNoExtraGroupArea(){main(()->{
        Context context=context(1f);LinearLayout parent=DesignUi.column(context);
        TextView heading=DesignUi.text(context,"일반 글",14,DesignUi.INK,true);
        TextView body=DesignUi.text(context,"원래 게시글 내용",14,DesignUi.INK,false);
        CommunityGroupLabel label=new CommunityGroupLabel(context,77,null);
        parent.addView(heading);parent.addView(label);parent.addView(body);layout(parent,320);
        assertEquals(View.GONE,label.getVisibility());assertEquals(0,label.getChildCount());
        assertEquals("A missing group must leave no empty row",heading.getBottom(),body.getTop());
        assertNull(label.getContentDescription());
    });}

    @Test public void publicGroupHasAnExactNameAndOneAccessibleFullDescription(){main(()->{
        String name="아침 걷기 모임";JsonObject group=group(name);String before=group.toString();
        CommunityGroupLabel label=new CommunityGroupLabel(context(1f),77,group);layout(label,320);
        assertEquals(View.VISIBLE,label.getVisibility());assertEquals("community-post-group-77",label.getTag());
        assertEquals(name,title(label).getText().toString());assertEquals("모임: "+name,label.getContentDescription());
        assertTrue(label.getHeight()>=DesignUi.dp(label.getContext(),28));assertFalse(label.isClickable());assertFalse(label.isFocusable());
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES,label.getImportantForAccessibility());
        for(int index=0;index<label.getChildCount();index++)assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO,label.getChildAt(index).getImportantForAccessibility());
        assertEquals(before,group.toString());assertFits(title(label));
    });}

    @Test public void malformedGroupMetadataDoesNotClaimAnOrigin(){main(()->{
        String[] sources={"{}","{id:null,name:'모임'}","{id:'3',name:'모임'}","{id:0,name:'모임'}",
                "{id:-1,name:'모임'}","{id:1.5,name:'모임'}","{id:9223372036854775808,name:'모임'}",
                "{id:2}","{id:2,name:null}","{id:2,name:5}","{id:2,name:{}}","{id:2,name:'  '}"};
        for(String source:sources){
            CommunityGroupLabel label=new CommunityGroupLabel(context(1f),77,JsonParser.parseString(source).getAsJsonObject());
            assertEquals(source,View.GONE,label.getVisibility());assertEquals(source,0,label.getChildCount());
        }
        assertEquals(View.GONE,new CommunityGroupLabel(context(1f),0,group("정상 모임")).getVisibility());
    });}

    @Test public void visibleNamePreservesPunctuationAndUnicodeWithoutChangingTheInput(){main(()->{
        String name="런닝 & 근력 <함께> '서울' 🌿";
        CommunityGroupLabel label=new CommunityGroupLabel(context(1f),77,group(name));layout(label,320);
        assertEquals(name,title(label).getText().toString());assertEquals("모임: "+name,label.getContentDescription());assertFits(title(label));
    });}

    @Test public void aFortyCharacterNameStaysCompactOn320DpWithLargeFonts(){main(()->{
        String name="함께걷는아침모임함께걷는아침모임함께걷는아침모임함께걷는아침모임함께걷는아침모임";assertEquals(40,name.length());
        CommunityGroupLabel label=new CommunityGroupLabel(context(1.8f),77,group(name));layout(label,288);
        TextView title=title(label);assertEquals(name,title.getText().toString());assertEquals(1,title.getLineCount());
        assertTrue("A long name should be ellipsized, not enlarge the post",title.getLayout().getEllipsisCount(0)>0);
        assertTrue(label.getHeight()<DesignUi.dp(label.getContext(),60));assertFits(title);
        assertTrue(title.getRight()<=label.getWidth()-label.getPaddingRight());
        assertEquals("The full name remains available to screen readers","모임: "+name,label.getContentDescription());
    });}

    @Test public void renderingAddsNoSeparateActionOrClickableDescendant(){main(()->{
        Context context=context(1f);AtomicInteger opens=new AtomicInteger();LinearLayout parent=DesignUi.column(context);
        parent.setOnClickListener(view->opens.incrementAndGet());
        CommunityGroupLabel label=new CommunityGroupLabel(context,77,group("함께 운동해요"));parent.addView(label);layout(parent,320);
        assertEquals(0,opens.get());assertFalse(label.isClickable());assertFalse(label.isFocusable());
        for(int index=0;index<label.getChildCount();index++)assertFalse(label.getChildAt(index).isClickable());
        assertTrue(parent.performClick());assertEquals(1,opens.get());
    });}

    private static JsonObject group(String name){JsonObject group=new JsonObject();group.addProperty("id",3);group.addProperty("name",name);return group;}
    private static TextView title(CommunityGroupLabel label){TextView value=label.findViewWithTag("community-post-group-name-77");assertNotNull(value);return value;}
    private static Context context(float scale){Context target=InstrumentationRegistry.getInstrumentation().getTargetContext();ContextThemeWrapper context=new ContextThemeWrapper(target,R.style.Theme_Morrow);Configuration config=new Configuration(target.getResources().getConfiguration());config.fontScale=scale;context.applyOverrideConfiguration(config);return context;}
    private static void main(Runnable action){InstrumentationRegistry.getInstrumentation().runOnMainSync(action);}
    private static void layout(View view,int dp){int width=DesignUi.dp(view.getContext(),dp);view.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));view.layout(0,0,width,view.getMeasuredHeight());}
    private static void assertFits(TextView text){Layout layout=text.getLayout();assertNotNull(layout);int width=text.getWidth()-text.getCompoundPaddingLeft()-text.getCompoundPaddingRight();for(int index=0;index<layout.getLineCount();index++)assertTrue("The visible name must fit its own box",layout.getLineMax(index)<=width+1);assertTrue(layout.getHeight()<=text.getHeight()-text.getCompoundPaddingTop()-text.getCompoundPaddingBottom()+1);}
}
