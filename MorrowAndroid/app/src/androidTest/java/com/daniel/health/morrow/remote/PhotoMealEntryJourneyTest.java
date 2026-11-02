package com.daniel.health.morrow.remote;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.PhotoMealActivity;
import com.daniel.health.morrow.PhotoMealFragment;
import com.daniel.health.morrow.RecordActivity;
import com.daniel.health.morrow.LiveState;
import com.daniel.health.morrow.data.RecordSaveEvent;
import com.daniel.health.morrow.ui.DesignUi.SegmentControl;
import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Disposable session only; input modes share the editor and propagate existing caller result semantics. */
@RunWith(AndroidJUnit4.class)
public final class PhotoMealEntryJourneyTest {
    private ActivityScenario<RecordActivity> scenario;
    private Field gatewayField;
    private HealthGateway previous;
    private MemoryStore store;
    private Context context;

    @Before public void installIsolatedSession() throws Exception {
        context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e",context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        store=new MemoryStore();JsonObject member=new JsonObject();member.addProperty("id",17);member.addProperty("dailyCalorieGoal",2000);
        store.replace(new SessionSnapshot("photo-entry-fixture",17,"synthetic-access","synthetic-refresh",
                System.currentTimeMillis()+3600000,System.currentTimeMillis()+7200000,member));
        HealthGateway isolated=new HealthGateway("http://127.0.0.1:9/",true,store,new Handler(Looper.getMainLooper())::post);
        gatewayField=HealthGateway.class.getDeclaredField("instance");gatewayField.setAccessible(true);
        onMain(()->{try{previous=(HealthGateway)gatewayField.get(null);gatewayField.set(null,isolated);}catch(Exception e){throw new AssertionError(e);}});
    }
    @After public void restoreGateway() {
        onMain(()->{for(Activity activity:new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)))
            if(activity instanceof PhotoMealActivity)activity.finish();});
        if(scenario!=null)scenario.close();
        if(gatewayField!=null)onMain(()->{try{gatewayField.set(null,previous);}catch(Exception e){throw new AssertionError(e);}});
        if(store!=null)store.clear();
    }
    @Test public void newMealEntryCarriesDateAndMealAndCancellationPreservesSearchDraft() {
        scenario=ActivityScenario.launch(new Intent(context,RecordActivity.class).putExtra("type","FOOD").putExtra("date","2026-10-01"));
        scenario.onActivity(activity->{
            EditText query=activity.getWindow().getDecorView().findViewWithTag("record-input-query");query.setText("햄버거");
            SegmentControl modes=activity.getWindow().getDecorView().findViewWithTag("record-entry-mode");
            assertEquals(3,modes.getChildCount());assertTrue(modes.getChildAt(1).performClick());
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        PhotoMealFragment child=awaitPhotoFragment();
        scenario.onActivity(activity->{
            assertSame(activity,child.getActivity());
            assertEquals("2026-10-01",child.getArguments().getString("date"));
            assertEquals("BREAKFAST",child.getArguments().getString("mealType"));
            assertNotNull(activity.getWindow().getDecorView().findViewWithTag("photo-source-gallery"));
            assertNotNull(activity.getWindow().getDecorView().findViewWithTag("photo-source-camera"));
            ((SegmentControl)activity.getWindow().getDecorView().findViewWithTag("record-entry-mode")).getChildAt(0).performClick();
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        scenario.onActivity(activity->{
            EditText query=activity.getWindow().getDecorView().findViewWithTag("record-input-query");assertEquals("햄버거",query.getText().toString());
            assertNull(activity.getWindow().getDecorView().findViewWithTag("record-photo-entry"));
            assertSame(child,activity.getSupportFragmentManager().findFragmentByTag(PhotoMealFragment.TAG));
        });
        assertNoSeparatePhotoActivity();
        assertTrue(store.current()!=null);
    }
    @Test public void existingMealEditDoesNotCreateAnAccidentalMultiRecordPhotoPath() {
        JsonObject existing=new JsonObject();existing.addProperty("id",81);existing.addProperty("foodName","Existing fixture");
        existing.addProperty("mealType","LUNCH");existing.addProperty("amount",120);existing.addProperty("foodMasterId",7);
        existing.addProperty("amountUnit","g");existing.addProperty("calories",200);
        existing.addProperty("carbohydrate",20);existing.addProperty("protein",10);existing.addProperty("fat",5);
        scenario=ActivityScenario.launch(new Intent(context,RecordActivity.class).putExtra("type","FOOD").putExtra("date","2026-10-01").putExtra("record",existing.toString()));
        scenario.onActivity(activity->{assertNull(activity.getWindow().getDecorView().findViewWithTag("record-photo-entry"));assertEquals(2,((SegmentControl)activity.getWindow().getDecorView().findViewWithTag("record-entry-mode")).getChildCount());});
        scenario.recreate();scenario.onActivity(activity->{assertNull(activity.getSupportFragmentManager().findFragmentByTag(PhotoMealFragment.TAG));assertEquals(2,((SegmentControl)activity.getWindow().getDecorView().findViewWithTag("record-entry-mode")).getChildCount());});
    }
    @Test public void successfulPhotoResultPropagatesToCallerForRecordRefresh() {
        scenario=ActivityScenario.launchActivityForResult(new Intent(context,RecordActivity.class)
                .putExtra("type","FOOD").putExtra("date","2026-10-01"));
        scenario.onActivity(activity->((SegmentControl)activity.getWindow().getDecorView().findViewWithTag("record-entry-mode")).getChildAt(1).performClick());
        awaitPhotoFragment();
        scenario.onActivity(activity->activity.onPhotoFinished(true,false,LocalDate.of(2026,10,1)));
        assertEquals("Successful inline results must refresh the existing LiveActivity caller",
                Activity.RESULT_OK,scenario.getResult().getResultCode());
        Intent result=scenario.getResult().getResultData();assertNotNull(result);
        assertNotNull(RecordSaveEvent.fromJson(result.getStringExtra(RecordSaveEvent.RESULT_EXTRA)));
    }
    @Test public void uncertainPhotoResultKeepsUncertaintyAndDateWithoutClaimingSuccess() {
        scenario=ActivityScenario.launchActivityForResult(new Intent(context,RecordActivity.class)
                .putExtra("type","FOOD").putExtra("date","2026-10-01"));
        scenario.onActivity(activity->((SegmentControl)activity.getWindow().getDecorView().findViewWithTag("record-entry-mode")).getChildAt(1).performClick());
        awaitPhotoFragment();
        scenario.onActivity(activity->activity.onPhotoFinished(false,true,LocalDate.of(2026,10,1)));
        Intent result=scenario.getResult().getResultData();assertNotNull(result);
        assertTrue(result.getBooleanExtra("photoSaveUncertain",false));
        assertEquals("2026-10-01",result.getStringExtra("photoRecordDate"));
        assertFalse("Uncertain writes must never become a save animation",result.hasExtra(RecordSaveEvent.RESULT_EXTRA));
        onMain(()->{
            // No gateway is initialized: this status assertion must not issue HTTP or missions.
            LiveState state=new LiveState();state.recordSaved=true;state.recordChanged(false);
            assertFalse("An ambiguous result must never become a saved-success banner",state.recordSaved);
        });
    }
    private PhotoMealFragment awaitPhotoFragment(){
        long end=SystemClock.uptimeMillis()+5000;AtomicReference<PhotoMealFragment> found=new AtomicReference<>();
        do{
            scenario.onActivity(activity->found.set((PhotoMealFragment)activity.getSupportFragmentManager().findFragmentByTag(PhotoMealFragment.TAG)));
            if(found.get()!=null)return found.get();SystemClock.sleep(50);
        }while(SystemClock.uptimeMillis()<end);
        throw new AssertionError("Photo panel should appear inside the current record activity");
    }
    private static void assertNoSeparatePhotoActivity(){
        onMain(()->{for(Activity activity:ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))assertFalse(activity instanceof PhotoMealActivity);});
    }
    private static void onMain(Runnable action){InstrumentationRegistry.getInstrumentation().runOnMainSync(action);}
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        public synchronized SessionSnapshot current(){return value;}
        public synchronized void replace(SessionSnapshot next){value=next;}
        public synchronized boolean replaceIfCurrent(SessionSnapshot expected,SessionSnapshot next){if(value==null||!value.sameTokens(expected))return false;value=next;return true;}
        public synchronized boolean clearIfCurrent(SessionSnapshot expected){if(value==null||!value.sameTokens(expected))return false;value=null;return true;}
        public synchronized SessionSnapshot clear(){SessionSnapshot old=value;value=null;return old;}
        public boolean lastClearWasPersistent(){return true;}
    }
}
