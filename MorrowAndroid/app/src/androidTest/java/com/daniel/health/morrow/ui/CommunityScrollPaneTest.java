package com.daniel.health.morrow.ui;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.MainActivity;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Synthetic component fixture only. Never accesses a logged-in account, network, or records. */
@RunWith(AndroidJUnit4.class)
public final class CommunityScrollPaneTest {
    private ActivityScenario<MainActivity> host;
    private Fixture fixture;
    @Before public void isolatedPackageOnly(){
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e",context.getPackageName());
        assertEquals("http://10.0.2.2:18090/",BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
    }
    @After public void close(){if(host!=null)host.close();}

    @Test public void pullAtTopRefreshesExactlyOnceOnlyOnReleaseAndBusyBlocksDuplicates(){
        launch(1f);host.onActivity(activity->{
            down();move(0,160);assertEquals(0,fixture.calls.get());assertEquals(View.VISIBLE,fixture.indicator().getVisibility());
            up(0,160);assertEquals(1,fixture.calls.get());assertEquals(View.VISIBLE,fixture.indicator().getVisibility());
            assertEquals(0,fixture.scroll.getScrollY());assertEquals(0f,fixture.scroll.getTranslationY(),.01f);
            pull(0,170);assertEquals(1,fixture.calls.get());fixture.pane.setBusy(false);
            assertEquals(View.GONE,fixture.indicator().getVisibility());pull(0,170);assertEquals(2,fixture.calls.get());fixture.pane.setBusy(false);
        });
    }
    @Test public void shortPullAndCancelledPullDoNotRefreshOrLeaveTranslatedContent(){
        launch(1f);host.onActivity(activity->{
            pull(0,38);assertEquals(0,fixture.calls.get());assertRest();
            down();move(0,170);send(MotionEvent.ACTION_CANCEL,0,170);assertEquals(0,fixture.calls.get());assertRest();
        });
    }
    @Test public void aGestureStartedBelowTheTopCannotBecomeRefreshAfterReachingTop(){
        launch(1f);host.onActivity(activity->{
            fixture.scroll.scrollTo(0,d(500));down();fixture.scroll.scrollTo(0,0);move(0,220);up(0,220);
            assertEquals(0,fixture.calls.get());assertEquals(View.GONE,fixture.indicator().getVisibility());
        });
    }
    @Test public void horizontalGestureCannotTurnIntoRefresh(){
        launch(1f);host.onActivity(activity->{
            down();move(110,8);move(130,190);up(130,190);assertEquals(0,fixture.calls.get());assertRest();
        });
    }
    @Test public void upwardGestureCannotTurnIntoRefresh(){
        launch(1f);host.onActivity(activity->{
            down();move(0,-50);move(0,190);up(0,190);assertEquals(0,fixture.calls.get());assertEquals(View.GONE,fixture.indicator().getVisibility());
        });
    }
    @Test public void multiplePointersCancelAnOtherwiseEligiblePull(){
        launch(1f);host.onActivity(activity->{
            down();move(0,100);
            MotionEvent.PointerProperties first=new MotionEvent.PointerProperties(),second=new MotionEvent.PointerProperties();
            first.id=0;first.toolType=MotionEvent.TOOL_TYPE_FINGER;second.id=1;second.toolType=MotionEvent.TOOL_TYPE_FINGER;
            MotionEvent.PointerCoords a=new MotionEvent.PointerCoords(),b=new MotionEvent.PointerCoords();a.x=d(150);a.y=d(170);a.pressure=1;a.size=1;b.x=d(190);b.y=d(170);b.pressure=1;b.size=1;
            MotionEvent event=MotionEvent.obtain(fixture.downTime,fixture.downTime+80,MotionEvent.ACTION_POINTER_DOWN|(1<<MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,new MotionEvent.PointerProperties[]{first,second},new MotionEvent.PointerCoords[]{a,b},0,0,1,1,0,0,0,0);
            try{fixture.scroll.dispatchTouchEvent(event);}finally{event.recycle();}
            move(0,190);up(0,190);assertEquals(0,fixture.calls.get());assertRest();
        });
    }
    @Test public void inactiveDeniedBusyAndReleasedComponentsNeverRefresh(){
        launch(1f);host.onActivity(activity->{
            fixture.pane.setActive(false);pull(0,180);assertEquals(0,fixture.calls.get());
            fixture.pane.setActive(true);fixture.allowed.set(false);pull(0,180);assertEquals(0,fixture.calls.get());
            fixture.allowed.set(true);fixture.pane.setBusy(true);pull(0,180);assertEquals(0,fixture.calls.get());
            fixture.pane.setBusy(false);fixture.pane.release();pull(0,180);assertEquals(0,fixture.calls.get());assertRest();
        });
    }
    @Test public void completionInsideTheRefreshCallbackDoesNotReopenTheIndicator(){
        launch(1f);host.onActivity(activity->{
            fixture.completeImmediately=true;pull(0,180);assertEquals(1,fixture.calls.get());assertRest();
            pull(0,180);assertEquals(2,fixture.calls.get());assertRest();
        });
    }
    @Test public void accessibilityRefreshWorksWithoutTheRemovedToolbarButton(){
        launch(1f);host.onActivity(activity->{
            AccessibilityNodeInfo info=fixture.scroll.createAccessibilityNodeInfo();int action=0;
            for(AccessibilityNodeInfo.AccessibilityAction candidate:info.getActionList())if("새로고침".contentEquals(candidate.getLabel()==null?"":candidate.getLabel()))action=candidate.getId();
            assertNotEquals(0,action);assertTrue(fixture.scroll.performAccessibilityAction(action,null));assertEquals(1,fixture.calls.get());
            assertFalse(fixture.scroll.performAccessibilityAction(action,null));assertEquals(View.VISIBLE,fixture.indicator().getVisibility());fixture.pane.setBusy(false);
            fixture.allowed.set(false);assertFalse(fixture.scroll.performAccessibilityAction(action,null));assertEquals(1,fixture.calls.get());
        });
    }
    @Test public void scrollingShowsAFloatingUpArrowAndClickReturnsToTop() throws Exception {
        launch(1f);host.onActivity(activity->{assertEquals(View.GONE,fixture.top().getVisibility());fixture.scroll.scrollTo(0,d(800));});idle();
        host.onActivity(activity->{
            assertEquals(View.VISIBLE,fixture.top().getVisibility());assertTrue(fixture.top().getHeight()>=d(48));
            assertTrue(fixture.top().getBottom()<=fixture.pane.getHeight());assertEquals("맨 위로",fixture.top().getContentDescription());
        });capture("community-scroll-up-arrow.png");host.onActivity(activity->fixture.top().performClick());idle();
        host.onActivity(activity->{assertEquals(0,fixture.scroll.getScrollY());assertEquals(View.GONE,fixture.top().getVisibility());assertEquals(0,fixture.calls.get());});
    }
    @Test public void externalScrollListenerAndLargeFontNarrowLayoutRemainUsable(){
        launch(1.8f);host.onActivity(activity->{
            fixture.scroll.setOnScrollChangeListener((v,x,y,ox,oy)->fixture.scrollChanges.incrementAndGet());fixture.scroll.scrollTo(0,d(700));
        });idle();host.onActivity(activity->{
            assertTrue(fixture.scrollChanges.get()>0);assertEquals(View.VISIBLE,fixture.top().getVisibility());
            assertTrue(fixture.pane.getWidth()<=d(320));assertTrue(fixture.top().getLeft()>=0);assertTrue(fixture.top().getRight()<=fixture.pane.getWidth());
            fixture.pane.setActive(false);
        });idle();host.onActivity(activity->assertEquals(View.GONE,fixture.top().getVisibility()));
    }
    @Test public void hidingOrDetachingWhileRefreshingStopsTheIndicator(){
        launch(1f);host.onActivity(activity->{
            pull(0,180);assertEquals(1,fixture.calls.get());fixture.pane.setVisibility(View.GONE);assertEquals(View.GONE,fixture.indicator().getVisibility());
            fixture.pane.setVisibility(View.VISIBLE);fixture.pane.setBusy(false);pull(0,180);assertEquals(2,fixture.calls.get());
            fixture.root.removeView(fixture.pane);assertEquals(View.GONE,fixture.indicator().getVisibility());
            pull(0,180);assertEquals(2,fixture.calls.get());
        });
    }
    @Test public void revealingAClickableChildKeepsItAboveTheFloatingArrow(){
        launch(1f);host.onActivity(activity->{
            fixture.scroll.scrollTo(0,d(500));LinearLayout body=(LinearLayout)fixture.scroll.getChildAt(0);View target=body.getChildAt(10);
            Rect requested=new Rect();target.getDrawingRect(requested);body.offsetDescendantRectToMyCoords(target,requested);
            assertTrue(fixture.scroll.requestChildRectangleOnScreen(body,requested,true));
            int targetBottom=target.getBottom()-fixture.scroll.getScrollY();
            assertTrue("Reveal/focus requests must leave the overlay area unobstructed",targetBottom<=fixture.pane.getHeight()-d(80));
            assertTrue("Ordinary finger/programmatic scrolling is not forced into the reserved area",fixture.scroll.getScrollY()>d(500));
        });idle();host.onActivity(activity->{
            assertEquals(View.VISIBLE,fixture.top().getVisibility());LinearLayout body=(LinearLayout)fixture.scroll.getChildAt(0);View target=body.getChildAt(10);
            Rect shown=new Rect(),arrow=new Rect();assertTrue(target.getGlobalVisibleRect(shown));assertTrue(fixture.top().getGlobalVisibleRect(arrow));
            assertTrue("The target must be completely above the floating arrow",shown.bottom<arrow.top);
        });
    }
    @Test public void anUnclaimedTapUsesPerformClickButChildTapsAndPullsDoNot(){
        launch(1f);host.onActivity(activity->{
            AtomicInteger clicks=new AtomicInteger();fixture.scroll.setOnClickListener(view->clicks.incrementAndGet());
            down();up(0,0);assertEquals("A clickable child keeps its own tap",0,clicks.get());
            long time=SystemClock.uptimeMillis();MotionEvent down=MotionEvent.obtain(time,time,MotionEvent.ACTION_DOWN,d(150),d(70),0);
            MotionEvent up=MotionEvent.obtain(time,time+40,MotionEvent.ACTION_UP,d(150),d(70),0);
            try{fixture.scroll.onTouchEvent(down);fixture.scroll.onTouchEvent(up);}finally{down.recycle();up.recycle();}
            assertEquals(1,clicks.get());assertEquals(0,fixture.calls.get());
            pull(0,180);assertEquals(1,clicks.get());assertEquals(1,fixture.calls.get());fixture.pane.setBusy(false);
        });
    }
    private void launch(float scale){host=ActivityScenario.launch(MainActivity.class);host.onActivity(activity->fixture=new Fixture(activity,scale));idle();}
    private int d(int value){return DesignUi.dp(fixture.pane.getContext(),value);}
    private void assertRest(){assertEquals(View.GONE,fixture.indicator().getVisibility());assertEquals(0f,fixture.scroll.getTranslationY(),.01f);}
    private void down(){fixture.downTime=SystemClock.uptimeMillis();send(MotionEvent.ACTION_DOWN,0,0);}
    private void move(int x,int y){send(MotionEvent.ACTION_MOVE,x,y);}
    private void up(int x,int y){send(MotionEvent.ACTION_UP,x,y);}
    private void pull(int x,int y){down();move(x,y/2);move(x,y);up(x,y);}
    private void send(int action,int x,int y){MotionEvent event=MotionEvent.obtain(fixture.downTime,fixture.downTime+60,action,d(150+x),d(70+y),0);try{fixture.scroll.dispatchTouchEvent(event);}finally{event.recycle();}}
    private static void idle(){InstrumentationRegistry.getInstrumentation().waitForIdleSync();SystemClock.sleep(320);InstrumentationRegistry.getInstrumentation().waitForIdleSync();}
    private static void capture(String name)throws Exception{
        if(!"true".equals(InstrumentationRegistry.getArguments().getString("captureCommunityScroll")))return;
        Bitmap bitmap=InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();assertNotNull(bitmap);
        try(FileOutputStream output=new FileOutputStream(new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(),name))){assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,output));}finally{bitmap.recycle();}
    }
    private static final class Fixture{
        final FrameLayout root;final CommunityScrollPane pane;final ScrollView scroll;
        final AtomicBoolean allowed=new AtomicBoolean(true);final AtomicInteger calls=new AtomicInteger(),scrollChanges=new AtomicInteger();
        boolean completeImmediately;long downTime;
        Fixture(MainActivity activity,float scale){
            Configuration configuration=new Configuration(activity.getResources().getConfiguration());configuration.fontScale=scale;
            ContextThemeWrapper context=new ContextThemeWrapper(activity,activity.getTheme());context.applyOverrideConfiguration(configuration);
            root=new FrameLayout(activity);root.setBackgroundColor(DesignUi.BG);activity.setContentView(root);
            pane=new CommunityScrollPane(context,"fixture",allowed::get,()->{calls.incrementAndGet();if(completeImmediately)paneBusy(false);});
            scroll=pane.scroll();LinearLayout body=DesignUi.column(context);body.setPadding(DesignUi.dp(context,20),0,DesignUi.dp(context,20),DesignUi.dp(context,80));
            for(int i=0;i<35;i++){TextView row=DesignUi.text(context,"가상 커뮤니티 글 "+(i+1),16,DesignUi.INK,true);row.setBackground(DesignUi.round(context,DesignUi.WHITE,14,0));row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(DesignUi.dp(context,18),0,0,0);row.setClickable(true);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,DesignUi.dp(context,80));p.topMargin=DesignUi.dp(context,10);body.addView(row,p);}
            scroll.addView(body);FrameLayout.LayoutParams size=new FrameLayout.LayoutParams(DesignUi.dp(context,320),DesignUi.dp(context,480),Gravity.TOP|Gravity.CENTER_HORIZONTAL);size.topMargin=DesignUi.dp(context,90);root.addView(pane,size);pane.setActive(true);
        }
        void paneBusy(boolean value){pane.setBusy(value);}
        View indicator(){return pane.findViewWithTag("fixture-pull-indicator");}
        View top(){return pane.findViewWithTag("fixture-scroll-top");}
    }
}
