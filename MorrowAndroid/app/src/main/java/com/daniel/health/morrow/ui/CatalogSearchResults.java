package com.daniel.health.morrow.ui;

import android.content.Context;
import android.annotation.SuppressLint;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.daniel.health.morrow.data.FoodCatalogSelection;
import com.daniel.health.morrow.remote.CatalogSearch;
import com.google.gson.JsonElement;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Objects;
import java.util.function.Consumer;
import static com.daniel.health.morrow.data.Jsons.*;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Inline results only: updating a read never replaces the editor or its focused input. */
@SuppressLint("ViewConstructor") // Programmatic-only: result tags and explicit selection/retry actions are required.
public final class CatalogSearchResults extends LinearLayout {
    private final String prefix;
    private final boolean food;
    private final Consumer<JsonObject> selected;
    private final Runnable retry;
    private int renderEpoch;
    private ScrollView viewport;
    private String displayedQuery;
    private JsonArray displayedResults;

    public CatalogSearchResults(Context context,String tagPrefix,boolean food,
                                Consumer<JsonObject> selected,Runnable retry) {
        super(context);setOrientation(VERTICAL);this.prefix=tagPrefix;this.food=food;
        this.selected=selected;this.retry=retry;setTag(tagPrefix+"-results");
    }

    public void update(CatalogSearch.Snapshot snapshot,boolean enabled) {
        int previousScroll=viewport!=null&&snapshot!=null&&snapshot.status==CatalogSearch.Status.READY
                &&Objects.equals(displayedQuery,snapshot.query)&&Objects.equals(displayedResults,snapshot.results)
                ?viewport.getScrollY():0;
        int epoch=++renderEpoch;removeAllViews();viewport=null;
        displayedQuery=snapshot==null?null:snapshot.query;
        displayedResults=snapshot!=null&&snapshot.status==CatalogSearch.Status.READY?snapshot.results.deepCopy():null;
        boolean card=food&&snapshot!=null&&snapshot.status==CatalogSearch.Status.READY;
        setBackground(card?round(getContext(),WHITE,18,LINE):null);
        int inset=card?dp(getContext(),8):0;setPadding(inset,inset,inset,inset);
        if(snapshot==null)return;
        LinearLayout statusRow=row(getContext());statusRow.setGravity(Gravity.CENTER_VERTICAL);
        if(card)statusRow.setPadding(dp(getContext(),8),dp(getContext(),4),dp(getContext(),8),dp(getContext(),8));
        String message=snapshot.message;
        if(snapshot.status==CatalogSearch.Status.READY)message="검색 결과 "+snapshot.results.size()+"개 · 선택해주세요";
        TextView status=text(getContext(),message,12,
                snapshot.status==CatalogSearch.Status.ERROR?BLUE:MUTED,false);
        status.setTag(prefix+"-status");ViewCompat.setAccessibilityLiveRegion(status,ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusRow.addView(status,new LayoutParams(0,-2,1));
        if(snapshot.status==CatalogSearch.Status.ERROR){
            IconButton again=new IconButton(getContext(),"refresh","검색 다시 시도",()->{if(epoch==renderEpoch&&enabled)retry.run();});
            again.setTag(prefix+"-retry");again.setEnabled(enabled);statusRow.addView(again,new LayoutParams(dp(getContext(),48),dp(getContext(),48)));
        }
        add(this,statusRow,0);
        if(snapshot.status!=CatalogSearch.Status.READY)return;
        LinearLayout rows=this;
        if(food){
            rows=column(getContext());rows.setTag(prefix+"-items");
            BoundedResultsScroll list=new BoundedResultsScroll(getContext());list.setTag(prefix+"-viewport");
            list.setContentDescription("음식 검색 결과 목록");list.setFillViewport(false);
            list.setVerticalScrollBarEnabled(true);list.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);
            list.setOverScrollMode(View.OVER_SCROLL_NEVER);list.setNestedScrollingEnabled(false);
            list.addView(rows,new ScrollView.LayoutParams(-1,-2));viewport=list;
            Runnable revealCurrent=()->{if(epoch==renderEpoch&&viewport==list)list.revealWhileTyping();};
            ViewCompat.setOnApplyWindowInsetsListener(list,(view,insets)->{
                view.requestLayout();ViewCompat.postOnAnimation(view,revealCurrent);return insets;
            });
            list.addOnLayoutChangeListener(new View.OnLayoutChangeListener(){
                private boolean restored;
                @Override public void onLayoutChange(View view,int left,int top,int right,int bottom,int oldLeft,int oldTop,int oldRight,int oldBottom){
                    if(epoch!=renderEpoch||viewport!=list)return;
                    if(!restored){restored=true;list.scrollTo(0,previousScroll);}
                    // Parent measurement and IME padding must settle before asking it to scroll.
                    ViewCompat.postOnAnimation(view,revealCurrent);
                }
            });
            add(this,list,0);
        }
        int index=0;
        for(JsonElement element:snapshot.results){
            if(!element.isJsonObject())continue;
            JsonObject candidate=element.getAsJsonObject().deepCopy();
            String label=food?FoodCatalogSelection.label(candidate):str(candidate,"name")+"\nMET "+str(candidate,"met");
            String[] parts=label.split("\n",2);
            boolean complete=!food||!candidate.has("nutritionComplete")||bool(candidate,"nutritionComplete");
            LinearLayout cell=row(getContext());cell.setGravity(Gravity.CENTER_VERTICAL);
            cell.setMinimumHeight(dp(getContext(),58));cell.setPadding(dp(getContext(),14),dp(getContext(),12),dp(getContext(),12),dp(getContext(),12));
            cell.setBackground(round(getContext(),WHITE,14,food?0:LINE));
            LinearLayout copy=column(getContext());copy.addView(text(getContext(),parts[0],15,INK,true));
            if(parts.length>1)add(copy,text(getContext(),parts[1],12,MUTED,false),5);
            if(!complete)add(copy,text(getContext(),"영양정보 미확인 · 다른 항목을 선택해주세요",12,MUTED,false),5);
            cell.addView(copy,new LayoutParams(0,-2,1));
            cell.addView(new IconView(getContext(),"arrow",MUTED),new LayoutParams(dp(getContext(),18),dp(getContext(),18)));
            cell.setTag(prefix+"-result-"+index++);cell.setContentDescription(label+(complete?" · 선택":" · 선택할 수 없음"));
            cell.setFocusable(enabled&&complete);cell.setClickable(true);cell.setEnabled(enabled&&complete);cell.setAlpha(complete?1f:.55f);
            cell.setOnClickListener(ignored->{if(epoch==renderEpoch&&enabled&&complete)selected.accept(candidate.deepCopy());});
            if(food&&index>1){View divider=new View(getContext());divider.setBackgroundColor(LINE);
                LayoutParams line=new LayoutParams(-1,dp(getContext(),1));line.leftMargin=dp(getContext(),14);line.rightMargin=dp(getContext(),14);rows.addView(divider,line);}
            add(rows,cell,food?0:8);
        }
    }

