package com.daniel.health.morrow.data;

import static org.junit.Assert.*;
import com.daniel.health.morrow.remote.ApiError;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

/** Synthetic controller checks: no device session, HTTP, or real health records. */
public class CommunityWorkoutStateTest {
    private static final LocalDate DAY=LocalDate.of(2026,10,25);
    private final Fake source=new Fake();
    private final AtomicBoolean valid=new AtomicBoolean(true);
    private final List<CommunityWorkoutState.Completion> completions=new ArrayList<>();
    private final CommunityWorkoutState state=new CommunityWorkoutState(source,()->{},completions::add,valid::get,()->DAY);

    @Test public void aReadAndImportRefreshNeverCreateAnExerciseOrCompletion(){
        state.visible(true);assertEquals(1,source.reads.size());source.reads.get(0).success(collection(false));
        assertEquals(1,state.items.size());assertFalse(state.items.get(0).completed);assertTrue(completions.isEmpty());assertTrue(source.writes.isEmpty());
        state.invalidate();source.reads.get(1).success(collection(false));assertTrue(completions.isEmpty());assertTrue(source.writes.isEmpty());
    }
    @Test public void doubleTapWritesOnlyOnceAndConfirmedReceiptNotifiesOnce(){
        ready();state.complete(7);state.complete(7);assertEquals(1,source.writes.size());assertTrue(state.busy);
        source.writes.get(0).success(collection(true));assertTrue(state.items.get(0).completed);assertEquals(1,completions.size());
        state.complete(7);assertEquals(1,source.writes.size());state.refresh();source.reads.get(1).success(collection(true));assertEquals(1,completions.size());
    }
    @Test public void anAmbiguousWriteIsRecoveredByReadNotAnotherWrite(){
        ready();state.complete(7);source.writes.get(0).failure(new ApiError(0,"NETWORK","네트워크"));
        assertEquals(1,source.writes.size());assertEquals(2,source.reads.size());source.reads.get(1).success(collection(true));
        assertEquals(1,completions.size());assertNull(completions.get(0).feedback);
    }
    @Test public void anUnconfirmedWriteDoesNotClaimSuccessOrRepeatMutation(){
        ready();state.complete(7);source.writes.get(0).success(collection(false));assertEquals(2,source.reads.size());
        source.reads.get(1).success(collection(false));assertTrue(completions.isEmpty());assertFalse(state.error.isEmpty());assertFalse(state.busy);assertEquals(1,source.writes.size());
    }
    @Test public void hiddenOrReplacedSessionsCannotReceiveOldPlans(){
        state.visible(true);state.visible(false);source.reads.get(0).success(collection(false));assertTrue(state.items.isEmpty());
        state.visible(true);valid.set(false);source.reads.get(1).success(collection(false));assertTrue(state.items.isEmpty());state.complete(7);assertTrue(source.writes.isEmpty());
    }
    @Test public void explicitCancelOrDisposeKeepsOldCallbacksFromRepopulating(){
        state.visible(true);state.dispose();source.reads.get(0).success(collection(false));assertTrue(state.items.isEmpty());assertEquals(1,source.cancelled);
    }
    @Test public void parserRejectsForeignDateDuplicateIdOrInventedCompletionValues(){
        JsonObject wrong=collection(false);wrong.addProperty("date",DAY.minusDays(1).toString());assertThrows(RuntimeException.class,()->CommunityWorkoutState.parse(wrong,DAY));
        JsonObject duplicate=collection(false);duplicate.getAsJsonArray("plans").add(duplicate.getAsJsonArray("plans").get(0).deepCopy());assertThrows(RuntimeException.class,()->CommunityWorkoutState.parse(duplicate,DAY));
        JsonObject missing=collection(true);missing.getAsJsonArray("plans").get(0).getAsJsonObject().remove("exerciseRecordId");assertThrows(RuntimeException.class,()->CommunityWorkoutState.parse(missing,DAY));
    }
    private void ready(){state.visible(true);source.reads.get(0).success(collection(false));}
    private static JsonObject collection(boolean done){
        JsonObject value=new JsonObject();value.addProperty("date",DAY.toString());JsonArray rows=new JsonArray();JsonObject row=new JsonObject();
        row.addProperty("id",7);row.addProperty("date",DAY.toString());row.addProperty("name","빠르게 걷기");row.addProperty("durationMinutes",20);row.addProperty("exerciseMasterId",5);
        row.addProperty("completed",done);if(done){row.addProperty("exerciseRecordId",81);row.addProperty("caloriesBurned",92);}rows.add(row);value.add("plans",rows);return value;
    }
    private static final class Fake implements CommunityWorkoutState.Source{
        final List<CommunityWorkoutState.Callback> reads=new ArrayList<>(),writes=new ArrayList<>();int cancelled;
        public CommunityWorkoutState.Cancel load(LocalDate date,CommunityWorkoutState.Callback cb){reads.add(cb);return ()->cancelled++;}
        public CommunityWorkoutState.Cancel complete(long id,LocalDate date,CommunityWorkoutState.Callback cb){writes.add(cb);return ()->cancelled++;}
    }
}
