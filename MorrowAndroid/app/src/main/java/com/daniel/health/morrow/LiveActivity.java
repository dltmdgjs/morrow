package com.daniel.health.morrow;

import android.content.Intent;
import android.graphics.Color;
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
import androidx.lifecycle.ViewModelProvider;
import com.daniel.health.morrow.data.DailyCalorieBalance;
import com.daniel.health.morrow.data.DailyMacroIntake;
import com.daniel.health.morrow.data.CalendarRecordState;
import com.daniel.health.morrow.data.CalendarRecordSummary;
import com.daniel.health.morrow.remote.*;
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
    private LinearLayout root,nav;
    private FrameLayout host;
    private ScrollView scroll;
    private EditText composer;
    private BottomSheetDialog recordCalendar;
    private int renderedTab=-1,renderedMessages;
    private boolean started,networkRegistered;
    private ConnectivityManager connectivity;
    private static final DateTimeFormatter DAY=DateTimeFormatter.ofPattern("M월 d일 EEEE",Locale.KOREAN);
    private final ActivityResultLauncher<Intent> editor=registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),result->{
        // Do not skip this refresh when a pre-edit GET is still loading.
        if(result.getResultCode()==RESULT_OK && state!=null)state.recordChanged();
    });
    private final ConnectivityManager.NetworkCallback network=new ConnectivityManager.NetworkCallback(){
        @Override public void onAvailable(Network value){runOnUiThread(()->{if(state!=null)state.connectivityAvailable();});}
    };
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);api=HealthGateway.get(this);if(!api.hasSession()){auth();return;}
        WindowCompat.setDecorFitsSystemWindows(getWindow(),false);setContentView(R.layout.activity_main);
        root=findViewById(R.id.root);nav=findViewById(R.id.bottomNav);host=findViewById(R.id.screenHost);
        WindowCompat.getInsetsController(getWindow(),root).setAppearanceLightStatusBars(true);
        WindowCompat.getInsetsController(getWindow(),root).setAppearanceLightNavigationBars(true);
        ViewCompat.setOnApplyWindowInsetsListener(root,(v,insets)->{
            Insets bars=insets.getInsets(WindowInsetsCompat.Type.systemBars()|WindowInsetsCompat.Type.displayCutout());
            Insets ime=insets.getInsets(WindowInsetsCompat.Type.ime());v.setPadding(bars.left,bars.top,bars.right,Math.max(bars.bottom,ime.bottom));return insets;
        });
        state=new ViewModelProvider(this).get(LiveState.class);state.init(api);
        state.changed.observe(this,ignored->{
            if(state.unauthorized){auth();return;}
            if(state.profileRequired){startActivity(new Intent(this,ProfileActivity.class));finish();return;}
            render();
        });
        if(state.member==null && !state.loading)state.reload();
        getOnBackPressedDispatcher().addCallback(this,new androidx.activity.OnBackPressedCallback(true){
            @Override public void handleOnBackPressed(){if(state.tab==2 && state.chatOpen)leaveChat();else if(state.tab!=0)tab(0);else finish();}
        });
        connectivity=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
    }
    @Override protected void onStart(){super.onStart();if(connectivity!=null)try{connectivity.registerDefaultNetworkCallback(network);networkRegistered=true;}catch(RuntimeException ignored){}}
    @Override protected void onResume(){
        super.onResume();if(state==null)return;state.setVisible(true);
        if(started && !state.loading)state.reload();started=true;
    }
    @Override protected void onStop(){if(recordCalendar!=null){recordCalendar.dismiss();recordCalendar=null;}if(state!=null)state.setVisible(false);if(networkRegistered){try{connectivity.unregisterNetworkCallback(network);}catch(RuntimeException ignored){}networkRegistered=false;}super.onStop();}
    private void auth(){startActivity(new Intent(this,AuthActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));finish();}
    private void tab(int value){if(scroll!=null)state.scroll[state.tab]=scroll.getScrollY();state.tab=value;renderedTab=-1;render();if(value==2 && !state.chatOpen)state.loadRooms(false);}
    private void render(){
        if(isFinishing() || state==null)return;
        boolean focused=composer!=null && composer.hasFocus();
        int selection=composer==null?0:composer.getSelectionStart();
        boolean chat=state.tab==2 && state.chatOpen;
        EditText reusableComposer=chat?composer:null;
        boolean atEnd=scroll==null || scroll.getChildCount()==0 || scroll.getChildAt(0).getHeight()-scroll.getHeight()-scroll.getScrollY()<d(100);
        if(scroll!=null && renderedTab==state.tab)state.scroll[state.tab]=scroll.getScrollY();
        boolean newMessage=renderedMessages!=state.messages.size();renderedMessages=state.messages.size();renderedTab=state.tab;composer=null;
        host.removeAllViews();LinearLayout shell=column(this);host.addView(shell,new FrameLayout.LayoutParams(-1,-1));
        if(chat)chatHeader(shell);
        scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page=column(this);page.setPadding(d(20),d(chat?12:8),d(20),d(20));scroll.addView(page);
        shell.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(!chat)header(page);
        if(!state.error.isEmpty() && !chat){
            LinearLayout status=card(0xffFFF4E9,12);status.addView(t(state.recordSaved?"저장 완료 · 화면을 업데이트하고 있습니다.":"일부 정보를 업데이트하지 못했습니다.",12,INK,true));
            add(status,t(state.error,12,MUTED,false),5);
            TextView retry=link("새로고침",state::reload);add(status,retry,2);add(page,status,12);
        }else if(state.loading && !chat)add(page,t(state.recordSaved?"저장 완료 · 업데이트 중":"업데이트 중",11,MUTED,false),6);
        if(state.tab==0)today(page);else if(state.tab==1)records(page);else if(chat)conversation(page);else coachHome(page);
        if(chat)composer(shell,reusableComposer);
        nav.setVisibility(chat?View.GONE:View.VISIBLE);if(!chat)navigation();
        ScrollView current=scroll;int y=state.scroll[state.tab];
        current.post(()->{if(scroll!=current)return;if(chat && newMessage && atEnd)current.fullScroll(View.FOCUS_DOWN);else current.scrollTo(0,y);});
        if(focused && composer!=null){composer.requestFocus();composer.setSelection(Math.max(0,Math.min(selection,composer.length())));}
    }
    private void header(LinearLayout page){
        LinearLayout row=row(this);row.setMinimumHeight(d(52));
        TextView brand=t("morrow",24,INK,true);brand.setLetterSpacing(-.045f);row.addView(brand,weighted());
        LinearLayout streak=row(this);streak.setPadding(d(10),d(7),d(10),d(7));streak.setBackground(round(this,0xffFFF0E4,16,0));
        streak.addView(new IconView(this,"fire",0xffB45F20),new LinearLayout.LayoutParams(d(16),d(16)));
        TextView count=t(state.progress==null?" —":" "+integer(num(state.progress,"currentStreak"))+"일",12,0xff9D4D14,true);streak.addView(count);
        click(streak,"연속 기록 "+(state.progress==null?"확인 중":integer(num(state.progress,"currentStreak"))+"일"),()->ConfirmSheet.info(this,"연속 기록","현재 "+integer(num(state.progress,"currentStreak"))+"일 · 최장 "+integer(num(state.progress,"longestStreak"))+"일\n식사·운동·체중 기록을 기준으로 집계합니다.","확인"));
        row.addView(streak);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(d(48),d(48));p.leftMargin=d(6);row.addView(iconButton("user","내 계정과 건강 목표",this::profile),p);page.addView(row);
    }
    private void today(LinearLayout page){
        LinearLayout title=row(this);title.addView(t("오늘",26,INK,true),weighted());title.addView(t(state.today.format(DateTimeFormatter.ofPattern("M월 d일 E요일",Locale.KOREAN)),12,MUTED,false));add(page,title,16);
        mission(page);
        section(page,"오늘의 기록","＋ 기록 추가",()->recordChooser(state.today));
        JsonObject nutrition=object(state.todayRecord,"nutritionSummary"),exercise=object(state.todayRecord,"exerciseSummary"),weight=object(state.todayRecord,"weight");
        LinearLayout calories=card(WHITE,20);calories.setTag("home-intake-card");
        LinearLayout top=row(this);top.addView(t("섭취 칼로리",14,INK,true),weighted());top.addView(t("목표 "+integer(num(state.member,"dailyCalorieGoal"))+" kcal",12,MUTED,false));calories.addView(top);
        if(state.todayRecord==null)add(calories,t(state.loading?"기록을 불러오는 중입니다.":"기록을 확인하지 못했습니다. 연결되면 자동 갱신합니다.",14,MUTED,false),30);
        else{
            calories.addView(new IntakeGaugeView(this,num(nutrition,"totalCalories"),num(state.member,"dailyCalorieGoal")),new LinearLayout.LayoutParams(-1,d(178)));
            CalorieBalanceView balance=new CalorieBalanceView(this);
            balance.update(DailyCalorieBalance.calculate(nutrition,exercise,state.member));add(calories,balance,6);
            DailyMacroIntakeView macros=new DailyMacroIntakeView(this);
            macros.update(DailyMacroIntake.calculate(nutrition,state.member));add(calories,macros,16);
        }add(page,calories,12);
        LinearLayout quick=row(this);String[] labels={"식사 기록","운동 기록","체중 기록"},types={"FOOD","EXERCISE","WEIGHT"},icons={"meal","activity","weight"};
        for(int i=0;i<3;i++){final String type=types[i];LinearLayout cell=column(this);cell.setGravity(Gravity.CENTER);cell.setPadding(d(8),d(12),d(8),d(12));cell.setBackground(round(this,WHITE,16,LINE));cell.addView(new IconView(this,icons[i],BLUE),new LinearLayout.LayoutParams(d(20),d(20)));TextView text=t(labels[i],12,INK,true);text.setGravity(Gravity.CENTER);add(cell,text,8);click(cell,labels[i],()->openRecord(type,state.today,"WEIGHT".equals(type)?weight:null));LinearLayout.LayoutParams p=weighted();p.leftMargin=i==0?0:d(8);quick.addView(cell,p);}add(page,quick,12);
        LinearLayout metrics=row(this);metric(metrics,"운동",state.todayRecord==null?"—":integer(num(exercise,"totalDuration"))+"분",state.todayRecord==null?"":integer(num(exercise,"totalCaloriesBurned"))+" kcal 소모","activity",()->openRecord("EXERCISE",state.today,null),false);
        metric(metrics,"체중",weight==null?"미기록":decimal(num(weight,"weight"))+" kg","목표 "+decimal(num(state.member,"goalWeight"))+" kg","weight",()->openRecord("WEIGHT",state.today,weight),true);add(page,metrics,12);
        section(page,"식사 내역","전체 기록",()->tab(1));
        JsonArray foods=array(state.todayRecord,"foods");
        if(state.todayRecord!=null && foods.size()==0)empty(page,"아직 식사 기록이 없습니다.","식사 검색 또는 직접 입력으로 추가하세요.");
        for(JsonElement e:foods){JsonObject food=e.getAsJsonObject();recordRow(page,"FOOD",food,str(food,"foodName"),mealLabel(str(food,"mealType"))+" · "+integer(num(food,"calories"))+" kcal",state.today);}
    }
    private void mission(LinearLayout page){
        String status=str(state.mission,"status");boolean ready=id(state.mission)>0 && !"PENDING".equals(status),done="COMPLETED".equals(status),pending=state.missionBusy || "PENDING".equals(status);
        LinearLayout card=card(INK,18);LinearLayout label=row(this);label.addView(t("오늘의 실천",12,0xffC9D8EE,true),weighted());
        label.addView(t(done?"완료":ready?category(str(state.mission,"category")):"하루 한 가지",11,0xffCBD6EA,false));card.addView(label);
        TextView title=t(ready?str(state.mission,"title"):"오늘 할 일을 정해보세요",19,WHITE,true);title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);add(card,title,10);
        TextView desc=t(ready?str(state.mission,"description"):"최근 기록과 목표에 맞는 실천을 추천합니다.",13,0xffD6DFED,false);desc.setMaxLines(2);desc.setEllipsize(TextUtils.TruncateAt.END);add(card,desc,7);
        LinearLayout controls=row(this);
        TextView details=t(ready?"자세히 보기":"",12,0xffD6DFED,false);details.setMinHeight(d(48));details.setGravity(Gravity.CENTER_VERTICAL);if(ready)click(details,"실천 상세",()->missionDetails());controls.addView(details,weighted());
        boolean recover=!state.missionBusy && (state.missionPaused || !state.missionError.isEmpty());
        ActionButton action=button(this,recover?"다시 확인":pending?"준비 중":done?"완료됨":ready?"완료하기":"실천 추천",true,()->{if(recover || !ready)state.retryMission();else ConfirmSheet.show(this,"실천을 완료했나요?",str(state.mission,"title"),"완료","아직이에요",false,()->state.mission(true));});
        action.setEnabled((!pending || recover) && !done);controls.addView(action,new LinearLayout.LayoutParams(-2,d(48)));add(card,controls,10);
        if(!state.missionError.isEmpty())add(card,t(state.missionError,12,0xffFFDDC7,false),8);
        add(page,card,16);
    }
    private void missionDetails(){String type=str(state.mission,"category");String action="ACTIVITY".equals(type)?"운동 기록":"NUTRITION".equals(type)?"식사 기록":"기록 추가";ConfirmSheet.show(this,"오늘의 실천",str(state.mission,"title")+"\n\n"+str(state.mission,"description")+"\n\n"+str(state.mission,"reason"),action,"닫기",false,()->{if("ACTIVITY".equals(type))openRecord("EXERCISE",state.today,null);else if("NUTRITION".equals(type))openRecord("FOOD",state.today,null);else recordChooser(state.today);});}
    private void chooseRecordDate(){
        if(recordCalendar!=null)recordCalendar.dismiss();
        recordCalendar=CalendarSheet.show(this,state.selected,state.calendar,state::select);
    }
    private void records(LinearLayout page){
        section(page,"기록","날짜 선택",this::chooseRecordDate);
        LinearLayout date=row(this);date.addView(iconButton("arrow-left","이전 날짜",()->state.select(state.selected.minusDays(1))),new LinearLayout.LayoutParams(d(48),d(48)));
        TextView selected=t(state.selected.format(DAY),16,INK,true);selected.setGravity(Gravity.CENTER);click(selected,"날짜 선택",this::chooseRecordDate);date.addView(selected,weighted());
        View next=iconButton("arrow","다음 날짜",()->{if(state.selected.isBefore(state.today))state.select(state.selected.plusDays(1));});next.setEnabled(state.selected.isBefore(state.today));next.setAlpha(next.isEnabled()?1:.25f);date.addView(next,new LinearLayout.LayoutParams(d(48),d(48)));add(page,date,8);
        HorizontalScrollView strip=new HorizontalScrollView(this);strip.setHorizontalScrollBarEnabled(false);strip.setFillViewport(true);LinearLayout days=row(this);days.setMinimumWidth(d(336));
        for(int i=6;i>=0;i--){LocalDate day=state.today.minusDays(i);
            CalendarRecordSummary.Day marks=state.recentCalendar.status==CalendarRecordState.Status.READY && state.recentCalendar.summary!=null?state.recentCalendar.summary.day(day):null;
            RecordCalendarDayView b=new RecordCalendarDayView(this);b.update(day,day.format(DateTimeFormatter.ofPattern("E\nd",Locale.KOREAN)),day.equals(state.selected),day.equals(state.today),true,marks,state.recentCalendar.status==CalendarRecordState.Status.ERROR?"기록 표시 미확인":"기록 확인 중",()->state.select(day));
            days.addView(b,new LinearLayout.LayoutParams(d(48),-2,1));
        }strip.addView(days);add(page,strip,4);add(page,RecordDotsView.legend(this),8);
        if(state.recentCalendar.status==CalendarRecordState.Status.ERROR){LinearLayout status=row(this);status.addView(t("기록 표시를 불러오지 못했어요.",12,MUTED,false),weighted());status.addView(link("다시 확인",state.recentCalendar::retry));add(page,status,4);}
        else if(state.recentCalendar.status!=CalendarRecordState.Status.READY)add(page,t("기록 표시 확인 중",11,MUTED,false),6);
        JsonArray foods=array(state.dayRecord,"foods"),exercises=array(state.dayRecord,"exercises");JsonObject weight=object(state.dayRecord,"weight");
        if(state.dayRecord==null)add(page,t("기록 확인 중",13,MUTED,false),20);
        else{
            JsonObject totals=object(state.dayRecord,"nutritionSummary");LinearLayout total=card(WHITE,16);LinearLayout row=row(this);row.addView(t("섭취 "+integer(num(totals,"totalCalories"))+" kcal",17,INK,true),weighted());row.addView(link("＋ 추가",()->recordChooser(state.selected)));total.addView(row);add(page,total,16);
            if(foods.size()==0 && exercises.size()==0 && weight==null)empty(page,"이 날짜에는 기록이 없습니다.","식사·운동·체중을 추가할 수 있습니다.");
            for(JsonElement e:foods){JsonObject v=e.getAsJsonObject();recordRow(page,"FOOD",v,str(v,"foodName"),mealLabel(str(v,"mealType"))+" · "+decimal(num(v,"amount"))+" "+str(v,"amountUnit","g")+" · "+integer(num(v,"calories"))+" kcal",state.selected);}
            for(JsonElement e:exercises){JsonObject v=e.getAsJsonObject();recordRow(page,"EXERCISE",v,str(v,"exerciseName"),integer(num(v,"duration"))+"분 · "+integer(num(v,"caloriesBurned"))+" kcal",state.selected);}
            if(weight!=null)recordRow(page,"WEIGHT",weight,"체중",decimal(num(weight,"weight"))+" kg",state.selected);
        }
        section(page,"통계","",()->{});
        add(page,segmented(this,new String[]{"최근 7일","최근 30일"},state.period==7?0:1,i->state.period(i==0?7:30)),8);
        if(state.statistics!=null){
            LinearLayout chart=card(WHITE,18);chart.addView(t("체중 변화",14,INK,true));double[] values=new double[state.period];Arrays.fill(values,Double.NaN);
            for(JsonElement p:array(state.statistics,"weights")){JsonObject v=p.getAsJsonObject();try{long index=java.time.temporal.ChronoUnit.DAYS.between(state.today.minusDays(state.period-1L),LocalDate.parse(str(v,"date")));if(index>=0 && index<values.length)values[(int)index]=num(v,"weight");}catch(RuntimeException ignored){}}
            double last=Double.NaN;int count=0;for(double v:values)if(Double.isFinite(v)){last=v;count++;}
            add(chart,t(count==0?"기록 없음":decimal(last)+" kg",25,INK,true),10);TrendView trend=new TrendView(this);trend.setValues(values);chart.addView(trend,new LinearLayout.LayoutParams(-1,d(115)));add(chart,t(count+"일 기록 · 빈 날짜는 표시하지 않습니다.",11,MUTED,false),6);add(page,chart,12);
        }
        if(state.summary!=null){JsonObject coverage=object(state.summary,"record"),nutrition=object(state.summary,"nutrition"),exercise=object(state.summary,"exercise");int foodDays=(int)num(coverage,"foodRecordedDays"),activeDays=(int)num(coverage,"exerciseRecordedDays");
            LinearLayout average=card(WHITE,18);average.addView(t("기록일 평균",14,INK,true));add(average,t(foodDays==0?"식사 기록 없음":integer(num(nutrition,"averageCaloriesPerRecordedDay"))+" kcal 섭취 · "+foodDays+"일 기록",17,INK,true),10);
            add(average,t(activeDays==0?"운동 기록 없음":integer(num(exercise,"totalCaloriesBurned")/activeDays)+" kcal 소모 · "+activeDays+"일 기록",14,MUTED,false),8);add(average,t("기록하지 않은 날은 평균에서 제외됩니다.",11,MUTED,false),10);add(page,average,12);}
    }
    private void coachHome(LinearLayout page){
        section(page,"코치","새 채팅",state::newChat);
        add(page,t("식사·운동·건강 기록에 대해 질문하세요.",14,MUTED,false),4);
        LinearLayout grid=row(this);quick(grid,"activity","운동 추천","오늘 할 운동","오늘 기록과 건강 목표를 참고해서 할 수 있는 운동을 추천해줘.",false);
        quick(grid,"meal","식단 추천","다음 식사 메뉴","오늘 섭취 기록을 참고해서 다음 식사 메뉴를 추천해줘.",true);add(page,grid,18);
        LinearLayout grid2=row(this);quick(grid2,"trend","영양소 분석","오늘 섭취량 확인","오늘 영양소 섭취를 분석해줘. 기록된 수치와 권장 사항을 구분해줘.",false);
        LinearLayout nearby=quickCard("pin","주변 식당","지도에서 찾기",()->startActivity(new Intent(this,NearbyRestaurantsActivity.class)));LinearLayout.LayoutParams p=weighted();p.leftMargin=d(10);grid2.addView(nearby,p);add(page,grid2,10);
        section(page,"최근 채팅",state.roomsLoading?"불러오는 중":"새로고침",()->state.loadRooms(false));
        if(!state.roomsError.isEmpty())add(page,t(state.roomsError,13,0xffA44837,false),8);
        if(state.rooms.isEmpty() && !state.roomsLoading)empty(page,"아직 채팅이 없습니다.","추천 항목을 선택하거나 새 채팅을 시작하세요.");
        for(JsonObject room:state.rooms){LinearLayout item=card(WHITE,16);LinearLayout row=row(this);LinearLayout words=column(this);TextView title=t(str(room,"title","채팅"),15,INK,true);title.setMaxLines(2);words.addView(title);add(words,t(str(room,"updatedAt").replace("T"," ").split("\\.")[0],11,MUTED,false),6);click(words,"채팅 열기 "+str(room,"title"),()->state.openChat(id(room),str(room,"title")));row.addView(words,weighted());row.addView(iconButton("trash","채팅 삭제 "+str(room,"title"),()->ConfirmSheet.show(this,"채팅을 삭제할까요?","이 채팅의 대화가 모두 삭제되며 되돌릴 수 없습니다.","삭제","취소",true,()->state.deleteRoom(id(room)))),new LinearLayout.LayoutParams(d(48),d(48)));item.addView(row);add(page,item,8);}
        if(state.roomsHaveMore)add(page,link("이전 채팅 더 보기",()->state.loadRooms(true)),8);
        add(page,link("이전 버전 대화 보기",()->state.openChat(0L,"이전 대화")),12);
    }
    private void quick(LinearLayout parent,String icon,String title,String sub,String prompt,boolean margin){LinearLayout card=quickCard(icon,title,sub,()->{state.newChat();state.sendChat(prompt);});LinearLayout.LayoutParams p=weighted();p.leftMargin=margin?d(10):0;parent.addView(card,p);}
    private LinearLayout quickCard(String icon,String title,String sub,Runnable action){LinearLayout card=card(WHITE,16);card.addView(new IconView(this,icon,BLUE),new LinearLayout.LayoutParams(d(22),d(22)));add(card,t(title,15,INK,true),12);add(card,t(sub,11,MUTED,false),6);click(card,title,action);return card;}
    private void chatHeader(LinearLayout shell){LinearLayout bar=row(this);bar.setPadding(d(12),d(4),d(12),d(4));bar.setBackgroundColor(BG);bar.addView(iconButton("back","채팅 목록",this::leaveChat),new LinearLayout.LayoutParams(d(48),d(48)));TextView title=t(state.roomTitle,16,INK,true);title.setMaxLines(1);title.setEllipsize(TextUtils.TruncateAt.END);bar.addView(title,weighted());bar.addView(iconButton("plus","새 채팅",()->{if(!state.draft.isEmpty())ConfirmSheet.show(this,"새 채팅을 시작할까요?","입력 중인 내용은 지워집니다.","새 채팅","취소",false,state::newChat);else state.newChat();}),new LinearLayout.LayoutParams(d(48),d(48)));shell.addView(bar);}
    private void conversation(LinearLayout page){
        if(state.hasMore)add(page,link("이전 메시지",()->state.loadChat(true)),0);
        if(state.messages.isEmpty() && !state.chatLoading){add(page,t("무엇을 도와드릴까요?",24,INK,true),24);add(page,t("질문마다 채팅이 저장됩니다.\n건강 기록은 이 계정의 데이터만 참고합니다.",13,MUTED,false),12);add(page,link("오늘 운동 추천",()->state.sendChat("오늘 할 운동을 추천해줘.")),20);add(page,link("오늘 식단 추천",()->state.sendChat("오늘 기록을 참고해서 식단을 추천해줘.")),4);add(page,link("주변 식당 찾기",()->startActivity(new Intent(this,NearbyRestaurantsActivity.class))),4);}
        for(JsonObject message:state.messages){boolean user="USER".equals(str(message,"role"));LinearLayout wrap=column(this);if(user){TextView bubble=t(str(message,"content"),15,WHITE,false);bubble.setTextIsSelectable(true);bubble.setPadding(d(15),d(12),d(15),d(12));bubble.setBackground(round(this,BLUE,18,0));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.gravity=Gravity.END;p.leftMargin=d(36);wrap.addView(bubble,p);}else{wrap.addView(t("코치",11,MUTED,true));add(wrap,new CoachAnswerView(this,str(message,"content")),7);}add(page,wrap,16);
            if(user && "FAILED".equals(str(message,"responseStatus")))add(page,link("답변 다시 요청",()->state.retryChat(id(message))),6);}
        if(state.chatLoading || state.chatSending || state.pendingUserId!=null){LinearLayout busy=card(SOFT,14);busy.addView(t(state.chatLoading?"대화를 불러오는 중":state.pollPaused?"답변이 지연되고 있습니다.":"답변 작성 중  · · ·",13,BLUE,true));if(state.pendingUserId!=null)add(busy,link("답변 상태 확인",state::resumeChatPolling),4);add(page,busy,16);}
        if(!state.chatError.isEmpty()){add(page,t(state.chatError,13,0xff9B4033,false),12);if(state.pendingUserId!=null)add(page,link("답변 상태 확인",state::checkChat),4);else if(state.roomId!=null)add(page,link("대화 새로고침",()->state.loadChat(false)),4);}
        add(page,t("건강관리 참고용입니다. 진단·치료를 대신하지 않습니다.",10,MUTED,false),20);
    }
    private void composer(LinearLayout shell,EditText reusable){
        LinearLayout bar=row(this);bar.setPadding(d(16),d(10),d(16),d(10));bar.setBackgroundColor(WHITE);
        if(reusable==null){
            composer=new androidx.appcompat.widget.AppCompatEditText(this);composer.setTextSize(14);composer.setTextColor(INK);composer.setHintTextColor(MUTED);composer.setHint("메시지 입력");composer.setMinLines(1);composer.setMaxLines(4);composer.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);composer.setSaveEnabled(false);composer.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});composer.setBackground(round(this,BG,20,LINE));composer.setPadding(d(15),d(12),d(15),d(12));composer.setContentDescription("코치 메시지");
            composer.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){state.draft=s.toString();}public void afterTextChanged(Editable e){}});
        }else {composer=reusable;if(composer.getParent() instanceof ViewGroup)((ViewGroup)composer.getParent()).removeView(composer);}
        if(!composer.getText().toString().equals(state.draft))composer.setText(state.draft);bar.addView(composer,weighted());
        View send=iconButton("send","메시지 보내기",()->{if(state.draft.trim().isEmpty()){composer.setError("메시지를 입력하세요.");return;}state.sendChat(state.draft.trim());});send.setBackground(round(this,BLUE,24,0));((IconView)((FrameLayout)send).getChildAt(0)).setIconColor(WHITE);send.setEnabled(!state.chatSending && !state.chatLoading && state.pendingUserId==null);send.setAlpha(send.isEnabled()?1:.4f);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(d(48),d(48));p.leftMargin=d(8);bar.addView(send,p);shell.addView(bar);
    }
    private void leaveChat(){if(state.creatingRoom){Toast.makeText(this,"채팅 준비 중입니다. 잠시만 기다려주세요.",Toast.LENGTH_SHORT).show();return;}if(!state.draft.isEmpty() && !state.chatSending)ConfirmSheet.show(this,"채팅 목록으로 이동할까요?","입력 중인 내용은 지워집니다.","이동","계속 작성",false,state::closeChat);else state.closeChat();}
    private void recordChooser(LocalDate date){ChoiceSheet.show(this,"기록 추가",date.format(DAY),new String[]{"식사","운동","체중"},-1,i->openRecord(new String[]{"FOOD","EXERCISE","WEIGHT"}[i],date,null));}
    private void openRecord(String type,LocalDate date,JsonObject record){Intent i=new Intent(this,RecordActivity.class).putExtra("type",type).putExtra("date",date.toString());if(record!=null)i.putExtra("record",record.toString());editor.launch(i);}
    private void profile(){ChoiceSheet.show(this,str(state.member,"name","내 계정"),str(state.member,"email"),new String[]{"건강 정보와 목표","앱 안내","로그아웃"},-1,i->{
        if(i==0)editor.launch(new Intent(this,ProfileActivity.class).putExtra("edit_mode",true));
        else if(i==1)ConfirmSheet.info(this,"morrow","식사·운동·체중 기록과 건강 코칭\n개발 버전 "+BuildConfig.VERSION_NAME+"\n코치의 답변은 진단·치료를 대신하지 않습니다.","확인");
        else ConfirmSheet.show(this,"로그아웃할까요?","저장한 기록과 채팅은 계정에 남아 있습니다.","로그아웃","취소",false,()->api.logout(new HealthGateway.Callback<Void>(){public void onSuccess(Void v){auth();}public void onError(ApiError e){if("SESSION_CLEAR_FAILED".equals(e.code))Toast.makeText(getApplicationContext(),e.message,Toast.LENGTH_LONG).show();auth();}}));
    });}
    private void navigation(){
        nav.removeAllViews();nav.setPadding(d(5),d(6),d(5),d(6));nav.setBackground(round(this,0xfAFFFFFF,24,LINE));nav.setElevation(d(5));
        LinearLayout.LayoutParams layout=new LinearLayout.LayoutParams(-1,-2);layout.setMargins(d(20),d(3),d(20),d(10));nav.setLayoutParams(layout);
        String[] names={"오늘","기록","코치"},icons={"sun","calendar","chat"};
        for(int i=0;i<3;i++){final int index=i;boolean active=state.tab==i;LinearLayout item=column(this);item.setGravity(Gravity.CENTER);item.setPadding(d(4),d(5),d(4),d(5));item.setBackground(round(this,active?SOFT:Color.TRANSPARENT,18,0));item.addView(new IconView(this,icons[i],active?BLUE:MUTED),new LinearLayout.LayoutParams(d(21),d(21)));TextView label=t(names[i],11,active?BLUE:MUTED,active);label.setGravity(Gravity.CENTER);add(item,label,5);item.setSelected(active);click(item,names[i]+(active?", 선택됨":" 탭"),()->tab(index));nav.addView(item,weighted());}
    }
    private void metric(LinearLayout parent,String label,String value,String sub,String icon,Runnable action,boolean margin){LinearLayout box=card(WHITE,16);LinearLayout top=row(this);top.addView(t(label,12,MUTED,false),weighted());top.addView(new IconView(this,icon,BLUE),new LinearLayout.LayoutParams(d(17),d(17)));box.addView(top);add(box,t(value,21,INK,true),12);add(box,t(sub,11,MUTED,false),7);click(box,label+" 기록 수정",action);LinearLayout.LayoutParams p=weighted();p.leftMargin=margin?d(10):0;parent.addView(box,p);}
    private void recordRow(LinearLayout page,String type,JsonObject record,String title,String subtitle,LocalDate date){LinearLayout box=card(WHITE,16);LinearLayout row=row(this);row.addView(new IconView(this,"FOOD".equals(type)?"meal":"WEIGHT".equals(type)?"weight":"activity",BLUE),new LinearLayout.LayoutParams(d(21),d(21)));LinearLayout text=column(this);TextView heading=t(title,15,INK,true);heading.setMaxLines(2);text.addView(heading);add(text,t(subtitle,12,MUTED,false),5);LinearLayout.LayoutParams p=weighted();p.leftMargin=d(13);row.addView(text,p);row.addView(new IconView(this,"arrow",MUTED),new LinearLayout.LayoutParams(d(17),d(17)));box.addView(row);click(box,title+", "+subtitle+", 수정 또는 삭제",()->openRecord(type,date,record));add(page,box,8);}
    private void empty(LinearLayout page,String title,String sub){LinearLayout box=card(WHITE,18);box.addView(t(title,14,INK,true));add(box,t(sub,12,MUTED,false),7);add(page,box,12);}
    private void section(LinearLayout page,String title,String action,Runnable run){LinearLayout row=row(this);TextView heading=t(title,20,INK,true);ViewCompat.setAccessibilityHeading(heading,true);row.addView(heading,weighted());if(!action.isEmpty())row.addView(link(action,run));add(page,row,22);}
    private TextView link(String label,Runnable action){TextView view=t(label,12,BLUE,true);view.setMinHeight(d(48));view.setGravity(Gravity.CENTER_VERTICAL);view.setPadding(d(6),0,d(6),0);click(view,label,action);return view;}
    private FrameLayout iconButton(String icon,String description,Runnable action){FrameLayout view=new FrameLayout(this);view.addView(new IconView(this,icon,INK),new FrameLayout.LayoutParams(d(21),d(21),Gravity.CENTER));click(view,description,action);return view;}
    private void click(View v,String label,Runnable action){v.setContentDescription(label);v.setFocusable(true);v.setOnClickListener(unused->action.run());ViewCompat.setScreenReaderFocusable(v,true);}
    private LinearLayout card(int color,int radius){LinearLayout view=column(this);view.setPadding(d(16),d(16),d(16),d(16));view.setBackground(round(this,color,radius,0));return view;}
    private TextView t(String value,float size,int color,boolean bold){return text(this,value,size,color,bold);}
    private int d(float value){return dp(this,value);}
    private LinearLayout.LayoutParams weighted(){return new LinearLayout.LayoutParams(0,-2,1);}
    private static String mealLabel(String meal){switch(meal){case "BREAKFAST":return "아침";case "LUNCH":return "점심";case "DINNER":return "저녁";default:return "간식";}}
    private static String category(String category){switch(category){case "ACTIVITY":case "EXERCISE":return "운동";case "NUTRITION":case "FOOD":return "식사";case "RECORD":return "기록";case "WEIGHT":return "체중";default:return "건강 습관";}}
}