    /** Capped food list; an overflowing list owns its complete drag, including at its edges. */
    private static final class BoundedResultsScroll extends ScrollView {
        private final Rect visible=new Rect();
        private final Rect reveal=new Rect();
        BoundedResultsScroll(Context context){super(context);}

        void revealWhileTyping(){
            WindowInsetsCompat insets=ViewCompat.getRootWindowInsets(this);
            if(!isShown()||getHeight()==0||insets==null||!insets.isVisible(WindowInsetsCompat.Type.ime()))return;
            getDrawingRect(reveal);
            // Keep the compact list visible beneath the focused search field, not behind the IME.
            // Let the ancestor replace any pending keyboard-focus scroll animation.
            requestRectangleOnScreen(reveal,false);
        }

        @Override protected void onMeasure(int widthSpec,int heightSpec){
            getWindowVisibleDisplayFrame(visible);
            int available=visible.height()>0?visible.height():getResources().getDisplayMetrics().heightPixels;
            // The visible window frame already excludes system/IME occlusion. A parent's
            // previous measured height can be stale, or wrap-content and depend on this list.
            int cap=Math.max(dp(getContext(),72),Math.min(dp(getContext(),320),Math.round(available*.45f)));
            if(MeasureSpec.getMode(heightSpec)!=MeasureSpec.UNSPECIFIED)cap=Math.min(cap,MeasureSpec.getSize(heightSpec));
            super.onMeasure(widthSpec,MeasureSpec.makeMeasureSpec(cap,MeasureSpec.AT_MOST));
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event){
            ViewParent parent=getParent();
            if(event.getActionMasked()==MotionEvent.ACTION_DOWN&&parent!=null
                    &&(canScrollVertically(-1)||canScrollVertically(1)))parent.requestDisallowInterceptTouchEvent(true);
            boolean handled=super.dispatchTouchEvent(event);
            if(parent!=null&&(event.getActionMasked()==MotionEvent.ACTION_UP||event.getActionMasked()==MotionEvent.ACTION_CANCEL))
                parent.requestDisallowInterceptTouchEvent(false);
            return handled;
        }
    }
}
