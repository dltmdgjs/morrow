package com.daniel.health.morrow;

import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import com.daniel.health.morrow.data.CalendarRecordState;
import com.daniel.health.morrow.data.HomeRecordDates;
import com.daniel.health.morrow.data.MissionCollection;
import com.daniel.health.morrow.data.WorkoutPlans;
import com.daniel.health.morrow.data.ExerciseGuides;
import com.daniel.health.morrow.data.ExerciseGuideState;
import com.daniel.health.morrow.data.RecordSaveEvent;
import com.daniel.health.morrow.remote.*;
import com.daniel.health.morrow.reminders.LocalReminderManager;
import com.google.gson.*;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import retrofit2.Call;
import static com.daniel.health.morrow.data.Jsons.*;

/** Reads can be superseded. Successful writes always start a new read generation. */
public final class LiveState extends ViewModel {
    public final MutableLiveData<Integer> changed=new MutableLiveData<>(0);
    public final CalendarRecordState calendar=calendarState(),recentCalendar=calendarState();
    public LocalDate today,selected;
    public int tab=0,period=7;
    // Keep coach index 2 stable for saved state and existing chat navigation; community is index 3.
    public final int[] scroll=new int[4];
    public JsonObject member,todayRecord,dayRecord,statistics,summary,mission,progress;
    public MissionCollection missionCollection;
    public WorkoutPlans workoutPlans;
    public boolean workoutBusy,workoutWeightRequired;
    public long workoutBusyItemId;
    public long workoutErrorSourceMessageId;
    public String workoutError="";
    public long missionBusyItemId;
    public final List<JsonObject> messages=new ArrayList<>(),rooms=new ArrayList<>();
    public boolean loading,unauthorized,profileRequired,chatLoading,chatSending,hasMore,missionBusy;
    public boolean chatOpen,roomsLoading,roomsHaveMore,recordSaved,creatingRoom,pollPaused,missionPaused;
    public Long roomId,nextRoomId,nextBeforeId,pendingUserId;
    public String roomTitle="새 채팅",error="",missionError="",chatError="",roomsError="",draft="",clientRequestId,submittedContent="";
    private int generation,remaining,chatGeneration,roomGeneration,retries,pollCount,missionPolls;
    private long missionRevision;
    private boolean visible,readFailed,retryableRead,missionWriting,missionAbsent,missionNeedsReload;
    private LocalDate automaticMissionAttemptDate;
    private boolean workoutWriting,workoutNeedsReload;
    private long workoutRevision;
    private final java.util.function.Supplier<LocalDate> dayClock;
    private HealthGateway gateway;
    private RecordSaveEvent recordFeedback;
    private java.util.function.BooleanSupplier recordFeedbackSession=()->false,recordEditorSession=()->false;
    private boolean recordFeedbackDailyReady,recordFeedbackProgressReady;
    private java.util.function.BooleanSupplier guideSession=()->false;
    private final ExerciseGuideState exerciseReferences=new ExerciseGuideState((id,callback)->{
        if(gateway==null){callback.failure();return null;}
        Call<?> call=gateway.exerciseGuides(id,new HealthGateway.Callback<JsonObject>(){
            public void onSuccess(JsonObject value){callback.success(value);}
            public void onError(ApiError ignored){callback.failure();}
        });return call==null?null:call::cancel;
    },this::emit);
    private Call<?> roomListCall,missionCall,workoutCall;
    private final List<Call<?>> reads=new ArrayList<>(),actions=new ArrayList<>();
    private final Handler timer=new Handler(Looper.getMainLooper());
    private final Runnable retryRead=()->reloadInternal();
    private final Runnable poll=this::checkChat;
    private final Runnable missionPoll=()->{if(visible && missionCollection!=null && missionCollection.isPending())loadMissions();};
    // The server's today endpoints and reward boundary use the Seoul calendar day, not device zone.
    public LiveState(){this(()->LocalDate.now(ZoneId.of("Asia/Seoul")));}
    LiveState(java.util.function.Supplier<LocalDate> clock){dayClock=Objects.requireNonNull(clock);today=clock.get();selected=today;}
    public void init(HealthGateway value){boolean replaced=gateway!=value;gateway=value;recentCalendar.setListener(this::emit);if(replaced || !guideSession.getAsBoolean()){guideSession=value.sessionValidity();exerciseReferences.bindSession(guideSession);}}
    public ExerciseGuides exerciseGuides(long messageId){return exerciseReferences.get(messageId);}
    public void retryExerciseGuides(long messageId){for(JsonObject message:messages)if(id(message)==messageId){exerciseReferences.retry(message);return;}}
    private CalendarRecordState calendarState(){return new CalendarRecordState((start,end,callback)->{
        if(gateway==null){callback.onError("기록 표시를 불러오지 못했어요. 다시 시도해 주세요.");return null;}
        Call<?> request=gateway.calendar(start,end,new HealthGateway.Callback<JsonObject>(){
            public void onSuccess(JsonObject value){callback.onSuccess(value);}
            public void onError(ApiError e){boolean current=callback.isCurrent();callback.onError(e.message);if(current && e.isUnauthorized()){unauthorized=true;emit();}}
        });return request==null?null:request::cancel;
    });}
    private void emit(){changed.setValue(changed.getValue()==null?1:changed.getValue()+1);}
    public void setVisible(boolean value){
        visible=value;timer.removeCallbacks(poll);timer.removeCallbacks(retryRead);timer.removeCallbacks(missionPoll);
        if(!value)recordFeedback=null;
        exerciseReferences.setActive(value);
        if(!value){calendar.close();missionRevision++;if(missionCall!=null)missionCall.cancel();missionCall=null;missionBusy=false;missionWriting=false;missionBusyItemId=0;missionNeedsReload=true;workoutRevision++;if(workoutCall!=null)workoutCall.cancel();workoutCall=null;workoutBusy=false;workoutWriting=false;workoutBusyItemId=0;workoutNeedsReload=true;}
        if(value){if(chatOpen)exerciseReferences.loadNewest(messages);schedulePoll();if(missionNeedsReload){missionNeedsReload=false;loadMissions();}else if(missionAbsent)ensureMissingMissions();else scheduleMission();if(workoutNeedsReload){workoutNeedsReload=false;loadWorkoutPlans();}if(readFailed && !loading)reload();if(recordFeedback!=null)emit();}
    }
    public void connectivityAvailable(){if(!visible)return;if(readFailed && !loading)reload();else if(recentCalendar.status==CalendarRecordState.Status.ERROR)recentCalendar.retry();if(!workoutError.isEmpty() && !workoutBusy)loadWorkoutPlans();}
    public void recordChanged(){recordChanged(true);}
    /** Ambiguous photo saves also require fresh reads, but must never claim persistence succeeded. */
    public void recordChanged(boolean savedConfirmed){recordFeedback=null;recordSaved=savedConfirmed;if(!selected.toString().equals(str(dayRecord,"date")))dayRecord=null;calendar.invalidate();reload();}
    public void prepareRecordEditor(){recordEditorSession=gateway==null?()->false:gateway.sessionValidity();}
    public boolean currentRecordEditor(){return gateway!=null && gateway.hasSession() && recordEditorSession.getAsBoolean();}
    /** Called only with proof from a successful mutation, never from a normal GET or app startup. */
    public void recordChanged(RecordSaveEvent event){
        if(event==null){recordChanged();return;}
        if(gateway!=null)LocalReminderManager.recordSaved(gateway,event.recordDate);
        boolean keepFirst=recordFeedback!=null && recordFeedbackSession.getAsBoolean()
                && recordFeedback.recordDate.equals(event.recordDate) && "CREATED".equals(event.operation)
                && "FIRST_DAILY".equals(str(recordFeedback.recordFeedback,"kind"))
                && "SAVED".equals(str(event.recordFeedback,"kind"));
        if(!keepFirst)recordFeedback=event;
        recordFeedbackSession=gateway.sessionValidity();
        recordSaved=true;calendar.invalidate();retries=0;reloadInternal(true,event.recordDate);
    }
    public RecordSaveEvent takeRecordFeedback(){
        if(recordFeedback!=null && (!recordFeedbackSession.getAsBoolean() || unauthorized || profileRequired))recordFeedback=null;
        if(!visible || recordFeedback==null || !recordFeedbackDailyReady || !recordFeedbackProgressReady)return null;
        RecordSaveEvent ready=recordFeedback;recordFeedback=null;return ready;
    }
    public void reload(){retries=0;reloadInternal(true);}
    private void reloadInternal(){reloadInternal(false);}
    private void reloadInternal(boolean refreshRecent){reloadInternal(refreshRecent,null);}
    private void reloadInternal(boolean refreshRecent,LocalDate requestedSelection){
        if(gateway==null || !gateway.hasSession()){unauthorized=true;emit();return;}
        final int epoch=++generation;
        recordFeedbackDailyReady=false;recordFeedbackProgressReady=false;
        for(Call<?> call:reads)if(call!=null)call.cancel();reads.clear();timer.removeCallbacks(retryRead);
        LocalDate now=dayClock.get();
        if(!now.equals(today)){todayRecord=null;statistics=null;summary=null;mission=null;missionCollection=null;missionPolls=0;missionPaused=false;missionAbsent=false;automaticMissionAttemptDate=null;missionRevision++;if(missionCall!=null)missionCall.cancel();missionBusy=false;missionWriting=false;missionBusyItemId=0;timer.removeCallbacks(missionPoll);workoutPlans=null;workoutError="";workoutWeightRequired=false;workoutRevision++;if(workoutCall!=null)workoutCall.cancel();workoutCall=null;workoutBusy=false;workoutWriting=false;workoutBusyItemId=0;if(selected.equals(today)){selected=now;dayRecord=null;}}
        today=now;if(requestedSelection!=null){selected=requestedSelection;dayRecord=selected.equals(today)?todayRecord:null;}
        loading=true;error="";readFailed=false;retryableRead=false;remaining=selected.equals(today)?5:6;unauthorized=false;emit();
        LocalDate recentStart=recordWeekStart(),recentEnd=recordWeekEnd();
        // Resume/manual refresh reads fresh flags once; date/period navigation reuses this range.
        if(refreshRecent && recentStart.equals(recentCalendar.start) && recentEnd.equals(recentCalendar.end))recentCalendar.invalidate();
        else recentCalendar.showRange(recentStart,recentEnd);
        reads.add(gateway.member(read(epoch,v->{member=v;profileRequired=!bool(v,"profileCompleted");})));
        final LocalDate todayRequested=today,selectedRequested=selected;
        reads.add(gateway.daily(todayRequested,read(epoch,v->{todayRecord=v;if(selected.equals(todayRequested))dayRecord=v;recordSaved=false;if(recordFeedback!=null && recordFeedback.recordDate.equals(todayRequested))recordFeedbackDailyReady=true;})));
        reads.add(gateway.statistics(today.minusDays(period-1),today,read(epoch,v->statistics=v)));
        reads.add(gateway.summary(today.minusDays(period-1),today,read(epoch,v->summary=v)));
        reads.add(gateway.progress(read(epoch,v->{progress=v;recordFeedbackProgressReady=true;})));
        loadMissions();
        loadWorkoutPlans();
        if(!selectedRequested.equals(todayRequested))reads.add(gateway.daily(selectedRequested,read(epoch,v->{dayRecord=v;if(recordFeedback!=null && recordFeedback.recordDate.equals(selectedRequested))recordFeedbackDailyReady=true;})));
    }
    private HealthGateway.Callback<JsonObject> read(int epoch,java.util.function.Consumer<JsonObject> setter){
        return new HealthGateway.Callback<JsonObject>(){
            public void onSuccess(JsonObject value){if(epoch!=generation)return;setter.accept(value);done();}
            public void onError(ApiError e){
                if(epoch!=generation)return;
                if(e.isUnauthorized())unauthorized=true;
                readFailed=true;retryableRead|=e.status==0 || e.status>=500;error=e.message;
                done();
            }
            private void done(){
                if(--remaining<=0){loading=false;scheduleMission();
                    if(readFailed && retryableRead && !unauthorized && visible && retries<3)timer.postDelayed(retryRead,new long[]{1500,4000,8000}[retries++]);
                }emit();
            }
        };
    }
    public LocalDate recordWeekStart(){return HomeRecordDates.weekStart(selected);}
    public LocalDate recordWeekEnd(){return HomeRecordDates.weekEnd(selected,today);}
    public void select(LocalDate date){if(!HomeRecordDates.canSelect(date,dayClock.get()))return;scroll[0]=0;retries=0;reloadInternal(false,date);}
    public void period(int days){period=days;statistics=null;summary=null;retries=0;reloadInternal();}
    public void loadRooms(boolean older){
        if(roomsLoading && older)return;int epoch=++roomGeneration;if(roomListCall!=null)roomListCall.cancel();roomsLoading=true;roomsError="";emit();
        roomListCall=gateway.rooms(older?nextRoomId:null,30,new HealthGateway.Callback<JsonObject>(){
            public void onSuccess(JsonObject value){if(epoch!=roomGeneration)return;if(!older)rooms.clear();
                Set<Long> ids=new HashSet<>();for(JsonObject room:rooms)ids.add(id(room));
                for(JsonElement e:array(value,"rooms"))if(e.isJsonObject() && ids.add(id(e.getAsJsonObject())))rooms.add(e.getAsJsonObject());
                roomsHaveMore=bool(value,"hasMore");nextRoomId=nullableId(value,"nextBeforeId");roomsLoading=false;emit();}
            public void onError(ApiError e){if(epoch!=roomGeneration)return;roomsLoading=false;roomsError=e.status==404?"채팅방 기능을 사용하려면 서버 업데이트가 필요합니다.":e.message;if(e.isUnauthorized())unauthorized=true;emit();}
        });actions.add(roomListCall);
    }
    public void newChat(){if(!creatingRoom)openChat(null,"새 채팅");}
    /** Stable while a new room acquires its server ID; changes on every explicit room opening. */
    public int chatSession(){return chatGeneration;}
    public void openChat(Long id,String title){
        if(creatingRoom)return;
        chatGeneration++;exerciseReferences.reset();roomId=id;roomTitle=title;chatOpen=true;messages.clear();draft="";clientRequestId=null;submittedContent="";pollPaused=false;
        pendingUserId=null;hasMore=false;nextBeforeId=null;chatLoading=false;chatSending=false;chatError="";pollCount=0;
        timer.removeCallbacks(poll);scroll[2]=0;emit();if(id!=null)loadChat(false);
    }
    public void closeChat(){if(creatingRoom)return;chatGeneration++;exerciseReferences.reset();chatOpen=false;chatLoading=false;chatSending=false;pendingUserId=null;timer.removeCallbacks(poll);draft="";emit();loadRooms(false);}
    public void deleteRoom(long room){
        if(roomsLoading)return;roomsLoading=true;roomsError="";emit();
        actions.add(gateway.deleteRoom(room,new HealthGateway.Callback<Void>(){
            public void onSuccess(Void unused){rooms.removeIf(r->id(r)==room);roomsLoading=false;if(Objects.equals(roomId,room))closeChat();else loadRooms(false);}
            public void onError(ApiError e){roomsLoading=false;roomsError=e.message;if(e.isUnauthorized())unauthorized=true;emit();}
        }));
    }
    public void loadChat(boolean older){
        if(chatLoading || chatSending || roomId==null)return;
        final int epoch=chatGeneration;chatLoading=true;chatError="";emit();
        HealthGateway.Callback<JsonObject> cb=new HealthGateway.Callback<JsonObject>(){
            public void onSuccess(JsonObject value){if(epoch!=chatGeneration)return;if(!older){messages.clear();pendingUserId=null;}merge(array(value,"messages"));
                for(int i=messages.size()-1;i>=0;i--){JsonObject m=messages.get(i);if("USER".equals(str(m,"role")) && pending(m)){pendingUserId=id(m);pollCount=0;break;}}
                hasMore=bool(value,"hasMore");nextBeforeId=nullableId(value,"nextBeforeId");chatLoading=false;schedulePoll();emit();exerciseReferences.loadNewest(messages);}
            public void onError(ApiError e){if(epoch!=chatGeneration)return;chatLoading=false;chatFailure(e);}
        };
        actions.add(roomId==0?gateway.chatHistory(older?nextBeforeId:null,30,cb):gateway.roomHistory(roomId,older?nextBeforeId:null,30,cb));
    }
    public void sendChat(String content){
        if(chatSending || chatLoading || pendingUserId!=null || content.trim().isEmpty() || content.length()>2000)return;
        if(!chatOpen)newChat();
        if(clientRequestId==null || !submittedContent.equals(content))clientRequestId=UUID.randomUUID().toString();
        submittedContent=content;draft=content;chatSending=true;chatError="";pollCount=0;pollPaused=false;int epoch=chatGeneration;creatingRoom=roomId==null;emit();
        if(roomId==null){actions.add(gateway.createRoom(null,new HealthGateway.Callback<JsonObject>(){
            public void onSuccess(JsonObject value){creatingRoom=false;if(epoch!=chatGeneration)return;roomId=id(value);roomTitle=str(value,"title","새 채팅");dispatchChat(content,epoch);}
            public void onError(ApiError e){creatingRoom=false;if(epoch!=chatGeneration)return;chatSending=false;chatFailure(e);}
        }));}else dispatchChat(content,epoch);
    }
    private void dispatchChat(String content,int epoch){actions.add(roomId==0?gateway.sendChat(content,clientRequestId,chatResult(epoch,true)):gateway.sendRoomChat(roomId,content,clientRequestId,chatResult(epoch,true)));}
    public void retryChat(long id){if(chatSending || chatLoading || roomId==null || pendingUserId!=null)return;chatSending=true;chatError="";pollCount=0;pollPaused=false;emit();actions.add(roomId==0?gateway.retryChat(id,chatResult(chatGeneration,false)):gateway.retryRoomChat(roomId,id,chatResult(chatGeneration,false)));}
    public void checkChat(){if(pendingUserId==null || chatSending || chatLoading || roomId==null)return;chatSending=true;emit();actions.add(roomId==0?gateway.chatStatus(pendingUserId,chatResult(chatGeneration,false)):gateway.roomChatStatus(roomId,pendingUserId,chatResult(chatGeneration,false)));}
    private HealthGateway.Callback<JsonObject> chatResult(int epoch,boolean clearDraft){return new HealthGateway.Callback<JsonObject>(){
        public void onSuccess(JsonObject value){if(epoch!=chatGeneration)return;
            JsonObject user=object(value,"userMessage"),assistant=object(value,"assistantMessage");JsonArray rows=new JsonArray();if(user!=null)rows.add(user);
            // Keep the response pair locally so retry replies align to their original question.
            if(assistant!=null){if(user!=null){assistant=assistant.deepCopy();assistant.addProperty("replyToUserMessageId",id(user));}rows.add(assistant);}merge(rows);
            pendingUserId=pending(user)?id(user):null;
            if(clearDraft){if(draft.equals(submittedContent))draft="";clientRequestId=null;}
            chatSending=false;schedulePoll();emit();exerciseReferences.loadNewest(messages);}
        public void onError(ApiError e){if(epoch!=chatGeneration)return;chatSending=false;
            if(clearDraft && e.userMessage!=null){if(draft.equals(submittedContent))draft="";clientRequestId=null;}
            chatFailure(e);schedulePoll();}
    };}
    private void chatFailure(ApiError e){if(e.isUnauthorized())unauthorized=true;chatError=e.message;if(e.userMessage!=null){JsonArray rows=new JsonArray();rows.add(e.userMessage);merge(rows);if(!pending(e.userMessage))pendingUserId=null;}emit();}
    private void merge(JsonArray rows){Map<Long,JsonObject> values=new TreeMap<>();for(JsonObject v:messages)values.put(id(v),v);for(JsonElement v:rows)if(v.isJsonObject())values.put(id(v.getAsJsonObject()),v.getAsJsonObject());messages.clear();messages.addAll(values.values());}
    private void schedulePoll(){timer.removeCallbacks(poll);if(visible && chatOpen && pendingUserId!=null){if(pollCount++<72)timer.postDelayed(poll,2500);else pollPaused=true;}}
    public void resumeChatPolling(){pollCount=0;pollPaused=false;checkChat();}
    private static boolean pending(JsonObject v){return "PENDING".equals(str(v,"responseStatus")) || "GENERATING".equals(str(v,"responseStatus"));}
    private static Long nullableId(JsonObject v,String key){return v!=null && v.has(key) && !v.get(key).isJsonNull()?v.get(key).getAsLong():null;}
    public void loadWorkoutPlans(){if(gateway==null || workoutWriting)return;requestWorkoutPlans(false,0,0,0,false);}
    public void workoutWeightRecorded(){workoutWeightRequired=false;workoutError="";workoutErrorSourceMessageId=0;}
    public boolean hasWorkoutPlan(long sourceMessageId){return workoutPlans!=null && workoutPlans.date.equals(today) && workoutPlans.source(sourceMessageId)!=null;}
    public void createWorkoutPlan(long sourceMessageId,LocalDate sourceDate){
        if(!visible || gateway==null || workoutBusy || sourceMessageId<=0 || hasWorkoutPlan(sourceMessageId))return;
        if(!today.equals(dayClock.get())){reload();return;}
        if(sourceDate==null || !today.equals(sourceDate)){workoutErrorSourceMessageId=sourceMessageId;workoutError="이전 날짜의 추천은 오늘 계획에 추가할 수 없어요. 오늘 할 운동을 새로 추천받아 주세요.";emit();return;}
        requestWorkoutPlans(true,sourceMessageId,0,0,false);
    }
    public void completeWorkoutPlanItem(long planId,long itemId){
        if(!visible || gateway==null || workoutBusy || workoutPlans==null)return;
        if(!today.equals(dayClock.get()) || !today.equals(workoutPlans.date)){reload();return;}
        WorkoutPlans.Plan plan=workoutPlans.plan(planId);WorkoutPlans.Item item=plan==null?null:plan.item(itemId);
        if(item==null || item.completed)return;
        requestWorkoutPlans(true,0,planId,itemId,false);
    }
    private void requestWorkoutPlans(boolean write,long sourceId,long planId,long itemId,boolean recovery){
        if(workoutCall!=null)workoutCall.cancel();
        final long revision=++workoutRevision;final LocalDate date=today;final WorkoutPlans before=workoutPlans;
        final java.util.function.BooleanSupplier session=gateway.sessionValidity();
        workoutBusy=true;workoutWriting=write;workoutBusyItemId=write?itemId:0;
        // A normal GET cannot prove that missing weight was supplied. Keep that actionable
        // validation error until the weight editor succeeds or the user explicitly checks again.
        if(!recovery && (write || !workoutWeightRequired)){workoutError="";workoutErrorSourceMessageId=0;if(write)workoutWeightRequired=false;}emit();
        HealthGateway.Callback<JsonObject> callback=new HealthGateway.Callback<JsonObject>(){
            private void finish(){workoutCall=null;workoutBusy=false;workoutWriting=false;workoutBusyItemId=0;}
            private boolean current(){
                if(revision!=workoutRevision)return false;
                if(!session.getAsBoolean()){finish();unauthorized=true;emit();return false;}
                if(!date.equals(dayClock.get()) || !date.equals(today)){finish();reload();return false;}
                return true;
            }
            public void onSuccess(JsonObject value){
                if(!current())return;finish();
                try{
                    WorkoutPlans parsed=WorkoutPlans.parse(value);
                    if(!date.equals(parsed.date))throw new IllegalArgumentException("Unexpected workout date");
                    if(write){
                        if(sourceId>0 && parsed.source(sourceId)==null)throw new IllegalArgumentException("Missing created plan");
                        if(before!=null)for(WorkoutPlans.Plan old:before.plans){
                            WorkoutPlans.Plan returned=parsed.plan(old.id);
                            if(returned==null || returned.sourceMessageId!=old.sourceMessageId || returned.items.size()!=old.items.size())throw new IllegalArgumentException("Plan omitted");
                            for(WorkoutPlans.Item previous:old.items){WorkoutPlans.Item changed=returned.item(previous.id);
                                if(changed==null || changed.exerciseMasterId!=previous.exerciseMasterId || changed.durationMinutes!=previous.durationMinutes || previous.completed && !changed.completed)throw new IllegalArgumentException("Plan changed");}
                        }
                        if(itemId>0){WorkoutPlans.Plan completedPlan=parsed.plan(planId);WorkoutPlans.Item completed=completedPlan==null?null:completedPlan.item(itemId);
                            if(completed==null || !completed.completed)throw new IllegalArgumentException("Missing completed item");}
                    }
                    workoutPlans=parsed;
                    boolean recovered=false;
                    if(recovery){WorkoutPlans.Plan found=sourceId>0?parsed.source(sourceId):parsed.plan(planId);WorkoutPlans.Item completed=found==null?null:found.item(itemId);
                        recovered=sourceId>0?found!=null:completed!=null && completed.completed;}
                    if((!recovery || recovered) && (write || !workoutWeightRequired)){workoutError="";workoutErrorSourceMessageId=0;workoutWeightRequired=false;}
                    else if(recovery && !recovered)workoutError="아직 저장 결과가 확인되지 않았어요. 계획을 다시 확인하거나 다시 시도해 주세요.";
                    if(itemId>0 && (write || recovered))recordChanged(RecordSaveEvent.confirmed("EXERCISE","CREATED",date,write?object(value,"recordFeedback"):null));
                }catch(IllegalArgumentException malformed){
                    workoutErrorSourceMessageId=sourceId;
                    if(!workoutWeightRequired)workoutError=write?"처리 결과를 확인하지 못했어요. 계획을 다시 확인해 주세요.":"운동 계획 정보를 확인하지 못했어요. 다시 확인해 주세요.";
                    if(write){requestWorkoutPlans(false,sourceId,planId,itemId,true);return;}
                }
                emit();
            }
            public void onError(ApiError error){
                if(!current())return;finish();if(error.isUnauthorized())unauthorized=true;
                workoutErrorSourceMessageId=sourceId;
                if(write || error.isExerciseWeightRequired())workoutWeightRequired=error.isExerciseWeightRequired();
                workoutError=workoutWeightRequired?"체중 기록이 있어야 운동 소모량을 계산할 수 있어요. 체중을 기록한 뒤 다시 체크해 주세요."
                        :write && (error.status==0 || error.status>=500)?"저장 결과를 확인하고 있어요. 확인 전에는 다시 체크하지 않아도 됩니다."
                        :error.status==404?"운동 계획을 확인하지 못했어요. 서버 업데이트 후 다시 확인해 주세요.":error.message;
                if(write && !unauthorized && (error.status==0 || error.status>=500)){requestWorkoutPlans(false,sourceId,planId,itemId,true);return;}
                if(recovery)workoutError="저장 결과를 확인하지 못했어요. 계획을 다시 확인한 뒤 체크해 주세요.";
                emit();
            }
        };
        Call<?> call=write?(sourceId>0?gateway.createWorkoutPlan(sourceId,date,callback):gateway.completeWorkoutPlanItem(planId,itemId,date,callback)):gateway.workoutPlans(date,callback);
        if(revision==workoutRevision && workoutBusy)workoutCall=call;
    }
    /** Read-only polling. A reload cannot supersede an in-flight completion. */
    public void loadMissions(){if(gateway==null || missionWriting)return;requestMissions(false,0);}
    public void ensureMissions(){if(!visible || gateway==null || missionBusy)return;requestMissions(true,0);}
    public void completeMission(long itemId){
        if(!visible || gateway==null || missionBusy || missionCollection==null)return;
        if(!today.equals(dayClock.get()) || !today.toString().equals(missionCollection.missionDate)){reload();return;}
        MissionCollection.Item item=missionCollection.item(itemId);
        if(item==null || item.isCompleted() || missionCollection.isPending())return;
        requestMissions(true,itemId);
    }
    /** Compatibility entry point; collection completion always requires an explicit item ID. */
    @Deprecated public void mission(boolean complete){if(complete){missionError="완료할 미션을 선택해 주세요.";emit();}else ensureMissions();}
    public void retryMission(){missionPolls=0;missionPaused=false;ensureMissions();}
    private void ensureMissingMissions(){
        if(visible && missionAbsent && !missionBusy && !today.equals(automaticMissionAttemptDate)){
            automaticMissionAttemptDate=today;ensureMissions();
        }
    }
    private void requestMissions(boolean ensure,long itemId){
        if(missionCall!=null)missionCall.cancel();timer.removeCallbacks(missionPoll);
        final long revision=++missionRevision;final LocalDate date=today;final MissionCollection before=missionCollection;
        missionBusy=true;missionWriting=ensure;missionBusyItemId=itemId;missionError="";emit();
        HealthGateway.Callback<JsonObject> callback=new HealthGateway.Callback<JsonObject>(){
            private boolean current(){
                if(revision!=missionRevision)return false;
                if(!date.equals(dayClock.get()) || !date.equals(today)){
                    finish();reload();return false;
                }
                return true;
            }
            private void finish(){missionCall=null;missionBusy=false;missionWriting=false;missionBusyItemId=0;}
            public void onSuccess(JsonObject value){
                if(!current())return;finish();
                try{
                    MissionCollection parsed=MissionCollection.parse(value);
                    if(!date.toString().equals(parsed.missionDate))throw new IllegalArgumentException("Unexpected mission day");
                    // A completion is an authoritative full collection, never a single-item replacement.
                    if(itemId>0){
                        if(before==null || parsed.id!=before.id || parsed.items.size()!=before.items.size() || parsed.item(itemId)==null || !parsed.item(itemId).isCompleted())throw new IllegalArgumentException("Incomplete completion collection");
                        for(MissionCollection.Item previous:before.items){MissionCollection.Item returned=parsed.item(previous.id);
                            if(returned==null || (previous.isCompleted() && !returned.isCompleted()))throw new IllegalArgumentException("Completion replaced another item");}
                    }
                    mission=value.deepCopy();missionCollection=parsed;missionAbsent=false;missionPaused=false;
                    if(!parsed.isPending())missionPolls=0;
                    if(itemId>0)reload();
                }catch(IllegalArgumentException invalid){missionError="오늘의 미션 정보를 확인하지 못했어요. 서버 업데이트 후 다시 확인해 주세요.";}
                scheduleMission();emit();
            }
            public void onError(ApiError e){
                if(!current())return;finish();
                if(e.isUnauthorized())unauthorized=true;
                if(e.status==404 && !ensure){
                    missionAbsent=missionCollection==null;
                    if(missionAbsent && !today.equals(automaticMissionAttemptDate)){ensureMissingMissions();emit();return;}
                }
                missionError=e.status==404?"여러 미션을 사용하려면 서버 업데이트가 필요합니다.":e.message;
                // Automatic retries are GET only. Reclaiming a delayed generation needs an explicit tap.
                scheduleMission();emit();
            }
        };
        Call<?> call=itemId>0?gateway.completeMissionItem(itemId,callback):gateway.missionCollection(ensure,callback);
        if(revision==missionRevision && missionBusy)missionCall=call;
    }
    private void scheduleMission(){timer.removeCallbacks(missionPoll);if(visible && !missionBusy && missionCollection!=null && missionCollection.isPending()){
        if(missionPolls++<45)timer.postDelayed(missionPoll,3000);else missionPaused=true;
    }}
    @Override protected void onCleared(){exerciseReferences.clear();missionRevision++;if(missionCall!=null)missionCall.cancel();workoutRevision++;if(workoutCall!=null)workoutCall.cancel();calendar.close();recentCalendar.close();timer.removeCallbacksAndMessages(null);for(Call<?> c:reads)if(c!=null)c.cancel();for(Call<?> c:actions)if(c!=null)c.cancel();}
}
