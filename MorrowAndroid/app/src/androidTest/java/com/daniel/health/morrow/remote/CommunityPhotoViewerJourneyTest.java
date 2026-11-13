package com.daniel.health.morrow.remote;

import static org.junit.Assert.*;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static org.hamcrest.Matchers.is;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.MainActivity;
import com.daniel.health.morrow.ui.CommunityPhotoViewer;
import com.daniel.health.morrow.ui.ZoomablePhotoView;
import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Isolated native viewer with synthetic pixels; no real photo, login store, AI, or health writes. */
@RunWith(AndroidJUnit4.class)
public final class CommunityPhotoViewerJourneyTest {
    private Context context;private ActivityScenario<MainActivity> host;private MockWebServer server;private View viewerRoot;
    private HealthGateway gateway;private MemoryStore sessions;private byte[] jpeg;
    private final AtomicInteger calls=new AtomicInteger(),unexpected=new AtomicInteger();
    private final CountDownLatch received=new CountDownLatch(1),release=new CountDownLatch(1);
    private volatile boolean failFirst,delay;
    @Before public void syntheticSessionAndImageOnly() throws Exception {
        context=InstrumentationRegistry.getInstrumentation().getTargetContext();assertEquals("com.daniel.health.morrow.e2e",context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        Bitmap pixels=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888);pixels.eraseColor(Color.rgb(75,146,122));ByteArrayOutputStream bytes=new ByteArrayOutputStream();assertTrue(pixels.compress(Bitmap.CompressFormat.JPEG,90,bytes));jpeg=bytes.toByteArray();pixels.recycle();
        server=new MockWebServer();server.setDispatcher(new Dispatcher(){@Override public MockResponse dispatch(RecordedRequest request){
            if(!"GET".equals(request.getMethod())||!"/api/members/17/community/posts/301/image".equals(request.getPath())){unexpected.incrementAndGet();return new MockResponse().setResponseCode(400);}
            int count=calls.incrementAndGet();received.countDown();if(delay)try{release.await(6,TimeUnit.SECONDS);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
            if(failFirst&&count==1)return new MockResponse().setResponseCode(503).setHeader("Content-Type","application/json").setBody("{}");
            return new MockResponse().setHeader("Content-Type","image/jpeg").setBody(new Buffer().write(jpeg));
        }});server.start();assertEquals("localhost",server.url("/").host());sessions=new MemoryStore();JsonObject member=new JsonObject();member.addProperty("id",17);member.addProperty("name","합성 사용자");
        sessions.replace(new SessionSnapshot("synthetic-photo-viewer",17,"synthetic-access","synthetic-refresh",System.currentTimeMillis()+3600000,System.currentTimeMillis()+7200000,member));
        gateway=new HealthGateway(server.url("/").toString(),true,sessions,new Handler(Looper.getMainLooper())::post);host=ActivityScenario.launch(MainActivity.class);
    }
    @After public void releaseOnlyTheFixture() throws Exception {release.countDown();if(host!=null)host.close();if(sessions!=null)sessions.clear();if(server!=null)server.shutdown();assertEquals(0,unexpected.get());}
    @Test public void fullSizeViewerRetriesThenZoomsAndFitsWithoutOpeningAnotherApp() throws Exception {
        failFirst=true;open();await(()->shown("community-photo-retry"),"Visible image retry");assertEquals(1,calls.get());
        tap("community-photo-retry");await(()->zoom().getDrawable()!=null,"Synthetic photo rendered");assertEquals(2,calls.get());
        onView(withTagValue(is((Object)"community-photo-viewer"))).inRoot(isDialog()).check((view,error)->{if(error!=null)throw error;assertTrue(view.getHeight()>context.getResources().getDisplayMetrics().heightPixels*.8f);});
        tap("community-photo-zoom-in");assertTrue(zoom().relativeScale()>1f);tap("community-photo-fit");assertEquals(1f,zoom().relativeScale(),.01f);
        capture("community-photo-fullscreen-after.png");tap("community-photo-close");await(()->!shown("community-photo-viewer"),"Viewer closed");assertEquals(2,calls.get());
    }
    @Test public void dismissingAnInFlightImageDoesNotReviveAClosedViewer() throws Exception {
        delay=true;open();assertTrue(received.await(5,TimeUnit.SECONDS));tap("community-photo-close");release.countDown();
        await(()->!shown("community-photo-viewer"),"Closed loading viewer");SystemClock.sleep(200);assertFalse(shown("community-photo-viewer"));assertEquals(1,calls.get());
    }
    @Test public void stoppingTheHostDismissesTheViewerAndNeverRestartsItsRead() throws Exception {
        open();await(()->zoom().getDrawable()!=null,"Photo rendered before background");host.moveToState(androidx.lifecycle.Lifecycle.State.CREATED);
        host.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED);assertFalse(shown("community-photo-viewer"));assertEquals(1,calls.get());
    }
    @Test public void losingTheSessionDuringLoadingClosesEvenWithoutAGatewayCallback() throws Exception {
        delay=true;open();assertTrue(received.await(5,TimeUnit.SECONDS));sessions.clear();
        await(()->!shown("community-photo-viewer"),"Invalid session closes loading viewer");release.countDown();assertEquals(1,calls.get());
    }
    @Test public void losingTheSessionRemovesAnAlreadyDisplayedPhoto() throws Exception {
        open();await(()->zoom().getDrawable()!=null,"Photo rendered before session invalidation");sessions.clear();
        await(()->!shown("community-photo-viewer"),"Invalid session removes photo");assertEquals(1,calls.get());
    }
    private void open(){host.onActivity(activity->CommunityPhotoViewer.show(activity,gateway.community(),301,gateway.sessionValidity()));onView(withTagValue(is((Object)"community-photo-viewer"))).inRoot(isDialog()).check((view,error)->{if(error!=null)throw error;viewerRoot=view;});}
    private void tap(String tag){onView(withTagValue(is((Object)tag))).inRoot(isDialog()).perform(click());}
    private boolean shown(String tag){final boolean[] result={false};InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{View view=viewerRoot==null?null:viewerRoot.findViewWithTag(tag);result[0]=view!=null&&view.isAttachedToWindow()&&view.isShown();});return result[0];}
    private ZoomablePhotoView zoom(){final ZoomablePhotoView[] result={null};onView(withTagValue(is((Object)"community-photo-zoom"))).inRoot(isDialog()).check((view,error)->{if(error!=null)throw error;result[0]=(ZoomablePhotoView)view;});return result[0];}
    private void capture(String name) throws Exception {Bitmap screen=InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();assertNotNull(screen);try(FileOutputStream output=new FileOutputStream(new File(context.getExternalFilesDir(null),name))){assertTrue(screen.compress(Bitmap.CompressFormat.PNG,100,output));}finally{screen.recycle();}}
    private static void await(BooleanSupplier condition,String message){long end=SystemClock.uptimeMillis()+7000;while(SystemClock.uptimeMillis()<end){if(condition.getAsBoolean())return;SystemClock.sleep(60);}fail(message);}
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        @Override public synchronized SessionSnapshot current(){return value;}
        @Override public synchronized void replace(SessionSnapshot next){value=next;}
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected,SessionSnapshot next){if(value==null||!value.sameTokens(expected))return false;value=next;return true;}
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected){if(value==null||!value.sameSession(expected))return false;value=null;return true;}
        @Override public synchronized SessionSnapshot clear(){SessionSnapshot previous=value;value=null;return previous;}
    }
}
