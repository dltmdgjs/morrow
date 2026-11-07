package com.daniel.health.morrow.ui;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import com.daniel.health.morrow.data.CommunitySharePreview;
import com.daniel.health.morrow.data.CommunityExercisePlanSelection;
import com.daniel.health.morrow.data.CommunityRecords;
import com.daniel.health.morrow.data.CommunityState;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.CommunityGateway;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import retrofit2.Call;
import static com.daniel.health.morrow.data.Jsons.*;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Account-bound, opt-in public sharing. Reads never publish or create health records. */
public final class CommunityScreen extends LinearLayout {
    private static final ZoneId SEOUL=ZoneId.of("Asia/Seoul");
    private final AppCompatActivity activity;
    private final HealthGateway health;
    private final CommunityGateway gateway;
    private final BooleanSupplier session;
    private final Runnable choosePhoto,unauthorized,recordsChanged,plansChanged;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService photos=Executors.newSingleThreadExecutor();
    private final List<Call<?>> calls=new ArrayList<>();
    private final Set<Modal> dialogs=new HashSet<>();
    private final Set<String> pending=new HashSet<>();
    private final LinkedHashMap<Long,Bitmap> imageCache=new LinkedHashMap<>(8,.75f,true);
    private final Map<Long,List<ImageView>> imageWaiters=new HashMap<>();
    private final Set<Long> imageLoading=new HashSet<>();
    private final ArrayDeque<Long> imageQueue=new ArrayDeque<>();
    private final ScrollView feedScroll;
    private final CommunityScrollPane feedPane;
    private final LinearLayout feedItems;
    private final CommunityFeedFilter feedViewLabel;
    private final LinearLayout feedFilters;
    private final CommunityFeedFilter categoryControl;
    private final CommunitySocialView social;
    private final CommunityState state;
    private int section;
    private Draft draft=new Draft();
    private Modal composeModal;
    private DetailUi detail;
    private boolean visible,loaded,released,expired;
    private boolean detailMode;private long detailPostId;private Runnable detailBack=()->{},postChanged=()->{};private LongConsumer postOpener;
    private int imageEpoch,imagesRunning,photoEpoch,postRefreshGeneration;
    private boolean lastFeedRequestAppend;
    private Consumer<LocalDate> journalOpener;
    private final Set<String> recentPlanImports=new HashSet<>();
    private LocalDate recentImportDate=today();

    public CommunityScreen(AppCompatActivity activity,HealthGateway health,Runnable choosePhoto,
            Runnable unauthorized,Runnable recordsChanged,Runnable plansChanged){
        super(activity);this.activity=activity;this.health=health;this.gateway=health.community();
        this.session=gateway.sessionValidity();this.choosePhoto=choosePhoto;this.unauthorized=unauthorized;
        this.recordsChanged=recordsChanged;this.plansChanged=plansChanged;
        this.postOpener=id->activity.startActivity(com.daniel.health.morrow.CommunityPostActivity.intent(activity,id));
        this.journalOpener=date->toast("홈에서 기록을 확인해 주세요.");
        setOrientation(VERTICAL);setBackgroundColor(BG);setTag("community-screen");
        LinearLayout sections=column(activity);sections.setPadding(d(20),d(14),d(20),d(8));LinearLayout sectionTools=row(activity);SegmentControl tabs=segmented(activity,new String[]{"피드","챌린지","모임"},0,this::selectSection);tabs.setTag("community-sections");sectionTools.addView(tabs,weight());FrameLayout manage=icon("more","커뮤니티 관리","community-manage",this::openManagement);LayoutParams managementPosition=new LayoutParams(d(44),d(48));managementPosition.leftMargin=d(6);sectionTools.addView(manage,managementPosition);sections.addView(sectionTools);addView(sections);
        LinearLayout filters=column(activity);feedFilters=filters;filters.setPadding(d(20),d(4),d(20),d(4));
        LinearLayout tools=row(activity);feedViewLabel=new CommunityFeedFilter(activity,this::alive,this::selectFeedView);tools.addView(feedViewLabel,weight());
        categoryControl=CommunityFeedFilter.categories(activity,this::alive,this::selectCategory);categoryControl.setPadding(d(8),0,d(8),0);tools.addView(categoryControl,new LayoutParams(d(88),-2));
        FrameLayout compose=icon("plus","글 작성","community-compose",this::compose);compose.removeAllViews();compose.addView(new IconView(activity,"plus",WHITE),new FrameLayout.LayoutParams(d(21),d(21),Gravity.CENTER));compose.setBackground(round(activity,BLUE,22,0));LayoutParams composePosition=new LayoutParams(d(44),d(44));composePosition.leftMargin=d(8);tools.addView(compose,composePosition);
        filters.addView(tools);addView(filters);
        feedPane=new CommunityScrollPane(activity,"community-feed",()->alive()&&visible&&!detailMode&&section==0,this::refresh);
        feedScroll=feedPane.scroll();
        feedItems=column(activity);feedItems.setPadding(d(20),d(2),d(20),d(80));feedScroll.addView(feedItems);addView(feedPane,new LayoutParams(-1,0,1));
        state=new CommunityState(gateway,this::renderFeed);
        social=new CommunitySocialView(activity,gateway,new CommunitySocialView.Host(){
            public boolean active(){return alive();}
            public View post(JsonObject value){return postCard(value,false,false);}
            public void compose(long groupId,String name){composeGroup(groupId,name);}
            public void authorChanged(){if("FOLLOWING".equals(state.view))state.refresh();}
            public void blockAuthor(JsonObject author){block(author);}
            public void openRecords(LocalDate date){if(alive()&&date!=null)journalOpener.accept(date);}
        });social.setVisibility(GONE);addView(social,new LayoutParams(-1,0,1));
        feedScroll.setOnScrollChangeListener((v,x,y,oldX,oldY)->{if(visible&&!detailMode&&section==0&&state.error.isEmpty()&&feedItems.getHeight()-y-feedScroll.getHeight()<d(240))state.loadMore();});
    }

    public void onVisible(boolean value){
        if(released)return;visible=value;feedPane.setActive(value&&!detailMode&&section==0);if(!value){feedViewLabel.dismiss();categoryControl.dismiss();}social.visible(value&&!detailMode&&section>0);
        if(value&&!alive())return;
        if(detailMode){if(value&&!loaded){loaded=true;state.reloadMe();openDetail(detailPostId);}if(value)pumpImages();return;}
        if(value&&!loaded){loaded=true;state.reloadMe();state.refresh();}
        if(value)pumpImages();
    }
    public void refresh(){if(alive()){postRefreshGeneration++;invalidateImages();loaded=true;state.reloadMe();if(detailMode&&detail!=null)detail.reloadPost();else if(section>0)social.refresh();else state.refresh();}}
    /** Reconcile a returned detail without discarding loaded pages or their scroll position. */
    public void refreshPost(long postId){
        if(postId<=0||!alive()||detailMode)return;social.refreshPost(postId);int revision=++postRefreshGeneration;invalidateImages();long authorId=0;for(JsonObject post:state.posts)if(id(post)==postId){authorId=id(object(post,"author"));break;}final long targetAuthor=authorId;
        track(gateway.blocks(callback(value->{if(revision!=postRefreshGeneration)return;boolean targetBlocked=false;for(JsonElement item:array(value,"authors")){if(item.isJsonObject()){long blockedAuthor=id(item.getAsJsonObject());state.removeAuthor(blockedAuthor);social.blockedAuthor(blockedAuthor);if(blockedAuthor==targetAuthor)targetBlocked=true;}}
            // A block is reversible: do not turn its intentionally hidden post into a deletion tombstone.
            if(targetBlocked)return;
            track(gateway.detail(postId,callback(post->{if(revision==postRefreshGeneration)state.upsert(post);},failure->{if(revision!=postRefreshGeneration)return;if(failure.status==404)state.removePost(postId);else error(failure);})));
        },failure->{if(revision==postRefreshGeneration)error(failure);})));
    }
    public void setPostOpener(LongConsumer opener){if(opener!=null)postOpener=opener;}
    public void setJournalOpener(Consumer<LocalDate> opener){if(opener!=null)journalOpener=opener;}
    public static CommunityScreen postDetail(AppCompatActivity activity,HealthGateway health,Runnable choosePhoto,Runnable unauthorized,Runnable postChanged,Runnable plansChanged,long postId,Runnable back){
        CommunityScreen screen=new CommunityScreen(activity,health,choosePhoto,unauthorized,()->{},plansChanged);screen.detailMode=true;screen.detailPostId=postId;screen.detailBack=back;screen.postChanged=postChanged;screen.removeAllViews();screen.setTag("community-post-detail");return screen;
    }
    private void selectCategory(String category){if(alive()){feedViewLabel.dismiss();feedScroll.scrollTo(0,0);state.setFilter(category,state.view);}}
    private void selectSection(int index){if(!alive()||section==index)return;feedViewLabel.dismiss();categoryControl.dismiss();section=index;feedFilters.setVisibility(index==0?VISIBLE:GONE);feedPane.setVisibility(index==0?VISIBLE:GONE);feedPane.setActive(visible&&index==0);social.setVisibility(index==0?GONE:VISIBLE);if(index>0)social.showPage(index==1?"CHALLENGES":"GROUPS");social.visible(visible&&index>0);}
    public void release(){
        if(released)return;released=true;visible=false;photoEpoch++;imageEpoch++;
        feedViewLabel.dismiss();categoryControl.dismiss();feedPane.release();state.dispose();social.release();for(Call<?> call:calls)if(call!=null)call.cancel();calls.clear();
        for(Modal modal:new ArrayList<>(dialogs))modal.dismiss();dialogs.clear();
        photos.shutdownNow();main.removeCallbacksAndMessages(null);imageCache.clear();imageWaiters.clear();imageQueue.clear();imageLoading.clear();
        draft=new Draft();recentPlanImports.clear();feedItems.removeAllViews();
    }
    private boolean alive(){
        if(released)return false;if(session.getAsBoolean()&&gateway.hasSession())return true;
        if(!expired){expired=true;imageCache.clear();draft=new Draft();for(Modal modal:new ArrayList<>(dialogs))modal.dismiss();unauthorized.run();}return false;
    }
    private <T> HealthGateway.Callback<T> callback(Consumer<T> success){return callback(success,this::error);}
    private <T> HealthGateway.Callback<T> callback(Consumer<T> success,Consumer<ApiError> failure){
        return new HealthGateway.Callback<T>(){
            public void onSuccess(T value){if(alive())success.accept(value);}
            public void onError(ApiError value){if(!alive())return;if(value.isUnauthorized()){unauthorized.run();return;}failure.accept(value);}
        };
    }
    private void track(Call<?> call){if(call!=null)calls.add(call);}
    private void error(ApiError failure){toast(failure.message);}
    private void toast(String value){if(!released)Toast.makeText(activity,value,Toast.LENGTH_LONG).show();}

