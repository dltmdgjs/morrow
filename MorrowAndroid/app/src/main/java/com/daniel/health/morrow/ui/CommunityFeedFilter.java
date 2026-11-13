package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** A compact, custom-drawn feed selector anchored to its trigger, never a modal dialog. */
public final class CommunityFeedFilter extends LinearLayout {
    private static final String[] VIEWS={"ALL","FOLLOWING","SAVED","MINE"};
    private static final String[] VIEW_LABELS={"전체 글","팔로잉 글","저장한 글","내 글"};
    private static final String[] CATEGORIES={"ALL","MEAL","EXERCISE","QUESTION"};
    private static final String[] CATEGORY_LABELS={"전체","식사","운동","질문"};
    private final String[] values,labels;
    private final String prefix,description;
    private final int dropdownGravity;
    private final IconView chevron;
    private final TextView label;
    private final Consumer<String> selected;
    private final BooleanSupplier allowed;
    private String value="ALL";
    private PopupWindow popup;

    public CommunityFeedFilter(Context context,Consumer<String> selected){this(context,()->true,selected);}
    public CommunityFeedFilter(Context context,BooleanSupplier allowed,Consumer<String> selected){
        this(context,allowed,selected,VIEWS,VIEW_LABELS,"community-view","게시글 보기",Gravity.START);
    }
    public static CommunityFeedFilter categories(Context context,BooleanSupplier allowed,Consumer<String> selected){
        return new CommunityFeedFilter(context,allowed,selected,CATEGORIES,CATEGORY_LABELS,"community-category","게시글 분류",Gravity.END);
    }
    public static CommunityFeedFilter groupTopics(Context context,BooleanSupplier allowed,Consumer<String> selected){
        return new CommunityFeedFilter(context,allowed,selected,
                new String[]{"ALL","MEAL","CARDIO","STRENGTH","FLEXIBILITY","RECOVERY"},
                new String[]{"전체 주제","식사","유산소","근력","스트레칭","휴식"},
                "community-group-topic","모임 주제",Gravity.END);
    }
    private CommunityFeedFilter(Context context,BooleanSupplier allowed,Consumer<String> selected,
            String[] values,String[] labels,String prefix,String description,int dropdownGravity){
        super(context);this.allowed=Objects.requireNonNull(allowed);this.selected=Objects.requireNonNull(selected);
        this.values=values.clone();this.labels=labels.clone();this.prefix=prefix;this.description=description;this.dropdownGravity=dropdownGravity;
        setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);setMinimumHeight(d(48));
        setTag(prefix+"-filter");setClickable(true);setFocusable(true);
        chevron=new IconView(context,"back",BLUE);chevron.setTag(prefix+"-chevron");
        addView(chevron,new LayoutParams(d(16),d(16)));
        label=text(context,this.labels[0],12,BLUE,true);label.setTag(prefix+"-label");
        label.setMaxLines(2);
        label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams text=new LayoutParams(0,-2,1);text.leftMargin=d(6);addView(label,text);
        setOnClickListener(view->{if(!isEnabled()||!this.allowed.getAsBoolean())return;if(expanded())dismiss();else open();});
        updateAffordance();
    }
    public String value(){return value;}
    public boolean expanded(){return popup!=null&&popup.isShowing();}
    /** Render state supplied by the screen without firing a user-selection callback. */
    public void setValue(String value){
        int index=index(value);if(index<0)throw new IllegalArgumentException("Invalid feed view");
        if(!this.value.equals(value)){dismiss();this.value=value;}
        label.setText(labels[index]);updateAffordance();
    }
    public void dismiss(){if(popup!=null)popup.dismiss();if(chevron!=null)updateAffordance();}

    private void open(){
        if(!isAttachedToWindow()||!isShown()||!allowed.getAsBoolean())return;
        Context context=getContext();LinearLayout options=column(context);options.setTag(prefix+"-options");
        options.setPadding(d(6),d(6),d(6),d(6));
        ViewCompat.setAccessibilityPaneTitle(options,description);
        for(int i=0;i<values.length;i++){
            String code=values[i],name=labels[i];boolean checked=code.equals(value);
            LinearLayout option=row(context);option.setTag(prefix+"-option-"+code);option.setMinimumHeight(d(48));
            option.setPadding(d(12),d(10),d(10),d(10));option.setBackground(round(context,checked?SOFT:WHITE,10,0));
            option.setSelected(checked);option.setFocusable(true);option.setContentDescription(name+(checked?", 선택됨":""));
            option.setAccessibilityDelegate(new AccessibilityDelegate(){
                @Override public void onInitializeAccessibilityNodeInfo(View host,AccessibilityNodeInfo info){
                    super.onInitializeAccessibilityNodeInfo(host,info);info.setClassName("android.widget.RadioButton");info.setCheckable(true);info.setChecked(checked);
                }
            });
            TextView title=text(context,name,13,checked?BLUE:INK,checked);title.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            option.addView(title,new LayoutParams(0,-2,1));
            IconView check=new IconView(context,"check",BLUE);check.setTag(prefix+"-check-"+code);check.setVisibility(checked?VISIBLE:INVISIBLE);
            LayoutParams mark=new LayoutParams(d(17),d(17));mark.leftMargin=d(12);option.addView(check,mark);
            option.setOnClickListener(view->{
                boolean changed=!value.equals(code);dismiss();
                if(!allowed.getAsBoolean()||!changed)return;setValue(code);selected.accept(code);
            });options.addView(option,new LayoutParams(-1,-2));
        }
        Rect frame=new Rect();getWindowVisibleDisplayFrame(frame);int available=frame.width()>0?frame.width():getResources().getDisplayMetrics().widthPixels;
        int width=Math.min(Math.min(d(280),Math.round(d(180)*Math.max(1,getResources().getConfiguration().fontScale))),Math.max(d(120),available-d(24)));
        options.measure(MeasureSpec.makeMeasureSpec(width,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
        int[] location=new int[2];getLocationOnScreen(location);int below=frame.bottom-location[1]-getHeight()-d(12);
        int height=Math.min(options.getMeasuredHeight(),Math.max(d(48),below));
        ScrollView scroll=new ScrollView(context);scroll.setVerticalScrollBarEnabled(false);scroll.setNestedScrollingEnabled(false);scroll.addView(options);
        PopupWindow opened=new PopupWindow(scroll,width,height,true);popup=opened;
        opened.setBackgroundDrawable(round(context,WHITE,14,LINE));opened.setElevation(d(10));
        opened.setOutsideTouchable(true);opened.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);opened.setOverlapAnchor(false);
        opened.setOnDismissListener(()->{if(popup==opened)popup=null;updateAffordance();});
        opened.showAsDropDown(this,0,d(4),dropdownGravity);updateAffordance();
    }
    private void updateAffordance(){
        boolean open=expanded();chevron.setRotation(open?90f:-90f);
        setContentDescription(labels[index(value)]+", "+description+" "+(open?"목록 닫기":"목록 열기"));
        ViewCompat.setStateDescription(this,open?"목록 펼쳐짐":"목록 접힘");
    }
    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info){
        super.onInitializeAccessibilityNodeInfo(info);info.setClassName("android.widget.Button");info.setCanOpenPopup(true);
    }
    @Override protected void onVisibilityChanged(View changedView,int visibility){super.onVisibilityChanged(changedView,visibility);if(!isShown())dismiss();}
    @Override protected void onWindowVisibilityChanged(int visibility){super.onWindowVisibilityChanged(visibility);if(visibility!=VISIBLE)dismiss();}
    @Override protected void onDetachedFromWindow(){dismiss();super.onDetachedFromWindow();}
    private int d(int value){return dp(getContext(),value);}
    private int index(String value){for(int i=0;i<values.length;i++)if(values[i].equals(value))return i;return -1;}
}
