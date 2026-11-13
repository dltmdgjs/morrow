package com.daniel.health.morrow;

import android.app.Dialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.RippleDrawable;
import android.net.*;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.widget.*;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.*;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.lifecycle.ViewModelProvider;
import com.daniel.health.morrow.data.DailyCalorieBalance;
import com.daniel.health.morrow.data.DailyMacroIntake;
import com.daniel.health.morrow.data.CalendarRecordState;
import com.daniel.health.morrow.data.CalendarRecordSummary;
import com.daniel.health.morrow.data.StatisticsChartData;
import com.daniel.health.morrow.data.MissionCollection;
import com.daniel.health.morrow.data.WorkoutPlans;
import com.daniel.health.morrow.data.ChatScrollPolicy;
import com.daniel.health.morrow.data.ChatPresentation;
import com.daniel.health.morrow.data.ExerciseGuides;
import com.daniel.health.morrow.data.RecordSaveEvent;
import com.daniel.health.morrow.data.CommunityWorkoutState;
import com.daniel.health.morrow.remote.*;
import com.daniel.health.morrow.reminders.LocalReminderManager;
import com.daniel.health.morrow.reminders.ReminderPolicy;
import com.daniel.health.morrow.ui.*;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.gson.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.daniel.health.morrow.data.Jsons.*;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Account UI. Stored server data is kept visible during background synchronization. */
public final class LiveActivity extends AppCompatActivity {
    private LiveState state;
    private HealthGateway api;
    private LocalReminderManager reminders;
    private LocalReminderManager.Destination reminderDestination;
    private java.util.function.BooleanSupplier reminderSession = () -> false;
    private RecordFeedbackPresenter recordFeedback;
    private CommunityScreen communityScreen;
    private CommunityWorkoutState communityWorkouts;
    private LinearLayout root,nav;
    private FrameLayout host;
    private ScrollView scroll;
    private ScrollView pageRestoreView;
    private PageViewport pageRestorePosition;
    private EditText composer;
    private BottomSheetDialog recordCalendar;
    private BottomSheetDialog chatRoomsDialog;
    private Dialog missionCompletionDialog;
    private Dialog workoutCompletionDialog;
    private ChatRoomsSheet chatRoomsView;
    private int renderedTab=-1;
    private LocalDate renderedHomeDate;
    private final ChatScrollPolicy chatScrollPolicy=new ChatScrollPolicy();
    // Keep native media views through harmless data re-renders, never across chat sessions.
    private final Map<Long,CachedCoachAnswer> coachAnswers=new HashMap<>();
    private final Map<Long,Boolean> analysisDetailsExpanded=new HashMap<>();
    private int coachAnswerSession=-1;
    private ChatScrollBinding chatScroll;
    private boolean started,networkRegistered;
    private ConnectivityManager connectivity;
    private static final DateTimeFormatter DAY=DateTimeFormatter.ofPattern("M월 d일 EEEE",Locale.KOREAN);
    private final ActivityResultLauncher<String> communityPhoto=registerForActivityResult(new ActivityResultContracts.GetContent(),uri->{
        if(uri!=null && communityScreen!=null && api!=null && api.hasSession())communityScreen.setPhoto(uri);
    });
    private final ActivityResultLauncher<Intent> communityPost=registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),result->{
        if(result.getResultCode()!=RESULT_OK || api==null || !api.hasSession())return;
        Intent data=result.getData();if(data==null)return;
        if(data.getBooleanExtra("communityPostChanged",false) && communityScreen!=null){
            long postId=data.getLongExtra("communityPostId",0);
            if(postId>0)communityScreen.refreshPost(postId);
            else communityScreen.refresh();
        }
        if(data.getBooleanExtra("communityPlansChanged",false))communityPlans().invalidate();
    });
    private final ActivityResultLauncher<Intent> editor=registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),result->{
        // Do not skip this refresh when a pre-edit GET is still loading.
        if(result.getResultCode()==RESULT_OK && state!=null && state.currentRecordEditor()){
            Intent data=result.getData();boolean uncertain=data!=null && (data.getBooleanExtra("photoSaveUncertain",false) || data.getBooleanExtra("recordSaveUncertain",false));
            if(uncertain){
                try{LocalDate date=LocalDate.parse(data.getStringExtra(data.getBooleanExtra("photoSaveUncertain",false)?"photoRecordDate":"recordDate"));if(!date.isAfter(state.today))state.selected=date;}
                catch(RuntimeException ignored){/* The current record date is safe when no result date exists. */}
                state.tab=0;state.scroll[0]=0;
            }
            RecordSaveEvent event=!uncertain && data!=null?RecordSaveEvent.fromJson(data.getStringExtra(RecordSaveEvent.RESULT_EXTRA)):null;
            if(event!=null){state.tab=0;if(!state.selected.equals(event.recordDate))state.scroll[0]=0;}
            if(event!=null)state.recordChanged(event);else state.recordChanged(!uncertain);
        }
    });
    private final ActivityResultLauncher<Intent> workoutWeightEditor=registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),result->{
        if(result.getResultCode()==RESULT_OK && state!=null && state.currentRecordEditor()){
            Intent data=result.getData();boolean uncertain=data!=null && data.getBooleanExtra("recordSaveUncertain",false);
            if(!uncertain)state.workoutWeightRecorded();
            if(!uncertain && communityWorkouts!=null)communityWorkouts.weightRecorded();
            RecordSaveEvent event=!uncertain && data!=null?RecordSaveEvent.fromJson(data.getStringExtra(RecordSaveEvent.RESULT_EXTRA)):null;
            if(event!=null)state.recordChanged(event);else state.recordChanged(!uncertain);
        }
    });
    private final ConnectivityManager.NetworkCallback network=new ConnectivityManager.NetworkCallback(){
        @Override public void onAvailable(Network value){runOnUiThread(()->{if(state!=null)state.connectivityAvailable();});}
    };
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);api=HealthGateway.get(this);reminders=LocalReminderManager.get(this);
        if(!api.hasSession()){auth();return;}
        reminderSession=api.sessionValidity();
        WindowCompat.setDecorFitsSystemWindows(getWindow(),false);setContentView(R.layout.activity_main);
        root=findViewById(R.id.root);nav=findViewById(R.id.bottomNav);host=findViewById(R.id.screenHost);
        WindowCompat.getInsetsController(getWindow(),root).setAppearanceLightStatusBars(true);
        WindowCompat.getInsetsController(getWindow(),root).setAppearanceLightNavigationBars(true);
        ViewCompat.setOnApplyWindowInsetsListener(root,(v,insets)->{
            Insets bars=insets.getInsets(WindowInsetsCompat.Type.systemBars()|WindowInsetsCompat.Type.displayCutout());
            Insets ime=insets.getInsets(WindowInsetsCompat.Type.ime());v.setPadding(bars.left,bars.top,bars.right,Math.max(bars.bottom,ime.bottom));return insets;
        });
        state=new ViewModelProvider(this).get(LiveState.class);state.init(api);recordFeedback=new RecordFeedbackPresenter(this,api);
        if(saved==null)acceptReminder(getIntent());
        state.changed.observe(this,ignored->{
            if(state.unauthorized){auth();return;}
            if(state.profileRequired){startActivity(new Intent(this,ProfileActivity.class));finish();return;}
            captureReminders();render();
        });
        if(state.member==null && !state.loading)state.reload();
        getOnBackPressedDispatcher().addCallback(this,new androidx.activity.OnBackPressedCallback(true){
            @Override public void handleOnBackPressed(){if(state.tab==2 && state.chatOpen)leaveChat();else if(state.tab!=0)tab(0);else finish();}
        });
        connectivity=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
    }
    @Override protected void onStart(){super.onStart();if(connectivity!=null)try{connectivity.registerDefaultNetworkCallback(network);networkRegistered=true;}catch(RuntimeException ignored){}}
    @Override protected void onResume(){
        super.onResume();if(state==null)return;reminders.synchronize();state.setVisible(true);
        if(communityScreen!=null)communityScreen.onVisible(state.tab==3);
        if(state.tab==2 && !state.chatOpen)communityPlans().visible(true);
        else if(communityWorkouts!=null)communityWorkouts.visible(false);
        if(started && !state.loading)state.reload();started=true;
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);setIntent(intent);if(state==null)return;
        if(!reminderSession.getAsBoolean()){auth();return;}
        if(acceptReminder(intent)){renderedTab=-1;state.reload();}
    }
    private boolean acceptReminder(Intent intent){
        LocalReminderManager.Destination destination=reminders.consumeDestination(intent);
        if(destination==null)return false;
        if(destination.kind!=ReminderPolicy.Kind.RECORD && state.chatOpen){
            if(state.creatingRoom){Toast.makeText(this,"채팅 준비 중입니다. 잠시 뒤 코치에서 확인해 주세요.",Toast.LENGTH_SHORT).show();return false;}
            if(!state.draft.isEmpty() && !state.chatSending){
                int session=state.chatSession();
                ConfirmSheet.show(this,"알림으로 이동할까요?","입력 중인 내용은 지워집니다.","이동","계속 작성",false,()->{
                    if(reminderSession.getAsBoolean() && state.chatOpen && state.chatSession()==session){navigateReminder(destination);renderedTab=-1;state.reload();}
                });return false;
            }
        }
        navigateReminder(destination);return true;
    }
    private void navigateReminder(LocalReminderManager.Destination destination){
        if(destination.kind==ReminderPolicy.Kind.RECORD){
            state.tab=0;state.scroll[0]=0;state.selected=destination.date;
        }else{
            if(state.chatOpen)state.closeChat();state.tab=2;state.scroll[2]=0;
            reminderDestination=destination;
        }
    }
    private void captureReminders(){
        if(reminders!=null && reminderSession.getAsBoolean())reminders.capture(state.loading?null:state.todayRecord,
                state.workoutPlans,state.missionCollection,communityWorkouts);
    }
    @Override protected void onStop(){if(communityScreen!=null)communityScreen.onVisible(false);if(communityWorkouts!=null)communityWorkouts.visible(false);dismissWorkoutCompletion();dismissMissionCompletion();if(recordFeedback!=null)recordFeedback.onStop();dismissChatRooms();if(recordCalendar!=null){recordCalendar.dismiss();recordCalendar=null;}if(state!=null)state.setVisible(false);if(networkRegistered){try{connectivity.unregisterNetworkCallback(network);}catch(RuntimeException ignored){}networkRegistered=false;}super.onStop();}
    @Override protected void onDestroy(){if(communityScreen!=null)communityScreen.release();if(communityWorkouts!=null)communityWorkouts.dispose();dismissWorkoutCompletion();dismissMissionCompletion();coachAnswers.clear();super.onDestroy();}
    @Override public void onConfigurationChanged(@androidx.annotation.NonNull Configuration configuration){
        super.onConfigurationChanged(configuration);
        if(recordFeedback!=null)recordFeedback.onStop();
        // Rotation resizes the existing view tree; do not re-render, reload, or replace the
        // composer/answer cards while the same native video is playing in its fullscreen window.
        if(root!=null){ViewCompat.requestApplyInsets(root);root.requestLayout();}
    }
    private void auth(){if(communityScreen!=null){communityScreen.release();communityScreen=null;}if(communityWorkouts!=null){communityWorkouts.dispose();communityWorkouts=null;}dismissWorkoutCompletion();dismissMissionCompletion();dismissChatRooms();startActivity(new Intent(this,AuthActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));finish();}
    private void tab(int value){if(scroll!=null)state.scroll[state.tab]=pageSnapshot().y;state.tab=value;renderedTab=-1;if(value==2 && !state.chatOpen)communityPlans().visible(true);else if(communityWorkouts!=null)communityWorkouts.visible(false);render();}
    private void render(){
        if(isFinishing() || state==null)return;
        if(state.tab==3){renderCommunity();return;}
        if(communityScreen!=null)communityScreen.onVisible(false);
        boolean focused=composer!=null && composer.hasFocus();
        int selection=composer==null?0:composer.getSelectionStart();
        boolean chat=state.tab==2 && state.chatOpen;
        retainCoachAnswers(chat);
        EditText reusableComposer=chat?composer:null;
        ChatViewport previous=chat && chatScroll!=null && chatScroll.session==state.chatSession()?chatScroll.snapshot():null;
        boolean sameHomeDate=state.tab!=0 || Objects.equals(renderedHomeDate,state.selected);
        PageViewport pagePrevious=!chat && scroll!=null && renderedTab==state.tab && sameHomeDate?pageSnapshot():null;
        if(scroll!=null && renderedTab==state.tab && sameHomeDate && (!chat || previous!=null))state.scroll[state.tab]=previous==null?pagePrevious.y:previous.y;
        ChatScrollPolicy.Action chatAction=ChatScrollPolicy.Action.KEEP;
        if(chat){
            long newestUser=0,newestAssistant=0,first=0;
            for(JsonObject message:state.messages){long messageId=id(message);if(first==0 || messageId<first)first=messageId;
                if("USER".equals(str(message,"role")))newestUser=Math.max(newestUser,messageId);
                else if("ASSISTANT".equals(str(message,"role")))newestAssistant=Math.max(newestAssistant,messageId);
            }
            chatAction=chatScrollPolicy.update(state.chatSession(),newestUser,newestAssistant,first,state.chatSending || state.pendingUserId!=null);
        }else chatScrollPolicy.reset();
        renderedTab=state.tab;renderedHomeDate=state.tab==0?state.selected:null;composer=null;chatScroll=null;
        pageRestoreView=null;pageRestorePosition=null;
        host.removeAllViews();LinearLayout shell=column(this);host.addView(shell,new FrameLayout.LayoutParams(-1,-1));
        if(chat)chatHeader(shell);
        scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page=column(this);page.setPadding(d(20),d(chat?12:8),d(20),d(20));scroll.addView(page);
        FrameLayout chatArea=null;
        if(chat){chatArea=new FrameLayout(this);scroll.setTag("chat-scroll");page.setTag("chat-page");chatArea.addView(scroll,new FrameLayout.LayoutParams(-1,-1));shell.addView(chatArea,new LinearLayout.LayoutParams(-1,0,1));}
        else shell.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(!chat)header(page);
        if(!state.error.isEmpty() && !chat){
            LinearLayout status=card(0xffFFF4E9,12);status.addView(t(state.recordSaved?"저장 완료 · 화면을 업데이트하고 있습니다.":"일부 정보를 업데이트하지 못했습니다.",12,INK,true));
            add(status,t(state.error,12,MUTED,false),5);
            TextView retry=link("새로고침",state::reload);add(status,retry,2);add(page,status,12);
        }else if(state.loading && !chat)add(page,t(state.recordSaved?"저장 완료 · 업데이트 중":"업데이트 중",11,MUTED,false),6);
        if(state.tab==0)home(page);else if(state.tab==1)statistics(page);else if(chat)conversation(page);else coachHome(page);
        if(chat){composer(shell,reusableComposer);chatScroll=new ChatScrollBinding(scroll,page,chatArea,state.chatSession(),previous,chatAction);}
        nav.setVisibility(chat?View.GONE:View.VISIBLE);if(!chat)navigation();
        if(state.tab!=2 || state.chatOpen)dismissChatRooms();
        else if(chatRoomsDialog!=null && chatRoomsDialog.isShowing())updateChatRooms();
        if(!chat)restorePageScroll(scroll,pagePrevious==null?new PageViewport(state.scroll[state.tab],null):pagePrevious);
        if(focused && composer!=null){composer.requestFocus();composer.setSelection(Math.max(0,Math.min(selection,composer.length())));}
        RecordSaveEvent saved=state.takeRecordFeedback();if(saved!=null && recordFeedback!=null)recordFeedback.show(saved);
    }
    private static final class PageViewport {
        final int y;final Integer workoutOffset;final String workoutTag;
        PageViewport(int y,Integer workoutOffset){this(y,workoutOffset,"today-workout");}
        PageViewport(int y,Integer workoutOffset,String workoutTag){this.y=y;this.workoutOffset=workoutOffset;this.workoutTag=workoutTag;}
    }
    private PageViewport pageSnapshot(){
        // Several state emissions can rebuild the page before its first layout. Never replace
        // the intended position with the new ScrollView's temporary zero in that interval.
        if(scroll==pageRestoreView && pageRestorePosition!=null)return pageRestorePosition;
        int y=scroll.getScrollY();Integer offset=null;String tag="today-workout";
        View workout=renderedTab==2 && !state.chatOpen?scroll.findViewWithTag("today-workout"):null;
        if(renderedTab==2 && !state.chatOpen && (workout==null || contentTop(workout,scroll)+workout.getHeight()<=y)){
            View shared=scroll.findViewWithTag("community-workout");if(shared!=null){workout=shared;tag="community-workout";}
        }
        if(workout!=null){int top=contentTop(workout,scroll);
            if(top<y+scroll.getHeight() && top+workout.getHeight()>y)offset=top-y;
        }
        return new PageViewport(y,offset,tag);
    }
    private void restorePageScroll(ScrollView viewport,PageViewport position){
        pageRestoreView=viewport;pageRestorePosition=position;final int tab=state.tab;
        viewport.addOnLayoutChangeListener(new View.OnLayoutChangeListener(){
            @Override public void onLayoutChange(View view,int l,int t,int r,int b,int oldL,int oldT,int oldR,int oldB){
                viewport.removeOnLayoutChangeListener(this);
                if(scroll!=viewport || pageRestoreView!=viewport)return;
                int y=position.y;
                // Loading/reward text above the checklist can change height during a save.
                // Keep the workout card in the same viewport position rather than just pixels.
                View workout=position.workoutOffset==null?null:viewport.findViewWithTag(position.workoutTag);
                if(workout!=null)y=contentTop(workout,viewport)-position.workoutOffset;
                if(tab==2 && !state.chatOpen && reminderDestination!=null){
                    String target=reminderDestination.kind==ReminderPolicy.Kind.WORKOUT?"reminder-workout-anchor":"reminder-mission-anchor";
                    View anchor=viewport.findViewWithTag(target);
                    if(anchor!=null){y=contentTop(anchor,viewport);if(!state.loading)reminderDestination=null;}
                }
                viewport.scrollTo(0,Math.max(0,y));state.scroll[tab]=viewport.getScrollY();
                pageRestoreView=null;pageRestorePosition=null;
            }
        });
    }
    private static int contentTop(View child,ScrollView viewport){
        int top=0;View current=child;
        while(current!=viewport){top+=current.getTop();ViewParent parent=current.getParent();if(!(parent instanceof View))break;current=(View)parent;}
        return top;
    }
    private static final class ChatViewport {
        final int y,offset;final String anchor,answerQuestion;final boolean atBottom;
        ChatViewport(int y,String anchor,int offset,boolean atBottom,String answerQuestion){this.y=y;this.anchor=anchor;this.offset=offset;this.atBottom=atBottom;this.answerQuestion=answerQuestion;}
    }
    private String newestAnswerQuestion(){
        long precedingUser=0,latestAssistant=0,question=0;
        for(JsonObject message:state.messages){
            if("USER".equals(str(message,"role")))precedingUser=id(message);
            else if("ASSISTANT".equals(str(message,"role")) && id(message)>latestAssistant){
                latestAssistant=id(message);long replyTo=(long)num(message,"replyToUserMessageId");question=replyTo>0?replyTo:precedingUser;
            }
        }
        return question>0?"chat-message-"+question:null;
    }
    /** Keeps a visible message anchored through re-renders/prepends without moving input focus. */
    private final class ChatScrollBinding {
        final ScrollView viewport;final LinearLayout page;final View jump,tail;final int session;
        final ChatViewport restore;
        final String answerQuestion;
        boolean followBottom,positioned,positioning;
        ChatScrollBinding(ScrollView viewport,LinearLayout page,FrameLayout area,int session,ChatViewport previous,ChatScrollPolicy.Action action){
            this.viewport=viewport;this.page=page;this.session=session;
            String question=action==ChatScrollPolicy.Action.QUESTION?newestAnswerQuestion():null;
            answerQuestion=action==ChatScrollPolicy.Action.BOTTOM?null:question!=null?question:previous==null?null:previous.answerQuestion;
            restore=question!=null?new ChatViewport(0,question,d(12),false,question):previous==null?new ChatViewport(0,null,0,true,null):previous;
            followBottom=question==null && (action==ChatScrollPolicy.Action.BOTTOM || restore.atBottom);
            // A short answer otherwise has too little scroll range to put its question at the top.
            tail=new View(LiveActivity.this);tail.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);tail.setTag("chat-answer-space");page.addView(tail,new LinearLayout.LayoutParams(-1,0));
            jump=iconButton("arrow-down","최신 메시지로 이동",this::toBottom);jump.setTag("chat-jump-bottom");
            jump.setBackground(round(LiveActivity.this,WHITE,24,LINE));jump.setElevation(d(3));
            // Keep the overlay measured even when hidden: it may appear during the first layout.
            ((IconView)((FrameLayout)jump).getChildAt(0)).setIconColor(BLUE);jump.setVisibility(View.INVISIBLE);
            FrameLayout.LayoutParams button=new FrameLayout.LayoutParams(d(48),d(48),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);button.bottomMargin=d(12);area.addView(jump,button);
            viewport.setOnScrollChangeListener((View.OnScrollChangeListener)(view,x,y,oldX,oldY)->{
                if(!current())return;
                if(positioned && !positioning)followBottom=bottom()-y<=d(48);
                state.scroll[2]=y;updateJump();
            });
            View.OnLayoutChangeListener layout=(view,l,t,r,b,ol,ot,or,ob)->position();
            viewport.addOnLayoutChangeListener(layout);page.addOnLayoutChangeListener(layout);viewport.post(this::position);
        }
        boolean current(){return scroll==viewport && state.tab==2 && state.chatOpen && state.chatSession()==session;}
        int bottom(){return Math.max(0,page.getHeight()-viewport.getHeight()+viewport.getPaddingTop()+viewport.getPaddingBottom());}
        ChatViewport snapshot(){
            // Several data callbacks can render before the replacement viewport is laid out.
            if(!positioned || viewport.getHeight()==0)return new ChatViewport(restore.y,restore.anchor,restore.offset,followBottom,answerQuestion);
            int y=viewport.getScrollY();
            for(int i=0;i<page.getChildCount();i++){View child=page.getChildAt(i);Object tag=child.getTag();
                if(tag instanceof String && ((String)tag).startsWith("chat-message-") && child.getBottom()>y)
                    return new ChatViewport(y,(String)tag,child.getTop()-y,followBottom && bottom()-y<=d(48),answerQuestion);
            }
            return new ChatViewport(y,null,0,followBottom && bottom()-y<=d(48),answerQuestion);
        }
        void position(){
            if(!current() || viewport.getHeight()==0 || page.getHeight()==0)return;
            View question=answerQuestion==null?null:page.findViewWithTag(answerQuestion);
            int questionY=question==null?0:Math.max(0,question.getTop()-d(12));
            int space=question==null?0:Math.max(0,viewport.getHeight()+questionY-tail.getTop()-page.getPaddingBottom());
            if(tail.getLayoutParams().height!=space){tail.getLayoutParams().height=space;tail.requestLayout();return;}
            // Wait for the spacer measurement before scrolling, not merely its requested size.
            if(tail.getHeight()!=space)return;
            positioning=true;
            if(followBottom)viewport.scrollTo(0,bottom());
            else if(!positioned){View anchor=restore.anchor==null?null:page.findViewWithTag(restore.anchor);viewport.scrollTo(0,anchor==null?restore.y:anchor.getTop()-restore.offset);}
            positioned=true;positioning=false;state.scroll[2]=viewport.getScrollY();updateJump();
        }
        void toBottom(){if(!current())return;followBottom=true;position();}
        void updateJump(){jump.setVisibility(bottom()-viewport.getScrollY()>d(48)?View.VISIBLE:View.INVISIBLE);}
    }
    private void header(LinearLayout page){
        LinearLayout row=row(this);row.setMinimumHeight(d(52));row.setTag("record-feedback-anchor");
        TextView brand=t("morrow",24,INK,true);brand.setLetterSpacing(-.045f);row.addView(brand,weighted());
        LinearLayout streak=row(this);streak.setTag("record-streak-visual");streak.setPadding(d(10),d(7),d(10),d(7));streak.setBackground(round(this,0xffFFF0E4,16,0));
        streak.addView(new IconView(this,"fire",0xffB45F20),new LinearLayout.LayoutParams(d(16),d(16)));
        TextView count=t(state.progress==null?" —":" "+integer(num(state.progress,"currentStreak"))+"일",12,0xff9D4D14,true);streak.addView(count);
        FrameLayout streakAction=new FrameLayout(this);streakAction.setTag("record-streak-action");streakAction.setMinimumWidth(d(48));streakAction.setMinimumHeight(d(48));
        streak.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        streakAction.addView(streak,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        clickSurface(streakAction,"연속 기록 "+(state.progress==null?"확인 중":integer(num(state.progress,"currentStreak"))+"일"),16,()->ConfirmSheet.info(this,"연속 기록","현재 "+integer(num(state.progress,"currentStreak"))+"일 · 최장 "+integer(num(state.progress,"longestStreak"))+"일\n식사·운동·체중 기록을 기준으로 집계합니다.","확인"));
        row.addView(streakAction,new LinearLayout.LayoutParams(-2,-2));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(d(48),d(48));p.leftMargin=d(6);row.addView(iconButton("user","내 계정과 건강 목표",this::profile),p);page.addView(row);
    }
    private void home(LinearLayout page){
        page.setTag("home-records-page");
        recordDates(page);
        final LocalDate recordDate=state.selected;
        JsonObject record=state.dayRecord;
        JsonObject nutrition=object(record,"nutritionSummary"),exercise=object(record,"exerciseSummary"),weight=object(record,"weight");
        LinearLayout calories=card(WHITE,20);calories.setTag("home-intake-card");
        LinearLayout top=row(this);TextView title=t("식사 총섭취 칼로리",14,INK,true);title.setTag("records-food-total-value");top.addView(title,weighted());top.addView(t("목표 "+integer(num(state.member,"dailyCalorieGoal"))+" kcal",12,MUTED,false));calories.addView(top);
        if(record==null)add(calories,t(state.loading?"기록을 불러오는 중입니다.":"기록을 확인하지 못했습니다. 연결되면 자동 갱신합니다.",14,MUTED,false),30);
        else{
            IntakeGaugeView gauge=new IntakeGaugeView(this,num(nutrition,"totalCalories"),num(state.member,"dailyCalorieGoal"));gauge.setTag("home-intake-gauge");calories.addView(gauge,new LinearLayout.LayoutParams(-1,d(178)));
            CalorieBalanceView balance=new CalorieBalanceView(this);
            balance.update(DailyCalorieBalance.calculate(nutrition,exercise,state.member));add(calories,balance,6);
            DailyMacroIntakeView macros=new DailyMacroIntakeView(this);
            macros.update(DailyMacroIntake.calculate(nutrition,state.member));add(calories,macros,16);
        }add(page,calories,12);
        LinearLayout metrics=row(this);metrics.setTag("home-summary-metrics");metric(metrics,"운동",record==null?"—":integer(num(exercise,"totalCaloriesBurned"))+" kcal",record==null?"":integer(num(exercise,"totalDuration"))+"분 운동","activity",()->openRecord("EXERCISE",recordDate,null),false);
        metric(metrics,"체중",record==null?"—":weight==null?"미기록":decimal(num(weight,"weight"))+" kg","목표 "+decimal(num(state.member,"goalWeight"))+" kg","weight",()->openRecord("WEIGHT",recordDate,weight),true);add(page,metrics,12);
        LinearLayout quick=row(this);quick.setTag("home-record-actions");String[] labels={"식사 기록","운동 기록","체중 기록"},types={"FOOD","EXERCISE","WEIGHT"},icons={"meal","activity","weight"};
        for(int i=0;i<3;i++){final String type=types[i];LinearLayout cell=column(this);cell.setTag("home-record-"+type.toLowerCase(Locale.ROOT));cell.setGravity(Gravity.CENTER);cell.setPadding(d(8),d(12),d(8),d(12));cell.setBackground(round(this,WHITE,16,LINE));cell.addView(new IconView(this,icons[i],BLUE),new LinearLayout.LayoutParams(d(20),d(20)));TextView text=t(labels[i],12,INK,true);text.setGravity(Gravity.CENTER);add(cell,text,8);clickSurface(cell,labels[i],16,()->openRecord(type,recordDate,"WEIGHT".equals(type)?weight:null));LinearLayout.LayoutParams p=weighted();p.height=-1;p.leftMargin=i==0?0:d(8);quick.addView(cell,p);}add(page,quick,12);
        if(record==null)return;
        section(page,"식사 내역","",()->{});
        mealRecords(page,array(record,"foods"),true,recordDate);
        LinearLayout activity=column(this);activity.setTag("records-exercise-section");
        section(activity,"운동 내역","",()->{});
        JsonArray exercises=array(record,"exercises");
        if(exercises.size()==0)add(activity,t("운동 기록이 없습니다.",12,MUTED,false),8);
        for(JsonElement entry:exercises){JsonObject item=entry.getAsJsonObject();recordRow(activity,"EXERCISE",item,str(item,"exerciseName"),integer(num(item,"duration"))+"분 · "+integer(num(item,"caloriesBurned"))+" kcal",recordDate);}
        page.addView(activity);
    }
    private void mealRecords(LinearLayout page,JsonArray foods,boolean showEmpty,LocalDate date){
        MealRecordsView meals=new MealRecordsView(this);
        meals.update(foods,showEmpty,new MealRecordsView.Listener(){
            public void onAdd(String mealType){openRecord("FOOD",date,null,mealType);}
            public void onEdit(JsonObject record){openRecord("FOOD",date,record);}
        });add(page,meals,8);
    }
    private void mission(LinearLayout page){
        View anchor=new View(this);anchor.setTag("reminder-mission-anchor");page.addView(anchor,new LinearLayout.LayoutParams(1,1));
        MissionCollectionView view=new MissionCollectionView(this);
        view.update(state.missionCollection,state.missionBusy,state.missionBusyItemId,state.missionError,state.missionPaused,new MissionCollectionView.Listener(){
            public void onDetails(MissionCollection.Item item){missionDetails(item);}
            public void onComplete(MissionCollection.Item item){
                dismissMissionCompletion();
                missionCompletionDialog=MissionCompletionDialog.show(LiveActivity.this,item.title,()->state.completeMission(item.id));
            }
            public void onRetry(){state.retryMission();}
        });add(page,view,16);
    }
    private void dismissMissionCompletion(){Dialog opened=missionCompletionDialog;missionCompletionDialog=null;if(opened!=null)opened.dismiss();}
    private void missionDetails(MissionCollection.Item item){
        String message=MissionCollectionView.category(this,item.category)+"\n\n"+item.description;
        if(!item.reason.trim().isEmpty())message+="\n\n"+getString(R.string.mission_details_reason,item.reason);
        if(item.isCompleted() || state.missionBusy)ConfirmSheet.info(this,item.title,message,getString(R.string.mission_close));
        else ConfirmSheet.show(this,item.title,message,getString(R.string.mission_confirm_action),getString(R.string.mission_close),false,()->state.completeMission(item.id));
    }
    private void chooseRecordDate(){
        if(recordCalendar!=null)recordCalendar.dismiss();
        recordCalendar=CalendarSheet.show(this,state.selected,state.today,state.calendar,state::select);
    }
    private void recordDates(LinearLayout page){
        LinearLayout calendar=column(this);calendar.setTag("home-record-calendar");
        LinearLayout date=row(this);View previous=iconButton("arrow-left","이전 날짜",()->state.select(state.selected.minusDays(1)));previous.setTag("record-date-previous");date.addView(previous,new LinearLayout.LayoutParams(d(48),d(48)));
        TextView selected=t(state.selected.format(DAY),16,INK,true);selected.setTag("record-selected-date");selected.setGravity(Gravity.CENTER);selected.setMinHeight(d(48));click(selected,state.selected.format(DAY)+", 날짜 선택",this::chooseRecordDate);date.addView(selected,weighted());
        View next=iconButton("arrow","다음 날짜",()->{if(state.selected.isBefore(state.today))state.select(state.selected.plusDays(1));});next.setTag("record-date-next");next.setEnabled(state.selected.isBefore(state.today));next.setAlpha(next.isEnabled()?1:.25f);date.addView(next,new LinearLayout.LayoutParams(d(48),d(48)));
        if(!state.selected.equals(state.today)){TextView today=link("오늘",()->state.select(state.today));today.setTag("record-date-today");date.addView(today);}
        calendar.addView(date);
        HorizontalScrollView strip=new HorizontalScrollView(this);strip.setHorizontalScrollBarEnabled(false);strip.setFillViewport(true);LinearLayout days=row(this);days.setMinimumWidth(d(336));
        for(int i=0;i<7;i++){LocalDate day=state.recordWeekStart().plusDays(i);
            CalendarRecordSummary.Day marks=state.recentCalendar.status==CalendarRecordState.Status.READY && state.recentCalendar.summary!=null?state.recentCalendar.summary.day(day):null;
            RecordCalendarDayView b=new RecordCalendarDayView(this);b.update(day,day.format(DateTimeFormatter.ofPattern("E\nd",Locale.KOREAN)),day.equals(state.selected),day.equals(state.today),!day.isAfter(state.today),marks,state.recentCalendar.status==CalendarRecordState.Status.ERROR?"기록 표시 미확인":"기록 확인 중",()->state.select(day));
            days.addView(b,new LinearLayout.LayoutParams(d(48),-2,1));
        }strip.addView(days);add(calendar,strip,4);add(calendar,RecordDotsView.legend(this),8);
        if(state.recentCalendar.status==CalendarRecordState.Status.ERROR){LinearLayout status=row(this);status.addView(t("기록 표시를 불러오지 못했어요.",12,MUTED,false),weighted());status.addView(link("다시 확인",state.recentCalendar::retry));add(calendar,status,4);}
        else if(state.recentCalendar.status!=CalendarRecordState.Status.READY)add(calendar,t("기록 표시 확인 중",11,MUTED,false),6);
        add(page,calendar,8);
    }
    private void statistics(LinearLayout page){
        page.setTag("statistics-page");
        section(page,"통계","",()->{});
        add(page,t(state.today.minusDays(state.period-1L).format(DateTimeFormatter.ofPattern("M월 d일"))+" – "+state.today.format(DateTimeFormatter.ofPattern("M월 d일")),12,MUTED,false),4);
        add(page,segmented(this,new String[]{"최근 7일","최근 30일"},state.period==7?0:1,i->state.period(i==0?7:30)),8);
        if(state.statistics!=null){
            StatisticsChartsView charts=new StatisticsChartsView(this);
            try{charts.update(StatisticsChartData.parse(state.today.minusDays(state.period-1L),state.today,state.statistics));}
            catch(IllegalArgumentException invalid){charts.update(null);}
            add(page,charts,12);
        }else add(page,t(state.loading?"통계 기록을 불러오는 중입니다.":"통계 기록을 확인하지 못했어요.",13,MUTED,false),12);
        if(state.summary!=null){JsonObject coverage=object(state.summary,"record"),nutrition=object(state.summary,"nutrition"),exercise=object(state.summary,"exercise");int foodDays=(int)num(coverage,"foodRecordedDays"),activeDays=(int)num(coverage,"exerciseRecordedDays");
            LinearLayout average=card(WHITE,18);average.addView(t("기록일 평균",14,INK,true));add(average,t(foodDays==0?"식사 기록 없음":integer(num(nutrition,"averageCaloriesPerRecordedDay"))+" kcal 섭취 · "+foodDays+"일 기록",17,INK,true),10);
            add(average,t(activeDays==0?"운동 기록 없음":integer(num(exercise,"totalCaloriesBurned")/activeDays)+" kcal 소모 · "+activeDays+"일 기록",14,MUTED,false),8);add(average,t("기록하지 않은 날은 평균에서 제외됩니다.",11,MUTED,false),10);add(page,average,12);}
    }
    private void coachHome(LinearLayout page){
        page.setTag("coach-home");
        LinearLayout heading=row(this);TextView title=t("코치",20,INK,true);ViewCompat.setAccessibilityHeading(title,true);heading.addView(title,weighted());
        View list=iconButton("list","채팅 목록",this::showChatRooms);list.setTag("coach-chat-list-button");
        list.setEnabled(!state.creatingRoom);heading.addView(list,new LinearLayout.LayoutParams(d(48),d(48)));
        TextView create=link("새 채팅",state::newChat);create.setTag("coach-new-chat-button");create.setEnabled(!state.creatingRoom);heading.addView(create);add(page,heading,22);
        add(page,t("식사·운동·건강 기록에 대해 질문하세요.",14,MUTED,false),4);
        LinearLayout shortcuts=column(this);shortcuts.setTag("coach-quick-actions");
        LinearLayout grid=row(this);quick(grid,"activity","운동 추천","오늘 할 운동","오늘 기록과 건강 목표를 참고해서 할 수 있는 운동을 추천해줘.",false);
        quick(grid,"meal","식단 추천","다음 식사 메뉴","오늘 섭취 기록을 참고해서 다음 식사 메뉴를 추천해줘.",true);shortcuts.addView(grid);
        LinearLayout grid2=row(this);quick(grid2,"trend","기록 분석","식사·운동 기록 확인","식사와 운동 기록을 분석해줘.",false).setTag("coach-record-analysis-button");
        LinearLayout nearby=quickCard("pin","주변 식당","지도에서 찾기",()->startActivity(new Intent(this,NearbyRestaurantsActivity.class)));LinearLayout.LayoutParams p=weighted();p.leftMargin=d(10);grid2.addView(nearby,p);add(shortcuts,grid2,10);add(page,shortcuts,18);
        mission(page);
        todayWorkout(page);
    }
    private void todayWorkout(LinearLayout page){
        View anchor=new View(this);anchor.setTag("reminder-workout-anchor");page.addView(anchor,new LinearLayout.LayoutParams(1,1));
        boolean shared=communityWorkouts!=null && !communityWorkouts.items.isEmpty();
        boolean onlyShared=shared && state.workoutPlans!=null && state.workoutPlans.plans.isEmpty();
        if(!onlyShared)legacyTodayWorkout(page);
        if(communityWorkouts!=null && (shared || !communityWorkouts.error.isEmpty())){
            CommunityWorkoutView view=new CommunityWorkoutView(this,communityWorkouts,onlyShared,item->{
                if(communityWorkouts.busy || item.completed)return;dismissWorkoutCompletion();
                workoutCompletionDialog=WorkoutCompletionDialog.show(this,item.name,item.minutes,()->communityWorkouts.complete(item.id));
            },this::communityRecordWeight);add(page,view,16);
        }
    }
    private void legacyTodayWorkout(LinearLayout page){
        TodayWorkoutView workout=new TodayWorkoutView(this);
        workout.update(state.workoutPlans,state.workoutBusy,state.workoutBusyItemId,state.workoutError,state.workoutWeightRequired,new TodayWorkoutView.Listener(){
            public void onComplete(WorkoutPlans.Plan plan,WorkoutPlans.Item item){
                if(state.workoutBusy || item.completed)return;
                dismissWorkoutCompletion();
                workoutCompletionDialog=WorkoutCompletionDialog.show(LiveActivity.this,item.name,item.durationMinutes,
                        ()->state.completeWorkoutPlanItem(plan.id,item.id));
            }
            public void onRefresh(){state.loadWorkoutPlans();}
            public void onRecordWeight(){Intent weight=new Intent(LiveActivity.this,RecordActivity.class).putExtra("type","WEIGHT").putExtra("date",state.today.toString());JsonObject existing=object(state.todayRecord,"weight");if(existing!=null)weight.putExtra("record",existing.toString());state.prepareRecordEditor();workoutWeightEditor.launch(weight);}
            public void onRecommend(){if(state.chatSending || state.chatLoading || state.pendingUserId!=null || state.creatingRoom)return;state.newChat();sendChat("오늘 기록과 건강 목표를 참고해서 할 수 있는 운동을 추천해줘.");}
        });add(page,workout,16);
    }
    private void dismissWorkoutCompletion(){Dialog opened=workoutCompletionDialog;workoutCompletionDialog=null;if(opened!=null)opened.dismiss();}
    private void showChatRooms(){
        if(state==null || state.tab!=2 || state.chatOpen || state.creatingRoom)return;
        if(chatRoomsDialog!=null && chatRoomsDialog.isShowing())return;
        chatRoomsView=new ChatRoomsSheet(this,new ChatRoomsSheet.Listener(){
            public void onOpen(long roomId,String title){if(state.creatingRoom || state.roomsLoading)return;dismissChatRooms();state.openChat(roomId,title);}
            public void onDelete(long roomId){if(state.roomsLoading || state.creatingRoom)return;ConfirmSheet.show(LiveActivity.this,"채팅을 삭제할까요?","이 채팅의 대화가 모두 삭제되며 되돌릴 수 없습니다.","삭제","취소",true,()->{if(chatRoomsDialog!=null && chatRoomsDialog.isShowing() && !state.roomsLoading)state.deleteRoom(roomId);});}
            public void onRefresh(){if(!state.roomsLoading)state.loadRooms(false);}
            public void onMore(){if(!state.roomsLoading && state.roomsHaveMore)state.loadRooms(true);}
        });
        updateChatRooms();
        BottomSheetDialog opened=chatRoomsView.open();chatRoomsDialog=opened;
        opened.setOnDismissListener(ignored->{if(chatRoomsDialog==opened){chatRoomsDialog=null;chatRoomsView=null;}});
        if(!state.roomsLoading)state.loadRooms(false);
    }
    private void updateChatRooms(){if(chatRoomsView!=null)chatRoomsView.update(state.rooms,state.roomsLoading,state.roomsHaveMore,state.roomsError,state.creatingRoom);}
    private void dismissChatRooms(){BottomSheetDialog old=chatRoomsDialog;chatRoomsDialog=null;chatRoomsView=null;if(old!=null)old.dismiss();}
    private LinearLayout quick(LinearLayout parent,String icon,String title,String sub,String prompt,boolean margin){LinearLayout card=quickCard(icon,title,sub,()->{if(state.chatSending || state.chatLoading || state.pendingUserId!=null || state.creatingRoom)return;state.newChat();sendChat(prompt);});LinearLayout.LayoutParams p=weighted();p.leftMargin=margin?d(10):0;parent.addView(card,p);return card;}
    private LinearLayout quickCard(String icon,String title,String sub,Runnable action){LinearLayout card=card(WHITE,16);card.addView(new IconView(this,icon,BLUE),new LinearLayout.LayoutParams(d(22),d(22)));add(card,t(title,15,INK,true),12);add(card,t(sub,11,MUTED,false),6);click(card,title,action);return card;}
    private void chatHeader(LinearLayout shell){LinearLayout bar=row(this);bar.setPadding(d(12),d(4),d(12),d(4));bar.setBackgroundColor(BG);bar.addView(iconButton("back","코치로 돌아가기",this::leaveChat),new LinearLayout.LayoutParams(d(48),d(48)));TextView title=t(state.roomTitle,16,INK,true);title.setMaxLines(1);title.setEllipsize(TextUtils.TruncateAt.END);bar.addView(title,weighted());bar.addView(iconButton("plus","새 채팅",()->{if(!state.draft.isEmpty())ConfirmSheet.show(this,"새 채팅을 시작할까요?","입력 중인 내용은 지워집니다.","새 채팅","취소",false,state::newChat);else state.newChat();}),new LinearLayout.LayoutParams(d(48),d(48)));shell.addView(bar);}
    private void conversation(LinearLayout page){
        if(state.hasMore)add(page,link("이전 메시지",()->state.loadChat(true)),0);
        if(state.messages.isEmpty() && !state.chatLoading){add(page,t("무엇을 도와드릴까요?",24,INK,true),24);add(page,t("질문마다 채팅이 저장됩니다.\n건강 기록은 이 계정의 데이터만 참고합니다.",13,MUTED,false),12);add(page,link("오늘 운동 추천",()->sendChat("오늘 할 운동을 추천해줘.")),20);add(page,link("오늘 식단 추천",()->sendChat("오늘 기록을 참고해서 식단을 추천해줘.")),4);add(page,link("주변 식당 찾기",()->startActivity(new Intent(this,NearbyRestaurantsActivity.class))),4);}
        for(JsonObject message:state.messages){boolean user="USER".equals(str(message,"role"));LinearLayout wrap=column(this);wrap.setTag("chat-message-"+id(message));if(user){TextView bubble=t(str(message,"content"),15,WHITE,false);bubble.setTextIsSelectable(true);bubble.setPadding(d(15),d(12),d(15),d(12));bubble.setBackground(round(this,BLUE,18,0));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.gravity=Gravity.END;p.leftMargin=d(36);wrap.addView(bubble,p);}else{wrap.addView(t("코치",11,MUTED,true));long assistantId=id(message);
            ChatPresentation visual=ChatPresentation.parse(object(message,"presentation"));
            if(!visual.blocks.isEmpty()){
                int session=state.chatSession();Long room=state.roomId;
                ChatPresentationView graphics=new ChatPresentationView(this,visual,this::prepareMealRecord,option->{if(state.chatOpen && state.chatSession()==session && room!=null && room.equals(state.roomId))sendChat(option.prompt);},block->{if(state.chatOpen && state.chatSession()==session && room!=null && room.equals(state.roomId))confirmWorkoutPlan(assistantId,block,session,room);});
                graphics.setInsightDetailsExpanded(Boolean.TRUE.equals(analysisDetailsExpanded.get(assistantId)));
                graphics.setInsightDetailsListener(expanded->{if(state.chatOpen && state.chatSession()==session)analysisDetailsExpanded.put(assistantId,expanded);});
                graphics.setAnalysisEnabled(state.chatOpen && !state.chatSending && !state.chatLoading && state.pendingUserId==null && !state.creatingRoom);
                graphics.setWorkoutEnabled(state.chatOpen && !state.workoutBusy && !state.chatSending && !state.chatLoading && state.pendingUserId==null && !state.creatingRoom,state.hasWorkoutPlan(assistantId));
                add(wrap,graphics,10);
                if(state.workoutErrorSourceMessageId==assistantId && !state.workoutError.isEmpty())add(wrap,t(state.workoutError,12,0xff9B4033,false),10);
            }
            if(!visual.hasRecordInsight())add(wrap,coachAnswer(assistantId,str(message,"content")),7);
        }add(page,wrap,16);
            if(user && "FAILED".equals(str(message,"responseStatus")))add(page,link("답변 다시 요청",()->state.retryChat(id(message))),6);}
        if(state.chatLoading || state.chatSending || state.pendingUserId!=null){LinearLayout busy=card(SOFT,14);busy.addView(t(state.chatLoading?"대화를 불러오는 중":state.pollPaused?"답변이 지연되고 있습니다.":"답변 작성 중  · · ·",13,BLUE,true));if(state.pendingUserId!=null)add(busy,link("답변 상태 확인",state::resumeChatPolling),4);add(page,busy,16);}
        if(!state.chatError.isEmpty()){add(page,t(state.chatError,13,0xff9B4033,false),12);if(state.pendingUserId!=null)add(page,link("답변 상태 확인",state::checkChat),4);else if(state.roomId!=null)add(page,link("대화 새로고침",()->state.loadChat(false)),4);}
        add(page,t("건강관리 참고용입니다. 진단·치료를 대신하지 않습니다.",10,MUTED,false),20);
    }
    private void retainCoachAnswers(boolean chat){
        int session=chat?state.chatSession():-1;
        if(session!=coachAnswerSession || !chat){coachAnswers.clear();analysisDetailsExpanded.clear();coachAnswerSession=session;}
        if(!chat)return;
        Set<Long> retained=new HashSet<>();
        for(JsonObject message:state.messages)if("ASSISTANT".equals(str(message,"role")))retained.add(id(message));
        coachAnswers.keySet().retainAll(retained);
        analysisDetailsExpanded.keySet().retainAll(retained);
    }
    private CoachAnswerView coachAnswer(long messageId,String content){
        ExerciseGuides guides=state.exerciseGuides(messageId);
        if(guides!=null && guides.status!=ExerciseGuides.Status.READY && guides.status!=ExerciseGuides.Status.UNAVAILABLE)guides=null;
        CachedCoachAnswer cached=coachAnswers.get(messageId);
        if(cached==null || !cached.content.equals(content) || cached.guides!=guides){
            cached=new CachedCoachAnswer(content,guides,new CoachAnswerView(this,content,guides,()->state.retryExerciseGuides(messageId)));
            cached.view.setTag("chat-answer-"+messageId);
            coachAnswers.put(messageId,cached);
        }
        if(cached.view.getParent() instanceof ViewGroup)((ViewGroup)cached.view.getParent()).removeView(cached.view);
        return cached.view;
    }
    private static final class CachedCoachAnswer {
        final String content;final ExerciseGuides guides;final CoachAnswerView view;
        CachedCoachAnswer(String content,ExerciseGuides guides,CoachAnswerView view){this.content=content;this.guides=guides;this.view=view;}
    }
    private void sendChat(String content){
        if(state.chatSending || state.chatLoading || state.pendingUserId!=null || content.trim().isEmpty() || content.length()>2000)return;
        // Move focus before sendChat emits: rendering intentionally preserves a focused composer.
        root.setFocusableInTouchMode(true);root.requestFocus();
        WindowCompat.getInsetsController(getWindow(),root).hide(WindowInsetsCompat.Type.ime());
        state.sendChat(content);
    }
    private void composer(LinearLayout shell,EditText reusable){
        LinearLayout bar=row(this);bar.setPadding(d(16),d(10),d(16),d(10));bar.setBackgroundColor(WHITE);
        if(reusable==null){
            composer=new androidx.appcompat.widget.AppCompatEditText(this);composer.setTextSize(14);composer.setTextColor(INK);composer.setHintTextColor(MUTED);composer.setHint("메시지 입력");composer.setMinLines(1);composer.setMaxLines(4);composer.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);composer.setSaveEnabled(false);composer.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});composer.setBackground(round(this,BG,20,LINE));composer.setPadding(d(15),d(12),d(15),d(12));composer.setContentDescription("코치 메시지");
            composer.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){state.draft=s.toString();}public void afterTextChanged(Editable e){}});
        }else {composer=reusable;if(composer.getParent() instanceof ViewGroup)((ViewGroup)composer.getParent()).removeView(composer);}
        if(!composer.getText().toString().equals(state.draft))composer.setText(state.draft);bar.addView(composer,weighted());
        View send=iconButton("send","메시지 보내기",()->{if(state.draft.trim().isEmpty()){composer.setError("메시지를 입력하세요.");return;}sendChat(state.draft.trim());});send.setBackground(round(this,BLUE,24,0));((IconView)((FrameLayout)send).getChildAt(0)).setIconColor(WHITE);send.setEnabled(!state.chatSending && !state.chatLoading && state.pendingUserId==null);send.setAlpha(send.isEnabled()?1:.4f);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(d(48),d(48));p.leftMargin=d(8);bar.addView(send,p);shell.addView(bar);
    }
    private void leaveChat(){if(state.creatingRoom){Toast.makeText(this,"채팅 준비 중입니다. 잠시만 기다려주세요.",Toast.LENGTH_SHORT).show();return;}if(!state.draft.isEmpty() && !state.chatSending)ConfirmSheet.show(this,"코치로 돌아갈까요?","입력 중인 내용은 지워집니다.","이동","계속 작성",false,state::closeChat);else state.closeChat();}
    private void openRecord(String type,LocalDate date,JsonObject record){openRecord(type,date,record,null);}
    private void openRecord(String type,LocalDate date,JsonObject record,String mealType){Intent i=new Intent(this,RecordActivity.class).putExtra("type",type).putExtra("date",date.toString());if(record!=null)i.putExtra("record",record.toString());if(mealType!=null)i.putExtra("mealType",mealType);state.prepareRecordEditor();editor.launch(i);}
    private void prepareMealRecord(ChatPresentation.Meal meal){
        // This is navigation only. The editor resolves current catalog data and requires explicit save.
        state.prepareRecordEditor();
        editor.launch(new Intent(this,RecordActivity.class).putExtra("type","FOOD")
                .putExtra("date",meal.date.toString()).putExtra("suggestedFoodMasterId",meal.foodMasterId)
                .putExtra("suggestedAmount",meal.amount.doubleValue()).putExtra("suggestedUnit",meal.unit));
    }
    private void confirmWorkoutPlan(long sourceMessageId,ChatPresentation.Block block,int session,Long room){
        if(state.workoutBusy || state.hasWorkoutPlan(sourceMessageId))return;
        LocalDate now=LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        if(!now.equals(block.startDate) || !now.equals(state.today)){
            ConfirmSheet.info(this,"오늘 운동을 새로 추천받아 주세요","이전 날짜의 운동 추천은 오늘 계획에 추가할 수 없어요.","확인");return;
        }
        StringBuilder description=new StringBuilder();int minutes=0;
        for(ChatPresentation.Workout workout:block.workouts){description.append("• ").append(workout.name).append(" · ").append(workout.durationMinutes).append("분\n");minutes+=workout.durationMinutes;}
        description.append("\n총 ").append(minutes).append("분\n\n계획을 만들면 코치의 ‘오늘의 운동’에 추가됩니다. 운동을 마친 뒤 체크하면 계획한 시간으로 운동 기록이 저장돼요.");
        ConfirmSheet.show(this,"오늘의 운동으로 만들까요?",description.toString(),"계획 만들기","나중에",false,()->{
            if(state.chatOpen && state.chatSession()==session && room!=null && room.equals(state.roomId))state.createWorkoutPlan(sourceMessageId,block.startDate);
        });
    }
    private void profile(){ChoiceSheet.show(this,str(state.member,"name","내 계정"),str(state.member,"email"),new String[]{"건강 정보와 목표","커뮤니티 관리","알림 설정","앱 안내","로그아웃"},-1,i->{
        if(i==0){state.prepareRecordEditor();editor.launch(new Intent(this,ProfileActivity.class).putExtra("edit_mode",true));}
        else if(i==1)ensureCommunityScreen().openManagement();
        else if(i==2)startActivity(new Intent(this,ReminderSettingsActivity.class));
        else if(i==3)ConfirmSheet.info(this,"morrow","식사·운동·체중 기록과 건강 코칭\n개발 버전 "+BuildConfig.VERSION_NAME+"\n코치의 답변은 진단·치료를 대신하지 않습니다.","확인");
        else ConfirmSheet.show(this,"로그아웃할까요?","저장한 기록과 채팅은 계정에 남아 있습니다.","로그아웃","취소",false,()->{api.logout(new HealthGateway.Callback<Void>(){public void onSuccess(Void v){auth();}public void onError(ApiError e){if("SESSION_CLEAR_FAILED".equals(e.code))Toast.makeText(getApplicationContext(),e.message,Toast.LENGTH_LONG).show();auth();}});GoogleCredentialClient.clearState(getApplicationContext());});
    });}
    private void navigation(){
        nav.removeAllViews();nav.setPadding(d(5),d(6),d(5),d(6));nav.setBackground(round(this,0xfAFFFFFF,24,LINE));nav.setElevation(d(5));
        LinearLayout.LayoutParams layout=new LinearLayout.LayoutParams(-1,-2);layout.setMargins(d(20),d(3),d(20),d(10));nav.setLayoutParams(layout);
        String[] names={"홈","통계","커뮤니티","코치"},icons={"sun","trend","community","chat"},tags={"nav-today","nav-statistics","nav-community","nav-coach"};int[] tabs={0,1,3,2};
        for(int i=0;i<4;i++){final int index=tabs[i];boolean active=state.tab==index;LinearLayout item=column(this);item.setTag(tags[i]);item.setGravity(Gravity.CENTER);item.setPadding(d(4),d(5),d(4),d(5));item.setBackground(round(this,active?SOFT:Color.TRANSPARENT,18,0));item.addView(new IconView(this,icons[i],active?BLUE:MUTED),new LinearLayout.LayoutParams(d(21),d(21)));TextView label=t(names[i],11,active?BLUE:MUTED,active);label.setGravity(Gravity.CENTER);add(item,label,5);item.setSelected(active);click(item,names[i]+(active?", 선택됨":" 탭"),()->tab(index));nav.addView(item,weighted());}
    }
    private CommunityScreen ensureCommunityScreen(){
        if(communityScreen==null){communityScreen=new CommunityScreen(this,api,()->communityPhoto.launch("image/*"),this::auth,
                ()->{state.recordChanged();},()->communityPlans().invalidate());
            communityScreen.setPostOpener(id->communityPost.launch(CommunityPostActivity.intent(this,id)));
        }
        return communityScreen;
    }
    private void renderCommunity(){
        retainCoachAnswers(false);chatScrollPolicy.reset();dismissChatRooms();composer=null;chatScroll=null;ensureCommunityScreen();
        if(communityScreen.getParent()!=host){if(communityScreen.getParent() instanceof ViewGroup)((ViewGroup)communityScreen.getParent()).removeView(communityScreen);host.removeAllViews();host.addView(communityScreen,new FrameLayout.LayoutParams(-1,-1));}
        renderedTab=3;renderedHomeDate=null;scroll=null;pageRestoreView=null;pageRestorePosition=null;
        nav.setVisibility(View.VISIBLE);navigation();communityScreen.onVisible(true);
    }
    private CommunityWorkoutState communityPlans(){
        if(communityWorkouts==null){CommunityGateway source=api.community();
            communityWorkouts=new CommunityWorkoutState(new CommunityWorkoutState.Source(){
                public CommunityWorkoutState.Cancel load(LocalDate date,CommunityWorkoutState.Callback callback){retrofit2.Call<?> call=source.plans(date,communityPlanCallback(callback));return call==null?null:call::cancel;}
                public CommunityWorkoutState.Cancel complete(long id,LocalDate date,CommunityWorkoutState.Callback callback){retrofit2.Call<?> call=source.completePlan(id,date,communityPlanCallback(callback));return call==null?null:call::cancel;}
            },()->{if(communityWorkouts!=null && communityWorkouts.unauthorized)auth();else{captureReminders();render();}},
                completion->state.recordChanged(RecordSaveEvent.confirmed("EXERCISE","CREATED",completion.date,completion.feedback)),
                api.sessionValidity(),()->LocalDate.now(java.time.ZoneId.of("Asia/Seoul")));
        }return communityWorkouts;
    }
    private HealthGateway.Callback<JsonObject> communityPlanCallback(CommunityWorkoutState.Callback callback){return new HealthGateway.Callback<JsonObject>(){
        public void onSuccess(JsonObject value){callback.success(value);}public void onError(ApiError error){callback.failure(error);}
    };}
    private void communityRecordWeight(){Intent weight=new Intent(this,RecordActivity.class).putExtra("type","WEIGHT").putExtra("date",state.today.toString());JsonObject existing=object(state.todayRecord,"weight");if(existing!=null)weight.putExtra("record",existing.toString());state.prepareRecordEditor();workoutWeightEditor.launch(weight);}
    private void metric(LinearLayout parent,String label,String value,String sub,String icon,Runnable action,boolean margin){String tag="activity".equals(icon)?"home-exercise":"home-weight";LinearLayout box=card(WHITE,16);box.setTag(tag+"-summary");LinearLayout top=row(this);top.addView(t(label,12,MUTED,false),weighted());top.addView(new IconView(this,icon,BLUE),new LinearLayout.LayoutParams(d(17),d(17)));box.addView(top);TextView primary=t(value,21,INK,true);primary.setTag(tag+"-value");add(box,primary,12);TextView detail=t(sub,11,MUTED,false);detail.setTag(tag+"-detail");add(box,detail,7);clickSurface(box,label+" 기록 수정",16,action);LinearLayout.LayoutParams p=weighted();p.height=-1;p.leftMargin=margin?d(10):0;parent.addView(box,p);}
    private void recordRow(LinearLayout page,String type,JsonObject record,String title,String subtitle,LocalDate date){LinearLayout box=card(WHITE,16);box.setTag("record-exercise-"+id(record));LinearLayout row=row(this);row.addView(new IconView(this,"activity",BLUE),new LinearLayout.LayoutParams(d(21),d(21)));LinearLayout text=column(this);TextView heading=t(title,15,INK,true);heading.setMaxLines(2);text.addView(heading);if(!subtitle.isEmpty())add(text,t(subtitle,12,MUTED,false),5);LinearLayout.LayoutParams p=weighted();p.leftMargin=d(13);row.addView(text,p);row.addView(new IconView(this,"arrow",MUTED),new LinearLayout.LayoutParams(d(17),d(17)));box.addView(row);click(box,title+", "+subtitle+", 수정 또는 삭제",()->openRecord(type,date,record));add(page,box,8);}
    private void empty(LinearLayout page,String title,String sub){LinearLayout box=card(WHITE,18);box.addView(t(title,14,INK,true));add(box,t(sub,12,MUTED,false),7);add(page,box,12);}
    private void section(LinearLayout page,String title,String action,Runnable run){LinearLayout row=row(this);TextView heading=t(title,20,INK,true);ViewCompat.setAccessibilityHeading(heading,true);row.addView(heading,weighted());if(!action.isEmpty())row.addView(link(action,run));add(page,row,22);}
    private TextView link(String label,Runnable action){TextView view=t(label,12,BLUE,true);view.setMinHeight(d(48));view.setGravity(Gravity.CENTER_VERTICAL);view.setPadding(d(6),0,d(6),0);click(view,label,action);return view;}
    private FrameLayout iconButton(String icon,String description,Runnable action){FrameLayout view=new FrameLayout(this);view.addView(new IconView(this,icon,INK),new FrameLayout.LayoutParams(d(21),d(21),Gravity.CENTER));click(view,description,action);return view;}
    private void click(View v,String label,Runnable action){v.setContentDescription(label);v.setFocusable(true);v.setOnClickListener(unused->action.run());ViewCompat.setScreenReaderFocusable(v,true);}
    /** Keep the original card surface and geometry; draw feedback only during interaction. */
    private void clickSurface(View view,String label,int radius,Runnable action){
        click(view,label,action);
        view.setForeground(new RippleDrawable(ColorStateList.valueOf(0x223458E5),null,round(this,WHITE,radius,0)));
        ViewCompat.setAccessibilityDelegate(view,new AccessibilityDelegateCompat(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,AccessibilityNodeInfoCompat info){
                super.onInitializeAccessibilityNodeInfo(host,info);info.setClassName("android.widget.Button");
            }
        });
    }
    private LinearLayout card(int color,int radius){LinearLayout view=column(this);view.setPadding(d(16),d(16),d(16),d(16));view.setBackground(round(this,color,radius,0));return view;}
    private TextView t(String value,float size,int color,boolean bold){return text(this,value,size,color,bold);}
    private int d(float value){return dp(this,value);}
    private LinearLayout.LayoutParams weighted(){return new LinearLayout.LayoutParams(0,-2,1);}
}
