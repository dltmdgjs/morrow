package com.daniel.health.morrow.ui;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.CommunityGateway;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.time.DayOfWeek;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import retrofit2.Call;
import static com.daniel.health.morrow.data.Jsons.*;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Public community discovery only. Participation never publishes or writes a health record. */
final class CommunitySocialView extends LinearLayout {
    interface Host {
        boolean active();
        View post(JsonObject value);
        void compose(long groupId, String groupName);
        void authorChanged();
        void blockAuthor(JsonObject author);
        default void openRecords(LocalDate date){}
    }
    private static final String[] TOPICS={"MEAL","CARDIO","STRENGTH","FLEXIBILITY","RECOVERY"};
    private static final String[] LABELS={"식사","유산소","근력","스트레칭","휴식"};
    private final AppCompatActivity activity;
    private final CommunityGateway gateway;
    private final BooleanSupplier session;
    private final Host host;
    private final ScrollView scroll;
    private final CommunityScrollPane scrollPane;
    private final LinearLayout body;
    private final LinearLayout groupHeader;
    private CommunityFeedFilter groupTopicFilter;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable weekCheck=()->checkChallengeWeek();
    private final Map<Long,GroupDraft> groupDrafts=new LinkedHashMap<>();
    private Popup groupFormPopup;
    private final Set<Popup> popups=new LinkedHashSet<>();
    private final List<Call<?>> reads=new ArrayList<>(),writes=new ArrayList<>();
    private final List<JsonObject> groups=new ArrayList<>(),posts=new ArrayList<>();
    private final Set<Long> returnedPosts=new LinkedHashSet<>();
    private final OnBackPressedCallback back;
    private JsonObject challenges,group;
    private String page="CHALLENGES",groupView="ALL",groupTopic="ALL",error="",pageError="",challengeError="";
    private Long next,listNext;
    private long groupId;
    private int epoch,listY,groupY,challengeY,challengeReadGeneration;
    private Integer pendingPageY;
    private Call<?> challengeRead;
    private boolean disposed,shown,loading,loadingMore,hasMore,listHasMore;

    CommunitySocialView(AppCompatActivity activity,CommunityGateway gateway,Host host){
        super(activity);this.activity=activity;this.gateway=gateway;this.host=host;session=gateway.sessionValidity();
        setOrientation(VERTICAL);setBackgroundColor(BG);setTag("community-social");
        scrollPane=new CommunityScrollPane(activity,"community-social",()->valid()&&shown,this::refresh);scroll=scrollPane.scroll();
        groupHeader=column(activity);groupHeader.setTag("community-group-header");groupHeader.setPadding(d(12),d(4),d(12),d(4));groupHeader.setVisibility(GONE);addView(groupHeader,new LayoutParams(-1,-2));
        body=column(activity);body.setPadding(d(20),d(4),d(20),d(80));scroll.addView(body);addView(scrollPane,new LayoutParams(-1,0,1));
        scroll.setOnScrollChangeListener((v,x,y,ox,oy)->{if(shown&&"GROUPS".equals(page)&&pageError.isEmpty()&&body.getHeight()-y-scroll.getHeight()<d(180))more();});
        back=new OnBackPressedCallback(false){@Override public void handleOnBackPressed(){backToGroups();}};
        activity.getOnBackPressedDispatcher().addCallback(activity,back);
    }
    void showPage(String value){
        if(!value.equals(page)){
            if("CHALLENGES".equals(page))challengeY=scroll.getScrollY();else groupY=scroll.getScrollY();
            // A full refresh cleared its cursor. If cancelled by tab navigation, reconcile on return.
            if("GROUPS".equals(page)&&loading)groupDirty=true;
            cancelReads();loading=loadingMore=false;page=value;pendingPageY="CHALLENGES".equals(page)?challengeY:groupY;
            render();
        }
        updateBack();scheduleWeekCheck();
        if(shown&&("CHALLENGES".equals(page)||groupDirty||groupId==0&&groups.isEmpty()||groupId>0&&group==null))refresh();
    }
    void visible(boolean value){
        if(disposed)return;boolean changed=shown!=value;shown=value;scrollPane.setActive(value);updateBack();renderGroupHeader();scheduleWeekCheck();
        if(!value){if(groupTopicFilter!=null)groupTopicFilter.dismiss();cancelReads();if(loadingMore){loadingMore=false;render();}return;}if(changed&&(dirty||"CHALLENGES".equals(page)||groupDirty||loading||groupId==0&&groups.isEmpty()||groupId>0&&group==null))refresh();
        if(value&&!returnedPosts.isEmpty()){List<Long> returned=new ArrayList<>(returnedPosts);returnedPosts.clear();for(long postId:returned)refreshPost(postId);}
    }
    private boolean dirty,groupDirty;
    void markDataDirty(){dirty=true;groupDirty=true;if(shown)refresh();}
    void refresh(){
        if(!valid()||!shown)return;dirty=false;cancelReads();loading=true;loadingMore=false;
        if("CHALLENGES".equals(page)){challengeError="";loadChallenges();return;}
        groupDirty=false;error="";pageError="";next=null;hasMore=false;
        if(groupId>0){loadGroup();return;}loadGroups(false);
    }
    void published(long target){if(target>0&&target==groupId){groupDirty=true;if(shown&&"GROUPS".equals(page))refresh();}}
    void updatedPost(JsonObject value){if(!valid())return;for(int i=0;i<posts.size();i++)if(id(posts.get(i))==id(value)){posts.set(i,value.deepCopy());if(shown&&"GROUPS".equals(page)&&groupId>0)renderGroup();return;}}
    void removedPost(long postId){if(!valid())return;posts.removeIf(value->id(value)==postId);if(shown&&"GROUPS".equals(page)&&groupId>0)renderGroup();}
    void blockedAuthor(long authorId){
        if(!valid())return;groups.removeIf(value->id(object(value,"owner"))==authorId);posts.removeIf(value->id(object(value,"author"))==authorId);
        if(group!=null&&id(object(group,"owner"))==authorId){backToGroups();return;}if(shown)render();
    }
    void refreshPost(long postId){
        if(!valid()||groupId<=0)return;if(!shown||!"GROUPS".equals(page)){returnedPosts.add(postId);return;}
        // Keep a group's pages/scroll while reconciling only a returned detail.
        int revision=epoch;read(gateway.detail(postId,cb(value->{if(!current(revision))return;for(int i=0;i<posts.size();i++)if(id(posts.get(i))==postId){posts.set(i,value.deepCopy());renderGroup();return;}},failure->{if(!current(revision))return;if(failure.status==404){posts.removeIf(p->id(p)==postId);renderGroup();}else toast(failure.message);})));
    }
    void release(){
        if(disposed)return;disposed=true;main.removeCallbacksAndMessages(null);scrollPane.release();cancelReads();for(Call<?> call:writes)if(call!=null)call.cancel();writes.clear();
        if(groupTopicFilter!=null)groupTopicFilter.dismiss();for(Popup popup:new ArrayList<>(popups))popup.dismiss();popups.clear();groupDrafts.clear();groups.clear();posts.clear();returnedPosts.clear();pending.clear();group=challenges=null;back.remove();body.removeAllViews();groupHeader.removeAllViews();
    }
    private boolean valid(){if(disposed)return false;boolean allowed=session.getAsBoolean()&&host.active();if(!allowed)groupDrafts.clear();return allowed;}
    private boolean current(int revision){return valid()&&shown&&revision==epoch;}
    private void updateBack(){back.setEnabled(!disposed&&shown&&"GROUPS".equals(page)&&groupId>0);}
    private void cancelReads(){epoch++;for(Call<?> call:reads)if(call!=null)call.cancel();reads.clear();}
    private void read(Call<?> call){if(call!=null)reads.add(call);}
    private void write(Call<?> call){if(call!=null)writes.add(call);}
    private <T> HealthGateway.Callback<T> cb(Consumer<T> ok,Consumer<ApiError> failure){return new HealthGateway.Callback<T>(){
        public void onSuccess(T value){if(valid())ok.accept(value);}
        public void onError(ApiError value){if(valid())failure.accept(value);}
    };}
    private void fail(int revision,ApiError failure){if(!current(revision))return;if("CHALLENGES".equals(page))challengeError=failure.message;else if(loadingMore)pageError=failure.message;else error=failure.message;loading=loadingMore=false;render();}
    private void render(){if("CHALLENGES".equals(page))renderChallenges();else if(groupId>0)renderGroup();else renderGroups();}

