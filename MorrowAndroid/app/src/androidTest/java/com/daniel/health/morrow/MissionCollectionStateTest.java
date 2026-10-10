package com.daniel.health.morrow;

import android.content.Context;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.google.gson.JsonObject;
import java.net.InetAddress;
import java.time.LocalDate;
import java.util.function.BooleanSupplier;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Main-thread state and real HTTP parsing with only a disposable loopback/memory account. */
@RunWith(AndroidJUnit4.class)
public final class MissionCollectionStateTest {
    private MockWebServer server;
    private MissionCollectionMemoryGateway memory;
    private MissionCollectionFixture fixture;
    private LiveState state;
    @Before public void installDisposableState() throws Exception {
        Context target=InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e",target.getPackageName());
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);assertEquals("",BuildConfig.GOOGLE_WEB_CLIENT_ID);assertFalse(BuildConfig.MAPS_CONFIGURED);
        fixture=new MissionCollectionFixture();server=new MockWebServer();server.setDispatcher(fixture);server.start(InetAddress.getByName("127.0.0.1"),0);
        memory=new MissionCollectionMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        onMain(()->{state=new LiveState(fixture.day::get);state.init(memory.gateway);state.setVisible(true);});
    }
    @After public void discardDisposableState() throws Exception {
        try{onMain(()->{if(state!=null){state.setVisible(false);state.onCleared();}if(memory!=null)memory.discard();});}
        finally{if(server!=null)server.shutdown();}
    }
    @Test public void firstMissingGetAutomaticallyEnsuresOnlyOnceAndNeverUsesLegacy() {
        fixture.absent=true;onMain(state::loadMissions);awaitReady();
        assertEquals(1,fixture.ensures.get());assertEquals(1,fixture.gets.get());
        onMain(state::loadMissions);await(()->fixture.gets.get()==2 && !state.missionBusy);
        assertEquals(1,fixture.ensures.get());assertEquals(0,fixture.legacyCalls.get());
        onMain(()->{assertEquals(4,state.missionCollection.totalCount);assertEquals(2,state.missionCollection.basicCount);assertEquals(2,state.missionCollection.personalCount);});
    }
    @Test public void unsupportedCollectionShowsUpdateMessageWithoutSingleMissionFallback() {
        fixture.unsupported=true;onMain(state::loadMissions);
        await(()->!state.missionBusy && state.missionError.contains("서버 업데이트"));
        assertEquals(1,fixture.gets.get());assertEquals(1,fixture.ensures.get());assertEquals(0,fixture.legacyCalls.get());
        onMain(state::loadMissions);await(()->fixture.gets.get()==2 && !state.missionBusy);
        assertEquals("Automatic ensure is limited to one attempt for this day",1,fixture.ensures.get());
        onMain(()->assertNull(state.missionCollection));
    }
    @Test public void aMissingReadBeforeVisibilityDefersCreationUntilForeground() {
        onMain(()->{state.setVisible(false);fixture.absent=true;state.loadMissions();});
        await(()->fixture.gets.get()==1 && !state.missionBusy);
        assertEquals(0,fixture.ensures.get());
        onMain(()->state.setVisible(true));awaitReady();assertEquals(1,fixture.ensures.get());
    }
    @Test public void pendingPollsUseGetWithoutReclaimingTheGeneration() {
        fixture.pendingFirst=true;onMain(state::loadMissions);
        await(()->state.missionCollection!=null && state.missionCollection.isPending() && !state.missionBusy);
        awaitReady();assertEquals(2,fixture.gets.get());assertEquals(0,fixture.ensures.get());assertEquals(0,fixture.completes.get());
    }
    @Test public void completionUsesSelectedIdOnceAndKeepsAllOtherItems() {
        onMain(state::loadMissions);awaitReady();fixture.completeDelayMillis=150;
        onMain(()->{state.completeMission(104);state.completeMission(104);state.loadMissions();});
        await(()->state.missionCollection!=null && state.missionCollection.completedCount==1 && !state.missionBusy);
        assertEquals(1,fixture.completes.get());assertEquals(104,fixture.lastCompletedId);
        onMain(()->{assertTrue(state.missionCollection.item(104).isCompleted());for(long id:new long[]{101,102,103})assertFalse(state.missionCollection.item(id).isCompleted());assertEquals(4,state.missionCollection.items.size());assertTrue(state.missionCollection.dailyRewardAwarded);});
        onMain(()->state.completeMission(104));assertEquals(1,fixture.completes.get());assertEquals(0,fixture.recordWrites.get());
    }
    @Test public void completionFailureKeepsTheListAndAllowsAnExplicitRetry() {
        onMain(state::loadMissions);awaitReady();fixture.failComplete=true;onMain(()->state.completeMission(102));
        await(()->!state.missionBusy && !state.missionError.isEmpty());
        onMain(()->{assertEquals(0,state.missionCollection.completedCount);assertEquals(4,state.missionCollection.totalCount);assertFalse(state.missionCollection.item(102).isCompleted());});
        fixture.failComplete=false;onMain(()->state.completeMission(102));
        await(()->state.missionCollection.completedCount==1 && !state.missionBusy);assertEquals(2,fixture.completes.get());
    }
    @Test public void aSupersededDelayedReadCannotReplaceTheNewerCollection() {
        onMain(state::loadMissions);awaitReady();
        JsonObject old=fixture.current.get().deepCopy();completeIn(old,101);fixture.current.set(old);fixture.getDelayMillis=300;
        onMain(state::loadMissions);await(()->fixture.gets.get()==2 && fixture.getDelayMillis==0);
        fixture.current.set(MissionCollectionFixture.collection(fixture.day.get(),2,2));onMain(state::loadMissions);
        await(()->fixture.gets.get()==3 && !state.missionBusy);
        SystemClock.sleep(350);
        onMain(()->{assertEquals(0,state.missionCollection.completedCount);assertFalse(state.missionCollection.item(101).isCompleted());});
    }
    @Test public void stoppedStateRejectsDelayedDeliveryAndReloadsOnReturn() {
        fixture.getDelayMillis=300;onMain(state::loadMissions);await(()->fixture.gets.get()==1 && fixture.getDelayMillis==0);
        onMain(()->state.setVisible(false));SystemClock.sleep(350);
        onMain(()->{assertNull(state.missionCollection);assertFalse(state.missionBusy);state.setVisible(true);});
        awaitReady();assertEquals(2,fixture.gets.get());
    }
    @Test public void aCompletionCrossingMidnightReloadsTodayAndNeverRepeatsThePost() {
        onMain(state::loadMissions);awaitReady();fixture.completeDelayMillis=250;
        onMain(()->state.completeMission(103));await(()->fixture.completes.get()==1 && fixture.completionPrepared);
        LocalDate tomorrow=fixture.day.get().plusDays(1);fixture.day.set(tomorrow);fixture.current.set(MissionCollectionFixture.collection(tomorrow,3,0));
        await(()->state.missionCollection!=null && tomorrow.toString().equals(state.missionCollection.missionDate) && !state.missionBusy);
        onMain(()->{assertEquals(tomorrow,state.today);assertEquals(3,state.missionCollection.totalCount);assertEquals(0,state.missionCollection.completedCount);});
        assertEquals(1,fixture.completes.get());assertEquals(0,fixture.ensures.get());
    }
    @Test public void selectingYesterdaysItemRefreshesInsteadOfCompletingIt() {
        onMain(state::loadMissions);awaitReady();LocalDate tomorrow=fixture.day.get().plusDays(1);
        fixture.day.set(tomorrow);fixture.current.set(MissionCollectionFixture.collection(tomorrow,3,0));
        onMain(()->state.completeMission(101));
        await(()->state.missionCollection!=null && tomorrow.toString().equals(state.missionCollection.missionDate) && !state.missionBusy);
        assertEquals(0,fixture.completes.get());
    }
    @Test public void malformedSuccessNeverReplacesTheLastValidCollection() {
        onMain(state::loadMissions);awaitReady();fixture.malformed=true;onMain(state::loadMissions);
        await(()->!state.missionBusy && state.missionError.contains("실천 정보"));
        onMain(()->{assertEquals(4,state.missionCollection.totalCount);assertEquals(0,state.missionCollection.completedCount);});
    }
    @Test public void aCompletionReplyCannotSilentlyDropAnotherItem() {
        onMain(state::loadMissions);awaitReady();fixture.partialCompleteResponse=true;onMain(()->state.completeMission(101));
        await(()->!state.missionBusy && state.missionError.contains("실천 정보"));
        onMain(()->{assertEquals(4,state.missionCollection.totalCount);assertNotNull(state.missionCollection.item(104));assertEquals(0,state.missionCollection.completedCount);});
        assertEquals(1,fixture.completes.get());
    }
    private void awaitReady(){await(()->state.missionCollection!=null && !state.missionCollection.isPending() && !state.missionBusy);}
    private static void completeIn(JsonObject collection,long id){
        for(com.google.gson.JsonElement row:collection.getAsJsonArray("items"))if(row.getAsJsonObject().get("id").getAsLong()==id){row.getAsJsonObject().addProperty("status","COMPLETED");row.getAsJsonObject().addProperty("completedAt","2026-10-09T03:00:00Z");}
        collection.addProperty("completedCount",1);collection.addProperty("dailyRewardAwarded",true);
    }
    private void await(BooleanSupplier condition){
        long deadline=SystemClock.uptimeMillis()+7000;
        while(SystemClock.uptimeMillis()<deadline){boolean[] ready={false};onMain(()->ready[0]=condition.getAsBoolean());if(ready[0])return;SystemClock.sleep(10);}
        fail("Synthetic mission state did not reach its expected condition");
    }
    private static void onMain(Runnable action){InstrumentationRegistry.getInstrumentation().runOnMainSync(action);}
}
