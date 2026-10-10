package com.daniel.health.morrow.remote;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.RecordActivity;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Actual activity/input watcher with memory-only session and synthetic asynchronous estimates.
 * No HTTP, persistent session, user record, device setting or database is changed. */
@RunWith(AndroidJUnit4.class)
public final class ExerciseEditorPreviewJourneyTest {
    private ActivityScenario<RecordActivity> scenario;
    private Field gatewayField;
    private HealthGateway previousGateway;
    private MemoryStore store;
    private final AtomicInteger estimates=new AtomicInteger();
    private ApiError nextError;

    @Before public void openDisposableEditor() throws Exception {
        Context target=InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e",target.getPackageName());
        assertEquals("http://10.0.2.2:18090/",BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        store=new MemoryStore();
        JsonObject member=new JsonObject();member.addProperty("id",17);
        long now=System.currentTimeMillis();
        store.replace(new SessionSnapshot("exercise-memory-only",17,"synthetic-access-never-sent",
                "synthetic-refresh-never-sent",now+3600000,now+7200000,member));
        Handler main=new Handler(Looper.getMainLooper());
        HealthGateway fixture=new HealthGateway(BuildConfig.API_BASE_URL,true,store,main::post);
        gatewayField=HealthGateway.class.getDeclaredField("instance");gatewayField.setAccessible(true);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            try {previousGateway=(HealthGateway)gatewayField.get(null);gatewayField.set(null,fixture);}
            catch(IllegalAccessException failure){throw new AssertionError(failure);}
        });
        // Empty minutes prevents any production request before installing the synthetic estimator.
        JsonObject record=new JsonObject();record.addProperty("id",41);record.addProperty("exerciseMasterId",7);
        record.addProperty("exerciseName","걷기 · 검사 자료");record.addProperty("duration","");record.addProperty("caloriesBurned",0);
        scenario=ActivityScenario.launch(new Intent(target,RecordActivity.class).putExtra("type","EXERCISE")
                .putExtra("date",LocalDate.now().toString()).putExtra("record",record.toString()));
        scenario.onActivity(activity->{
            RecordActivity.Editor editor=new ViewModelProvider(activity).get(RecordActivity.Editor.class);
            ExerciseCaloriePreview previous=(ExerciseCaloriePreview)get(editor,"exercisePreviewController");previous.stop();
            @SuppressWarnings("unchecked") MutableLiveData<ExerciseCaloriePreview.Snapshot> output=
                    (MutableLiveData<ExerciseCaloriePreview.Snapshot>)get(editor,"exercisePreview");
            ExerciseCaloriePreview controller=new ExerciseCaloriePreview((action,delay)->{
                main.postDelayed(action,delay);return ()->main.removeCallbacks(action);
            },(body,callback)->{
                estimates.incrementAndGet();
                Runnable response=()->{
                    if(nextError!=null){ApiError error=nextError;nextError=null;callback.onError(error);return;}
                    JsonObject value=new JsonObject();value.addProperty("exerciseMasterId",body.get("exerciseMasterId").getAsLong());
                    value.addProperty("durationMinutes",body.get("durationMinutes").getAsInt());
                    value.addProperty("estimatedCalories",body.get("durationMinutes").getAsInt()*7);
                    value.addProperty("bodyWeightUsed",70);callback.onSuccess(value);
                };
                main.postDelayed(response,25);return ()->main.removeCallbacks(response);
            },fixture.sessionValidity(),output::setValue);
            set(editor,"exercisePreviewController",controller);
        });
    }

    @After public void closeOnlyFixture() {
        try {if(scenario!=null)scenario.close();}
        finally {
            if(gatewayField!=null)InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
                try {gatewayField.set(null,previousGateway);}catch(IllegalAccessException failure){throw new AssertionError(failure);}
            });
            if(store!=null)store.clear();
        }
    }

    @Test public void timeWatcherAutomaticallyUpdatesWithoutReplacingFieldFocusOrCursor() {
        scenario.onActivity(activity->{assertNoCalculateButton(root(activity));duration(activity).setText("20");});
        awaitValue("140 kcal");
        scenario.onActivity(activity->{
            View root=root(activity);EditText field=duration(activity);View card=root.findViewWithTag("exercise-calorie-preview");
            TextView value=calories(activity);
            assertTrue(field.requestFocus());field.setSelection(1);field.getText().insert(1,"0"); // 20 -> 200.
            assertEquals("200",field.getText().toString());assertEquals(2,field.getSelectionStart());
            assertTrue(field.hasFocus());assertSame(field,duration(activity));assertSame(value,calories(activity));
            assertSame(card,root.findViewWithTag("exercise-calorie-preview"));
            assertEquals("— kcal",value.getText().toString());
            assertTrue(root.findViewWithTag("record-save").isEnabled());
        });
        awaitValue("1400 kcal");
        scenario.onActivity(activity->{assertTrue(duration(activity).hasFocus());assertEquals(2,duration(activity).getSelectionStart());});
        assertEquals(2,estimates.get());captureIfRequested();
    }

    @Test public void rapidInputIsMergedAndInvalidOrEmptyTimeClearsThePreviousResult() {
        scenario.onActivity(activity->{duration(activity).setText("2");duration(activity).setText("20");duration(activity).setText("30");});
        awaitValue("210 kcal");assertEquals(1,estimates.get());
        for(String invalid:new String[]{"","0","2.5","1441"}){
            scenario.onActivity(activity->{duration(activity).setText(invalid);assertEquals("— kcal",calories(activity).getText().toString());});
        }
        idleFor(350);assertEquals(1,estimates.get());
        scenario.onActivity(activity->assertTrue(root(activity).findViewWithTag("record-save").isEnabled()));
    }

    @Test public void recreationKeepsEnteredTimeAndRequestsANewDateScopedPreview() {
        scenario.onActivity(activity->duration(activity).setText("30"));awaitValue("210 kcal");
        scenario.recreate();awaitValue("210 kcal");
        scenario.onActivity(activity->{assertEquals("30",duration(activity).getText().toString());assertNoCalculateButton(root(activity));});
        assertEquals(2,estimates.get());
    }

    @Test public void previewFailureDoesNotBlockSavingOrClaimAnAmbiguousSave() {
        scenario.onActivity(activity->{nextError=new ApiError(422,"WEIGHT_MISSING","운동일 이전의 체중 기록이 없습니다.");duration(activity).setText("20");});
        awaitDetail("운동일 이전의 체중 기록이 없습니다.");
        scenario.onActivity(activity->{
            assertEquals("— kcal",calories(activity).getText().toString());
            assertFalse(detail(activity).getText().toString().contains("저장 여부"));
            assertTrue(duration(activity).isEnabled());assertTrue(root(activity).findViewWithTag("record-save").isEnabled());
            assertEquals(false,get(new ViewModelProvider(activity).get(RecordActivity.Editor.class),"busy"));
        });
        scenario.onActivity(activity->duration(activity).setText("21"));awaitValue("147 kcal");
    }

    @Test public void failedSaveRestartsAPreviewCancelledWhileItWasLoading() {
        scenario.onActivity(activity->{
            duration(activity).setText("20");
            RecordActivity.Editor editor=new ViewModelProvider(activity).get(RecordActivity.Editor.class);
            ((ExerciseCaloriePreview)get(editor,"exercisePreviewController")).stop();set(editor,"busy",true);
            // Exercise the real save-failure state callback, without issuing a save or any HTTP.
            try {
                java.lang.reflect.Method method=editor.getClass().getDeclaredMethod("saveCallback");method.setAccessible(true);
                @SuppressWarnings("unchecked") HealthGateway.Callback<JsonObject> callback=(HealthGateway.Callback<JsonObject>)method.invoke(editor);
                callback.onError(new ApiError(503,"SYNTHETIC_SAVE_FAILURE","검사 자료의 저장 실패"));
            }catch(Exception failure){throw new AssertionError(failure);}
        });
        awaitValue("140 kcal");assertEquals(1,estimates.get());
        scenario.onActivity(activity->{assertEquals("20",duration(activity).getText().toString());assertTrue(root(activity).findViewWithTag("record-save").isEnabled());});
    }

    @Test public void failedSaveWhileStoppedWaitsForResumeBeforeRestartingThePreview() {
        java.util.concurrent.atomic.AtomicReference<HealthGateway.Callback<JsonObject>> saveFailure=
                new java.util.concurrent.atomic.AtomicReference<>();
        scenario.onActivity(activity->{
            duration(activity).setText("20");
            RecordActivity.Editor editor=new ViewModelProvider(activity).get(RecordActivity.Editor.class);
            ((ExerciseCaloriePreview)get(editor,"exercisePreviewController")).stop();set(editor,"busy",true);
            try {
                java.lang.reflect.Method method=editor.getClass().getDeclaredMethod("saveCallback");method.setAccessible(true);
                @SuppressWarnings("unchecked") HealthGateway.Callback<JsonObject> callback=
                        (HealthGateway.Callback<JsonObject>)method.invoke(editor);
                saveFailure.set(callback);
            }catch(Exception failure){throw new AssertionError(failure);}
        });
        scenario.moveToState(Lifecycle.State.CREATED); // onStop has run; the editor remains alive.
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->
                saveFailure.get().onError(new ApiError(503,"SYNTHETIC_SAVE_FAILURE","검사 자료의 저장 실패")));
        idleFor(400);
        assertEquals("An off-screen save failure must not start a preview request",0,estimates.get());
        scenario.moveToState(Lifecycle.State.RESUMED);
        awaitValue("140 kcal");idleFor(350);
        assertEquals("Resuming must restart the cancelled preview exactly once",1,estimates.get());
        scenario.onActivity(activity->{
            assertEquals("20",duration(activity).getText().toString());
            assertTrue(root(activity).findViewWithTag("record-save").isEnabled());
            assertEquals(false,get(new ViewModelProvider(activity).get(RecordActivity.Editor.class),"busy"));
        });
    }

    private void awaitValue(String expected){awaitText("exercise-calorie-value",expected);}
    private void awaitDetail(String expected){awaitText("exercise-calorie-detail",expected);}
    private void awaitText(String tag,String expected){
        for(int attempt=0;attempt<60;attempt++){
            java.util.concurrent.atomic.AtomicReference<String> value=new java.util.concurrent.atomic.AtomicReference<>();
            scenario.onActivity(activity->value.set(((TextView)root(activity).findViewWithTag(tag)).getText().toString()));
            if(expected.equals(value.get()))return;idleFor(50);
        }
        scenario.onActivity(activity->assertEquals(expected,((TextView)root(activity).findViewWithTag(tag)).getText().toString()));
    }
    private static void idleFor(long millis){SystemClock.sleep(millis);InstrumentationRegistry.getInstrumentation().waitForIdleSync();}
    private static View root(RecordActivity activity){return activity.getWindow().getDecorView();}
    private static EditText duration(RecordActivity activity){return root(activity).findViewWithTag("record-input-duration");}
    private static TextView calories(RecordActivity activity){return root(activity).findViewWithTag("exercise-calorie-value");}
    private static TextView detail(RecordActivity activity){return root(activity).findViewWithTag("exercise-calorie-detail");}
    private static void assertNoCalculateButton(View view){
        if(view instanceof TextView)assertNotEquals("소모 칼로리 미리 계산",((TextView)view).getText().toString());
        if(view instanceof ViewGroup){ViewGroup parent=(ViewGroup)view;for(int index=0;index<parent.getChildCount();index++)assertNoCalculateButton(parent.getChildAt(index));}
    }
    private static Object get(Object instance,String name){try{Field field=instance.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(instance);}catch(Exception failure){throw new AssertionError(failure);}}
    private static void set(Object instance,String name,Object value){try{Field field=instance.getClass().getDeclaredField(name);field.setAccessible(true);field.set(instance,value);}catch(Exception failure){throw new AssertionError(failure);}}
    private void captureIfRequested(){
        if(!"true".equals(InstrumentationRegistry.getArguments().getString("exercisePreviewScreenshots")))return;
        scenario.onActivity(activity->{
            View view=root(activity);Bitmap bitmap=Bitmap.createBitmap(view.getWidth(),view.getHeight(),Bitmap.Config.ARGB_8888);view.draw(new Canvas(bitmap));
            File directory=new File(activity.getFilesDir(),"exercise-preview-synthetic");assertTrue(directory.isDirectory()||directory.mkdirs());
            try(FileOutputStream output=new FileOutputStream(new File(directory,"automatic-preview.png"))){assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,output));}
            catch(Exception failure){throw new AssertionError(failure);}finally{bitmap.recycle();}
        });
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        public synchronized SessionSnapshot current(){return value;}
        public synchronized void replace(SessionSnapshot next){value=next;}
        public synchronized boolean replaceIfCurrent(SessionSnapshot expected,SessionSnapshot next){if(value==null||!value.sameTokens(expected))return false;value=next;return true;}
        public synchronized boolean clearIfCurrent(SessionSnapshot expected){if(value==null||!value.sameTokens(expected))return false;value=null;return true;}
        public synchronized SessionSnapshot clear(){SessionSnapshot previous=value;value=null;return previous;}
    }
}
