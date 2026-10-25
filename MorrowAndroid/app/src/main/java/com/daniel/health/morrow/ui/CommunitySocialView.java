package com.daniel.health.morrow.ui;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.InputFilter;
import android.text.InputType;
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
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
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
        void topicsChanged();
        void authorChanged();
        void blockAuthor(JsonObject author);
    }
    private static final String[] TOPICS={"MEAL","CARDIO","STRENGTH","FLEXIBILITY","RECOVERY"};
    private static final String[] LABELS={"식사","유산소","근력","스트레칭","휴식"};
    private final AppCompatActivity activity;
    private final CommunityGateway gateway;
    private final BooleanSupplier session;
    private final Host host;
    private final ScrollView scroll;
    private final LinearLayout body;
    private final Set<Popup> popups=new LinkedHashSet<>();
    private final List<Call<?>> reads=new ArrayList<>(),writes=new ArrayList<>();
    private final List<JsonObject> groups=new ArrayList<>(),posts=new ArrayList<>();
    private final Set<Long> returnedPosts=new LinkedHashSet<>();
    private final OnBackPressedCallback back;
    private JsonObject challenges,group;
    private String page="CHALLENGES",groupView="ALL",error="";
    private Long next,listNext;
    private long groupId;
    private int epoch,listY;
    private boolean disposed,shown,loading,loadingMore,hasMore,listHasMore,reloadGroupsOnBack;

    CommunitySocialView(AppCompatActivity activity,CommunityGateway gateway,Host host){
        super(activity);this.activity=activity;this.gateway=gateway;this.host=host;session=gateway.sessionValidity();
        setOrientation(VERTICAL);setBackgroundColor(BG);setTag("community-social");
        scroll=new ScrollView(activity);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);scroll.setTag("community-social-scroll");
        body=column(activity);body.setPadding(d(20),d(4),d(20),d(28));scroll.addView(body);addView(scroll,new LayoutParams(-1,-1));
        scroll.setOnScrollChangeListener((v,x,y,ox,oy)->{if(shown&&"GROUPS".equals(page)&&body.getHeight()-y-scroll.getHeight()<d(180))more();});
        back=new OnBackPressedCallback(false){@Override public void handleOnBackPressed(){backToGroups();}};
        activity.getOnBackPressedDispatcher().addCallback(activity,back);
    }
    void showPage(String value){
        if(!value.equals(page)){page=value;groupId=0;group=null;posts.clear();next=null;hasMore=false;error="";scroll.scrollTo(0,0);}
        updateBack();if(shown)refresh();
    }
    void visible(boolean value){
        if(disposed)return;boolean changed=shown!=value;shown=value;updateBack();
        if(!value){cancelReads();if(loadingMore){loadingMore=false;render();}return;}if(changed&&("CHALLENGES".equals(page)||loading||groupId==0&&groups.isEmpty()||groupId>0&&group==null))refresh();
        if(value&&!returnedPosts.isEmpty()){List<Long> returned=new ArrayList<>(returnedPosts);returnedPosts.clear();for(long postId:returned)refreshPost(postId);}
    }
    void refresh(){
        if(!valid()||!shown)return;cancelReads();loading=true;loadingMore=false;error="";next=null;hasMore=false;
        if("CHALLENGES".equals(page)){loadChallenges();return;}
        if(groupId>0){loadGroup();return;}loadGroups(false);
    }
    void published(long target){if(target>0&&target==groupId&&shown)refresh();}
    void updatedPost(JsonObject value){if(!valid())return;for(int i=0;i<posts.size();i++)if(id(posts.get(i))==id(value)){posts.set(i,value.deepCopy());if(shown&&groupId>0)renderGroup();return;}}
    void removedPost(long postId){if(!valid())return;posts.removeIf(value->id(value)==postId);if(shown&&groupId>0)renderGroup();}
    void blockedAuthor(long authorId){
        if(!valid())return;groups.removeIf(value->id(object(value,"owner"))==authorId);posts.removeIf(value->id(object(value,"author"))==authorId);
        if(group!=null&&id(object(group,"owner"))==authorId){backToGroups();return;}if(shown)render();
    }
    void refreshPost(long postId){
        if(!valid()||groupId<=0)return;if(!shown){returnedPosts.add(postId);return;}
        // Keep a group's pages/scroll while reconciling only a returned detail.
        int revision=epoch;read(gateway.detail(postId,cb(value->{if(!current(revision))return;for(int i=0;i<posts.size();i++)if(id(posts.get(i))==postId){posts.set(i,value.deepCopy());renderGroup();return;}},failure->{if(!current(revision))return;if(failure.status==404){posts.removeIf(p->id(p)==postId);renderGroup();}else toast(failure.message);})));
    }
    void release(){
        if(disposed)return;disposed=true;cancelReads();for(Call<?> call:writes)if(call!=null)call.cancel();writes.clear();
        for(Popup popup:new ArrayList<>(popups))popup.dismiss();popups.clear();groups.clear();posts.clear();returnedPosts.clear();pending.clear();group=challenges=null;back.remove();body.removeAllViews();
    }
    private boolean valid(){return !disposed&&session.getAsBoolean()&&host.active();}
    private boolean current(int revision){return valid()&&shown&&revision==epoch;}
    private void updateBack(){back.setEnabled(!disposed&&shown&&"GROUPS".equals(page)&&groupId>0);}
    private void cancelReads(){epoch++;for(Call<?> call:reads)if(call!=null)call.cancel();reads.clear();}
    private void read(Call<?> call){if(call!=null)reads.add(call);}
    private void write(Call<?> call){if(call!=null)writes.add(call);}
    private <T> HealthGateway.Callback<T> cb(Consumer<T> ok,Consumer<ApiError> failure){return new HealthGateway.Callback<T>(){
        public void onSuccess(T value){if(valid())ok.accept(value);}
        public void onError(ApiError value){if(valid())failure.accept(value);}
    };}
    private void fail(int revision,ApiError failure){if(!current(revision))return;loading=loadingMore=false;error=failure.message;render();}
    private void render(){if("CHALLENGES".equals(page))renderChallenges();else if(groupId>0)renderGroup();else renderGroups();}

    private void loadChallenges(){
        int revision=epoch;renderChallenges();read(gateway.challenges(cb(value->{if(!current(revision))return;challenges=value.deepCopy();loading=false;error="";renderChallenges();},failure->fail(revision,failure))));
    }
    private void renderChallenges(){
        int y=scroll.getScrollY();body.removeAllViews();body.setTag("community-challenges-list");
        LinearLayout top=row(activity);TextView title=t("이번 주, 함께 해요",20,INK,true);ViewCompat.setAccessibilityHeading(title,true);top.addView(title,weight());top.addView(icon("refresh","챌린지 새로고침","community-challenges-refresh",this::refresh));body.addView(top);
        if(challenges!=null)add(body,t(week(str(challenges,"weekStart"),str(challenges,"weekEnd")),12,MUTED,false),4);
        add(body,t("순위 없이, 내가 정한 실천에 집중해요.",13,MUTED,false),8);
        renderError();
        JsonArray values=array(challenges,"challenges");
        if(loading&&values.isEmpty())add(body,t("이번 주 챌린지를 불러오고 있어요",13,MUTED,false),20);
        if(!loading&&values.isEmpty()&&error.isEmpty())add(body,t("지금 참여할 수 있는 챌린지가 없어요.",14,MUTED,false),20);
        for(JsonElement item:values){if(!item.isJsonObject())continue;JsonObject challenge=item.getAsJsonObject();add(body,new CommunityChallengeCard(activity,challenge,pending.contains("challenge:"+str(challenge,"code")),()->changeChallenge(challenge)),14);}
        add(body,t("참여해도 게시글이나 운동 기록이 자동으로 만들어지지 않아요.",11,MUTED,false),18);restore(y);
    }
    private void changeChallenge(JsonObject challenge){
        if(!valid())return;if(bool(challenge,"joined")){confirm("챌린지 참여를 취소할까요?","기존 운동 기록은 그대로 유지돼요.","참여 취소",()->participate(challenge,false));}else participate(challenge,true);
    }
    private void participate(JsonObject challenge,boolean active){
        if(!valid()||challenges==null)return;final LocalDate weekStart;try{weekStart=LocalDate.parse(str(challenges,"weekStart"));}catch(RuntimeException invalid){toast("기간을 다시 확인해 주세요.");refresh();return;}
        String key="challenge:"+str(challenge,"code");if(!pending.add(key))return;renderChallenges();
        write(gateway.participate(str(challenge,"code"),weekStart,active,cb(value->{pending.remove(key);if(shown&&"CHALLENGES".equals(page))refresh();},failure->{pending.remove(key);toast(failure.message);if(shown&&"CHALLENGES".equals(page))refresh();})));
    }

    private final Set<String> pending=new LinkedHashSet<>();
    private void loadGroups(boolean append){
        int revision=epoch;Long before=append?next:null;if(!append)loading=true;else loadingMore=true;error="";renderGroups();
        read(gateway.groups(groupView,null,before,20,cb(value->{if(!current(revision)||groupId>0)return;applyPage(value,"groups",groups,append,before);loading=loadingMore=false;renderGroups();},failure->fail(revision,failure))));
    }
    private void renderGroups(){
        int y=scroll.getScrollY();body.removeAllViews();body.setTag("community-groups-list");LinearLayout title=row(activity);TextView heading=t("함께할 모임",20,INK,true);ViewCompat.setAccessibilityHeading(heading,true);title.addView(heading,weight());title.addView(icon("plus","모임 만들기","community-group-create",()->groupForm(null)));body.addView(title);
        SegmentControl filter=segmented(activity,new String[]{"전체","내 모임","관심 주제"},"MINE".equals(groupView)?1:"RECOMMENDED".equals(groupView)?2:0,index->{String nextView=new String[]{"ALL","MINE","RECOMMENDED"}[index];if(nextView.equals(groupView))return;groupView=nextView;groups.clear();scroll.scrollTo(0,0);refresh();});filter.setTag("community-groups-filter");add(body,filter,10);
        add(body,t("공개 모임에서 식사와 운동 이야기를 나눠요.",12,MUTED,false),12);renderError();
        if(loading&&groups.isEmpty())add(body,t("모임을 불러오고 있어요",13,MUTED,false),20);
        if(!loading&&groups.isEmpty()&&error.isEmpty()){LinearLayout empty=card();empty.addView(t("MINE".equals(groupView)?"아직 가입한 모임이 없어요":"RECOMMENDED".equals(groupView)?"선택한 주제의 모임이 아직 없어요":"아직 만들어진 모임이 없어요",16,INK,true));add(empty,t("작은 실천을 함께할 첫 모임을 만들어 보세요.",12,MUTED,false),8);add(body,empty,16);}
        for(JsonObject value:groups){LinearLayout card=card();long target=id(value);card.setTag("community-group-"+target);LinearLayout line=row(activity);line.addView(pill(topic(str(value,"topic"))));TextView joined=t(bool(value,"mine")?"내가 만든 모임":bool(value,"joined")?"참여 중":"공개 모임",11,bool(value,"joined")?BLUE:MUTED,false);joined.setGravity(Gravity.END);line.addView(joined,weight());card.addView(line);add(card,t(str(value,"name"),17,INK,true),10);if(!str(value,"description").isEmpty())add(card,t(str(value,"description"),12,MUTED,false),6);add(card,t(integer(num(value,"memberCount"))+"명 · "+str(object(value,"owner"),"nickname","사용자"),11,MUTED,false),12);click(card,"모임 보기",()->openGroup(target));add(body,card,12);}
        footerMore();restore(y);
    }
    private void openGroup(long target){
        if(!valid()||target<=0)return;listY=scroll.getScrollY();listNext=next;listHasMore=hasMore;groupId=target;group=null;posts.clear();next=null;hasMore=false;scroll.scrollTo(0,0);updateBack();refresh();
    }
    private void loadGroup(){
        int revision=epoch;long target=groupId;renderGroup();read(gateway.group(target,cb(value->{if(!current(revision)||target!=groupId)return;group=value.deepCopy();loadGroupPosts(false);},failure->fail(revision,failure))));
    }
    private void loadGroupPosts(boolean append){
        int revision=epoch;long target=groupId;Long before=append?next:null;if(append)loadingMore=true;else loading=true;renderGroup();
        read(gateway.groupPosts(target,before,20,cb(value->{if(!current(revision)||target!=groupId)return;error="";applyPage(value,"posts",posts,append,before);loading=loadingMore=false;renderGroup();},failure->fail(revision,failure))));
    }
    private void backToGroups(){
        cancelReads();groupId=0;group=null;posts.clear();next=listNext;hasMore=listHasMore;loading=loadingMore=false;error="";updateBack();renderGroups();restore(listY);if(groups.isEmpty()||reloadGroupsOnBack){reloadGroupsOnBack=false;refresh();}
    }
    private void renderGroup(){
        int y=scroll.getScrollY();body.removeAllViews();body.setTag("community-group-detail");LinearLayout heading=row(activity);heading.addView(icon("back","모임 목록으로","community-group-back",this::backToGroups));TextView title=t(group==null?"모임":str(group,"name"),20,INK,true);ViewCompat.setAccessibilityHeading(title,true);heading.addView(title,weight());if(group!=null&&bool(group,"mine"))heading.addView(icon("more","모임 관리","community-group-manage",this::groupManagement));body.addView(heading);
        if(group==null){renderError();if(loading)add(body,t("모임을 불러오고 있어요",13,MUTED,false),18);restore(y);return;}
        LinearLayout intro=card();LinearLayout labels=row(activity);labels.addView(pill(topic(str(group,"topic"))));TextView members=t(integer(num(group,"memberCount"))+"명",12,MUTED,false);members.setGravity(Gravity.END);labels.addView(members,weight());intro.addView(labels);if(!str(group,"description").isEmpty())add(intro,t(str(group,"description"),14,INK,false),12);
        JsonObject owner=object(group,"owner");TextView ownerView=t("모임장 · "+str(owner,"nickname","사용자"),12,MUTED,false);ownerView.setMinimumHeight(d(40));click(ownerView,"모임장 프로필",()->showAuthor(id(owner)));add(intro,ownerView,6);
        boolean closed=bool(group,"closed"),mine=bool(group,"mine"),joined=bool(group,"joined");
        if(closed)add(intro,t("종료된 모임이에요. 새 글 작성과 가입은 할 수 없어요.",12,MUTED,false),8);
        else{
            LinearLayout actions=row(activity);
            if(!mine){ActionButton join=button(activity,joined?"모임 나가기":"참여하기",!joined,()->membership(!joined));join.setTag("community-group-membership");join.setEnabled(!pending.contains("membership:"+groupId));actions.addView(join,weight());}
            if(joined||mine){ActionButton compose=button(activity,"글 작성",true,()->host.compose(groupId,str(group,"name")));compose.setTag("community-group-compose");LayoutParams p=weight();if(!mine)p.leftMargin=d(8);actions.addView(compose,p);}add(intro,actions,6);
        }
        add(intro,t("이 모임의 게시글은 전체 커뮤니티에도 공개됩니다.",11,MUTED,false),10);add(body,intro,12);renderError();
        if(loading&&posts.isEmpty())add(body,t("모임 글을 불러오고 있어요",13,MUTED,false),18);
        if(!loading&&posts.isEmpty()&&error.isEmpty())add(body,t("아직 글이 없어요. 첫 이야기를 나눠보세요.",13,MUTED,false),20);
        for(JsonObject post:posts)add(body,host.post(post),12);footerMore();restore(y);
    }
    private void membership(boolean active){
        if(!valid()||group==null||bool(group,"closed")||pending.contains("membership:"+groupId))return;
        if(!active){long target=groupId;confirm("모임에서 나갈까요?","작성한 공개 글과 건강 기록은 유지돼요.","나가기",()->setMembership(target,false));return;}setMembership(groupId,true);
    }
    private void setMembership(long target,boolean active){
        String key="membership:"+target;if(!valid()||target<=0||!pending.add(key))return;if(groupId==target)renderGroup();write(gateway.groupMembership(target,active,cb(value->{pending.remove(key);replaceGroup(value);if(groupId==target){group=value.deepCopy();if(shown)renderGroup();}},failure->{pending.remove(key);toast(failure.message);if(shown&&groupId==target)renderGroup();})));
    }
    private void groupManagement(){
        if(group==null||!bool(group,"mine"))return;Popup modal=new Popup("모임 관리");ActionButton edit=button(activity,"모임 정보 수정",false,()->{modal.dismiss();groupForm(group);});edit.setTag("community-group-edit");modal.content.addView(edit);
        if(!bool(group,"closed")){ActionButton close=button(activity,"모임 종료",false,()->{modal.dismiss();confirm("모임을 종료할까요?","새 글 작성과 가입이 중단돼요. 기존 공개 글과 건강 기록은 유지됩니다.","종료",this::closeGroup);});close.setTag("community-group-close");add(modal.content,close,8);}modal.show();
    }
    private void closeGroup(){
        if(!valid()||groupId<=0||!pending.add("close"))return;long target=groupId;write(gateway.closeGroup(target,cb(value->{pending.remove("close");replaceGroup(value);if(groupId==target){group=value.deepCopy();renderGroup();}toast("모임을 종료했어요");},failure->{pending.remove("close");toast(failure.message);})));
    }
    private void replaceGroup(JsonObject value){for(int i=0;i<groups.size();i++)if(id(groups.get(i))==id(value)){if(bool(value,"closed")||"MINE".equals(groupView)&&!bool(value,"joined"))groups.remove(i);else groups.set(i,value.deepCopy());return;}}
    private void more(){if(!valid()||loading||loadingMore||!hasMore||next==null)return;if(groupId>0)loadGroupPosts(true);else loadGroups(true);}
    private void footerMore(){if(loadingMore)add(body,t("더 불러오고 있어요",12,MUTED,false),14);else if(hasMore){ActionButton more=button(activity,"더 보기",false,this::more);more.setTag("community-social-more");add(body,more,14);}}
    private void renderError(){if(error.isEmpty())return;LinearLayout box=card();box.addView(t(error,13,MUTED,false));add(box,button(activity,"다시 불러오기",false,this::refresh),8);add(body,box,14);}
    private void applyPage(JsonObject value,String key,List<JsonObject> target,boolean append,Long before){
        JsonArray rows=array(value,key);List<JsonObject> parsed=new ArrayList<>();long last=before==null?Long.MAX_VALUE:before;boolean invalid=value==null||!value.has(key)||!value.get(key).isJsonArray()||rows.size()>50;
        for(JsonElement item:rows){if(!item.isJsonObject()){invalid=true;break;}JsonObject row=item.getAsJsonObject();long id=id(row);if(id<=0||id>=last){invalid=true;break;}last=id;parsed.add(row.deepCopy());}
        Long cursor=null;boolean more=bool(value,"hasMore");try{if(value!=null&&value.has("nextBeforeId")&&!value.get("nextBeforeId").isJsonNull())cursor=value.get("nextBeforeId").getAsBigDecimal().longValueExact();}catch(RuntimeException bad){invalid=true;}
        if(more&&(parsed.isEmpty()||cursor==null||cursor<=0||cursor>last))invalid=true;
        if(invalid){error="목록을 확인하지 못했어요. 다시 불러와 주세요.";hasMore=false;next=null;return;}
        if(!append)target.clear();Set<Long> existing=new LinkedHashSet<>();for(JsonObject row:target)existing.add(id(row));for(JsonObject row:parsed)if(existing.add(id(row)))target.add(row);hasMore=more;next=more?cursor:null;
    }

    void showTopics(){
        if(!valid())return;Popup popup=new Popup("관심 주제");popup.content.addView(t("관심 있는 주제를 최대 3개 골라주세요. 건강 기록은 추천에 사용하지 않아요.",13,MUTED,false));LinearLayout options=column(activity);add(popup.content,options,12);TextView loading=t("주제를 불러오고 있어요",13,MUTED,false);options.addView(loading);popup.show();
        write(gateway.topics(cb(value->{if(!popup.open())return;options.removeAllViews();Set<String> selected=new LinkedHashSet<>();for(JsonElement topic:array(value,"selectedTopics"))if(topic.isJsonPrimitive())selected.add(topic.getAsString());
            List<ToggleRow> toggles=new ArrayList<>();for(int i=0;i<TOPICS.length;i++){String code=TOPICS[i];ToggleRow option=toggle(activity,LABELS[i],selected.contains(code),active->{if(active&&selected.size()>=3){for(ToggleRow row:toggles)if(("community-topic-"+code).equals(row.getTag()))row.setChecked(false);popup.message("최대 3개까지 선택할 수 있어요.");return;}if(active)selected.add(code);else selected.remove(code);popup.message("");});option.setTag("community-topic-"+code);toggles.add(option);options.addView(option);}
            ActionButton save=button(activity,"저장",true,()->{JsonObject request=new JsonObject();JsonArray topics=new JsonArray();for(String code:selected)topics.add(code);request.add("topics",topics);popup.lock(true);write(gateway.updateTopics(request,cb(updated->{if(!popup.open())return;popup.dismiss();host.topicsChanged();if(shown&&"GROUPS".equals(page)&&"RECOMMENDED".equals(groupView))refresh();toast("관심 주제를 저장했어요");},failure->{if(popup.open()){popup.lock(false);popup.message(failure.message);}})));});save.setTag("community-topics-save");popup.actions.addView(save);
        },failure->{if(popup.open()){options.removeAllViews();options.addView(t(failure.message,13,MUTED,false));add(options,button(activity,"다시 확인",false,()->{popup.dismiss();showTopics();}),8);}})));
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
        if(!valid())return;Popup popup=new Popup(existing==null?"모임 만들기":"모임 정보 수정");Field name=field(activity,"모임 이름","2~40자",InputType.TYPE_CLASS_TEXT);name.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(40)});name.input.setText(str(existing,"name"));name.input.setTag("community-group-name");popup.content.addView(name.layout);Field description=field(activity,"소개","어떤 모임인가요? (300자 이내)",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);description.input.setSingleLine(false);description.input.setMinLines(2);description.input.setMaxLines(4);description.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(300)});description.input.setText(str(existing,"description"));description.input.setTag("community-group-description");add(popup.content,description.layout,10);add(popup.content,t("모임 주제",13,INK,true),14);
        final String[] selected={str(existing,"topic",TOPICS[0])};List<ActionButton> choices=new ArrayList<>();for(int i=0;i<TOPICS.length;i++){String code=TOPICS[i];ActionButton choice=button(activity,LABELS[i],false,()->{selected[0]=code;for(ActionButton button:choices){boolean checked=("community-group-topic-"+code).equals(button.getTag());button.setSelected(checked);button.setTone(checked?SOFT:WHITE,checked?BLUE:INK,checked?0:LINE);}});choice.setTag("community-group-topic-"+code);boolean checked=code.equals(selected[0]);choice.setSelected(checked);choice.setTone(checked?SOFT:WHITE,checked?BLUE:INK,checked?0:LINE);choices.add(choice);add(popup.content,choice,0);}
        add(popup.content,t("누구나 볼 수 있는 공개 모임이에요. 게시글은 전체 커뮤니티에도 표시됩니다.",11,MUTED,false),10);String requestId=UUID.randomUUID().toString();final String[] fingerprint={""},key={requestId};
        ActionButton save=button(activity,existing==null?"만들기":"저장",true,()->{if(name.value().length()<2){name.error("모임 이름을 2자 이상 입력해 주세요.");return;}JsonObject request=new JsonObject();request.addProperty("name",name.value());request.addProperty("description",description.value());request.addProperty("topic",selected[0]);String value=request.toString();if(!fingerprint[0].equals(value)){fingerprint[0]=value;key[0]=UUID.randomUUID().toString();}request.addProperty("clientRequestId",key[0]);popup.lock(true);HealthGateway.Callback<JsonObject> result=cb(created->{if(!popup.open())return;popup.dismiss();if(existing==null){listY=scroll.getScrollY();listNext=next;listHasMore=hasMore;if("RECOMMENDED".equals(groupView))reloadGroupsOnBack=true;else{groups.removeIf(row->id(row)==id(created));groups.add(0,created.deepCopy());}}else{replaceGroup(created);if("RECOMMENDED".equals(groupView))reloadGroupsOnBack=true;}groupId=id(created);group=created.deepCopy();posts.clear();loading=true;scroll.scrollTo(0,0);updateBack();refresh();},failure->{if(popup.open()){popup.lock(false);popup.message(failure.message);}});write(existing==null?gateway.createGroup(request,result):gateway.editGroup(id(existing),request,result));});save.setTag("community-group-save");popup.actions.addView(save);popup.show();
    }

    private void confirm(String title,String message,String positive,Runnable action){Popup popup=new Popup(title);popup.content.addView(t(message,14,MUTED,false));LinearLayout row=row(activity);row.addView(button(activity,"취소",false,popup::dismiss),weight());ActionButton yes=button(activity,positive,true,()->{popup.dismiss();action.run();});LayoutParams p=weight();p.leftMargin=d(8);row.addView(yes,p);popup.actions.addView(row);popup.show();}
    private final class Popup {
        final Dialog dialog=new Dialog(activity);final LinearLayout shell=column(activity),content=column(activity),actions=column(activity);final TextView notice=t("",12,BLUE,false);final View close;boolean busy;
        Popup(String title){dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);shell.setPadding(d(18),d(12),d(18),d(18));shell.setBackground(round(activity,WHITE,22,0));LinearLayout heading=row(activity);TextView text=t(title,19,INK,true);ViewCompat.setAccessibilityHeading(text,true);heading.addView(text,weight());close=icon("close","닫기","community-social-close",this::dismiss);heading.addView(close);shell.addView(heading);ScrollView scroll=new ScrollView(activity);scroll.setNestedScrollingEnabled(false);scroll.setVerticalScrollBarEnabled(false);content.setPadding(0,d(8),0,d(8));scroll.addView(content);shell.addView(scroll,new LayoutParams(-1,-2));notice.setVisibility(GONE);add(shell,notice,4);add(shell,actions,10);dialog.setContentView(shell);dialog.setOnDismissListener(v->popups.remove(this));}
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
    private void restore(int y){scroll.post(()->{if(!disposed)scroll.scrollTo(0,y);});}
    private static String topic(String code){for(int i=0;i<TOPICS.length;i++)if(TOPICS[i].equals(code))return LABELS[i];return "실천";}
    private static String week(String start,String end){try{DateTimeFormatter format=DateTimeFormatter.ofPattern("M월 d일");return LocalDate.parse(start).format(format)+" – "+LocalDate.parse(end).format(format);}catch(RuntimeException invalid){return "이번 주";}}
}