    private void renderFeed(){
        if(!alive())return;updateComposerDisplayName();if(detailMode)return;feedPane.setBusy(state.loading||state.loadingMore);if(state.loading||state.loadingMore)lastFeedRequestAppend=state.loadingMore;int y=feedScroll.getScrollY();feedItems.removeAllViews();
        if("INTERESTS".equals(state.view)){state.setFilter(state.category,"ALL");return;}
        feedViewLabel.setValue(state.view);categoryControl.setValue(state.category);
        if(state.posts.isEmpty()){
            if(!state.error.isEmpty())addFeedError();
            else if(state.loading||state.loadingMore){LinearLayout box=card();box.setTag("community-feed-loading");box.addView(t("게시글을 불러오고 있어요",15,MUTED,false));add(feedItems,box,12);}
            else{
                LinearLayout box=card();box.setTag("community-feed-empty");boolean filtered=!"ALL".equals(state.category);String kind=filtered?CommunitySharePreview.category(state.category)+" 글":"글";
                box.addView(t("SAVED".equals(state.view)?"저장한 "+kind+"이 없어요":"MINE".equals(state.view)?"아직 작성한 "+kind+"이 없어요":"FOLLOWING".equals(state.view)?"팔로잉한 사람의 "+kind+"이 없어요":filtered?"아직 "+kind+"이 없어요":"아직 게시글이 없어요",17,INK,true));
                if("SAVED".equals(state.view)||"FOLLOWING".equals(state.view)||filtered){add(box,t("SAVED".equals(state.view)?"다시 보고 싶은 글의 저장 버튼을 눌러 모아보세요.":"전체 글에서 식사와 운동 이야기를 둘러보세요.",13,MUTED,false),9);ActionButton all=button(activity,"전체 글 보기",true,this::showAllPosts);all.setTag("community-feed-empty-all");add(box,all,16);}
                else{add(box,t("식사나 운동 기록을 골라 첫 글을 나눠보세요. 선택한 내용만 공개돼요.",13,MUTED,false),9);add(box,button(activity,"글 작성",true,this::compose),16);}add(feedItems,box,12);
            }
        }
        for(JsonObject post:state.posts)add(feedItems,postCard(post,false),12);
        if(!state.posts.isEmpty()&&!state.error.isEmpty())addFeedError();
        else if(!state.posts.isEmpty()&&state.loadingMore)add(feedItems,t("더 불러오고 있어요",12,MUTED,false),14);
        else if(state.error.isEmpty()&&!state.loadingMore&&state.hasMore){ActionButton more=button(activity,"글 더 보기",false,state::loadMore);more.setTag("community-feed-more");add(feedItems,more,14);}
        else if(state.error.isEmpty()&&!state.posts.isEmpty()){TextView end=t("마지막 게시글이에요",11,MUTED,false);end.setGravity(Gravity.CENTER);add(feedItems,end,20);}
        feedScroll.post(()->{if(!released)feedScroll.scrollTo(0,y);});pumpImages();
    }
    private void showAllPosts(){if(!alive())return;feedScroll.scrollTo(0,0);state.setFilter("ALL","ALL");}
    private void addFeedError(){LinearLayout box=card();box.setTag("community-feed-error");box.addView(t(state.error,13,MUTED,false));add(box,button(activity,"다시 불러오기",false,lastFeedRequestAppend?state::loadMore:this::refresh),8);add(feedItems,box,12);}
    private LinearLayout postCard(JsonObject post,boolean full){
        return postCard(post,full,true);
    }
    private LinearLayout postCard(JsonObject post,boolean full,boolean showGroupOrigin){
        long postId=id(post);LinearLayout box=card();box.setTag("community-post-"+postId);
        if(!full)click(box,"게시글 보기",()->openDetail(postId));
        CommunityGroupLabel groupLabel=new CommunityGroupLabel(activity,postId,object(post,"group"));
        boolean hasGroup=showGroupOrigin&&groupLabel.getVisibility()!=GONE;if(hasGroup)box.addView(groupLabel);
        LinearLayout author=row(activity);JsonObject identity=object(post,"author");
        TextView name=t(str(identity,"nickname","사용자"),14,INK,true);name.setMaxLines(1);name.setEllipsize(TextUtils.TruncateAt.END);name.setMinimumHeight(d(40));name.setGravity(Gravity.CENTER_VERTICAL);if(bool(identity,"anonymous")){name.setTag("community-anonymous-post-author-"+postId);}else{name.setTag("community-author-"+id(identity));if(id(identity)>0)click(name,"작성자 프로필",()->social.showAuthor(id(identity)));}author.addView(name,weight());
        author.addView(t(time(str(post,"createdAt")),10,MUTED,false));
        author.addView(icon("more","게시글 메뉴","community-post-menu-"+postId,()->postMenu(post)),new LayoutParams(d(48),d(48)));if(hasGroup)add(box,author,6);else box.addView(author);
        LinearLayout labels=row(activity);labels.addView(pill(CommunitySharePreview.category(str(post,"category"))));
        if(object(post,"record")!=null){TextView linked=t("앱 기록 연결",10,MUTED,false);linked.setPadding(d(8),0,0,0);labels.addView(linked);}add(box,labels,2);
        if(bool(post,"imageAvailable")){
            PostImage image=new PostImage(postId,full);add(box,image,12);image.getLayoutParams().height=d(full?220:184);loadImage(postId,image.image);
        }
        TextView text=t(str(post,"text"),14,INK,false);if(!full){text.setMaxLines(4);text.setEllipsize(TextUtils.TruncateAt.END);click(text,"게시글과 댓글 보기",()->openDetail(postId));}text.setTag("community-post-text-"+postId);add(box,text,12);
        List<JsonObject> records=CommunityRecords.list(post);
        int previewCount=full?records.size():Math.min(2,records.size());
        for(int i=0;i<previewCount;i++){
            JsonObject record=records.get(i);LinearLayout preview;
            if("EXERCISE".equals(str(record,"kind"))){
                JsonObject source=post.deepCopy();source.add("record",record.deepCopy());
                String duration=known(record,"durationMinutes")?CommunitySharePreview.value(record,"durationMinutes","분"):"시간 비공개";
                if(recentlyImported(postId,record))duration+=" · 방금 담음";
                CommunityExerciseRow exercise=new CommunityExerciseRow(activity,str(record,"name"),duration,()->new ImportUi(source).show());
                exercise.setTag("community-exercise-"+postId+"-"+i);
                exercise.addButton().setTag("community-import-"+postId+"-"+i);preview=exercise;
            }else preview=snapshot(record);
            if(!full)click(preview,"게시글 보기",()->openDetail(postId));
            add(box,preview,8);
        }
        if(!full&&records.size()>previewCount){TextView more=smallLink("운동 "+(records.size()-previewCount)+"개 더 보기",()->openDetail(postId));more.setTag("community-preview-more-"+postId);add(box,more,0);}
        LinearLayout actions=row(activity);
        actions.addView(reaction("heart",bool(post,"cheered"),"응원 "+(long)num(post,"cheerCount"),"community-cheer-"+postId,
                pending.contains("cheer:"+postId),()->react(post,true)),weight());
        actions.addView(reaction("chat",false,"댓글 "+(long)num(post,"commentCount"),"community-comments-"+postId,false,()->{if(full&&detail!=null)detail.focus();else openDetail(postId);}),weight());
        actions.addView(reaction("bookmark",bool(post,"saved"),bool(post,"saved")?"저장됨":"저장","community-save-"+postId,
                pending.contains("bookmark:"+postId),()->react(post,false)),weight());add(box,actions,10);
        return box;
    }
    private LinearLayout snapshot(JsonObject record){
        LinearLayout box=column(activity);box.setPadding(d(12),d(12),d(12),d(12));box.setBackground(round(activity,BG,12,0));
        if("MEAL".equals(str(record,"kind"))){
            box.addView(t(str(record,"name"),14,INK,true));
            if(known(record,"calories")||known(record,"protein")||known(record,"carbohydrate")||known(record,"fat")){
                String unit=str(record,"unit");String amount=known(record,"amount")?CommunitySharePreview.value(record,"amount",unit.isEmpty()?"":" "+unit)+" · ":"";
                add(box,t(amount+CommunitySharePreview.value(record,"calories"," kcal"),13,INK,true),6);
                add(box,t("탄수 "+CommunitySharePreview.value(record,"carbohydrate"," g")+" · 단백질 "+CommunitySharePreview.value(record,"protein"," g")+" · 지방 "+CommunitySharePreview.value(record,"fat"," g"),11,MUTED,false),5);
                add(box,t("DATABASE".equals(str(record,"nutritionSource"))?"음식 데이터 기준":"작성자 입력 영양정보",10,MUTED,false),6);
            }else add(box,t("영양정보 비공개",11,MUTED,false),6);
        }else{LinearLayout line=row(activity);line.addView(t(str(record,"name"),14,INK,true),weight());TextView time=t(known(record,"durationMinutes")?CommunitySharePreview.value(record,"durationMinutes","분"):"시간 비공개",12,MUTED,false);time.setPadding(d(8),0,0,0);line.addView(time);box.addView(line);}
        return box;
    }
    private View reaction(String icon,boolean selected,String label,String tag,boolean busy,Runnable action){
        LinearLayout button=row(activity);button.setTag(tag);button.setGravity(Gravity.CENTER);button.setMinimumHeight(d(48));button.setPadding(d(4),d(6),d(4),d(6));
        button.addView(new IconView(activity,icon,selected?BLUE:MUTED),new LayoutParams(d(18),d(18)));TextView copy=t(label,11,selected?BLUE:MUTED,selected);copy.setPadding(d(5),0,0,0);button.addView(copy);click(button,label,action);button.setEnabled(!busy);button.setAlpha(busy?.45f:1);return button;
    }
    private void react(JsonObject post,boolean cheer){
        if(!alive())return;long postId=id(post);String key=(cheer?"cheer:":"bookmark:")+postId;if(!pending.add(key))return;renderFeed();
        HealthGateway.Callback<JsonObject> result=callback(value->{pending.remove(key);state.upsert(value);social.updatedPost(value);postChanged.run();if(detail!=null&&detail.postId==postId)detail.update(value);},failure->{pending.remove(key);renderFeed();error(failure);});
        track(cheer?gateway.cheer(postId,!bool(post,"cheered"),result):gateway.bookmark(postId,!bool(post,"saved"),result));
    }
    private void selectFeedView(String next){if(!alive())return;categoryControl.dismiss();feedScroll.scrollTo(0,0);state.setFilter(state.category,next);}
    public void openManagement(){if(alive())track(gateway.me(callback(value->{state.me=value.deepCopy();settings();})));}
    private void settings(){
        List<String> labels=new ArrayList<>(List.of("숨김·차단 관리"));if(bool(state.me,"canModerate"))labels.add("신고 관리");
        choose("커뮤니티 관리",labels.toArray(new String[0]),index->{if(index==0)blocks();else reports();});
    }

