package com.daniel.health.morrow.data;

import com.daniel.health.morrow.remote.ApiError;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Personal plans copied from community posts. Reading or saving a plan never completes it. */
public final class CommunityWorkoutState {
    public interface Cancel { void cancel(); }
    public interface Callback { void success(JsonObject value); void failure(ApiError error); }
    public interface Source {
        Cancel load(LocalDate date, Callback callback);
        Cancel complete(long planId, LocalDate date, Callback callback);
    }
    public static final class Item {
        public final long id, masterId, recordId;
        public final String name;
        public final int minutes;
        public final boolean completed;
        public final Integer calories;
        private Item(long id,long masterId,long recordId,String name,int minutes,boolean completed,Integer calories) {
            this.id=id;this.masterId=masterId;this.recordId=recordId;this.name=name;this.minutes=minutes;this.completed=completed;this.calories=calories;
        }
    }
    public static final class Completion {
        public final LocalDate date;
        public final JsonObject feedback;
        Completion(LocalDate date,JsonObject feedback){this.date=date;this.feedback=feedback==null?null:feedback.deepCopy();}
    }
    private final Source source;
    private final Runnable changed;
    private final Consumer<Completion> completed;
    private final BooleanSupplier session;
    private final Supplier<LocalDate> clock;
    private Cancel call;
    private long generation;
    private boolean visible,disposed,writing,needsRefresh=true;
    public boolean busy,loaded,weightRequired,unauthorized;
    public long busyId;
    public String error="";
    public LocalDate date;
    public List<Item> items=List.of();

    public CommunityWorkoutState(Source source,Runnable changed,Consumer<Completion> completed,
            BooleanSupplier session,Supplier<LocalDate> clock){
        this.source=source;this.changed=changed;this.completed=completed;this.session=session;this.clock=clock;
    }
    public void visible(boolean value){
        visible=value;
        if(!value && !writing){generation++;if(call!=null)call.cancel();call=null;busy=false;needsRefresh=true;}
        if(value && (needsRefresh || !clock.get().equals(date)))refresh();
    }
    public void refresh(){if(!disposed && session.getAsBoolean() && !writing)request(false,0,false);}
    public void invalidate(){needsRefresh=true;if(visible)refresh();}
    public void weightRecorded(){weightRequired=false;error="";invalidate();}
    public void complete(long id){
        if(disposed || !visible || !session.getAsBoolean() || busy || !clock.get().equals(date))return;
        Item item=find(id);if(item==null || item.completed)return;
        request(true,id,false);
    }
    public void dispose(){disposed=true;generation++;if(call!=null)call.cancel();call=null;items=List.of();}
    private Item find(long id){return items.stream().filter(item->item.id==id).findFirst().orElse(null);}
    private void request(boolean write,long id,boolean recovery){
        if(call!=null)call.cancel();final long epoch=++generation;final LocalDate requested=clock.get();
        busy=true;writing=write;busyId=id;needsRefresh=false;if(!recovery && !weightRequired)error="";changed.run();
        Callback callback=new Callback(){
            private boolean current(){return !disposed && epoch==generation && session.getAsBoolean();}
            private void finish(){call=null;busy=false;writing=false;busyId=0;}
            public void success(JsonObject value){
                if(!current())return;
                if(!requested.equals(clock.get())){finish();needsRefresh=true;if(visible)refresh();return;}
                try{
                    List<Item> parsed=parse(value,requested);
                    if(write || recovery){Item found=parsed.stream().filter(item->item.id==id).findFirst().orElse(null);
                        if(found==null || !found.completed)throw new IllegalArgumentException("Completion not confirmed");}
                    finish();date=requested;items=parsed;loaded=true;error="";weightRequired=false;
                    if(write || recovery){JsonElement receipt=value.get("recordFeedback");completed.accept(new Completion(requested,
                            write && receipt!=null && receipt.isJsonObject()?receipt.getAsJsonObject():null));}
                    changed.run();
                }catch(RuntimeException malformed){
                    finish();error="운동 계획의 저장 상태를 확인하지 못했어요.";
                    if(write){request(false,id,true);return;}changed.run();
                }
            }
            public void failure(ApiError failure){
                if(!current())return;finish();unauthorized=failure.isUnauthorized();weightRequired=failure.isExerciseWeightRequired();
                error=weightRequired?"체중을 기록한 뒤 운동 완료를 다시 확인해 주세요."
                        :failure.status==404?"커뮤니티 운동 계획을 확인하지 못했어요.":failure.message;
                if(write && !unauthorized && (failure.status==0 || failure.status>=500)){request(false,id,true);return;}
                changed.run();
            }
        };
        Cancel next=write?source.complete(id,requested,callback):source.load(requested,callback);
        if(epoch==generation && busy)call=next;
    }
    public static List<Item> parse(JsonObject value,LocalDate expected){
        if(value==null || !value.has("plans") || !value.get("plans").isJsonArray()
                || value.getAsJsonArray("plans").size()>100)throw new IllegalArgumentException("Invalid plans");
        if(value.has("date") && !expected.toString().equals(value.get("date").getAsString()))throw new IllegalArgumentException("Wrong date");
        List<Item> result=new ArrayList<>();HashSet<Long> seen=new HashSet<>();
        for(JsonElement row:value.getAsJsonArray("plans")){
            if(!row.isJsonObject())throw new IllegalArgumentException("Invalid plan");JsonObject plan=row.getAsJsonObject();
            long id=positive(plan,"id"),master=positive(plan,"exerciseMasterId");
            if(!seen.add(id) || !expected.toString().equals(plan.get("date").getAsString()))throw new IllegalArgumentException("Wrong plan date");
            String name=plan.get("name").getAsString();int minutes=plan.get("durationMinutes").getAsBigDecimal().intValueExact();
            if(name.isBlank() || name.length()>150 || minutes<1 || minutes>180 || !plan.get("completed").isJsonPrimitive()
                    || !plan.get("completed").getAsJsonPrimitive().isBoolean())throw new IllegalArgumentException("Invalid plan values");
            boolean done=plan.get("completed").getAsBoolean();long record=done?positive(plan,"exerciseRecordId"):0;Integer calories=null;
            if(done){calories=plan.get("caloriesBurned").getAsBigDecimal().intValueExact();if(calories<0)throw new IllegalArgumentException("Invalid energy");}
            result.add(new Item(id,master,record,name,minutes,done,calories));
        }return List.copyOf(result);
    }
    private static long positive(JsonObject value,String key){long id=value.get(key).getAsBigDecimal().longValueExact();if(id<1)throw new IllegalArgumentException("Invalid id");return id;}
}
