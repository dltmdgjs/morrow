package com.daniel.health.morrow;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Disposable loopback journey: recommendation is an editor draft, never an automatic food write. */
@RunWith(AndroidJUnit4.class)
public final class ChatMealRecordJourneyTest {
    private MockWebServer server;
    private MissionCollectionMemoryGateway memory;
    private ActivityScenario<RecordActivity> scenario;
    private final AtomicInteger reads=new AtomicInteger(),writes=new AtomicInteger(),unexpected=new AtomicInteger();
    private final AtomicReference<JsonObject> saved=new AtomicReference<>();
    private volatile String unit="g";
    private volatile int responseCode=200;
    private volatile long responseId=42;

    @Before public void setup() throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e",context.getPackageName());
        server=new MockWebServer();
        server.setDispatcher(new Dispatcher(){@Override public MockResponse dispatch(RecordedRequest request){
            String path=request.getPath();
            if("GET".equals(request.getMethod()) && "/api/foods/42".equals(path)){
                reads.incrementAndGet();
                if(responseCode!=200)return json("{\"message\":\"테스트 음식 조회 실패\"}").setResponseCode(responseCode);
                return json("{\"id\":"+responseId+",\"name\":\"검증용 두부덮밥\",\"baseAmount\":100,\"baseUnit\":\""+unit
                        +"\",\"servingWeight\":230,\"calories\":140,\"carbohydrate\":20,\"protein\":10,\"fat\":3,\"nutritionComplete\":true}");
            }
            if("POST".equals(request.getMethod()) && "/api/members/17/foods/from-master".equals(path)){
                saved.set(JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject());writes.incrementAndGet();
                return json("{\"id\":91}").setResponseCode(201);
            }
            unexpected.incrementAndGet();return json("{\"message\":\"unexpected test path\"}").setResponseCode(404);
        }});
        server.start(InetAddress.getByName("127.0.0.1"),0);
        memory=new MissionCollectionMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        main(memory::install);
    }
    @After public void cleanup() throws Exception {
        try{if(scenario!=null)scenario.close();}
        finally{main(()->{if(memory!=null)memory.discard();});if(server!=null)server.shutdown();}
    }

    @Test public void opensConfirmedCatalogPortionAndDateWithoutWritingUntilExplicitSave(){
        launch(175.5,"g");awaitReady();
        scenario.onActivity(activity->{
            RecordActivity.Editor editor=new ViewModelProvider(activity).get(RecordActivity.Editor.class);
            assertEquals(LocalDate.of(2026,10,8),editor.date);
            assertEquals("175.5",editor.values.get("amount"));
            assertEquals(42,editor.catalog.get("id").getAsLong());
            assertFalse(editor.manual);assertFalse(editor.done);
        });
        assertEquals(1,reads.get());assertEquals(0,writes.get());
        scenario.onActivity(activity->activity.findViewById(android.R.id.content).findViewWithTag("record-save").performClick());
        long deadline=SystemClock.uptimeMillis()+5000;
        while(writes.get()==0 && SystemClock.uptimeMillis()<deadline)SystemClock.sleep(20);
        assertEquals(1,writes.get());
        assertEquals("2026-10-08",saved.get().get("date").getAsString());
        assertEquals(42,saved.get().get("foodMasterId").getAsLong());
        assertEquals(175.5,saved.get().get("amount").getAsDouble(),0);
        assertEquals(0,unexpected.get());
    }
    @Test public void changedCatalogUnitUsesItsCurrentDefaultInsteadOfReinterpretingOldQuantity(){
        unit="ml";launch(175.5,"g");awaitReady();
        scenario.onActivity(activity->{
            RecordActivity.Editor editor=new ViewModelProvider(activity).get(RecordActivity.Editor.class);
            assertEquals("230",editor.values.get("amount"));
            assertTrue(editor.foodSelectionNotice.contains("단위가 바뀌어"));
            assertEquals("ml",editor.catalog.get("baseUnit").getAsString());
        });
        assertEquals(0,writes.get());assertEquals(0,unexpected.get());
    }
    @Test public void failedCatalogReadDoesNotCreateARecordOrUseStoredNutrition(){
        responseCode=503;launch(175.5,"g");awaitReady();
        scenario.onActivity(activity->{
            RecordActivity.Editor editor=new ViewModelProvider(activity).get(RecordActivity.Editor.class);
            assertNull(editor.catalog);assertFalse(editor.error.isEmpty());assertFalse(editor.done);
        });
        assertEquals(0,writes.get());assertEquals(0,unexpected.get());
    }
    @Test public void mismatchedCatalogIdCannotBecomeARecordDraft(){
        responseId=43;launch(175.5,"g");awaitReady();
        scenario.onActivity(activity->{
            RecordActivity.Editor editor=new ViewModelProvider(activity).get(RecordActivity.Editor.class);
            assertNull(editor.catalog);assertTrue(editor.error.contains("최신 정보"));
        });
        assertEquals(0,writes.get());assertEquals(0,unexpected.get());
    }
    private void launch(double amount,String suggestedUnit){
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        scenario=ActivityScenario.launch(new Intent(context,RecordActivity.class).putExtra("type","FOOD")
                .putExtra("date","2026-10-08").putExtra("suggestedFoodMasterId",42L)
                .putExtra("suggestedAmount",amount).putExtra("suggestedUnit",suggestedUnit));
    }
    private void awaitReady(){
        AtomicReference<Boolean> ready=new AtomicReference<>(false);long deadline=SystemClock.uptimeMillis()+5000;
        while(!ready.get() && SystemClock.uptimeMillis()<deadline){
            scenario.onActivity(activity->{RecordActivity.Editor editor=new ViewModelProvider(activity).get(RecordActivity.Editor.class);
                ready.set(editor.suggestionChecked&&!editor.busy&&reads.get()>0);});
            if(!ready.get())SystemClock.sleep(20);
        }
        assertTrue("catalog lookup did not settle",ready.get());
    }
    private static MockResponse json(String content){return new MockResponse().setHeader("Content-Type","application/json").setBody(content);}
    private static void main(Runnable action){InstrumentationRegistry.getInstrumentation().runOnMainSync(action);}
}