    private void loadChallenges(){
        int revision=epoch,generation=++challengeReadGeneration;renderChallenges();
        challengeRead=gateway.challenges(cb(value->{if(!current(revision)||generation!=challengeReadGeneration)return;loading=false;if(!currentWeek().equals(challengeWeek(value))){challenges=null;challengeError="이번 주 챌린지를 확인하지 못했어요. 다시 불러와 주세요.";}else{challenges=value.deepCopy();challengeError="";}renderChallenges();scheduleWeekCheck();},failure->{if(generation==challengeReadGeneration)fail(revision,failure);}));read(challengeRead);
    }
    private void renderChallenges(){
        renderGroupHeader();scrollPane.setBusy(loading||loadingMore);int y=renderY();body.removeAllViews();body.setTag("community-challenges-list");
        LinearLayout top=row(activity);TextView title=t("이번 주, 함께 해요",20,INK,true);ViewCompat.setAccessibilityHeading(title,true);top.addView(title,weight());body.addView(top);
        if(challenges!=null)add(body,t(week(str(challenges,"weekStart"),str(challenges,"weekEnd")),12,MUTED,false),4);
        add(body,t("순위 없이, 내가 정한 실천에 집중해요.",13,MUTED,false),8);
        add(body,t("참여하기 전에 남긴 이번 주 기록도 진행도에 반영돼요.",12,MUTED,false),6);
        if(!challengeError.isEmpty())renderErrorBox(challengeError,"community-challenges-error",this::refresh);
        JsonArray values=array(challenges,"challenges");
        if(loading&&values.isEmpty())add(body,t("이번 주 챌린지를 불러오고 있어요",13,MUTED,false),20);
        if(!loading&&values.isEmpty()&&challengeError.isEmpty())add(body,t("지금 참여할 수 있는 챌린지가 없어요.",14,MUTED,false),20);
        for(JsonElement item:values){if(!item.isJsonObject())continue;JsonObject challenge=item.getAsJsonObject();add(body,new CommunityChallengeCard(activity,challenge,pending.contains(challengeKey(challengeWeek(challenges),str(challenge,"code"))),()->changeChallenge(challenge),this::openChallengeRecords),14);}
        add(body,t("참여만으로 글이나 운동 기록이 만들어지지는 않아요.",11,MUTED,false),18);restore(y);
    }
    private void changeChallenge(JsonObject challenge){
        if(!valid()||!shown||!"CHALLENGES".equals(page))return;LocalDate week=challengeWeek(challenges);
        if(bool(challenge,"joined")){confirm("챌린지 참여를 취소할까요?","기존 운동 기록은 그대로 유지돼요.","참여 취소","유지하기",()->{if(week!=null&&week.equals(challengeWeek(challenges))&&week.equals(currentWeek()))participate(challenge,false);else if(shown&&"CHALLENGES".equals(page))refresh();});}else participate(challenge,true);
    }
    private void participate(JsonObject challenge,boolean active){
        if(!valid()||!shown||!"CHALLENGES".equals(page)||challenges==null)return;final LocalDate weekStart=challengeWeek(challenges);
        if(weekStart==null||!weekStart.equals(currentWeek())){challengeError="주가 바뀌었어요. 이번 주 챌린지를 다시 확인해주세요.";if(shown&&"CHALLENGES".equals(page))refresh();return;}
        String code=str(challenge,"code"),key=challengeKey(weekStart,code);if(!pending.add(key))return;
        // An older GET must not overwrite the authoritative PUT response.
        challengeReadGeneration++;if(challengeRead!=null)challengeRead.cancel();loading=false;challengeError="";renderChallenges();
        write(gateway.participate(code,weekStart,active,cb(value->{
            pending.remove(key);
            if(!weekStart.equals(currentWeek())){if(shown&&"CHALLENGES".equals(page))refresh();return;}
            challengeReadGeneration++;if(challengeRead!=null)challengeRead.cancel();if(shown&&"CHALLENGES".equals(page))loading=false;
            if(!applyParticipation(value,weekStart,code))challengeError="참여 상태를 확인하지 못했어요. 다시 불러와 주세요.";
            if(shown&&"CHALLENGES".equals(page))renderChallenges();
        },failure->{pending.remove(key);challengeError=failure.message;if(shown&&"CHALLENGES".equals(page)){if(!weekStart.equals(currentWeek()))refresh();else renderChallenges();}})));
    }

