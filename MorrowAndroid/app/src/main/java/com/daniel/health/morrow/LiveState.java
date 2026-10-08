package com.daniel.health.morrow;

import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import com.daniel.health.morrow.data.CalendarRecordState;
import com.daniel.health.morrow.remote.*;
import com.google.gson.*;
import java.time.LocalDate;
import java.util.*;
import retrofit2.Call;
import static com.daniel.health.morrow.data.Jsons.*;

/** Reads can be superseded. Successful writes always start a new read generation. */
public final class LiveState extends ViewModel {
    public final MutableLiveData<Integer> changed=new MutableLiveData<>(0);
    public final CalendarRecordState calendar=calendarState(),recentCalendar=calendarState();
    public LocalDate today=LocalDate.now(), selected=today;
    public int tab=0,period=7;
    public final int[] scroll=new int[3];
    public JsonObject member,todayRecord,dayRecord,statistics,summary,mission,progress;
    public final List<JsonObject> messages=new ArrayList<>(),rooms=new ArrayList<>();
    public boolean loading,unauthorized,profileRequired,chatLoading,chatSending,hasMore,missionBusy;
    public boolean chatOpen,roomsLoading,roomsHaveMore,recordSaved,creatingRoom,pollPaused,missionPaused;
    public Long roomId,nextRoomId,nextBeforeId,pendingUserId;
    public String roomTitle="새 채팅",error="",missionError="",chatError="",roomsError="",draft="",clientRequestId,submittedContent="";
    private int generation,remaining,chatGeneration,roomGeneration,retries,pollCount,missionPolls;
    private long missionRevision;
    private boolean visible,readFailed,retryableRead;
    private HealthGateway gateway;
    private Call<?> roomListCall;
    private final List<Call<?>> reads=new ArrayList<>(),actions=new ArrayList<>();
    private final Handler timer=new Handler(Looper.getMainLooper());
    private final Runnable retryRead=()->reloadInternal();
    private final Runnable poll=this::checkChat;
    private final Runnable missionPoll=()->{if(visible && "PENDING".equals(str(mission,"status")))mission(false);};
    public void init(HealthGateway value){gateway=value;recentCalendar.setListener(this::emit);}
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
        if(!value)calendar.close();
        if(value){schedulePoll();scheduleMission();if(readFailed && !loading)reload();}
    }
    public void connectivityAvailable(){if(!visible)return;if(readFailed && !loading)reload();else if(recentCalendar.status==CalendarRecordState.Status.ERROR)recentCalendar.retry();}
    public void recordChanged(){recordSaved=true;calendar.invalidate();reload();}
    public void reload(){retries=0;reloadInternal(true);}
    private void reloadInternal(){reloadInternal(false);}
    private void reloadInternal(boolean refreshRecent){
        if(gateway==null || !gateway.hasSession()){unauthorized=true;emit();return;}
        final int epoch=++generation;
        for(Call<?> call:reads)if(call!=null)call.cancel();reads.clear();timer.removeCallbacks(retryRead);
        LocalDate now=LocalDate.now();
        if(!now.equals(today)){todayRecord=null;statistics=null;summary=null;mission=null;missionPolls=0;missionPaused=false;timer.removeCallbacks(missionPoll);if(selected.equals(today)){selected=now;dayRecord=null;}}
        today=now;loading=true;error="";missionError="";readFailed=false;retryableRead=false;remaining=selected.equals(today)?6:7;unauthorized=false;emit();
        LocalDate recentStart=today.minusDays(6);
        // Resume/manual refresh reads fresh flags once; date/period navigation reuses this range.
        if(refreshRecent && recentStart.equals(recentCalendar.start) && today.equals(recentCalendar.end))recentCalendar.invalidate();
        else recentCalendar.showRange(recentStart,today);
        reads.add(gateway.member(read(epoch,v->{member=v;profileRequired=!bool(v,"profileCompleted");},false)));
        reads.add(gateway.daily(today,read(epoch,v->{todayRecord=v;if(selected.equals(today))dayRecord=v;recordSaved=false;},false)));
        reads.add(gateway.statistics(today.minusDays(period-1),today,read(epoch,v->statistics=v,false)));
        reads.add(gateway.summary(today.minusDays(period-1),today,read(epoch,v->summary=v,false)));
        reads.add(gateway.progress(read(epoch,v->progress=v,false)));
        reads.add(gateway.mission(false,read(epoch,v->mission=v,true)));
        if(!selected.equals(today))reads.add(gateway.daily(selected,read(epoch,v->dayRecord=v,false)));
    }
    private HealthGateway.Callback<JsonObject> read(int epoch,java.util.function.Consumer<JsonObject> setter,boolean missionRead){
        final long revision=missionRevision;
        return new HealthGateway.Callback<JsonObject>(){
            public void onSuccess(JsonObject value){if(epoch!=generation)return;if(!missionRead || revision==missionRevision)setter.accept(value);done();}
            public void onError(ApiError e){
                if(epoch!=generation)return;
                if(missionRead && revision!=missionRevision){done();return;}
                if(e.isUnauthorized())unauthorized=true;
                if(missionRead && e.status==404)mission=null;
                else if(missionRead)missionError=e.message;
                else {readFailed=true;retryableRead|=e.status==0 || e.status>=500;error=e.message;}
                done();
            }
            private void done(){
                if(--remaining<=0){loading=false;scheduleMission();
                    if(readFailed && retryableRead && !unauthorized && visible && retries<3)timer.postDelayed(retryRead,new long[]{1500,4000,8000}[retries++]);
                }emit();
            }
        };
    }
    public void select(LocalDate date){selected=date;dayRecord=date.equals(today)?todayRecord:null;scroll[1]=0;retries=0;reloadInternal();}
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
    public void openChat(Long id,String title){
        if(creatingRoom)return;
        chatGeneration++;roomId=id;roomTitle=title;chatOpen=true;messages.clear();draft="";clientRequestId=null;submittedContent="";pollPaused=false;
        pendingUserId=null;hasMore=false;nextBeforeId=null;chatLoading=false;chatSending=false;chatError="";pollCount=0;
        timer.removeCallbacks(poll);scroll[2]=0;emit();if(id!=null)loadChat(false);
    }
    public void closeChat(){if(creatingRoom)return;chatGeneration++;chatOpen=false;chatLoading=false;chatSending=false;pendingUserId=null;timer.removeCallbacks(poll);draft="";emit();loadRooms(false);}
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
                hasMore=bool(value,"hasMore");nextBeforeId=nullableId(value,"nextBeforeId");chatLoading=false;schedulePoll();emit();}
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
            JsonObject user=object(value,"userMessage"),assistant=object(value,"assistantMessage");JsonArray rows=new JsonArray();if(user!=null)rows.add(user);if(assistant!=null)rows.add(assistant);merge(rows);
            pendingUserId=pending(user)?id(user):null;
            if(clearDraft){if(draft.equals(submittedContent))draft="";clientRequestId=null;}
            chatSending=false;schedulePoll();emit();}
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
    public void mission(boolean complete){
        if(missionBusy)return;missionRevision++;missionBusy=true;missionError="";emit();
        HealthGateway.Callback<JsonObject> cb=new HealthGateway.Callback<JsonObject>(){
            public void onSuccess(JsonObject value){mission=value;missionBusy=false;scheduleMission();emit();if(complete)reload();}
            public void onError(ApiError e){missionBusy=false;missionError=e.message;if(e.isUnauthorized())unauthorized=true;emit();}
        };actions.add(complete?gateway.completeMission(id(mission),cb):gateway.mission(true,cb));
    }
    public void retryMission(){missionPolls=0;missionPaused=false;mission(false);}
    private void scheduleMission(){timer.removeCallbacks(missionPoll);if(visible && "PENDING".equals(str(mission,"status"))){if(missionPolls++<45)timer.postDelayed(missionPoll,3000);else missionPaused=true;}}
    @Override protected void onCleared(){calendar.close();recentCalendar.close();timer.removeCallbacksAndMessages(null);for(Call<?> c:reads)if(c!=null)c.cancel();for(Call<?> c:actions)if(c!=null)c.cancel();}
}
