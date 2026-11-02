package com.daniel.health.morrow.ui;

import android.content.Context;
import android.annotation.SuppressLint;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import com.daniel.health.morrow.data.FoodCatalogSelection;
import com.daniel.health.morrow.remote.CatalogSearch;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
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

    public CatalogSearchResults(Context context,String tagPrefix,boolean food,
                                Consumer<JsonObject> selected,Runnable retry) {
        super(context);setOrientation(VERTICAL);this.prefix=tagPrefix;this.food=food;
        this.selected=selected;this.retry=retry;setTag(tagPrefix+"-results");
    }

    public void update(CatalogSearch.Snapshot snapshot,boolean enabled) {
        int epoch=++renderEpoch;removeAllViews();
        if(snapshot==null)return;
        LinearLayout statusRow=row(getContext());statusRow.setGravity(Gravity.CENTER_VERTICAL);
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
        int index=0;
        for(JsonElement element:snapshot.results){
            if(!element.isJsonObject())continue;
            JsonObject candidate=element.getAsJsonObject().deepCopy();
            String label=food?FoodCatalogSelection.label(candidate):str(candidate,"name")+"\nMET "+str(candidate,"met");
            String[] parts=label.split("\n",2);
            boolean complete=!food||!candidate.has("nutritionComplete")||bool(candidate,"nutritionComplete");
            LinearLayout cell=row(getContext());cell.setGravity(Gravity.CENTER_VERTICAL);
            cell.setMinimumHeight(dp(getContext(),58));cell.setPadding(dp(getContext(),14),dp(getContext(),12),dp(getContext(),12),dp(getContext(),12));
            cell.setBackground(round(getContext(),WHITE,14,LINE));
            LinearLayout copy=column(getContext());copy.addView(text(getContext(),parts[0],15,INK,true));
            if(parts.length>1)add(copy,text(getContext(),parts[1],12,MUTED,false),5);
            if(!complete)add(copy,text(getContext(),"영양정보 미확인 · 다른 항목을 선택해주세요",12,MUTED,false),5);
            cell.addView(copy,new LayoutParams(0,-2,1));
            cell.addView(new IconView(getContext(),"arrow",MUTED),new LayoutParams(dp(getContext(),18),dp(getContext(),18)));
            cell.setTag(prefix+"-result-"+index++);cell.setContentDescription(label+(complete?" · 선택":" · 선택할 수 없음"));
            cell.setFocusable(enabled&&complete);cell.setClickable(true);cell.setEnabled(enabled&&complete);cell.setAlpha(complete?1f:.55f);
            cell.setOnClickListener(ignored->{if(epoch==renderEpoch&&enabled&&complete)selected.accept(candidate.deepCopy());});
            add(this,cell,8);
        }
    }
}