    /** Merge only the changed challenge, so concurrent toggles cannot undo another card's newer reply. */
    private boolean applyParticipation(JsonObject value,LocalDate week,String code){
        if(!week.equals(challengeWeek(value))||!week.equals(challengeWeek(challenges)))return false;
        JsonObject changed=null;for(JsonElement item:array(value,"challenges"))if(item.isJsonObject()&&code.equals(str(item.getAsJsonObject(),"code"))){changed=item.getAsJsonObject();break;}
        if(changed==null)return false;JsonArray merged=new JsonArray();boolean found=false;
        for(JsonElement item:array(challenges,"challenges")){if(!item.isJsonObject())continue;JsonObject row=item.getAsJsonObject();if(code.equals(str(row,"code"))){merged.add(changed.deepCopy());found=true;}else merged.add(row.deepCopy());}
        if(!found)return false;JsonObject snapshot=challenges.deepCopy();snapshot.add("challenges",merged);challenges=snapshot;challengeError="";return true;
    }
    private static String challengeKey(LocalDate week,String code){return "challenge:"+week+":"+code;}
    private static LocalDate challengeWeek(JsonObject value){try{return LocalDate.parse(str(value,"weekStart"));}catch(RuntimeException invalid){return null;}}
    private static LocalDate currentWeek(){return LocalDate.now(ZoneId.of("Asia/Seoul")).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));}
    private void openChallengeRecords(){if(!valid()||!shown||!"CHALLENGES".equals(page))return;LocalDate week=challengeWeek(challenges);if(week==null||!week.equals(currentWeek())){refresh();return;}host.openRecords(week);}
    private void scheduleWeekCheck(){main.removeCallbacks(weekCheck);if(!disposed&&shown&&"CHALLENGES".equals(page))main.postDelayed(weekCheck,60_000);}
    private void checkChallengeWeek(){if(disposed||!shown||!"CHALLENGES".equals(page)||!valid())return;if(challenges!=null&&!currentWeek().equals(challengeWeek(challenges)))refresh();scheduleWeekCheck();}

    private final Set<String> pending=new LinkedHashSet<>();
    private void loadGroups(boolean append){
        int revision=epoch;Long before=append?next:null;if(!append)loading=true;else loadingMore=true;error="";pageError="";renderGroups();
        read(gateway.groups(groupView,"ALL".equals(groupTopic)?null:groupTopic,before,20,cb(value->{if(!current(revision)||groupId>0)return;applyPage(value,"groups",groups,append,before);loading=loadingMore=false;renderGroups();},failure->fail(revision,failure))));
    }
    private void renderGroups(){
        renderGroupHeader();scrollPane.setBusy(loading||loadingMore);int y=renderY();if(groupTopicFilter!=null)groupTopicFilter.dismiss();body.removeAllViews();body.setTag("community-groups-list");LinearLayout title=row(activity);TextView heading=t("함께할 모임",20,INK,true);ViewCompat.setAccessibilityHeading(heading,true);title.addView(heading,weight());title.addView(icon("plus","모임 만들기","community-group-create",()->groupForm(null)));body.addView(title);
        SegmentControl filter=segmented(activity,new String[]{"전체","내 모임"},"MINE".equals(groupView)?1:0,index->selectGroupView(new String[]{"ALL","MINE"}[index]));filter.setTag("community-groups-filter");add(body,filter,10);
        LinearLayout topicLine=row(activity);topicLine.addView(t("모임 주제",12,MUTED,false),weight());groupTopicFilter=CommunityFeedFilter.groupTopics(activity,()->valid()&&shown&&"GROUPS".equals(page)&&groupId==0,nextTopic->{if(groupTopic.equals(nextTopic))return;groupTopic=nextTopic;groups.clear();pendingPageY=0;scroll.scrollTo(0,0);refresh();});groupTopicFilter.setValue(groupTopic);topicLine.addView(groupTopicFilter,new LayoutParams(d(124),-2));add(body,topicLine,2);
        add(body,t("공개 모임에서 식사와 운동 이야기를 나눠요.",12,MUTED,false),12);renderError();
        if(loading&&groups.isEmpty())add(body,t("모임을 불러오고 있어요",13,MUTED,false),20);
        if(!loading&&groups.isEmpty()&&error.isEmpty()){
            LinearLayout empty=card();empty.addView(t("ALL".equals(groupTopic)?"MINE".equals(groupView)?"아직 가입한 모임이 없어요":"아직 만들어진 모임이 없어요":"이 주제의 모임이 없어요",16,INK,true));
            add(empty,t("MINE".equals(groupView)?"관심 있는 모임을 둘러보고 함께해 보세요.":"작은 실천을 함께할 모임을 만들어 보세요.",12,MUTED,false),8);
            if("MINE".equals(groupView)){ActionButton browse=button(activity,"모임 둘러보기",false,()->{groupTopic="ALL";selectGroupView("ALL");});browse.setTag("community-groups-empty-all");add(empty,browse,12);}add(body,empty,16);
        }
        for(JsonObject value:groups){LinearLayout card=card();long target=id(value);card.setTag("community-group-"+target);LinearLayout line=row(activity);line.addView(pill(topic(str(value,"topic"))));TextView joined=t(bool(value,"mine")?"내가 만든 모임":bool(value,"joined")?"참여 중":"공개 모임",11,bool(value,"joined")?BLUE:MUTED,false);joined.setGravity(Gravity.END);line.addView(joined,weight());card.addView(line);add(card,t(str(value,"name"),17,INK,true),10);if(!str(value,"description").isEmpty()){TextView description=t(str(value,"description"),12,MUTED,false);description.setTag("community-group-description-"+target);description.setMaxLines(2);description.setEllipsize(TextUtils.TruncateAt.END);add(card,description,6);}add(card,t(integer(num(value,"memberCount"))+"명 · "+str(object(value,"owner"),"nickname","사용자"),11,MUTED,false),12);click(card,str(value,"name")+", 모임 보기",()->openGroup(target));add(body,card,12);}
        footerMore();restore(y);
    }
    private void selectGroupView(String value){if(!valid()||groupView.equals(value))return;groupView=value;groups.clear();pendingPageY=0;scroll.scrollTo(0,0);refresh();}
    private void openGroup(long target){
        if(!valid()||target<=0)return;if(groupTopicFilter!=null)groupTopicFilter.dismiss();listY=scroll.getScrollY();listNext=next;listHasMore=hasMore;groupId=target;group=null;posts.clear();next=null;hasMore=false;groupY=0;pendingPageY=0;scroll.scrollTo(0,0);updateBack();refresh();
    }
    private void loadGroup(){
        int revision=epoch;long target=groupId;renderGroup();read(gateway.group(target,cb(value->{if(!current(revision)||target!=groupId)return;group=value.deepCopy();loadGroupPosts(false);},failure->fail(revision,failure))));
    }
    private void loadGroupPosts(boolean append){
        int revision=epoch;long target=groupId;Long before=append?next:null;if(append)loadingMore=true;else loading=true;pageError="";renderGroup();
        read(gateway.groupPosts(target,before,20,cb(value->{if(!current(revision)||target!=groupId)return;error="";applyPage(value,"posts",posts,append,before);loading=loadingMore=false;renderGroup();},failure->fail(revision,failure))));
    }
    private void backToGroups(){
        boolean groupPage="GROUPS".equals(page);if(groupPage)cancelReads();groupId=0;group=null;posts.clear();next=listNext;hasMore=listHasMore;if(groupPage){loading=loadingMore=false;error="";pageError="";pendingPageY=listY;}groupY=listY;updateBack();if(shown&&groupPage){renderGroups();if(groups.isEmpty())refresh();}
    }
    private void renderGroup(){
        renderGroupHeader();scrollPane.setBusy(loading||loadingMore);int y=renderY();body.removeAllViews();body.setTag("community-group-detail");
        if(group==null){renderError();if(loading)add(body,t("모임을 불러오고 있어요",13,MUTED,false),18);restore(y);return;}
        LinearLayout intro=card();LinearLayout labels=row(activity);labels.addView(pill(topic(str(group,"topic"))));TextView members=t(integer(num(group,"memberCount"))+"명",12,MUTED,false);members.setGravity(Gravity.END);labels.addView(members,weight());intro.addView(labels);if(!str(group,"description").isEmpty())add(intro,t(str(group,"description"),14,INK,false),12);
        JsonObject owner=object(group,"owner");TextView ownerView=t("모임장 · "+str(owner,"nickname","사용자"),12,MUTED,false);ownerView.setMinimumHeight(d(40));if(!bool(owner,"anonymous")&&id(owner)>0)click(ownerView,"모임장 프로필",()->showAuthor(id(owner)));add(intro,ownerView,6);
        boolean closed=bool(group,"closed"),mine=bool(group,"mine"),joined=bool(group,"joined");
        if(pending.contains(closeKey(groupId)))add(intro,t("모임을 종료하고 있어요…",12,MUTED,false),8);
        if(closed)add(intro,t("종료된 모임이에요. 새 글 작성과 가입은 할 수 없어요.",12,MUTED,false),8);
        else{
            LinearLayout actions=row(activity);
            if(!mine){ActionButton join=button(activity,joined?"모임 나가기":"참여하기",!joined,()->membership(!joined));join.setTag("community-group-membership");join.setEnabled(!pending.contains("membership:"+groupId));actions.addView(join,weight());}
            if(actions.getChildCount()>0)add(intro,actions,6);
        }
        add(intro,t("이 모임의 게시글은 전체 커뮤니티에도 공개됩니다.",11,MUTED,false),10);add(body,intro,12);renderError();
        if(loading&&posts.isEmpty())add(body,t("모임 글을 불러오고 있어요",13,MUTED,false),18);
        if(!loading&&posts.isEmpty()&&error.isEmpty())add(body,t("아직 글이 없어요. 첫 이야기를 나눠보세요.",13,MUTED,false),20);
        for(JsonObject post:posts)add(body,host.post(post),12);footerMore();restore(y);
    }
    private void renderGroupHeader(){
        groupHeader.removeAllViews();boolean open="GROUPS".equals(page)&&groupId>0;groupHeader.setVisibility(open?VISIBLE:GONE);if(!open)return;
        LinearLayout header=row(activity);header.addView(icon("back","모임 목록으로","community-group-back",this::backToGroups));
        LinearLayout words=column(activity);TextView title=t(group==null?"모임":str(group,"name"),17,INK,true);title.setTag("community-group-title");title.setMaxLines(1);title.setEllipsize(TextUtils.TruncateAt.END);ViewCompat.setAccessibilityHeading(title,true);words.addView(title);add(words,t("모임",10,MUTED,false),2);header.addView(words,weight());
        if(group!=null&&!bool(group,"closed")&&(bool(group,"joined")||bool(group,"mine"))){ActionButton compose=button(activity,"글 작성",false,()->{if(group!=null&&!bool(group,"closed")&&!pending.contains(closeKey(groupId)))host.compose(groupId,str(group,"name"));});compose.setTag("community-group-compose");compose.setTextSize(12);compose.setPadding(d(10),d(8),d(10),d(8));compose.setEnabled(!pending.contains(closeKey(groupId))&&!pending.contains("membership:"+groupId));LayoutParams p=new LayoutParams(-2,d(48));p.leftMargin=d(8);header.addView(compose,p);}
        if(group!=null&&bool(group,"mine")&&!bool(group,"closed")){View manage=icon("more","모임 관리","community-group-manage",this::groupManagement);manage.setEnabled(!pending.contains(closeKey(groupId)));manage.setAlpha(pending.contains(closeKey(groupId))?.4f:1);header.addView(manage);}
        groupHeader.addView(header,new LayoutParams(-1,-2));
    }
    private void membership(boolean active){
        if(!valid()||group==null||bool(group,"closed")||pending.contains("membership:"+groupId))return;
        if(!active){long target=groupId;confirm("모임에서 나갈까요?","작성한 공개 글과 건강 기록은 유지돼요.","나가기",()->setMembership(target,false));return;}setMembership(groupId,true);
    }
    private void setMembership(long target,boolean active){
        String key="membership:"+target;if(!valid()||target<=0||!pending.add(key))return;if(groupId==target&&shown&&"GROUPS".equals(page))renderGroup();write(gateway.groupMembership(target,active,cb(value->{pending.remove(key);replaceGroup(value);if(groupId==target){group=value.deepCopy();if(shown&&"GROUPS".equals(page))renderGroup();}},failure->{pending.remove(key);toast(failure.message);if(shown&&"GROUPS".equals(page)&&groupId==target)renderGroup();})));
    }
    private void groupManagement(){
        if(group==null||!bool(group,"mine")||pending.contains(closeKey(groupId)))return;Popup modal=new Popup("모임 관리");
        if(bool(group,"closed")){modal.content.addView(t("종료된 모임이에요. 기존 글만 볼 수 있어요.",13,MUTED,false));modal.show();return;}
        ActionButton edit=button(activity,"모임 정보 수정",false,()->{modal.dismiss();groupForm(group);});edit.setTag("community-group-info-edit");modal.content.addView(edit);
        if(!bool(group,"closed")){ActionButton close=button(activity,"모임 종료",false,()->{modal.dismiss();confirm("모임을 종료할까요?","새 글 작성과 가입이 중단돼요. 기존 공개 글과 건강 기록은 유지됩니다.","종료",this::closeGroup);});close.setTag("community-group-close");add(modal.content,close,8);}modal.show();
    }
    private void closeGroup(){
        if(!valid()||groupId<=0)return;long target=groupId;String key=closeKey(target);if(!pending.add(key))return;if(shown&&"GROUPS".equals(page))renderGroup();write(gateway.closeGroup(target,cb(value->{pending.remove(key);replaceGroup(value);if(groupId==target){group=value.deepCopy();if(shown&&"GROUPS".equals(page))renderGroup();}toast("모임을 종료했어요");},failure->{pending.remove(key);toast(failure.message);if(shown&&"GROUPS".equals(page)&&groupId==target)renderGroup();})));
    }
    private static String closeKey(long groupId){return "close:"+groupId;}
    private void replaceGroup(JsonObject value){for(int i=0;i<groups.size();i++)if(id(groups.get(i))==id(value)){if(bool(value,"closed")||"MINE".equals(groupView)&&!bool(value,"joined")||!"ALL".equals(groupTopic)&&!groupTopic.equals(str(value,"topic")))groups.remove(i);else groups.set(i,value.deepCopy());return;}}
    private void more(){if(!valid()||loading||loadingMore||!hasMore||next==null)return;if(groupId>0)loadGroupPosts(true);else loadGroups(true);}
    private void footerMore(){if(loadingMore)add(body,t("더 불러오고 있어요",12,MUTED,false),14);else if(!pageError.isEmpty())renderErrorBox(pageError,"community-social-page-error",this::more);else if(hasMore){ActionButton more=button(activity,"더 보기",false,this::more);more.setTag("community-social-more");add(body,more,14);}}
    private void renderError(){if(!error.isEmpty())renderErrorBox(error,"community-social-error",this::refresh);}
    private void renderErrorBox(String message,String tag,Runnable retry){LinearLayout box=card();box.setTag(tag);box.addView(t(message,13,MUTED,false));ActionButton action=button(activity,"다시 불러오기",false,retry);action.setTag(tag+"-retry");add(box,action,8);add(body,box,14);}
    private void applyPage(JsonObject value,String key,List<JsonObject> target,boolean append,Long before){
        JsonArray rows=array(value,key);List<JsonObject> parsed=new ArrayList<>();long last=before==null?Long.MAX_VALUE:before;boolean invalid=value==null||!value.has(key)||!value.get(key).isJsonArray()||rows.size()>50;
        for(JsonElement item:rows){if(!item.isJsonObject()){invalid=true;break;}JsonObject row=item.getAsJsonObject();long id=id(row);if(id<=0||id>=last){invalid=true;break;}last=id;parsed.add(row.deepCopy());}
        Long cursor=null;boolean more=bool(value,"hasMore");try{if(value!=null&&value.has("nextBeforeId")&&!value.get("nextBeforeId").isJsonNull())cursor=value.get("nextBeforeId").getAsBigDecimal().longValueExact();}catch(RuntimeException bad){invalid=true;}
        if(more&&(parsed.isEmpty()||cursor==null||cursor<=0||cursor>last))invalid=true;
        if(invalid){if(append)pageError="목록을 확인하지 못했어요. 다시 불러와 주세요.";else{error="목록을 확인하지 못했어요. 다시 불러와 주세요.";hasMore=false;next=null;}return;}
        if(!append)target.clear();Set<Long> existing=new LinkedHashSet<>();for(JsonObject row:target)existing.add(id(row));for(JsonObject row:parsed)if(existing.add(id(row)))target.add(row);hasMore=more;next=more?cursor:null;
    }

    void showAuthor(long authorId){
        if(!valid()||authorId<=0)return;Popup popup=new Popup("커뮤니티 프로필");LinearLayout content=column(activity);popup.content.addView(content);content.addView(t("프로필을 불러오고 있어요",13,MUTED,false));popup.show();
        write(gateway.author(authorId,cb(value->{if(popup.open())renderAuthor(popup,content,value,authorId);},failure->{if(popup.open()){content.removeAllViews();content.addView(t(failure.message,13,MUTED,false));}})));
    }
    private void renderAuthor(Popup popup,LinearLayout content,JsonObject value,long authorId){
        content.removeAllViews();popup.actions.removeAllViews();content.addView(t(str(object(value,"author"),"nickname","사용자"),22,INK,true));add(content,t("게시글 "+integer(num(value,"postCount"))+" · 팔로워 "+integer(num(value,"followerCount"))+" · 팔로잉 "+integer(num(value,"followingCount")),12,MUTED,false),12);
        if(bool(value,"mine")){add(content,t("내 커뮤니티 프로필이에요.",12,MUTED,false),10);return;}
        if(!bool(value,"canFollow")){add(content,t("지금은 이 프로필을 팔로우할 수 없어요.",12,MUTED,false),10);return;}
        boolean followed=bool(value,"following");ActionButton action=button(activity,followed?"팔로잉":"팔로우",!followed,()->{popup.lock(true);write(gateway.follow(authorId,!followed,cb(updated->{if(!popup.open())return;popup.lock(false);renderAuthor(popup,content,updated,authorId);host.authorChanged();},failure->{if(popup.open()){popup.lock(false);popup.message(failure.message);}})));});action.setTag("community-author-follow");popup.actions.addView(action);
        TextView block=t("사용자 차단",12,MUTED,false);block.setMinimumHeight(d(48));block.setGravity(Gravity.CENTER);block.setTag("community-author-block");click(block,"사용자 차단",()->{popup.dismiss();host.blockAuthor(object(value,"author"));});add(popup.actions,block,2);
    }
    private void groupForm(JsonObject existing){
        if(!valid()||existing!=null&&(bool(existing,"closed")||pending.contains(closeKey(id(existing)))))return;
        if(groupFormPopup!=null&&groupFormPopup.open())return;
        long target=existing==null?0:id(existing);GroupDraft draft=groupDrafts.computeIfAbsent(target,ignored->new GroupDraft(existing));
        Popup popup=new Popup(existing==null?"모임 만들기":"모임 정보 수정");groupFormPopup=popup;
        Field name=field(activity,"모임 이름","2~40자",InputType.TYPE_CLASS_TEXT);name.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(40)});name.input.setText(draft.name);name.input.setTag("community-group-name");watch(name.input,value->draft.name=value);popup.content.addView(name.layout);
        Field description=field(activity,"소개","어떤 모임인가요? (300자 이내)",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);description.input.setSingleLine(false);description.input.setMinLines(2);description.input.setMaxLines(4);description.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(300)});description.input.setText(draft.description);description.input.setTag("community-group-description");watch(description.input,value->draft.description=value);add(popup.content,description.layout,10);add(popup.content,t("모임 주제",13,INK,true),14);
        List<ActionButton> choices=new ArrayList<>();LinearLayout rows=column(activity);rows.setTag("community-group-form-topics");
        for(int start=0;start<TOPICS.length;start+=3){LinearLayout line=row(activity);for(int i=start;i<Math.min(start+3,TOPICS.length);i++){
            String code=TOPICS[i];ActionButton choice=button(activity,LABELS[i],false,()->{draft.topic=code;for(ActionButton button:choices){boolean selected=("community-group-topic-"+code).equals(button.getTag());button.setSelected(selected);button.setTone(selected?SOFT:WHITE,selected?BLUE:INK,selected?0:LINE);}});
            choice.setTag("community-group-topic-"+code);boolean selected=code.equals(draft.topic);choice.setSelected(selected);choice.setTone(selected?SOFT:WHITE,selected?BLUE:INK,selected?0:LINE);choice.setTextSize(12);choice.setPadding(d(5),d(8),d(5),d(8));choices.add(choice);LayoutParams p=new LayoutParams(0,d(48),1);if(i>start)p.leftMargin=d(6);line.addView(choice,p);
        }if(start+3>TOPICS.length){View spacer=new View(activity);LayoutParams p=new LayoutParams(0,d(48),1);p.leftMargin=d(6);line.addView(spacer,p);}rows.addView(line,new LayoutParams(-1,-2));}
        add(popup.content,rows,4);add(popup.content,t("누구나 볼 수 있는 공개 모임이에요. 게시글은 전체 커뮤니티에도 표시됩니다.",11,MUTED,false),10);
        ActionButton save=button(activity,existing==null?"만들기":"저장",true,()->{
            if(!valid()||!popup.open())return;if(name.value().length()<2){name.error("모임 이름을 2자 이상 입력해 주세요.");return;}
            JsonObject request=new JsonObject();request.addProperty("name",name.value());request.addProperty("description",description.value());request.addProperty("topic",draft.topic);
            String fingerprint=request.toString();if(!draft.fingerprint.equals(fingerprint)){draft.fingerprint=fingerprint;draft.requestId=UUID.randomUUID().toString();}request.addProperty("clientRequestId",draft.requestId);popup.lock(true);
            HealthGateway.Callback<JsonObject> result=cb(created->{
                groupDrafts.remove(target);if(popup.open())popup.dismiss();replaceGroup(created);
                if(existing==null){listY=scroll.getScrollY();listNext=next;listHasMore=hasMore;groups.removeIf(row->id(row)==id(created));if("ALL".equals(groupTopic)||groupTopic.equals(str(created,"topic")))groups.add(0,created.deepCopy());groupId=id(created);group=created.deepCopy();posts.clear();next=null;hasMore=false;loading=true;pendingPageY=0;scroll.scrollTo(0,0);updateBack();if(shown&&"GROUPS".equals(page))refresh();}
                else if(groupId==target){group=created.deepCopy();if(shown&&"GROUPS".equals(page))renderGroup();}
                else if(shown&&"GROUPS".equals(page))renderGroups();
            },failure->{if(popup.open()){popup.lock(false);popup.message(failure.message+(failure.status==0?" 다시 저장하면 같은 요청으로 확인해요.":""));}});
            write(existing==null?gateway.createGroup(request,result):gateway.editGroup(target,request,result));
        });save.setTag("community-group-save");popup.actions.addView(save);popup.show();
    }

    private static final class GroupDraft{
        String name,description,topic,fingerprint="",requestId=UUID.randomUUID().toString();
        GroupDraft(JsonObject existing){name=str(existing,"name");description=str(existing,"description");topic=str(existing,"topic",TOPICS[0]);}
    }
    private void watch(android.widget.EditText input,Consumer<String> changed){input.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence value,int start,int count,int after){}public void onTextChanged(CharSequence value,int start,int before,int count){changed.accept(value.toString());}public void afterTextChanged(Editable value){}});}
    private void confirm(String title,String message,String positive,Runnable action){confirm(title,message,positive,"취소",action);}
    private void confirm(String title,String message,String positive,String negative,Runnable action){Popup popup=new Popup(title);popup.content.addView(t(message,14,MUTED,false));LinearLayout row=row(activity);row.addView(button(activity,negative,false,popup::dismiss),weight());ActionButton yes=button(activity,positive,true,()->{popup.dismiss();action.run();});LayoutParams p=weight();p.leftMargin=d(8);row.addView(yes,p);popup.actions.addView(row);popup.show();}
    private final class Popup {
        final Dialog dialog=new Dialog(activity);final LinearLayout shell=column(activity),content=column(activity),actions=column(activity);final TextView notice=t("",12,BLUE,false);final View close;boolean busy;
        Popup(String title){dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);shell.setPadding(d(18),d(12),d(18),d(18));shell.setBackground(round(activity,WHITE,22,0));LinearLayout heading=row(activity);TextView text=t(title,19,INK,true);ViewCompat.setAccessibilityHeading(text,true);heading.addView(text,weight());close=icon("close","닫기","community-social-close",this::dismiss);heading.addView(close);shell.addView(heading);ScrollView scroll=new ScrollView(activity);scroll.setNestedScrollingEnabled(false);scroll.setVerticalScrollBarEnabled(false);content.setPadding(0,d(8),0,d(8));scroll.addView(content);shell.addView(scroll,new LayoutParams(-1,-2));notice.setVisibility(GONE);add(shell,notice,4);add(shell,actions,10);dialog.setContentView(shell);dialog.setOnDismissListener(v->{popups.remove(this);if(groupFormPopup==this)groupFormPopup=null;});}
        boolean open(){return !disposed&&dialog.isShowing();}
        void show(){if(!valid())return;popups.add(this);dialog.show();Window window=dialog.getWindow();if(window!=null){window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));window.setLayout(Math.min(d(560),activity.getResources().getDisplayMetrics().widthPixels-d(32)),WindowManager.LayoutParams.WRAP_CONTENT);window.setGravity(Gravity.CENTER);window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);window.getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(()->{if(!open())return;android.graphics.Rect bounds=new android.graphics.Rect();window.getDecorView().getWindowVisibleDisplayFrame(bounds);View scroll=shell.getChildAt(1);int max=Math.max(d(96),Math.min((int)(activity.getResources().getDisplayMetrics().heightPixels*.58f),bounds.height()-actions.getMeasuredHeight()-d(130)));ViewGroup.LayoutParams params=scroll.getLayoutParams();int contentHeight=content.getMeasuredHeight();int target=contentHeight>max?max:ViewGroup.LayoutParams.WRAP_CONTENT;if(params.height!=target){params.height=target;scroll.setLayoutParams(params);}});}}
        void lock(boolean locked){busy=locked;enabled(content,!locked);enabled(actions,!locked);close.setEnabled(!locked);dialog.setCancelable(!locked);dialog.setCanceledOnTouchOutside(!locked);}
        void message(String value){notice.setText(value);notice.setVisibility(value==null||value.isEmpty()?GONE:VISIBLE);}
        void dismiss(){dialog.dismiss();}
    }
    private void enabled(View view,boolean enabled){view.setEnabled(enabled);if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)enabled(group.getChildAt(i),enabled);}}
    private LinearLayout card(){LinearLayout value=column(activity);value.setPadding(d(16),d(16),d(16),d(16));value.setBackground(round(activity,WHITE,18,0));return value;}
    private View icon(String glyph,String description,String tag,Runnable click){android.widget.FrameLayout view=new android.widget.FrameLayout(activity);view.setTag(tag);view.setMinimumWidth(d(48));view.setMinimumHeight(d(48));view.addView(new IconView(activity,glyph,INK),new android.widget.FrameLayout.LayoutParams(d(20),d(20),Gravity.CENTER));click(view,description,click);return view;}
    private TextView pill(String text){TextView value=t(text,10,BLUE,true);value.setPadding(d(8),d(5),d(8),d(5));value.setBackground(round(activity,SOFT,8,0));return value;}
    private TextView t(String value,int size,int color,boolean bold){return text(activity,value,size,color,bold);}
    private LayoutParams weight(){return new LayoutParams(0,-2,1);}
    private int d(int value){return dp(activity,value);}
    private void click(View view,String description,Runnable action){view.setContentDescription(description);view.setClickable(true);view.setFocusable(true);view.setOnClickListener(v->{if(valid())action.run();});}
    private void toast(String value){if(valid())Toast.makeText(activity,value,Toast.LENGTH_SHORT).show();}
    private int renderY(){return pendingPageY==null?scroll.getScrollY():pendingPageY;}
    private void restore(int y){String requestedPage=page;long requestedGroup=groupId;scroll.post(()->{if(!disposed&&requestedPage.equals(page)&&requestedGroup==groupId){scroll.scrollTo(0,y);if(pendingPageY!=null&&pendingPageY==y)pendingPageY=null;}});}
    private static String topic(String code){for(int i=0;i<TOPICS.length;i++)if(TOPICS[i].equals(code))return LABELS[i];return "실천";}
    private static String week(String start,String end){try{DateTimeFormatter format=DateTimeFormatter.ofPattern("M월 d일");return LocalDate.parse(start).format(format)+" – "+LocalDate.parse(end).format(format);}catch(RuntimeException invalid){return "이번 주";}}
}