    private void compose(){if(!alive())return;if(draft.editingPostId>0||draft.groupId>0)draft=new Draft();showComposer();}
    private void composeGroup(long groupId,String name){if(!alive()||groupId<=0)return;if(draft.editingPostId>0||draft.groupId!=groupId)draft=new Draft();draft.groupId=groupId;draft.groupName=name;showComposer();}
    private void editPost(JsonObject post){if(!alive())return;Draft edit=new Draft();edit.editingPostId=id(post);edit.expectedUpdatedAt=str(post,"updatedAt");edit.category=str(post,"category","QUESTION");edit.text=str(post,"text");edit.anonymous=bool(object(post,"author"),"anonymous");edit.keptRecords.addAll(CommunityRecords.list(post));edit.recordAction="KEEP";edit.imageAction="KEEP";edit.existingImage=bool(post,"imageAvailable");draft=edit;showComposer();}
    private void showComposer(){if(composeModal!=null&&composeModal.showing()){composeModal.dialog.show();return;}Modal created=new Modal(draft.editingPostId>0?"글 수정":"글 작성");composeModal=created;created.onDismiss=()->{if(composeModal==created)composeModal=null;};renderCompose();created.show();}
    private void renderCompose(){
        Modal modal=composeModal;if(modal==null)return;int y=modal.scroll.getScrollY();modal.body.removeAllViews();modal.footer.removeAllViews();Draft value=draft;
        if(value.groupId>0){TextView context=t(value.groupName+" · 공개 모임",13,BLUE,true);context.setTag("community-compose-group");modal.body.addView(context);add(modal.body,t("모임 글은 전체 커뮤니티에도 공개됩니다.",12,MUTED,false),7);}
        int selected="MEAL".equals(value.category)?0:"EXERCISE".equals(value.category)?1:2;
        SegmentControl category=segmented(activity,new String[]{"식사","운동","질문"},selected,index->{if(value.busy)return;String next=new String[]{"MEAL","EXERCISE","QUESTION"}[index];if(next.equals(value.category))return;value.selectCategory(next);value.changed();renderCompose();});category.setTag("community-compose-category");category.setEnabled(!value.busy);modal.body.addView(category);
        Field text=field(activity,"내용","무엇을 나누고 싶나요?",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);text.input.setSingleLine(false);text.input.setMinLines(3);text.input.setMaxLines(7);text.input.setGravity(Gravity.TOP);text.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});text.input.setText(value.text);text.input.setEnabled(!value.busy);text.input.setTag("community-compose-text");watch(text.input,copy->{value.text=copy;value.changed();});add(modal.body,text.layout,14);
        boolean hasPhoto=value.photo!=null||value.existingImage;LinearLayout attach=row(activity);ActionButton image=button(activity,hasPhoto?"사진 바꾸기":"사진 추가",false,()->{if(!value.busy&&!value.photoProcessing)choosePhoto.run();});image.setTag("community-compose-photo");image.setEnabled(!value.busy&&!value.photoProcessing);attach.addView(image,weight());
        if(!"QUESTION".equals(value.category)){ActionButton record=button(activity,value.records.isEmpty()&&value.keptRecords.isEmpty()?"내 기록 연결":"기록 바꾸기",false,()->pickRecord(value));record.setTag("community-compose-record");record.setEnabled(!value.busy);LayoutParams p=weight();p.leftMargin=d(8);attach.addView(record,p);}add(modal.body,attach,10);
        if(value.photoProcessing)add(modal.body,t("사진을 준비하고 있어요",12,MUTED,false),8);
        if(hasPhoto){
            FrameLayout imageFrame;
            if(value.photo!=null){imageFrame=new FrameLayout(activity);ImageView preview=new ImageView(activity);preview.setImageBitmap(BitmapFactory.decodeByteArray(value.photo,0,value.photo.length));preview.setScaleType(ImageView.ScaleType.CENTER_CROP);preview.setBackground(round(activity,SOFT,12,0));preview.setClipToOutline(true);imageFrame.addView(preview,new FrameLayout.LayoutParams(-1,-1));}
            else{PostImage remote=new PostImage(value.editingPostId,true);imageFrame=remote;loadImage(value.editingPostId,remote.image);}
            imageFrame.setTag("community-compose-image-preview");add(modal.body,imageFrame,10);imageFrame.getLayoutParams().height=d(150);TextView remove=smallLink("사진 삭제",()->{if(!value.busy){value.photo=null;value.existingImage=false;value.imageAction="REMOVE";value.changed();renderCompose();}});remove.setTag("community-edit-image-remove");add(modal.body,remove,0);
        }
        if(!value.records.isEmpty()||!value.keptRecords.isEmpty()){
            add(modal.body,t("공개할 항목",13,INK,true),14);
            if("KEEP".equals(value.recordAction))add(modal.body,t("기존 글에 공개한 기록 항목을 그대로 유지해요. 다른 기록을 연결하려면 ‘기록 바꾸기’를 눌러주세요.",11,MUTED,false),6);
            else if("MEAL".equals(value.category)){ToggleRow toggle=toggle(activity,"섭취량과 영양정보 공개",value.shareNutrition,flag->{value.shareNutrition=flag;value.changed();renderCompose();});toggle.setTag("community-share-nutrition");toggle.setEnabled(!value.busy);add(modal.body,toggle,4);}
            else{ToggleRow toggle=toggle(activity,"운동 시간 공개",value.shareDuration,flag->{value.shareDuration=flag;value.changed();renderCompose();});toggle.setTag("community-share-duration");toggle.setEnabled(!value.busy);add(modal.body,toggle,4);}
            LinearLayout previews=column(activity);previews.setTag("community-public-preview");List<JsonObject> publicRows="KEEP".equals(value.recordAction)?value.keptRecords:CommunitySharePreview.buildAll("MEAL".equals(value.category)?"FOOD":"EXERCISE",value.records,value.shareNutrition,value.shareDuration);for(int i=0;i<publicRows.size();i++){LinearLayout preview=snapshot(publicRows.get(i));preview.setTag("community-preview-record-"+i);add(previews,preview,6);}add(modal.body,previews,4);
            TextView unlink=smallLink("기록 연결 해제",()->{if(!value.busy){value.records.clear();value.keptRecords.clear();value.recordAction="REMOVE";value.shareNutrition=value.shareDuration=false;value.changed();renderCompose();}});unlink.setTag("community-edit-record-remove");add(modal.body,unlink,0);
        }
        add(modal.body,t("선택한 기록 항목만 회원에게 공개돼요. 체중·위치·원본 기록 날짜는 자동으로 연결하지 않아요. 본문과 사진에 직접 넣은 정보는 공개됩니다.",11,MUTED,false),12);
        if(!value.error.isEmpty())add(modal.body,t(value.error,12,BLUE,false),10);
        ToggleRow anonymous=toggle(activity,"익명",value.anonymous,flag->{value.anonymous=flag;value.changed();updateComposerDisplayName();});anonymous.setTag("community-compose-anonymous");anonymous.setEnabled(!value.busy&&value.editingPostId==0);if(value.editingPostId>0)add(modal.body,t("게시 후에는 익명 여부를 바꿀 수 없어요.",11,MUTED,false),8);
        LinearLayout publishing=row(activity),identity=column(activity);identity.addView(anonymous);TextView display=t(composeDisplayName(),11,MUTED,false);display.setTag("community-compose-display-name");display.setMaxLines(2);display.setEllipsize(TextUtils.TruncateAt.END);add(identity,display,0);publishing.addView(identity,weight());ActionButton publish=button(activity,value.busy?"저장 중":value.editingPostId>0?"저장":"게시",true,()->publish(value));publish.setTag("community-publish");publish.setEnabled(!value.busy&&!value.photoProcessing);publishing.addView(publish,new LayoutParams(d(112),-2));modal.footer.addView(publishing);modal.lock(value.busy);modal.scroll.post(()->modal.scroll.scrollTo(0,y));
    }
    private String composeDisplayName(){if(draft.anonymous)return "표시 이름: 익명";String username=str(state.me,"username",str(health.currentMember(),"name"));return username.trim().isEmpty()?"표시 이름: 사용자명 확인 중":"표시 이름: "+username;}
    private void updateComposerDisplayName(){if(composeModal==null)return;View display=composeModal.footer.findViewWithTag("community-compose-display-name");if(display instanceof TextView)((TextView)display).setText(composeDisplayName());}
    private void publish(Draft value){
        if(!alive()||value!=draft||value.busy||value.photoProcessing)return;
        if(value.text.trim().isEmpty()){value.error="내용을 입력해 주세요.";renderCompose();return;}
        value.busy=true;value.error="";renderCompose();JsonObject body=new JsonObject();body.addProperty("clientRequestId",value.requestId);body.addProperty("category",value.category);body.addProperty("text",value.text.trim());
        if(value.editingPostId==0)body.addProperty("anonymous",value.anonymous);
        if(value.editingPostId>0){body.addProperty("expectedUpdatedAt",value.expectedUpdatedAt);body.addProperty("recordAction",value.recordAction);body.addProperty("imageAction",value.imageAction);}
        if(!value.records.isEmpty()&&!"KEEP".equals(value.recordAction)){body.addProperty("recordType","MEAL".equals(value.category)?"FOOD":"EXERCISE");JsonArray ids=new JsonArray();for(JsonObject record:value.records)ids.add(id(record));body.add("recordIds",ids);body.addProperty("shareNutrition",value.shareNutrition);body.addProperty("shareDuration",value.shareDuration);}else if(value.editingPostId==0){body.addProperty("shareNutrition",false);body.addProperty("shareDuration",false);}
        HealthGateway.Callback<JsonObject> result=callback(post->{value.busy=false;boolean editing=value.editingPostId>0;draft=new Draft();if(composeModal!=null)composeModal.dismiss();invalidateImages();state.upsert(post);social.updatedPost(post);if(detail!=null&&detail.postId==id(post))detail.update(post);social.published(value.groupId);state.reloadMe();postChanged.run();toast(editing?"글을 수정했어요":"글을 게시했어요");},failure->{value.busy=false;value.error=failure.message+(failure.status==0?(value.editingPostId>0?" 저장 여부를 확인하지 못했어요. 글을 다시 열어 변경 내용을 확인해 주세요.":" 다시 게시하면 같은 요청으로 확인해요."):"");renderCompose();});track(value.editingPostId>0?gateway.editPost(value.editingPostId,body,value.photo,result):value.groupId>0?gateway.createGroupPost(value.groupId,body,value.photo,result):gateway.createPost(body,value.photo,result));
    }
    private void pickRecord(Draft value){
        if(!alive()||value.busy)return;Modal modal=new Modal("공유할 내 기록");
        boolean food="MEAL".equals(value.category);Map<Long,JsonObject> selected=new LinkedHashMap<>();for(JsonObject row:value.records)selected.put(id(row),row.deepCopy());final LocalDate[] dateValue={value.sourceDate};
        TextView count=t("",12,BLUE,true);count.setTag("community-source-selected-count");Runnable updateCount=()->count.setText("선택 "+selected.size()+" / "+(food?1:10));updateCount.run();
        LinearLayout list=column(activity),selection=column(activity);selection.setTag("community-source-selected-summary");final ActionButton[] date={null};final Runnable[] load={null},render={null};final JsonArray[] sourceRows={new JsonArray()};final Call<?>[] read={null};final int[] revision={0};final boolean[] reading={false};final String[] failureMessage={""};
        render[0]=()->{
            updateCount.run();selection.removeAllViews();selection.setVisibility(selected.isEmpty()?GONE:VISIBLE);
            if(!selected.isEmpty()){
                HorizontalScrollView chips=new HorizontalScrollView(activity);chips.setHorizontalScrollBarEnabled(false);LinearLayout chipsRow=row(activity);chips.addView(chipsRow);selection.addView(chips);
                for(JsonObject record:new ArrayList<>(selected.values())){String name=str(record,food?"foodName":"exerciseName",str(record,"name"));LinearLayout chip=row(activity),words=column(activity);chip.setBackground(round(activity,SOFT,12,0));chip.setPadding(d(10),d(4),d(2),d(4));TextView title=t(name,12,INK,true);title.setMaxLines(1);title.setEllipsize(TextUtils.TruncateAt.END);words.addView(title);TextView info=t(sourceRecordInfo(record,food,true),10,MUTED,false);info.setMaxLines(1);info.setEllipsize(TextUtils.TruncateAt.END);add(words,info,2);chip.addView(words,new LayoutParams(d(150),-2));FrameLayout remove=icon("close",name+" 선택 해제","community-source-selected-remove-"+id(record),()->{selected.remove(id(record));render[0].run();});chip.addView(remove,new LayoutParams(d(48),d(48)));LayoutParams spacing=new LayoutParams(-2,-2);spacing.rightMargin=d(6);chipsRow.addView(chip,spacing);}
            }
            list.removeAllViews();if(reading[0]){list.addView(t("기록을 불러오고 있어요",12,MUTED,false));return;}if(!failureMessage[0].isEmpty()){list.addView(t(failureMessage[0],13,MUTED,false));add(list,button(activity,"다시 불러오기",false,load[0]),6);return;}if(sourceRows[0].isEmpty())list.addView(t("선택한 날짜의 기록이 없어요.",13,MUTED,false));
            for(JsonElement item:sourceRows[0]){if(!item.isJsonObject())continue;JsonObject record=item.getAsJsonObject();String name=str(record,food?"foodName":"exerciseName",str(record,"name")),info=sourceRecordInfo(record,food,false);LinearLayout row=row(activity),words=column(activity);row.setMinimumHeight(d(60));words.addView(t(name,14,INK,false));TextView details=t(info,11,MUTED,false);details.setTag("community-source-info-"+id(record));add(words,details,3);row.addView(words,weight());CompletionCheck check=new CompletionCheck(activity,selected.containsKey(id(record)));row.addView(check,new LayoutParams(d(48),d(48)));row.setTag("community-source-"+(food?"food-":"exercise-")+id(record));Runnable toggle=()->{if(selected.containsKey(id(record)))selected.remove(id(record));else if(food){selected.clear();selected.put(id(record),record.deepCopy());}else if(selected.size()<10)selected.put(id(record),record.deepCopy());else{modal.message("운동은 최대 10개까지 선택할 수 있어요.");return;}modal.message("");render[0].run();};click(row,name+", "+info,toggle);click(check,name+", "+info,toggle);add(list,row,4);}
        };
        load[0]=()->{if(!modal.showing()||value!=draft)return;if(read[0]!=null)read[0].cancel();int epoch=++revision[0];reading[0]=true;failureMessage[0]="";sourceRows[0]=new JsonArray();render[0].run();LocalDate requested=dateValue[0];read[0]=health.daily(requested,callback(day->{if(!modal.showing()||epoch!=revision[0]||!requested.equals(dateValue[0]))return;reading[0]=false;sourceRows[0]=array(day,food?"foods":"exercises");render[0].run();},failure->{if(modal.showing()&&epoch==revision[0]&&requested.equals(dateValue[0])){reading[0]=false;failureMessage[0]=failure.message;render[0].run();}}));track(read[0]);};
        date[0]=button(activity,dateValue[0]+" · 날짜 선택",false,()->CalendarSheet.show(activity,dateValue[0],today(),null,chosen->{dateValue[0]=chosen;date[0].setText(chosen+" · 날짜 선택");load[0].run();}));date[0].setTag("community-source-date");modal.body.addView(date[0]);add(modal.body,count,8);add(modal.body,selection,6);add(modal.body,list,10);
        ActionButton done=button(activity,"선택 완료",true,()->{if(!modal.showing()||value!=draft)return;value.records.clear();value.records.addAll(selected.values());value.keptRecords.clear();value.sourceDate=dateValue[0];value.recordAction=value.records.isEmpty()?"REMOVE":"REPLACE";value.shareNutrition=value.shareDuration=false;value.changed();modal.dismiss();renderCompose();});done.setTag("community-source-selection-done");modal.footer.addView(done);modal.onDismiss=()->{revision[0]++;if(read[0]!=null)read[0].cancel();};modal.show();load[0].run();
    }
    private String sourceRecordInfo(JsonObject record,boolean food,boolean includeDate){
        List<String> parts=new ArrayList<>();if(includeDate&&!str(record,"date").isEmpty())parts.add(str(record,"date"));
        if(food){String meal=str(record,"mealType");if("BREAKFAST".equals(meal))parts.add("아침");else if("LUNCH".equals(meal))parts.add("점심");else if("DINNER".equals(meal))parts.add("저녁");else if("SNACK".equals(meal))parts.add("간식");String unit=str(record,"amountUnit");if(known(record,"amount")&&("g".equalsIgnoreCase(unit)||"ml".equalsIgnoreCase(unit)))parts.add(CommunitySharePreview.value(record,"amount"," "+unit.toLowerCase(Locale.ROOT)));if(known(record,"calories"))parts.add(CommunitySharePreview.value(record,"calories"," kcal"));}
        else{if(known(record,"duration"))parts.add(CommunitySharePreview.value(record,"duration","분"));if(known(record,"caloriesBurned"))parts.add(CommunitySharePreview.value(record,"caloriesBurned"," kcal"));}return parts.isEmpty()?"추가 정보 없음":String.join(" · ",parts);
    }
    public void setPhoto(Uri uri){
        if(uri==null||!alive()||draft.busy)return;Draft value=draft;int epoch=++photoEpoch;value.photoProcessing=true;value.error="";renderCompose();
        photos.execute(()->{
            byte[] jpeg=null;String error="";try{jpeg=readPhoto(uri);}catch(Exception|OutOfMemoryError failure){error="사진을 준비하지 못했어요. 다른 사진을 선택해 주세요.";}
            byte[] result=jpeg;String message=error;main.post(()->{if(!alive()||epoch!=photoEpoch||value!=draft)return;value.photoProcessing=false;if(result!=null){value.photo=result;value.existingImage=false;value.imageAction="REPLACE";value.changed();}else value.error=message;renderCompose();});
        });
    }
    private byte[] readPhoto(Uri uri)throws Exception{
        byte[] raw;try(InputStream input=activity.getContentResolver().openInputStream(uri);ByteArrayOutputStream buffer=new ByteArrayOutputStream()){
            if(input==null)throw new IllegalArgumentException();byte[] chunk=new byte[8192];for(int read;(read=input.read(chunk))!=-1;){if(Thread.currentThread().isInterrupted()||buffer.size()+read>20*1024*1024)throw new IllegalArgumentException();buffer.write(chunk,0,read);}raw=buffer.toByteArray();
        }
        BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(raw,0,raw.length,bounds);
        if(bounds.outWidth<=0||bounds.outHeight<=0||(long)bounds.outWidth*bounds.outHeight>50_000_000)throw new IllegalArgumentException();
        BitmapFactory.Options options=new BitmapFactory.Options();int sample=1;while(Math.max(bounds.outWidth,bounds.outHeight)/sample>1800)sample*=2;options.inSampleSize=sample;
        Bitmap bitmap=BitmapFactory.decodeByteArray(raw,0,raw.length,options);if(bitmap==null)throw new IllegalArgumentException();
        try{
            int orientation;try{orientation=new ExifInterface(new ByteArrayInputStream(raw)).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL);}catch(Exception unsupported){orientation=ExifInterface.ORIENTATION_NORMAL;}
            Matrix matrix=new Matrix();switch(orientation){case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:matrix.setScale(-1,1);break;case ExifInterface.ORIENTATION_ROTATE_180:matrix.setRotate(180);break;case ExifInterface.ORIENTATION_FLIP_VERTICAL:matrix.setScale(1,-1);break;case ExifInterface.ORIENTATION_TRANSPOSE:matrix.setRotate(90);matrix.postScale(-1,1);break;case ExifInterface.ORIENTATION_ROTATE_90:matrix.setRotate(90);break;case ExifInterface.ORIENTATION_TRANSVERSE:matrix.setRotate(-90);matrix.postScale(-1,1);break;case ExifInterface.ORIENTATION_ROTATE_270:matrix.setRotate(-90);break;default:break;}
            if(!matrix.isIdentity()){Bitmap rotated=Bitmap.createBitmap(bitmap,0,0,bitmap.getWidth(),bitmap.getHeight(),matrix,true);if(rotated!=bitmap){bitmap.recycle();bitmap=rotated;}}
            int largest=Math.max(bitmap.getWidth(),bitmap.getHeight());if(largest>1280){float ratio=1280f/largest;Bitmap resized=Bitmap.createScaledBitmap(bitmap,Math.max(1,Math.round(bitmap.getWidth()*ratio)),Math.max(1,Math.round(bitmap.getHeight()*ratio)),true);if(resized!=bitmap){bitmap.recycle();bitmap=resized;}}
            ByteArrayOutputStream output=new ByteArrayOutputStream();if(!bitmap.compress(Bitmap.CompressFormat.JPEG,86,output)||output.size()>3*1024*1024)throw new IllegalArgumentException();return output.toByteArray();
        }finally{bitmap.recycle();}
    }

    private void openDetail(long postId){
        if(!alive())return;if(!detailMode){postOpener.accept(postId);return;}if(detail!=null)detail.modal.dismiss();DetailUi next=new DetailUi(postId);detail=next;next.show();
    }
    private final class DetailUi{
        final long postId;final Modal modal=new Modal("게시글",true);final LinearLayout header=column(activity),comments=column(activity);final TextView commentsHeading=t("댓글",16,INK,true);final Field composer=field(activity,"댓글","댓글을 남겨보세요",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        final List<JsonObject> rows=new ArrayList<>();final Set<Long> locallyPosted=new HashSet<>();final ActionButton send;final ToggleRow anonymous;Long before;boolean more,loading,sending,lastCommentAppend,commentsLoaded,canComment,unavailable;String requestId=UUID.randomUUID().toString(),commentError="";JsonObject post;int epoch,postEpoch;Call<?> commentRead,postRead;
        DetailUi(long postId){this.postId=postId;modal.body.addView(header);add(modal.body,commentsHeading,20);add(modal.body,comments,10);composer.input.setSingleLine(false);composer.input.setMaxLines(3);composer.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(1000)});composer.input.setTag("community-comment-input");watch(composer.input,value->{if(!sending)requestId=UUID.randomUUID().toString();});modal.footer.addView(composer.layout);anonymous=toggle(activity,"익명",false,flag->{if(!sending)requestId=UUID.randomUUID().toString();});anonymous.setTag("community-comment-anonymous");LinearLayout controls=row(activity);controls.addView(anonymous,weight());send=button(activity,"댓글 남기기",true,this::send);send.setTag("community-comment-send");controls.addView(send,new LayoutParams(d(152),-2));add(modal.footer,controls,6);modal.onDismiss=()->{epoch++;postEpoch++;if(commentRead!=null)commentRead.cancel();if(postRead!=null)postRead.cancel();if(detail==this)detail=null;};}
        boolean current(){return alive()&&detail==this&&modal.showing()&&!unavailable;}
        void show(){modal.show();fetchPost(true);}
        void fetchPost(boolean withComments){
            if(!current())return;if(postRead!=null)postRead.cancel();int revision=++postEpoch;
            if(post==null){setCommentAvailability(false);header.removeAllViews();TextView progress=t("글을 불러오고 있어요",13,MUTED,false);progress.setTag("community-detail-loading");header.addView(progress);}
            postRead=gateway.detail(postId,callback(value->{if(!current()||revision!=postEpoch)return;postRead=null;unavailable=false;update(value);if(withComments)load(false);},failure->{if(!current()||revision!=postEpoch)return;postRead=null;if(failure.status==404)hideUnavailablePost();else if(post==null)setCommentAvailability(false);header.removeAllViews();if(post!=null)header.addView(postCard(post,true));LinearLayout problem=card();problem.setTag("community-detail-error");problem.addView(t(failure.status==404?"이 게시글을 볼 수 없어요":"글을 불러오지 못했어요",16,INK,true));add(problem,t(failure.message,13,MUTED,false),8);if(failure.status!=404){ActionButton retry=button(activity,"다시 불러오기",true,()->fetchPost(withComments));retry.setTag("community-detail-retry");add(problem,retry,12);}else add(problem,button(activity,"이전으로",false,modal::dismiss),12);header.addView(problem);}));track(postRead);
        }
        void update(JsonObject value){if(!current()||unavailable)return;post=value.deepCopy();commentsHeading.setVisibility(VISIBLE);comments.setVisibility(VISIBLE);modal.footer.setVisibility(VISIBLE);setCommentAvailability(true);header.removeAllViews();header.addView(postCard(post,true));}
        void hideUnavailablePost(){unavailable=true;post=null;epoch++;if(commentRead!=null)commentRead.cancel();commentRead=null;loading=more=commentsLoaded=false;before=null;rows.clear();locallyPosted.clear();commentError="";comments.removeAllViews();comments.setVisibility(GONE);commentsHeading.setVisibility(GONE);modal.footer.setVisibility(GONE);setCommentAvailability(false);hideCommentKeyboard();invalidateImages();}
        void setCommentAvailability(boolean allowed){canComment=allowed;send.setEnabled(allowed&&!sending);anonymous.setEnabled(allowed&&!sending);composer.input.setEnabled(allowed&&!sending);}
        void focus(){composer.input.requestFocus();composer.input.post(()->{android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE);if(ime!=null)ime.showSoftInput(composer.input,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);});}
        void load(boolean append){if(!current()||(append&&loading))return;if(commentRead!=null)commentRead.cancel();locallyPosted.clear();loading=true;lastCommentAppend=append;commentError="";int revision=++epoch;Long cursor=append?before:null;renderComments();commentRead=gateway.comments(postId,cursor,20,callback(value->{if(!current()||revision!=epoch)return;loading=false;commentRead=null;commentsLoaded=true;List<JsonObject> retained=new ArrayList<>();if(!append)for(JsonObject row:rows)if(locallyPosted.contains(id(row)))retained.add(row.deepCopy());if(!append)rows.clear();for(JsonElement item:array(value,"comments"))if(item.isJsonObject())mergeComment(item.getAsJsonObject());for(JsonObject row:retained)mergeComment(row);locallyPosted.clear();more=bool(value,"hasMore");before=known(value,"nextBeforeId")?(long)num(value,"nextBeforeId"):null;renderComments();},failure->{if(current()&&revision==epoch){loading=false;commentRead=null;locallyPosted.clear();commentError=failure.message;renderComments();}}));track(commentRead);}
        void mergeComment(JsonObject value){long target=id(value);if(target<=0)return;for(int i=0;i<rows.size();i++)if(id(rows.get(i))==target){rows.set(i,value.deepCopy());return;}rows.add(value.deepCopy());rows.sort((first,second)->Long.compare(id(second),id(first)));}
        void removeComment(long target){locallyPosted.remove(target);rows.removeIf(row->id(row)==target);}
        void renderComments(){comments.removeAllViews();if(rows.isEmpty()&&!loading&&commentError.isEmpty()){TextView empty=t("첫 댓글을 남겨보세요.",13,MUTED,false);empty.setTag("community-comments-empty");comments.addView(empty);}for(JsonObject comment:rows){LinearLayout item=column(activity);item.setPadding(0,d(10),0,d(10));LinearLayout top=row(activity);JsonObject author=object(comment,"author");TextView name=t(str(author,"nickname","사용자"),12,INK,true);if(bool(author,"anonymous"))name.setTag("community-anonymous-comment-author-"+id(comment));else{name.setTag("community-author-"+id(author));if(id(author)>0)click(name,"작성자 프로필",()->social.showAuthor(id(author)));}top.addView(name,weight());top.addView(t(time(str(comment,"createdAt")),10,MUTED,false));top.addView(icon("more","댓글 메뉴","community-comment-menu-"+id(comment),()->commentMenu(this,comment)),new LayoutParams(d(48),d(48)));item.addView(top);TextView text=t(str(comment,"text"),13,INK,false);text.setTag("community-comment-"+id(comment));add(item,text,4);add(comments,item,0);View line=new View(activity);line.setBackgroundColor(LINE);comments.addView(line,new LayoutParams(-1,d(1)));}if(loading){TextView progress=t("댓글을 불러오고 있어요",12,MUTED,false);progress.setTag("community-comments-loading");add(comments,progress,8);}else if(!commentError.isEmpty()){LinearLayout problem=column(activity);problem.setTag("community-comments-error");problem.addView(t(commentError,12,MUTED,false));ActionButton retry=button(activity,"댓글 다시 보기",false,()->load(lastCommentAppend));retry.setTag("community-comments-retry");add(problem,retry,6);add(comments,problem,8);}else if(more){ActionButton previous=button(activity,"이전 댓글 더 보기",false,()->load(true));previous.setTag("community-comments-more");add(comments,previous,8);}}
        void send(){if(!current()||sending||!canComment)return;String text=composer.value();if(text.isEmpty()){composer.error("댓글을 입력해 주세요.");return;}sending=true;setCommentAvailability(canComment);JsonObject body=new JsonObject();body.addProperty("clientRequestId",requestId);body.addProperty("text",text);body.addProperty("anonymous",anonymous.isChecked());track(gateway.addComment(postId,body,callback(comment->{sending=false;if(!detailMode)state.refresh();postChanged.run();if(current()){composer.input.setText("");setCommentAvailability(canComment);if(loading)locallyPosted.add(id(comment));mergeComment(comment);commentError="";renderComments();hideCommentKeyboard();if(!commentsLoaded&&!loading)load(false);reloadPost();revealComment(id(comment));}},failure->{sending=false;if(current()){setCommentAvailability(canComment);composer.error(failure.message);}})));}
        void hideCommentKeyboard(){composer.input.clearFocus();modal.shell.setFocusableInTouchMode(true);modal.shell.requestFocus();android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE);if(ime!=null)ime.hideSoftInputFromWindow(composer.input.getWindowToken(),0);}
        void revealComment(long commentId){modal.scroll.post(()->{if(!current())return;View target=comments.findViewWithTag("community-comment-"+commentId);if(target!=null){int y=0;View node=target;while(node!=modal.body&&node.getParent() instanceof View){y+=node.getTop();node=(View)node.getParent();}modal.scroll.scrollTo(0,Math.max(0,y-d(12)));target.announceForAccessibility("댓글을 남겼어요");}});}
        void reloadPost(){fetchPost(false);}
    }
    private void postMenu(JsonObject post){
        if(bool(post,"mine"))choose("내 게시글",new String[]{"글 수정","삭제"},index->{if(index==0)editPost(post);else confirm("글을 삭제할까요?","공개된 글과 사진이 더 이상 보이지 않아요. 원본 건강 기록은 삭제하지 않아요.","삭제",true,()->track(gateway.deletePost(id(post),callback(value->{invalidateImages();state.removePost(id(post));social.removedPost(id(post));postChanged.run();if(detail!=null&&detail.postId==id(post))detail.modal.dismiss();toast("글을 삭제했어요");}))));});
        else {boolean anonymous=bool(object(post,"author"),"anonymous");choose("게시글 메뉴",new String[]{"신고",anonymous?"이 글 숨기기":"사용자 차단"},index->{if(index==0)report(id(post),null);else if(anonymous)hidePost(post);else block(object(post,"author"));});}
    }
    private void commentMenu(DetailUi owner,JsonObject comment){
        if(bool(comment,"mine"))choose("내 댓글",new String[]{"수정","삭제"},index->{if(index==0)editText("댓글 수정",str(comment,"text"),1000,(text,modal)->{JsonObject body=new JsonObject();body.addProperty("text",text);modal.lock(true);track(gateway.editComment(id(comment),body,callback(value->{modal.dismiss();postChanged.run();if(owner.current()){if(owner.loading)owner.locallyPosted.add(id(value));owner.mergeComment(value);owner.renderComments();}},failure->{modal.lock(false);modal.message(failure.message);})));});else confirm("댓글을 삭제할까요?","삭제한 댓글은 다시 표시되지 않아요.","삭제",true,()->track(gateway.deleteComment(id(comment),callback(value->{if(!detailMode)state.refresh();postChanged.run();if(owner.current()){owner.removeComment(id(comment));owner.load(false);owner.reloadPost();}}))));});
        else {JsonObject author=object(comment,"author");boolean anonymous=bool(author,"anonymous");choose("댓글 메뉴",new String[]{"신고",anonymous?"이 글의 "+str(author,"nickname","익명")+" 숨기기":"사용자 차단"},index->{if(index==0)report(owner.postId,id(comment));else if(anonymous)hideComments(owner,comment);else block(author);});}
    }
    private void report(long postId,Long commentId){
        Modal modal=new Modal("신고하기");final int[] reason={0};modal.body.addView(segmented(activity,new String[]{"광고","괴롭힘","잘못된 정보","기타"},0,index->reason[0]=index));Field note=field(activity,"추가 설명 (선택)","확인이 필요한 내용을 적어주세요",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);note.input.setSingleLine(false);note.input.setMaxLines(4);note.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(500)});add(modal.body,note.layout,14);modal.action("신고 보내기",()->{modal.lock(true);JsonObject body=new JsonObject();body.addProperty("postId",postId);if(commentId!=null)body.addProperty("commentId",commentId);body.addProperty("reason",new String[]{"SPAM","HARASSMENT","MISINFORMATION","OTHER"}[reason[0]]);body.addProperty("detail",note.value());track(gateway.report(body,callback(value->{modal.dismiss();toast("신고를 보냈어요");},failure->{modal.lock(false);modal.message(failure.message);})));});modal.show();
    }
    private void block(JsonObject author){if(author==null||id(author)<=0)return;long authorId=id(author);confirm("이 사용자를 차단할까요?","서로의 글과 댓글이 보이지 않아요. 커뮤니티 설정에서 해제할 수 있어요.","차단",true,()->track(gateway.setBlocked(authorId,true,callback(value->{invalidateImages();state.removeAuthor(authorId);social.blockedAuthor(authorId);if(!detailMode)state.refresh();postChanged.run();if(detail!=null)detail.modal.dismiss();toast("사용자를 차단했어요");}))));}
    private void hidePost(JsonObject post){confirm("이 글을 숨길까요?","이 글만 보이지 않아요. 내 계정의 커뮤니티 관리에서 해제할 수 있어요.","숨기기",false,()->track(gateway.hidePost(id(post),true,callback(value->{invalidateImages();social.removedPost(id(post));if(!detailMode)state.refresh();postChanged.run();if(detail!=null&&detail.postId==id(post))detail.modal.dismiss();toast("글을 숨겼어요");}))));}
    private void hideComments(DetailUi owner,JsonObject comment){confirm("이 익명 댓글을 숨길까요?","이 게시글 안에서 같은 익명 번호의 댓글만 보이지 않아요.","숨기기",false,()->track(gateway.hideAnonymousComments(id(comment),true,callback(value->{postChanged.run();if(owner.current()){owner.load(false);owner.reloadPost();}toast("익명 댓글을 숨겼어요");}))));}
    private void blocks(){
        Modal modal=new Modal("숨김·차단 관리");LinearLayout list=column(activity);modal.body.addView(list);list.addView(t("불러오고 있어요",13,MUTED,false));modal.show();loadHidden(modal,list);
    }
    private void loadHidden(Modal modal,LinearLayout list){track(gateway.hidden(callback(value->{if(modal.showing())renderHidden(modal,list,value);},failure->{if(modal.showing())modal.message(failure.message);})));}
    private void renderHidden(Modal modal,LinearLayout list,JsonObject value){
        list.removeAllViews();JsonArray entries=array(value,"entries");
        if(entries.isEmpty())list.addView(t("숨기거나 차단한 항목이 없어요.",13,MUTED,false));
        for(JsonElement item:entries){
            if(!item.isJsonObject())continue;JsonObject entry=item.getAsJsonObject();LinearLayout row=row(activity);
            row.addView(t(str(entry,"label","숨긴 항목"),14,INK,true),weight());
            row.addView(button(activity,"해제",false,()->confirm("숨김·차단을 해제할까요?","이 항목을 다시 볼 수 있어요.","해제",false,()->restoreHidden(modal,list,entry))));
            add(list,row,6);
        }
    }
    private void restoreHidden(Modal modal,LinearLayout list,JsonObject entry){
        track(gateway.unhide(id(entry),callback(updated->{
            if("POST".equals(str(entry,"kind")))state.restorePost((long)num(entry,"postId"));
            if(modal.showing())loadHidden(modal,list);
            track(gateway.blocks(callback(blocks->{
                Set<Long> ids=new HashSet<>();for(JsonElement author:array(blocks,"authors"))
                    if(author.isJsonObject()&&id(author.getAsJsonObject())>0)ids.add(id(author.getAsJsonObject()));
                state.replaceBlockedAuthors(ids);state.refresh();social.markDataDirty();
            })));
        })));
    }

    private final class ImportUi{
        final JsonObject post,record;final Modal modal;final Field amount;final ActionButton save;final LinearLayout status=column(activity);
        LocalDate date=today();String requestId=UUID.randomUUID().toString();long masterId;int revision;Call<?> lookupCall;boolean writing,checking,repeatConfirmed;
        ImportUi(JsonObject post){this.post=post.deepCopy();record=object(this.post,"record");modal=new Modal("내 운동 계획에 담기");
            TextView name=t(str(record,"name","운동"),18,INK,true);name.setTag("community-import-name");modal.body.addView(name);
            amount=field(activity,"내가 할 시간 (분)","1~180분",InputType.TYPE_CLASS_NUMBER);amount.input.setTag("community-import-amount");amount.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(3)});amount.input.setText(CommunityExercisePlanSelection.initialMinutes(record));add(modal.body,amount.layout,14);add(modal.body,status,8);
            LinearLayout controls=row(activity);ActionButton cancel=button(activity,"취소",false,modal::dismiss);cancel.setTag("community-import-cancel");controls.addView(cancel,new LayoutParams(0,-2,1));save=button(activity,"담기",true,this::save);save.setTag("community-import-confirm");save.setEnabled(false);LayoutParams right=new LayoutParams(0,-2,1);right.leftMargin=d(8);controls.addView(save,right);modal.footer.addView(controls);
            watch(amount.input,value->{requestId=UUID.randomUUID().toString();repeatConfirmed=false;updateSave();});modal.onDismiss=()->{revision++;if(lookupCall!=null)lookupCall.cancel();};
        }
        void show(){modal.show();masterId=CommunityExercisePlanSelection.linkedMasterId(record);if(masterId>0)updateSave();else resolve();}
        void updateSave(){save.setEnabled(!writing&&!checking&&masterId>0&&minutes()!=null);}
        BigDecimal minutes(){try{BigDecimal value=new BigDecimal(amount.value());return value.signum()>0&&value.compareTo(BigDecimal.valueOf(180))<=0&&value.stripTrailingZeros().scale()<=0?value:null;}catch(RuntimeException invalid){return null;}}
        void resolve(){if(!modal.showing()||!alive()||checking||writing)return;String name=CommunityExercisePlanSelection.lookupName(record);status.removeAllViews();if(name.isEmpty()){unavailable();return;}checking=true;masterId=0;updateSave();int epoch=++revision;status.addView(t("운동 정보를 확인하고 있어요.",12,MUTED,false));
            lookupCall=health.searchExercises(name,callback(value->{if(!modal.showing()||epoch!=revision)return;checking=false;masterId=CommunityExercisePlanSelection.exactMasterId(name,value);status.removeAllViews();if(masterId<=0)unavailable();else updateSave();},failure->{if(!modal.showing()||epoch!=revision)return;checking=false;status.removeAllViews();status.addView(t("운동 정보를 확인하지 못했어요.",12,MUTED,false));ActionButton retry=button(activity,"다시 확인",false,this::resolve);retry.setTag("community-import-retry");add(status,retry,6);updateSave();}));track(lookupCall);
        }
        void unavailable(){masterId=0;status.removeAllViews();status.addView(t("연결된 운동 정보가 없어 아직 계획에 담을 수 없어요.",12,MUTED,false));updateSave();}
        void save(){if(!modal.showing()||!alive()||writing||checking||masterId<=0)return;BigDecimal quantity=minutes();if(quantity==null){amount.error("1~180분의 정수를 입력해 주세요.");return;}if(!date.equals(today())){date=today();requestId=UUID.randomUUID().toString();modal.message("날짜가 바뀌었어요. 오늘 계획으로 다시 확인해 주세요.");return;}
            if(recentlyImported(id(post),record)&&!repeatConfirmed){confirm("같은 운동을 한 번 더 담을까요?",str(record,"name","운동")+"은 방금 오늘 계획에 담았어요. "+quantity.toPlainString()+"분을 추가로 담습니다.","한 번 더 담기",false,()->{repeatConfirmed=true;save();});return;}
            writing=true;modal.lock(true);updateSave();JsonObject body=new JsonObject();body.addProperty("clientRequestId",requestId);body.addProperty("date",date.toString());body.addProperty("exerciseMasterId",masterId);body.addProperty("durationMinutes",quantity.intValueExact());
            track(gateway.importPlan(id(post),body,callback(value->{writing=false;rememberImport(id(post),record);modal.dismiss();plansChanged.run();renderFeed();social.updatedPost(post);if(detail!=null&&detail.post!=null)detail.update(detail.post);toast("오늘의 운동 계획에 담았어요. 코치에서 확인할 수 있어요.");},failure->{writing=false;modal.lock(false);updateSave();modal.message(failure.message);})));
        }
    }
    private String recentImportKey(long postId,JsonObject record){long master=CommunityExercisePlanSelection.linkedMasterId(record);return postId+"|"+(master>0?"id:"+master:"name:"+CommunityExercisePlanSelection.lookupName(record).trim().toLowerCase(Locale.ROOT).replaceAll("\\s+",""));}
    private boolean recentlyImported(long postId,JsonObject record){if(!recentImportDate.equals(today())){recentPlanImports.clear();recentImportDate=today();}return recentPlanImports.contains(recentImportKey(postId,record));}
    private void rememberImport(long postId,JsonObject record){recentlyImported(postId,record);recentPlanImports.add(recentImportKey(postId,record));}

    private void reports(){
        Modal modal=new Modal("신고 관리");LinearLayout list=column(activity);modal.body.addView(list);loadReports(modal,list,null,false);modal.show();
    }
    private void loadReports(Modal modal,LinearLayout list,Long before,boolean append){
        View previousMore=list.findViewWithTag("community-reports-more");if(previousMore!=null)list.removeView(previousMore);
        if(!append){list.removeAllViews();list.addView(t("불러오고 있어요",12,MUTED,false));}track(gateway.reports(before,20,callback(value->{if(!modal.showing())return;if(!append)list.removeAllViews();JsonArray rows=array(value,"reports");if(rows.isEmpty()&&!append)list.addView(t("접수된 신고가 없어요.",13,MUTED,false));for(JsonElement item:rows){if(!item.isJsonObject())continue;JsonObject report=item.getAsJsonObject();LinearLayout box=card();box.addView(t(reportReason(str(report,"reason"))+" · "+reportStatus(str(report,"status")),12,BLUE,true));JsonObject comment=object(report,"comment"),post=object(report,"post");String text=comment!=null?str(comment,"text"):str(post,"text","대상 내용이 없어요.");add(box,t(text,13,INK,false),8);if(!str(report,"detail").isEmpty())add(box,t(str(report,"detail"),12,MUTED,false),8);if("OPEN".equals(str(report,"status"))){LinearLayout actions=row(activity);actions.addView(button(activity,"문제 없음",false,()->resolve(modal,list,report,"DISMISS")),weight());LayoutParams p=weight();p.leftMargin=d(8);actions.addView(button(activity,comment==null?"글 숨김":"댓글 숨김",true,()->resolve(modal,list,report,comment==null?"HIDE_POST":"HIDE_COMMENT")),p);add(box,actions,10);}add(list,box,8);}if(bool(value,"hasMore")&&known(value,"nextBeforeId")){ActionButton more=button(activity,"신고 더 보기",false,()->loadReports(modal,list,(long)num(value,"nextBeforeId"),true));more.setTag("community-reports-more");add(list,more,10);}},failure->{if(modal.showing())modal.message(failure.message);})));
    }
    private void resolve(Modal parent,LinearLayout list,JsonObject report,String action){confirm("신고를 처리할까요?","선택한 공개 콘텐츠에만 적용돼요. 건강 기록은 변경하지 않아요.","처리",!"DISMISS".equals(action),()->track(gateway.resolveReport(id(report),action,callback(value->{invalidateImages();if(parent.showing())loadReports(parent,list,null,false);state.refresh();}))));}

    private void loadImage(long postId,ImageView view){
        Bitmap cached=imageCache.get(postId);if(cached!=null){imageReady(view,cached);return;}
        if(view.getParent() instanceof PostImage)((PostImage)view.getParent()).loading();
        List<ImageView> waiting=imageWaiters.computeIfAbsent(postId,ignored->new ArrayList<>());if(waiting.size()>6)waiting.remove(0);waiting.add(view);
        if(imageLoading.add(postId))imageQueue.add(postId);pumpImages();
    }
    private void pumpImages(){
        if(!visible||!alive())return;while(imagesRunning<2&&!imageQueue.isEmpty()){
            long postId=imageQueue.remove();int epoch=imageEpoch;imagesRunning++;
            track(gateway.image(postId,callback(bytes->{imagesRunning=Math.max(0,imagesRunning-1);if(epoch!=imageEpoch){pumpImages();return;}BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,bounds);BitmapFactory.Options sample=new BitmapFactory.Options();sample.inSampleSize=Math.max(1,Math.max(bounds.outWidth,bounds.outHeight)/900);Bitmap bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length,sample);
                if(bitmap!=null){imageCache.put(postId,bitmap);while(imageCache.size()>8)imageCache.remove(imageCache.keySet().iterator().next());List<ImageView> waiting=imageWaiters.remove(postId);if(waiting!=null)for(ImageView view:waiting)if(Long.valueOf(postId).equals(view.getTag()))imageReady(view,bitmap);}else imageFailed(postId);imageLoading.remove(postId);pumpImages();},failure->{imagesRunning=Math.max(0,imagesRunning-1);if(epoch==imageEpoch){imageLoading.remove(postId);imageFailed(postId);}pumpImages();})));
        }
    }
    private void imageReady(ImageView view,Bitmap bitmap){view.setImageBitmap(bitmap);if(view.getParent() instanceof PostImage)((PostImage)view.getParent()).ready();}
    private void imageFailed(long postId){List<ImageView> waiting=imageWaiters.remove(postId);if(waiting==null)return;for(ImageView view:waiting){if(view.getParent() instanceof PostImage)((PostImage)view.getParent()).failed();else{view.setContentDescription("사진을 불러오지 못했어요. 눌러 다시 확인");view.setOnClickListener(v->loadImage(postId,view));}}}
    /** A visible loading/error state is separate from the photo's permanent open action. */
    private final class PostImage extends FrameLayout{
        final long postId;final boolean full;final ImageView image=new ImageView(activity);final LinearLayout status=column(activity);final TextView message=t("사진을 불러오고 있어요",12,MUTED,false);final ActionButton retry;
        PostImage(long postId,boolean full){super(activity);this.postId=postId;this.full=full;setBackground(round(activity,SOFT,14,0));setClipToOutline(true);image.setTag(postId);image.setScaleType(ImageView.ScaleType.CENTER_CROP);addView(image,new FrameLayout.LayoutParams(-1,-1));status.setGravity(Gravity.CENTER);status.setPadding(d(12),d(12),d(12),d(12));message.setGravity(Gravity.CENTER);status.addView(message);retry=button(activity,"다시 불러오기",false,()->loadImage(postId,image));retry.setTag("community-image-retry-"+postId);add(status,retry,6);addView(status,new FrameLayout.LayoutParams(-1,-1));loading();}
        void loading(){status.setTag("community-image-loading-"+postId);status.setVisibility(VISIBLE);message.setText("사진을 불러오고 있어요");retry.setVisibility(GONE);image.setOnClickListener(null);image.setContentDescription("게시글 사진을 불러오는 중");}
        void failed(){status.setTag("community-image-error-"+postId);status.setVisibility(VISIBLE);message.setText("사진을 불러오지 못했어요");retry.setVisibility(VISIBLE);image.setOnClickListener(null);image.setContentDescription("게시글 사진을 불러오지 못했어요");}
        void ready(){status.setVisibility(GONE);image.setContentDescription(full?"게시글 사진, 눌러 크게 보기":"게시글 사진, 눌러 게시글 보기");image.setOnClickListener(v->{if(full)openPhoto(postId);else openDetail(postId);});}
    }
    private void invalidateImages(){imageEpoch++;imageCache.clear();imageWaiters.clear();imageQueue.clear();imageLoading.clear();}
    private void openPhoto(long postId){
        CommunityPhotoViewer.show(activity,gateway,postId,()->alive()&&(!detailMode||detail!=null&&detail.current()&&detail.post!=null&&id(detail.post)==postId));
    }

    private final class Modal{
        final Dialog dialog=new Dialog(activity);final LinearLayout shell=column(activity),body=column(activity),footer=column(activity);final CappedScrollView scroll=new CappedScrollView(activity,(int)(activity.getResources().getDisplayMetrics().heightPixels*.58f));final View close;final TextView notice=t("",12,BLUE,false);final Map<View,Boolean> enabledBeforeLock=new HashMap<>();final boolean embedded;Runnable onDismiss;boolean locked,attached;
        Modal(String title){this(title,false);}
        Modal(String title,boolean embedded){this.embedded=embedded;dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);shell.setPadding(d(embedded?16:18),d(10),d(embedded?16:18),d(embedded?10:18));shell.setBackground(embedded?new ColorDrawable(BG):round(activity,WHITE,22,0));LinearLayout header=row(activity);TextView heading=t(title,19,INK,true);ViewCompat.setAccessibilityHeading(heading,true);close=icon(embedded?"back":"close",embedded?"뒤로":"닫기",embedded?"community-post-back":"community-modal-close",this::dismiss);if(embedded){header.addView(close,new LayoutParams(d(48),d(48)));heading.setGravity(Gravity.CENTER);header.addView(heading,weight());header.addView(new View(activity),new LayoutParams(d(48),d(48)));}else{header.addView(heading,weight());header.addView(close,new LayoutParams(d(48),d(48)));}shell.addView(header);body.setPadding(0,d(8),0,d(8));scroll.addView(body);if(embedded){scroll.setMaximum(activity.getResources().getDisplayMetrics().heightPixels);shell.addView(scroll,new LayoutParams(-1,0,1));}else shell.addView(scroll,new LayoutParams(-1,-2));notice.setVisibility(GONE);add(shell,notice,4);footer.setPadding(0,d(8),0,0);shell.addView(footer);if(!embedded){dialog.setContentView(shell);dialog.setCanceledOnTouchOutside(true);dialog.setOnDismissListener(v->{dialogs.remove(this);if(onDismiss!=null)onDismiss.run();});}}
        void show(){if(!alive())return;if(embedded){attached=true;removeAllViews();addView(shell,new LayoutParams(-1,-1));return;}dialogs.add(this);dialog.show();Window window=dialog.getWindow();if(window!=null){window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));window.setLayout(Math.min(d(560),Math.max(d(280),activity.getResources().getDisplayMetrics().widthPixels-d(32))),WindowManager.LayoutParams.WRAP_CONTENT);window.setGravity(Gravity.CENTER);window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);View decor=window.getDecorView();decor.getViewTreeObserver().addOnGlobalLayoutListener(()->{if(!showing())return;android.graphics.Rect visible=new android.graphics.Rect();decor.getWindowVisibleDisplayFrame(visible);int height=Math.min(activity.getResources().getDisplayMetrics().heightPixels,visible.height());int reserved=footer.getMeasuredHeight()+d(110)+(notice.getVisibility()==VISIBLE?notice.getMeasuredHeight():0);scroll.setMaximum(Math.max(d(80),Math.min((int)(activity.getResources().getDisplayMetrics().heightPixels*.58f),height-reserved)));});}}
        boolean showing(){return (embedded?attached:dialog.isShowing())&&!released;}
        void dismiss(){if(embedded){if(!attached)return;attached=false;if(onDismiss!=null)onDismiss.run();detailBack.run();}else dialog.dismiss();}
        void lock(boolean value){if(value&&!locked){rememberAndDisable(body);rememberAndDisable(footer);}else if(!value&&locked){for(Map.Entry<View,Boolean> entry:enabledBeforeLock.entrySet())entry.getKey().setEnabled(entry.getValue());enabledBeforeLock.clear();}locked=value;close.setEnabled(!value);close.setAlpha(value?.4f:1);dialog.setCancelable(!value);dialog.setCanceledOnTouchOutside(!value);}
        void rememberAndDisable(View view){enabledBeforeLock.put(view,view.isEnabled());view.setEnabled(false);if(view instanceof android.view.ViewGroup){android.view.ViewGroup group=(android.view.ViewGroup)view;for(int i=0;i<group.getChildCount();i++)rememberAndDisable(group.getChildAt(i));}}
        void message(String value){notice.setText(value);notice.setVisibility(value==null||value.isEmpty()?GONE:VISIBLE);}
        void action(String label,Runnable action){footer.removeAllViews();ActionButton button=button(activity,label,true,action);footer.addView(button);}
    }
    private static final class CappedScrollView extends ScrollView{
        int maximum;CappedScrollView(Context context,int max){super(context);maximum=max;setFillViewport(false);setVerticalScrollBarEnabled(false);setNestedScrollingEnabled(false);}
        void setMaximum(int value){if(value!=maximum){maximum=value;requestLayout();}}
        @Override protected void onMeasure(int width,int height){if(MeasureSpec.getMode(height)==MeasureSpec.EXACTLY){super.onMeasure(width,height);return;}int size=MeasureSpec.getSize(height);int cap=MeasureSpec.getMode(height)==MeasureSpec.UNSPECIFIED?maximum:Math.min(maximum,size);super.onMeasure(width,MeasureSpec.makeMeasureSpec(Math.max(0,cap),MeasureSpec.AT_MOST));}
    }
    private static final class Draft{
        String category="MEAL",text="",requestId=UUID.randomUUID().toString(),error="",expectedUpdatedAt="",recordAction="REPLACE",imageAction="KEEP",groupName="";final List<JsonObject> records=new ArrayList<>(),keptRecords=new ArrayList<>();long editingPostId,groupId;byte[] photo;boolean anonymous,shareNutrition,shareDuration,busy,photoProcessing,existingImage;LocalDate sourceDate=today();
        final Map<String,CategoryDraft> categories=new HashMap<>();
        void selectCategory(String next){categories.put(category,new CategoryDraft(this));category=next;records.clear();keptRecords.clear();CategoryDraft saved=categories.get(next);if(saved==null){recordAction="REMOVE";shareNutrition=shareDuration=false;sourceDate=today();}else{for(JsonObject row:saved.records)records.add(row.deepCopy());for(JsonObject row:saved.keptRecords)keptRecords.add(row.deepCopy());recordAction=saved.action;shareNutrition=saved.nutrition;shareDuration=saved.duration;sourceDate=saved.sourceDate;}}
        void changed(){if(!busy){requestId=UUID.randomUUID().toString();error="";}}
    }
    private static final class CategoryDraft{
        final List<JsonObject> records=new ArrayList<>(),keptRecords=new ArrayList<>();final String action;final boolean nutrition,duration;final LocalDate sourceDate;
        CategoryDraft(Draft value){for(JsonObject row:value.records)records.add(row.deepCopy());for(JsonObject row:value.keptRecords)keptRecords.add(row.deepCopy());action=value.recordAction;nutrition=value.shareNutrition;duration=value.shareDuration;sourceDate=value.sourceDate;}
    }
    private interface TextAction{void run(String text,Modal modal);}
    private void editText(String title,String value,int maximum,TextAction action){Modal modal=new Modal(title);Field field=field(activity,"내용","내용",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);field.input.setSingleLine(false);field.input.setMinLines(3);field.input.setMaxLines(7);field.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maximum)});field.input.setText(value);modal.body.addView(field.layout);modal.action("저장",()->{if(field.value().isEmpty()){field.error("내용을 입력해 주세요.");return;}action.run(field.value(),modal);});modal.show();}
    private void choose(String title,String[] labels,java.util.function.IntConsumer action){if(!alive())return;Modal modal=new Modal(title);for(int i=0;i<labels.length;i++){int index=i;ActionButton option=button(activity,labels[i],false,()->{modal.dismiss();action.accept(index);});add(modal.body,option,3);}modal.show();}
    private void confirm(String title,String message,String positive,boolean destructive,Runnable action){if(!alive())return;Modal modal=new Modal(title);modal.body.addView(t(message,14,MUTED,false));LinearLayout controls=row(activity);ActionButton cancel=button(activity,"취소",false,modal::dismiss);cancel.setTag("community-modal-cancel");controls.addView(cancel,weight());ActionButton yes=button(activity,positive,true,()->{modal.dismiss();action.run();});yes.setTag("community-modal-confirm");if(destructive)yes.setTone(0xffB9444C,WHITE,0);LayoutParams p=weight();p.leftMargin=d(8);controls.addView(yes,p);modal.footer.addView(controls);modal.show();}
    private FrameLayout icon(String name,String description,String tag,Runnable action){FrameLayout button=new FrameLayout(activity);button.setTag(tag);button.addView(new IconView(activity,name,INK),new FrameLayout.LayoutParams(d(20),d(20),Gravity.CENTER));click(button,description,action);return button;}
    private TextView smallLink(String value,Runnable action){TextView view=t(value,12,BLUE,true);view.setMinHeight(d(48));view.setGravity(Gravity.CENTER_VERTICAL);click(view,value,action);return view;}
    private TextView pill(String value){TextView label=t(value,10,BLUE,true);label.setPadding(d(8),d(5),d(8),d(5));label.setBackground(round(activity,SOFT,8,0));return label;}
    private LinearLayout card(){LinearLayout box=column(activity);box.setPadding(d(14),d(12),d(14),d(12));box.setBackground(round(activity,WHITE,18,LINE));return box;}
    private TextView t(String value,float size,int color,boolean bold){return text(activity,value,size,color,bold);}
    private int d(float value){return dp(activity,value);}
    private LayoutParams weight(){return new LayoutParams(0,-2,1);}
    private void click(View view,String label,Runnable action){view.setContentDescription(label);view.setFocusable(true);view.setOnClickListener(v->{if(view.isEnabled()&&alive())action.run();});}
    private static boolean known(JsonObject value,String field){return value!=null&&value.has(field)&&!value.get(field).isJsonNull();}
    private static String reportReason(String value){switch(value){case "SPAM":return "광고";case "HARASSMENT":return "괴롭힘";case "MISINFORMATION":return "잘못된 정보";default:return "기타";}}
    private static String reportStatus(String value){switch(value){case "OPEN":return "접수";case "DISMISSED":return "문제 없음";case "RESOLVED":return "처리 완료";default:return "처리 완료";}}
    private static LocalDate today(){return LocalDate.now(SEOUL);}
    private static void watch(EditText input,Consumer<String> changed){input.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence text,int start,int count,int after){}public void onTextChanged(CharSequence text,int start,int before,int count){changed.accept(text.toString());}public void afterTextChanged(Editable text){}});}
    private static String time(String value){try{var instant=Instant.parse(value).atZone(SEOUL);return instant.format(DateTimeFormatter.ofPattern(instant.toLocalDate().equals(today())?"HH:mm":"M/d HH:mm",Locale.KOREAN));}catch(RuntimeException ignored){return "";}}
}
