package com.daniel.health.morrow;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.*;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.*;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import com.daniel.health.morrow.data.RecordPayloads;
import com.daniel.health.morrow.data.RecordSaveEvent;
import com.daniel.health.morrow.data.FoodCatalogSelection;
import com.daniel.health.morrow.data.FoodNutritionPreview;
import com.daniel.health.morrow.data.WeightScaleSeed;
import com.daniel.health.morrow.remote.*;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.CalendarSheet;
import com.daniel.health.morrow.ui.ConfirmSheet;
import com.daniel.health.morrow.ui.IconButton;
import com.daniel.health.morrow.ui.FoodNutritionCard;
import com.daniel.health.morrow.ui.CatalogSearchResults;
import com.daniel.health.morrow.ui.WeightScaleCard;
import com.daniel.health.morrow.ui.RecordFeedbackPresenter;
import com.google.gson.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.BooleanSupplier;
import retrofit2.Call;
import static com.daniel.health.morrow.data.Jsons.*;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** One record editor with explicit server-confirmed save/delete. State survives configuration changes. */
public final class RecordActivity extends AppCompatActivity implements PhotoMealFragment.Host {
    private Editor state;
    private HealthGateway api;
    private final Map<String,Field> fields = new LinkedHashMap<>();
    private Screen screen;
    private FoodNutritionCard foodNutritionCard;
    private CatalogSearchResults catalogResults;
    private TextView exerciseEstimateValue,exerciseEstimateDetail;
    private ActionButton exerciseRecordWeight;
    private FrameLayout photoContainer;
    private SegmentControl entryModes,mealControl;
    private ActionButton dateControl;
    private RecordFeedbackPresenter recordFeedback;
    private final ActivityResultLauncher<Intent> exerciseWeightEditor=registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),result->{
        if(state==null||!"EXERCISE".equals(state.kind))return;
        if(result.getResultCode()==RESULT_OK && state.resultSessionCurrent()
                && state.nestedWeightSessionValidity!=null && state.nestedWeightSessionValidity.getAsBoolean()){
            state.stopExercisePreview();
            Intent data=result.getData();boolean uncertain=data!=null&&data.getBooleanExtra("recordSaveUncertain",false);
            RecordSaveEvent event=uncertain?null:RecordSaveEvent.fromJson(data==null?null:data.getStringExtra(RecordSaveEvent.RESULT_EXTRA));
            state.nestedWeightResult(event,uncertain,state.nestedWeightSessionValidity);
            state.refreshExercisePreview();state.emit();
        }
        state.nestedWeightSessionValidity=null;
        // onResume refreshes the preview after either save or cancellation; typed time stays intact.
    });
    private final String[] meals={"BREAKFAST","LUNCH","DINNER","SNACK"};
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);api=HealthGateway.get(this);
        if(!api.hasSession()){startActivity(new Intent(this,AuthActivity.class));finish();return;}
        state=new ViewModelProvider(this).get(Editor.class);
        if(state.resultSessionValidity==null)state.resultSessionValidity=api.sessionValidity();
        if(!state.resultSessionCurrent()){leaveExpiredFoodEditor();return;}
        recordFeedback=new RecordFeedbackPresenter(this,api);
        if(!state.initialized){
            state.kind=getIntent().getStringExtra("type");if(!Arrays.asList("FOOD","EXERCISE","WEIGHT").contains(state.kind)){finish();return;}
            try{state.date=LocalDate.parse(getIntent().getStringExtra("date"));}catch(Exception e){state.date=LocalDate.now();}
            String initialMeal=getIntent().getStringExtra("mealType");
            if("FOOD".equals(state.kind)&&Arrays.asList(meals).contains(initialMeal))state.meal=initialMeal;
            String savedRecord=getIntent().getStringExtra("record");
            if(savedRecord!=null){JsonObject record=JsonParser.parseString(savedRecord).getAsJsonObject();state.id=id(record);state.meal=str(record,"mealType","BREAKFAST");
                if(state.kind.equals("WEIGHT"))state.weightOriginal=record.deepCopy();
                if(state.kind.equals("FOOD"))state.foodOriginal=record.deepCopy();
                state.values.put("name",str(record,state.kind.equals("FOOD")?"foodName":"exerciseName"));
                for(String k:new String[]{"amount","weight","duration","carbohydrate","protein","fat"})state.values.put(k,str(record,k));
                state.values.put("calories",str(record,state.kind.equals("FOOD")?"calories":"caloriesBurned"));
                String key=state.kind.equals("FOOD")?"foodMasterId":"exerciseMasterId";
                if(num(record,key)>0){
                    if(state.kind.equals("FOOD"))state.catalog=FoodCatalogSelection.fromRecord(record);
                    else {state.catalog=new JsonObject();state.catalog.addProperty("id",num(record,key));state.catalog.addProperty("name",state.values.get("name"));state.catalog.addProperty("baseUnit",str(record,"amountUnit","g"));}
                }
                else state.manual=true;
            }
            state.initialized=true;
        }
        if(state.kind.equals("FOOD")){
            if(state.foodSessionValidity==null)state.foodSessionValidity=api.sessionValidity();
            if(!state.foodSessionValidity.getAsBoolean()){leaveExpiredFoodEditor();return;}
            if(!state.suggestionChecked){
                state.suggestionChecked=true;
                long suggestedId=getIntent().getLongExtra("suggestedFoodMasterId",0);
                double suggestedAmount=getIntent().getDoubleExtra("suggestedAmount",Double.NaN);
                if(state.id==0 && suggestedId>0 && Double.isFinite(suggestedAmount) && suggestedAmount>0 && suggestedAmount<=2000)
                    state.loadSuggestedFood(api,suggestedId,suggestedAmount,getIntent().getStringExtra("suggestedUnit"));
            }
        }
        if(state.kind.equals("WEIGHT"))state.startWeight(api,false);
        if(state.kind.equals("EXERCISE")){
            state.initializeExercisePreview(api);
            state.exercisePreview.observe(this,ignored->updateExercisePreviewCard());
        }
        if(!state.kind.equals("WEIGHT")){
            state.initializeCatalogSearch(api);
            state.catalogSearchChanged.observe(this,ignored->updateCatalogResults());
        }
        state.changed.observe(this,ignored->{
            if(state.done){
                if(!state.resultSessionCurrent()){setResult(RESULT_CANCELED);leaveExpiredFoodEditor();return;}
                setResult(RESULT_OK,state.resultIntent());finish();return;
            }
            if(state.unauthorized){startActivity(new Intent(this,AuthActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));finish();return;}
            render();
        });
        getOnBackPressedDispatcher().addCallback(this,new androidx.activity.OnBackPressedCallback(true){public void handleOnBackPressed(){back();}});
        // The stable container must exist before restored fragments create their views at STARTED.
        render();
    }
    @Override protected void onResume(){
        super.onResume();
        if(state==null)return;
        state.catalogSearchActive=true;state.resumeCatalogSearch();
        if("EXERCISE".equals(state.kind)){state.exercisePreviewActive=true;state.refreshExercisePreview();return;}
        if(!"FOOD".equals(state.kind))return;
        if(state.foodSessionValidity!=null&&!state.foodSessionValidity.getAsBoolean()){leaveExpiredFoodEditor();return;}
        syncPhotoPanel();
        // Read the latest same-session profile without making a request on every keystroke.
        updateFoodPreview();
    }
    @Override protected void onStop(){
        if(recordFeedback!=null)recordFeedback.onStop();
        if(state!=null){state.clearNestedWeightFeedback();state.exercisePreviewActive=false;state.stopExercisePreview();state.catalogSearchActive=false;state.stopCatalogSearch();}
        super.onStop();
    }
    private void leaveExpiredFoodEditor(){
        startActivity(new Intent(this,AuthActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));finish();
    }
    private void render(){
        int y=screen==null?0:screen.scroll.getScrollY();screen=DesignUi.screen(this);fields.clear();foodNutritionCard=null;catalogResults=null;exerciseEstimateValue=null;exerciseEstimateDetail=null;exerciseRecordWeight=null;entryModes=null;mealControl=null;dateControl=null;LinearLayout page=screen.content;
        LinearLayout header=row(this);IconButton backButton=new IconButton(this,"back","기록 화면 나가기",this::back);backButton.setTag("record-back");header.addView(backButton,new LinearLayout.LayoutParams(dp(this,48),dp(this,48)));page.addView(header);
        String title=state.kind.equals("FOOD")?"식사":state.kind.equals("EXERCISE")?"활동":"체중";
        add(page,text(this,title+(state.id>0?" 수정":state.kind.equals("WEIGHT")?" 기록":" 남기기"),26,INK,true),18);
        add(page,text(this,state.kind.equals("WEIGHT")?"측정한 체중을 눈금에 맞춰주세요.":"저장 완료 후 내 기록에 반영됩니다.",14,MUTED,false),12);
        if(!state.error.isEmpty()&&!state.photoMode)add(page,text(this,state.error,14,BLUE,false),16);
        dateControl=button(this,state.date.toString()+" · 날짜 변경",false,()->{
            if(inputLocked())return;
            CalendarSheet.show(this,state.date,selected->{
                if(inputLocked()||selected.equals(state.date))return;
                state.date=selected;state.dirty=true;if(state.kind.equals("WEIGHT"))state.startWeight(api,true);else {state.refreshExercisePreview();render();}
            });
        });dateControl.setTag("record-date");dateControl.setEnabled(!inputLocked());add(page,dateControl,18);
        if(state.kind.equals("FOOD")){
            add(page,text(this,"식사 시간",13,INK,true),16);
            mealControl=segmented(this,new String[]{"아침","점심","저녁","간식"},Math.max(0,Arrays.asList(meals).indexOf(state.meal)),position->{
                if(inputLocked()){mealControl.setSelectedIndex(Math.max(0,Arrays.asList(meals).indexOf(state.meal)));return;}
                state.meal=meals[position];state.dirty=true;syncPhotoPanel();
            });mealControl.setTag("record-meal");mealControl.setContentDescription("식사 시간");mealControl.setEnabled(!inputLocked());add(page,mealControl,8);
        }
        if(!state.kind.equals("WEIGHT")){
            boolean unified=hasUnifiedMealModes();
            entryModes=segmented(this,unified?new String[]{"검색","사진","직접 입력"}:new String[]{"검색해서 입력","직접 입력"},entryModeIndex(),selected->changeEntryMode(selected));
            entryModes.setTag("record-entry-mode");entryModes.setContentDescription("기록 입력 방식");entryModes.setEnabled(!inputLocked());add(page,entryModes,16);
            if(unified){
                attachPhotoPanel(page);
                if(state.photoMode){screen.scroll.post(()->screen.scroll.scrollTo(0,y));return;}
            }
            if(!state.manual){
                input(page,"query",state.kind.equals("FOOD")?"음식 검색":"운동 검색","검색어",false);
                catalogResults=new CatalogSearchResults(this,"record-search","FOOD".equals(state.kind),this::chooseCatalog,state::retryCatalogSearch);
                add(page,catalogResults,8);updateCatalogResults();
                if(state.catalog!=null){
                    add(page,text(this,str(state.catalog,"name"),21,BLUE,true),16);
                    if(state.kind.equals("FOOD")){
                        String details=state.catalog.has("baseAmount")
                                ?FoodCatalogSelection.basis(state.catalog)+"\n"+FoodCatalogSelection.nutrients(state.catalog)
                                :"기존 기록의 단위와 영양 기준을 유지해요. 양을 바꾸면 기록된 영양정보를 비례 계산합니다.";
                        add(page,text(this,details,13,MUTED,false),10);
                    }
                }
            }else input(page,"name",state.kind.equals("FOOD")?"음식 이름":"활동 이름","이름",false);
        }
        // Search results alone are not a selection. Reveal the entry details only after
        // an explicit catalog choice; later query edits must not hide an existing draft.
        if(!state.kind.equals("WEIGHT")&&!state.manual&&state.catalog==null){
            screen.scroll.post(()->screen.scroll.scrollTo(0,y));return;
        }
        if(state.kind.equals("WEIGHT")){
            weightInput(page);
        }else if(state.kind.equals("FOOD")){
            String unit=!state.manual&&state.catalog!=null?FoodCatalogSelection.unit(state.catalog):"g";
            // Above the quantity field so the comparison remains visible when its keyboard opens.
            if(!state.manual&&state.catalog!=null)addFoodPreview(page);
            input(page,"amount","섭취량 ("+unit+")","예: 100",true);
            if(!state.foodSelectionNotice.isEmpty())add(page,text(this,state.foodSelectionNotice,13,BLUE,false),10);
            if(state.manual){
                add(page,text(this,"아래 영양정보는 100g 기준이 아니라 실제 먹은 양 전체의 값으로 입력해주세요. 모르는 값을 0으로 대신 입력하지 마세요.",13,MUTED,false),18);
                input(page,"calories","섭취 칼로리 (kcal)","정수",true);
                input(page,"carbohydrate","탄수화물 (g)","섭취량 전체",true);input(page,"protein","단백질 (g)","섭취량 전체",true);input(page,"fat","지방 (g)","섭취량 전체",true);
                addFoodPreview(page);
            }
        }else{
            input(page,"duration","활동 시간 (분)","1~1440",true);
            if(state.manual)input(page,"calories","소모 칼로리 (kcal)","정수",true);
            else addExercisePreview(page);
        }
        ActionButton save=button(this,state.busy?"서버 처리 중…":state.kind.equals("WEIGHT")&&!state.weightConfirmed?"체중 확인하고 저장":"기록 저장",true,this::save);save.setEnabled(!state.busy&&(!state.kind.equals("WEIGHT")||!state.loadingWeight));save.setTag("record-save");add(page,save,24);
        if(state.id>0){ActionButton delete=button(this,"기록 삭제",false,()->ConfirmSheet.show(this,"이 기록을 삭제할까요?","서버에서 삭제되며 되돌릴 수 없습니다.","삭제","취소",true,this::remove));delete.setEnabled(!state.busy);add(page,delete,6);}
        if(state.busy)add(page,text(this,"중복 저장을 방지하기 위해 결과를 기다리고 있어요.",12,MUTED,false),12);
        screen.scroll.post(()->screen.scroll.scrollTo(0,y));
    }
    private boolean hasUnifiedMealModes(){return state!=null&&"FOOD".equals(state.kind)&&state.id==0;}
    private int entryModeIndex(){return hasUnifiedMealModes()?(state.photoMode?1:state.manual?2:0):(state.manual?1:0);}
    private PhotoMealFragment photoPanel(){return (PhotoMealFragment)getSupportFragmentManager().findFragmentByTag(PhotoMealFragment.TAG);}
    private boolean inputLocked(){
        PhotoMealFragment photo=photoPanel();return state==null||state.busy||(photo!=null&&photo.isInteractionLocked());
    }
    private void changeEntryMode(int selected){
        if(inputLocked()){if(entryModes!=null)entryModes.setSelectedIndex(entryModeIndex());return;}
        if("FOOD".equals(state.kind)&&state.foodSessionValidity!=null&&!state.foodSessionValidity.getAsBoolean()){leaveExpiredFoodEditor();return;}
        View focus=getCurrentFocus();if(focus!=null){InputMethodManager keyboard=(InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);if(keyboard!=null)keyboard.hideSoftInputFromWindow(focus.getWindowToken(),0);focus.clearFocus();}
        cancelSearch();
        boolean photo=hasUnifiedMealModes()&&selected==1;
        state.photoMode=photo;
        if(!photo)state.changeMode(hasUnifiedMealModes()?selected==2:selected==1);
        state.refreshExercisePreview();
        if(!photo&&!state.manual){state.catalogResultsHidden=false;state.resumeCatalogSearch();}
        render();
    }
    private void attachPhotoPanel(LinearLayout page){
        if(photoContainer==null){photoContainer=new FrameLayout(this);photoContainer.setId(R.id.photo_meal_container);photoContainer.setTag("record-photo-panel");}
        ViewGroup parent=(ViewGroup)photoContainer.getParent();if(parent!=null)parent.removeView(photoContainer);
        photoContainer.setVisibility(state.photoMode?View.VISIBLE:View.GONE);add(page,photoContainer,16);
        PhotoMealFragment photo=photoPanel();
        if(state.photoMode&&photo==null&&!getSupportFragmentManager().isStateSaved()){
            photo=PhotoMealFragment.newInstance(state.date,state.meal,true);
            getSupportFragmentManager().beginTransaction().add(R.id.photo_meal_container,photo,PhotoMealFragment.TAG).commitNow();
        }
        syncPhotoPanel();
    }
    private void syncPhotoPanel(){
        PhotoMealFragment photo=photoPanel();if(photo!=null){photo.setInputActive(state.photoMode);photo.setRecordContext(state.date,state.meal);}
        updatePhotoControls();
    }
    private void updatePhotoControls(){
        boolean enabled=!inputLocked();if(entryModes!=null)entryModes.setEnabled(enabled);if(dateControl!=null)dateControl.setEnabled(enabled);if(mealControl!=null)mealControl.setEnabled(enabled);
    }
    @Override public void onPhotoStateChanged(){updatePhotoControls();}
    @Override public void onPhotoSaveFeedback(JsonObject feedback){
        if(state!=null && state.resultSessionCurrent())state.photoRecordFeedback=feedback==null?null:feedback.deepCopy();
    }
    @Override public void onPhotoFinished(boolean saved,boolean uncertain,LocalDate date){
        if(state==null || !state.resultSessionCurrent()){setResult(RESULT_CANCELED);finish();return;}
        if(saved||uncertain){
            Intent result;
            if(uncertain){result=new Intent().putExtra("photoSaveUncertain",true).putExtra("photoRecordDate",date.toString());}
            else {state.photoSaved(date);result=state.resultIntent();}
            setResult(RESULT_OK,result);
        }
        else setResult(RESULT_CANCELED);
        finish();
    }
    private void addFoodPreview(LinearLayout page){
        foodNutritionCard=new FoodNutritionCard(this);foodNutritionCard.setTag("food-nutrition-preview");add(page,foodNutritionCard,20);updateFoodPreview();
    }
    private void updateFoodPreview(){
        if(foodNutritionCard==null||state==null||!"FOOD".equals(state.kind))return;
        boolean sameSession=state.foodSessionValidity!=null&&state.foodSessionValidity.getAsBoolean();
        JsonObject member=sameSession?api.currentMember():null;
        // A replacement between the profile read and scope check must not mix accounts.
        if(member!=null&&!state.foodSessionValidity.getAsBoolean())member=null;
        foodNutritionCard.update(state.foodPreview(member));
    }
    private void addExercisePreview(LinearLayout page){
        LinearLayout card=column(this);card.setTag("exercise-calorie-preview");
        card.setPadding(dp(this,16),dp(this,16),dp(this,16),dp(this,16));card.setBackground(round(this,WHITE,18,LINE));
        add(card,text(this,"예상 소모 칼로리",13,INK,true),0);
        exerciseEstimateValue=text(this,"— kcal",26,BLUE,true);exerciseEstimateValue.setTag("exercise-calorie-value");add(card,exerciseEstimateValue,8);
        exerciseEstimateDetail=text(this,"활동 시간을 입력해주세요.",12,MUTED,false);exerciseEstimateDetail.setTag("exercise-calorie-detail");add(card,exerciseEstimateDetail,8);
        exerciseRecordWeight=button(this,"체중 기록하기",false,()->{
            if(state.busy||!state.resultSessionCurrent())return;
            state.nestedWeightSessionValidity=api.sessionValidity();
            exerciseWeightEditor.launch(new Intent(this,RecordActivity.class).putExtra("type","WEIGHT").putExtra("date",state.date.toString()));
        });exerciseRecordWeight.setTag("exercise-record-weight");add(card,exerciseRecordWeight,12);
        androidx.core.view.ViewCompat.setAccessibilityLiveRegion(exerciseEstimateValue,androidx.core.view.ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(page,card,14);updateExercisePreviewCard();
    }
    private void updateExercisePreviewCard(){
        if(exerciseEstimateValue==null||state==null)return;
        ExerciseCaloriePreview.Snapshot preview=state.exercisePreview.getValue();
        exerciseEstimateValue.setText(preview!=null&&preview.status==ExerciseCaloriePreview.Status.READY?preview.calories+" kcal":"— kcal");
        exerciseEstimateDetail.setText(preview==null?"활동 시간을 입력해주세요.":preview.description());
        exerciseRecordWeight.setVisibility((preview!=null&&preview.weightRequired||state.exerciseSaveWeightRequired)?View.VISIBLE:View.GONE);
        exerciseRecordWeight.setEnabled(!state.busy);
        RecordSaveEvent saved=state.takeNestedWeightFeedback();
        if(saved!=null&&recordFeedback!=null)recordFeedback.show(saved);
    }
    private void weightInput(LinearLayout page){
        BigDecimal selected=state.selectedWeight();
        WeightScaleCard card=new WeightScaleCard(this,selected,value->{
            state.values.put("weight",value.toPlainString());state.weightTouched=true;state.weightConfirmed=true;state.dirty=true;
            state.fieldErrors.remove("weight");
            // Keep the ruler, focus and scroll position stable during adjustment.
            View save=screen.root.findViewWithTag("record-save");if(save!=null){save.setEnabled(!state.busy&&!state.loadingWeight);if(save instanceof ActionButton)((ActionButton)save).setText("기록 저장");}
        });
        BigDecimal previous=WeightScaleSeed.validWeight(state.weightPrevious,"weight");
        LocalDate previousDate=WeightScaleSeed.date(state.weightPrevious);
        if(previousDate==null||!previousDate.isBefore(state.date))previous=null;
        String reference;
        if(state.loadingWeight)reference="이전 체중을 확인하고 있어요…";
        else if(previous!=null)reference="이전 기록 · "+weightDate(WeightScaleSeed.date(state.weightPrevious))+" · "+WeightScaleSeed.display(previous)+" kg";
        else if(state.weightSeed!=null&&state.weightSeed.source==WeightScaleSeed.Source.ORIGINAL_RECORD)reference="기존 기록 · "+WeightScaleSeed.display(state.weightSeed.weight)+" kg";
        else if(state.weightSeed!=null&&state.weightSeed.source==WeightScaleSeed.Source.SELECTED_DAY)reference="이 날짜의 기록 · "+WeightScaleSeed.display(state.weightSeed.weight)+" kg";
        else if(state.weightSeed!=null&&state.weightSeed.source==WeightScaleSeed.Source.CACHED_CURRENT)reference="마지막으로 확인한 체중에서 시작합니다";
        else reference="첫 기록 · 눈금에서 체중을 선택해주세요";
        card.setReference(reference,previous);card.setLoading(state.loadingWeight);card.setEnabled(!state.busy&&!state.loadingWeight);add(page,card,20);
        if(!state.weightLoadError.isEmpty()){
            add(page,text(this,state.weightLoadError,12,MUTED,false),12);
            ActionButton retry=button(this,"이전 체중 다시 확인",false,()->state.startWeight(api,true));retry.setEnabled(!state.busy&&!state.loadingWeight);add(page,retry,4);
        }
        if(!state.weightConfirmed&&!state.loadingWeight)add(page,text(this,"70.0 kg은 시작 눈금이며 기록된 체중이 아닙니다. 실제 체중으로 조절하거나 저장 전에 확인해주세요.",12,MUTED,false),12);
        if(state.fieldErrors.containsKey("weight"))add(page,text(this,state.fieldErrors.get("weight"),13,BLUE,false),10);
        add(page,text(this,"같은 날짜의 체중은 새 값으로 갱신됩니다.",12,MUTED,false),14);
    }
    private static String weightDate(LocalDate value){return value==null?"":value.format(DateTimeFormatter.ofPattern("M월 d일",Locale.KOREAN));}
    private void input(LinearLayout page,String key,String label,String placeholder,boolean numeric){
        Field field=field(this,label,placeholder,numeric?InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL:InputType.TYPE_CLASS_TEXT);
        field.input.setContentDescription(label);field.input.setTag("record-input-"+key);field.input.setText(state.values.getOrDefault(key,""));field.input.setEnabled(!state.busy);field.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(key.equals("name")?150:100)});
        field.input.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){state.values.put(key,s.toString());state.dirty=true;if(key.equals("query"))state.updateCatalogSearch(s.toString());if(key.equals("duration")){state.fieldErrors.remove(key);field.error(null);state.refreshExercisePreview();}if("FOOD".equals(state.kind)&&Arrays.asList("amount","calories","carbohydrate","protein","fat").contains(key))updateFoodPreview();}public void afterTextChanged(Editable e){}});
        if(state.fieldErrors.containsKey(key))field.error(state.fieldErrors.get(key));fields.put(key,field);add(page,field.layout,14);
    }
    private JsonObject payload(){
        state.fieldErrors.clear();
        return state.recordPayload();
    }
    private void invalid(RecordPayloads.Invalid e){state.error=e.getMessage();state.fieldErrors.put(e.field,e.getMessage());render();Field f=fields.get(e.field);if(f!=null){f.input.requestFocus();screen.scroll.post(()->screen.scroll.smoothScrollTo(0,f.layout.getTop()));}}
    private void save(){
        if(inputLocked()||state.photoMode)return;
        if(!state.resultSessionCurrent()){leaveExpiredFoodEditor();return;}
        if("FOOD".equals(state.kind)&&state.foodSessionValidity!=null&&!state.foodSessionValidity.getAsBoolean()){leaveExpiredFoodEditor();return;}
        if(state.kind.equals("WEIGHT")&&state.loadingWeight)return;
        if(state.kind.equals("WEIGHT")&&!state.weightConfirmed){
            ConfirmSheet.show(this,WeightScaleSeed.display(state.selectedWeight())+" kg을 기록할까요?","이전 기록이 없어 시작 눈금을 표시했습니다. 실제로 측정한 체중인지 확인해주세요.","이 체중으로 저장","다시 조절",false,()->{state.weightConfirmed=true;save();});return;
        }
        JsonObject body;try{body=payload();}catch(RecordPayloads.Invalid e){invalid(e);return;}
        cancelSearch();state.stopExercisePreview();state.exerciseSaveWeightRequired=false;state.busy=true;state.error="";state.emit();
        HealthGateway.Callback<JsonObject> callback=state.saveCallback();
        boolean catalog=!state.manual&&state.catalog!=null;
        if(catalog&&state.kind.equals("FOOD"))state.call=state.id>0?api.updateFoodFromMaster(state.id,body,callback):api.createFoodFromMaster(body,callback);
        else if(catalog&&state.kind.equals("EXERCISE"))state.call=state.id>0?api.updateExerciseFromMaster(state.id,body,callback):api.createExerciseFromMaster(body,callback);
        else state.call=state.id>0?api.updateRecord(HealthGateway.RecordType.valueOf(state.kind),state.id,body,callback):api.createRecord(HealthGateway.RecordType.valueOf(state.kind),body,callback);
    }
    private void remove(){if(inputLocked()||state.photoMode||!state.resultSessionCurrent())return;cancelSearch();state.stopExercisePreview();state.busy=true;state.error="";state.emit();state.call=api.deleteRecord(HealthGateway.RecordType.valueOf(state.kind),state.id,state.deleteCallback());}
    private void cancelSearch(){state.stopCatalogSearch();state.catalogResultsHidden=true;}
    private void updateCatalogResults(){
        if(catalogResults==null||state.catalogSearch==null)return;
        catalogResults.setVisibility(state.catalogResultsHidden?View.GONE:View.VISIBLE);
        catalogResults.update(state.catalogSearch.snapshot(),!inputLocked()&&!state.manual&&!state.photoMode&&state.catalogSearchActive);
    }
    private void chooseCatalog(JsonObject chosen){
        if(inputLocked()||state.manual||state.photoMode||!state.catalogSearchActive||state.catalogSessionValidity==null||!state.catalogSessionValidity.getAsBoolean())return;
        if(state.kind.equals("FOOD")&&chosen.has("nutritionComplete")&&!bool(chosen,"nutritionComplete"))return;
        if(state.kind.equals("FOOD")){
            if(state.foodSelection(chosen).confirmationRequired){
                cancelSearch();ConfirmSheet.show(this,"현재 음식 기준으로 변경할까요?",FoodCatalogSelection.confirmation(state.foodOriginal,chosen),"현재 기준 선택","기존 기준 유지",false,()->{
                    if(state.busy||!state.catalogSessionValidity.getAsBoolean())return;state.chooseFood(chosen);
                });updateCatalogResults();return;
            }
            cancelSearch();state.chooseFood(chosen);return;
        }
        cancelSearch();state.catalog=chosen.deepCopy();state.values.put("name",str(chosen,"name"));state.dirty=true;state.refreshExercisePreview();state.emit();
    }
    private void back(){
        if(state.loadingSuggestedFood){if(state.call!=null)state.call.cancel();finish();return;}
        if(state.busy){Toast.makeText(this,"서버 처리 결과를 기다려주세요.",Toast.LENGTH_SHORT).show();return;}
        PhotoMealFragment photo=photoPanel();
        if(photo!=null&&(photo.isWriteUncertain()||photo.isInteractionLocked())){photo.requestClose();return;}
        if(state.dirty||(photo!=null&&photo.hasUnsavedDraft()))ConfirmSheet.show(this,"입력을 그만둘까요?","저장하지 않은 입력은 사라집니다.","나가기","계속 입력",false,this::finish);else finish();
    }
    public static final class Editor extends ViewModel {
        final MutableLiveData<Integer> changed=new MutableLiveData<>(0);
        boolean initialized,manual,photoMode,busy,done,unauthorized,dirty;
        String kind,meal="BREAKFAST",error="",foodSelectionNotice="";LocalDate date;long id;
        RecordSaveEvent saveEvent;JsonObject photoRecordFeedback;
        boolean saveResponseUncertain;LocalDate saveResponseDate;
        BooleanSupplier resultSessionValidity,nestedWeightSessionValidity;
        RecordSaveEvent pendingWeightFeedback;BooleanSupplier pendingWeightFeedbackSession;
        long exercisePreviewSuccesses,pendingWeightPreviewSuccesses;
        final Map<String,String> values=new LinkedHashMap<>(),fieldErrors=new LinkedHashMap<>();JsonObject catalog;Call<?> call;
        CatalogSearch catalogSearch;BooleanSupplier catalogSessionValidity;
        boolean catalogSearchActive,catalogResultsHidden;
        final MutableLiveData<Integer> catalogSearchChanged=new MutableLiveData<>(0);
        JsonObject foodOriginal;boolean foodCatalogReselected,suggestionChecked,loadingSuggestedFood;
        BooleanSupplier foodSessionValidity;
        final MutableLiveData<ExerciseCaloriePreview.Snapshot> exercisePreview=new MutableLiveData<>();
        ExerciseCaloriePreview exercisePreviewController;
        boolean exerciseSaveWeightRequired,exercisePreviewActive;
        JsonObject weightOriginal,weightDay,weightPrevious,weightCachedMember;
        WeightScaleSeed.Seed weightSeed;
        boolean loadingWeight,weightLoaded,weightTouched,weightConfirmed;
        String weightLoadError="";LocalDate weightReadDate;int weightReadEpoch,weightReadsRemaining;
        final List<Call<?>> weightReads=new ArrayList<>();
        void initializeCatalogSearch(HealthGateway gateway){
            if(catalogSearch!=null)return;
            catalogSessionValidity=gateway.sessionValidity();Handler handler=new Handler(Looper.getMainLooper());
            catalogSearch=new CatalogSearch((action,delay)->{handler.postDelayed(action,delay);return ()->handler.removeCallbacks(action);},
                    (query,callback)->{Call<?> issued="FOOD".equals(kind)?gateway.searchFoods(query,callback):gateway.searchExercises(query,callback);return issued::cancel;},
                    catalogSessionValidity,snapshot->{catalogSearchChanged.setValue(catalogSearchChanged.getValue()+1);if(snapshot.unauthorized){unauthorized=true;emit();}});
        }
        void updateCatalogSearch(String query){
            if(catalogSearch==null||!catalogSearchActive||busy||manual||photoMode||done)return;
            catalogResultsHidden=false;catalogSearch.update(query);
        }
        void resumeCatalogSearch(){
            if(catalogSearch==null||!catalogSearchActive||busy||manual||photoMode||done||catalogResultsHidden)return;
            CatalogSearch.Snapshot current=catalogSearch.snapshot();String query=values.getOrDefault("query","").trim();
            if(catalogSessionValidity.getAsBoolean()&&query.equals(current.query)
                    &&current.status!=CatalogSearch.Status.LOADING){
                catalogSearchChanged.setValue(catalogSearchChanged.getValue()+1);return;
            }
            catalogSearch.update(query);
        }
        void retryCatalogSearch(){if(catalogSearch!=null&&catalogSearchActive&&!manual&&!photoMode&&!busy&&!done)catalogSearch.retry();}
        void stopCatalogSearch(){if(catalogSearch!=null)catalogSearch.stop();}
        void changeMode(boolean manualMode){
            if(manual==manualMode)return;
            stopExercisePreview();
            if("FOOD".equals(kind)){
                values.put("amount","");
                if(manualMode){for(String nutrient:new String[]{"calories","carbohydrate","protein","fat"})values.put(nutrient,"");}
                foodSelectionNotice=manualMode?"입력 방식을 바꿨어요. 섭취량과 먹은 양 전체의 영양정보를 다시 입력해주세요.":"입력 방식을 바꿨어요. 선택한 음식의 단위로 섭취량을 다시 입력해주세요.";
                fieldErrors.clear();
            }
            manual=manualMode;dirty=true;
        }
        FoodCatalogSelection.Selection foodSelection(JsonObject chosen){
            boolean snapshot=foodOriginal!=null&&num(foodOriginal,"foodMasterId")>0&&!foodCatalogReselected;
            return FoodCatalogSelection.selection(catalog,chosen,values.getOrDefault("amount",""),snapshot);
        }
        void chooseFood(JsonObject chosen){
            FoodCatalogSelection.Selection selection=foodSelection(chosen);
            catalog=chosen.deepCopy();values.put("name",str(chosen,"name"));values.put("amount",selection.amount);
            foodSelectionNotice=selection.notice;foodCatalogReselected=id>0;dirty=true;error="";fieldErrors.remove("amount");emit();
        }
        void loadSuggestedFood(HealthGateway gateway,long suggestedId,double suggestedAmount,String suggestedUnit){
            busy=true;loadingSuggestedFood=true;error="추천한 음식 정보를 확인하고 있어요.";
            call=gateway.foodMaster(suggestedId,new HealthGateway.Callback<JsonObject>(){
                public void onSuccess(JsonObject chosen){
                    busy=false;loadingSuggestedFood=false;
                    if(id(chosen)!=suggestedId || !chosen.has("baseAmount") || num(chosen,"baseAmount")<=0
                            || !bool(chosen,"nutritionComplete")){
                        error="이 음식의 최신 정보를 확인할 수 없어요. 검색에서 다시 선택해주세요.";emit();return;
                    }
                    catalog=chosen.deepCopy();manual=false;values.put("name",str(chosen,"name"));
                    boolean sameUnit=FoodCatalogSelection.unit(chosen).equals(suggestedUnit);
                    values.put("amount",sameUnit?BigDecimal.valueOf(suggestedAmount).stripTrailingZeros().toPlainString()
                            :FoodCatalogSelection.selection(null,chosen,"",false).amount);
                    foodSelectionNotice=sameUnit?"추천한 분량입니다. 실제 먹은 양과 식사 시간을 확인한 뒤 저장해주세요."
                            :"음식의 단위가 바뀌어 최신 기본 분량을 표시했어요. 실제 먹은 양을 확인해주세요.";
                    error="";dirty=false;emit();
                }
                public void onError(ApiError e){busy=false;loadingSuggestedFood=false;error=e.message;unauthorized=e.isUnauthorized();emit();}
            });
        }
        FoodNutritionPreview.Preview foodPreview(JsonObject member){
            boolean snapshot=!manual&&foodOriginal!=null&&num(foodOriginal,"foodMasterId")>0&&!foodCatalogReselected;
            return FoodNutritionPreview.calculate(manual,catalog,foodOriginal,snapshot,values,member);
        }
        JsonObject recordPayload(){
            if(photoMode)throw new RecordPayloads.Invalid("mode","사진에서 확인한 음식은 사진 기록 저장을 이용해주세요.");
            if(!kind.equals("WEIGHT")&&!manual&&catalog==null)throw new RecordPayloads.Invalid("query","검색 결과에서 항목을 먼저 선택해주세요.");
            JsonObject body=RecordPayloads.build(kind,date,meal,manual||catalog==null?null:id(catalog),values);
            if(kind.equals("FOOD")&&!manual&&catalog!=null&&id>0&&foodCatalogReselected)body.addProperty("useCurrentMaster",true);
            return body;
        }
        void initializeExercisePreview(HealthGateway gateway){
            if(exercisePreviewController!=null)return;
            Handler handler=new Handler(Looper.getMainLooper());
            exercisePreviewController=new ExerciseCaloriePreview((action,delay)->{
                handler.postDelayed(action,delay);return ()->handler.removeCallbacks(action);
            },(body,callback)->{
                Call<?> request=gateway.estimateExercise(body,callback);return request::cancel;
            },gateway.sessionValidity(),preview->{
                if(preview.status==ExerciseCaloriePreview.Status.READY)exercisePreviewSuccesses++;
                else if(preview.status!=ExerciseCaloriePreview.Status.LOADING)clearNestedWeightFeedback();
                boolean resolvedWeight=preview.status==ExerciseCaloriePreview.Status.READY&&exerciseSaveWeightRequired;
                if(resolvedWeight){exerciseSaveWeightRequired=false;error="";}
                exercisePreview.setValue(preview);
                if(resolvedWeight)emit();
                if(preview.unauthorized){unauthorized=true;emit();}
            });
        }
        void refreshExercisePreview(){
            if(exercisePreviewController==null||!exercisePreviewActive||busy||done)return;
            exercisePreviewController.update(manual,catalog==null?null:id(catalog),date,values.get("duration"));
        }
        void stopExercisePreview(){if(exercisePreviewController!=null)exercisePreviewController.stop();}
        BigDecimal selectedWeight(){
            JsonObject entered=new JsonObject();entered.addProperty("weight",values.get("weight"));
            BigDecimal weight=WeightScaleSeed.validWeight(entered,"weight");return weight==null?new BigDecimal("70.0"):weight;
        }
        void startWeight(HealthGateway gateway,boolean force){
            if(!force&&(loadingWeight||weightLoaded)&&date.equals(weightReadDate))return;
            int epoch=++weightReadEpoch;for(Call<?> read:weightReads)read.cancel();weightReads.clear();
            weightReadDate=date;loadingWeight=true;weightLoaded=false;weightDay=null;weightPrevious=null;weightLoadError="";
            weightCachedMember=gateway.currentMember();
            weightReadsRemaining=weightOriginal==null?2:1;
            weightSeed=WeightScaleSeed.resolve(date,weightOriginal,null,null,null,LocalDate.now());
            if(!weightTouched&&weightSeed.confirmed){values.put("weight",weightSeed.weight.toPlainString());weightConfirmed=true;}
            emit();
            LocalDate selectedDate=date;
            if(weightOriginal==null)weightReads.add(gateway.daily(selectedDate,new HealthGateway.Callback<JsonObject>(){
                public void onSuccess(JsonObject value){if(epoch!=weightReadEpoch)return;weightDay=object(value,"weight");weightReadFinished(epoch);}
                public void onError(ApiError error){weightReadFailed(epoch,error,false);}
            }));
            weightReads.add(gateway.latestWeight(selectedDate,new HealthGateway.Callback<JsonObject>(){
                public void onSuccess(JsonObject value){if(epoch!=weightReadEpoch)return;weightPrevious=value;weightReadFinished(epoch);}
                public void onError(ApiError error){weightReadFailed(epoch,error,true);}
            }));
        }
        void weightReadFailed(int epoch,ApiError error,boolean previous){
            if(epoch!=weightReadEpoch)return;
            if(error.isUnauthorized())unauthorized=true;
            if(!(previous&&error.status==404))weightLoadError="이전 체중을 모두 확인하지 못했어요. 선택한 값은 유지됩니다.";
            weightReadFinished(epoch);
        }
        void weightReadFinished(int epoch){
            if(epoch!=weightReadEpoch||!loadingWeight||weightReadsRemaining<=0||--weightReadsRemaining>0)return;
            loadingWeight=false;weightLoaded=true;weightReads.clear();
            weightSeed=WeightScaleSeed.resolve(date,weightOriginal,weightDay,weightPrevious,weightCachedMember,LocalDate.now());
            if(!weightTouched){values.put("weight",weightSeed.weight.toPlainString());weightConfirmed=weightSeed.confirmed;}
            emit();
        }
        void emit(){changed.setValue(changed.getValue()+1);}
        boolean resultSessionCurrent(){return resultSessionValidity==null||resultSessionValidity.getAsBoolean();}
        void nestedWeightResult(RecordSaveEvent event,boolean uncertain,BooleanSupplier session){
            if(!uncertain&&event!=null&&"WEIGHT".equals(event.recordType)&&resultSessionCurrent()
                    &&session!=null&&session.getAsBoolean()){
                error="";exerciseSaveWeightRequired=false;queueNestedWeightFeedback(event,session);
            }else clearNestedWeightFeedback();
        }
        void queueNestedWeightFeedback(RecordSaveEvent event,BooleanSupplier session){
            pendingWeightFeedback=event;pendingWeightFeedbackSession=session;pendingWeightPreviewSuccesses=exercisePreviewSuccesses;
        }
        void clearNestedWeightFeedback(){pendingWeightFeedback=null;pendingWeightFeedbackSession=null;}
        RecordSaveEvent takeNestedWeightFeedback(){
            if(pendingWeightFeedback==null)return null;
            if(!resultSessionCurrent()||pendingWeightFeedbackSession==null||!pendingWeightFeedbackSession.getAsBoolean()){
                clearNestedWeightFeedback();return null;
            }
            if(exercisePreviewSuccesses<=pendingWeightPreviewSuccesses)return null;
            RecordSaveEvent event=pendingWeightFeedback;clearNestedWeightFeedback();return event;
        }
        Intent resultIntent(){
            if(saveResponseUncertain)return new Intent().putExtra("recordSaveUncertain",true)
                    .putExtra("recordDate",saveResponseDate==null?null:saveResponseDate.toString());
            return saveEvent==null?null:new Intent().putExtra(RecordSaveEvent.RESULT_EXTRA,saveEvent.toJson());
        }
        void photoSaved(LocalDate savedDate){
            if(saveEvent==null)saveEvent=RecordSaveEvent.confirmed("FOOD","CREATED",savedDate,photoRecordFeedback);
        }
        HealthGateway.Callback<JsonObject> saveCallback(){
            final LocalDate savedDate=date;final String savedKind=kind,savedMeal=meal;final long savedId=id;
            final boolean updating=id>0 || "WEIGHT".equals(kind) &&
                    (sameWeightDate(weightOriginal,savedDate)||sameWeightDate(weightDay,savedDate));
            return new HealthGateway.Callback<JsonObject>(){
                public void onSuccess(JsonObject value){
                    if(done)return;
                    busy=false;
                    if(!resultSessionCurrent()){unauthorized=true;emit();return;}
                    saveResponseUncertain=!confirmedRecordResponse(value,savedKind,savedDate,savedMeal,savedId);
                    saveResponseDate=savedDate;
                    saveEvent=saveResponseUncertain?null:RecordSaveEvent.confirmed(savedKind,updating?"UPDATED":"CREATED",savedDate,object(value,"recordFeedback"));
                    done=true;emit();
                }
                public void onError(ApiError error){if(!done)failure(error);}
            };
        }
        HealthGateway.Callback<Void> deleteCallback(){return new HealthGateway.Callback<Void>(){
            public void onSuccess(Void unused){
                if(done)return;busy=false;
                if(!resultSessionCurrent()){unauthorized=true;emit();return;}
                saveEvent=null;photoRecordFeedback=null;saveResponseUncertain=false;saveResponseDate=null;done=true;emit();
            }
            public void onError(ApiError error){if(!done)failure(error);}
        };}
        private static boolean confirmedRecordResponse(JsonObject value,String kind,LocalDate date,String meal,long previousId){
            try{
                if(value==null||date==null||!date.toString().equals(strictText(value,"date")))return false;
                long returnedId=positiveInteger(value,"id");if(returnedId<=0||previousId>0&&returnedId!=previousId)return false;
                if("FOOD".equals(kind))return !strictText(value,"foodName").trim().isEmpty()&&Objects.equals(meal,strictText(value,"mealType"));
                if("EXERCISE".equals(kind))return !strictText(value,"exerciseName").trim().isEmpty()&&positiveInteger(value,"duration")>0;
                return "WEIGHT".equals(kind)&&value.has("weight")&&value.get("weight").isJsonPrimitive()
                        &&value.getAsJsonPrimitive("weight").isNumber()&&value.get("weight").getAsBigDecimal().signum()>0;
            }catch(RuntimeException malformed){return false;}
        }
        private static long positiveInteger(JsonObject value,String key){
            JsonElement raw=value.get(key);
            if(raw==null||!raw.isJsonPrimitive()||!raw.getAsJsonPrimitive().isNumber())return 0;
            long result=raw.getAsBigDecimal().longValueExact();return result>0?result:0;
        }
        private static String strictText(JsonObject value,String key){
            JsonElement raw=value.get(key);return raw!=null&&raw.isJsonPrimitive()&&raw.getAsJsonPrimitive().isString()?raw.getAsString():"";
        }
        private static boolean sameWeightDate(JsonObject record,LocalDate date){return id(record)>0&&date!=null&&date.toString().equals(str(record,"date"));}
        void failure(ApiError e){busy=false;error=e.message;unauthorized=e.isUnauthorized();exerciseSaveWeightRequired="EXERCISE".equals(kind)&&e.isExerciseWeightRequired();for(Map.Entry<String,String> field:e.fieldErrors.entrySet()){String key=field.getKey();if(key.equals("foodName")||key.equals("exerciseName"))key="name";if(key.equals("durationMinutes"))key="duration";if(key.equals("caloriesBurned"))key="calories";fieldErrors.put(key,field.getValue());}if(e.status==0)error+="\n저장 여부가 확실하지 않으면 목록을 확인한 후 다시 시도해주세요.";if(!unauthorized)refreshExercisePreview();emit();}
        @Override protected void onCleared(){stopExercisePreview();if(catalogSearch!=null)catalogSearch.close();weightReadEpoch++;for(Call<?> read:weightReads)read.cancel();if(call!=null)call.cancel();}
    }
}
