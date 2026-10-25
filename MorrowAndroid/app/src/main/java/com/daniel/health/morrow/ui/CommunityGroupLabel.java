package com.daniel.health.morrow.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Public group context only; the enclosing post retains its normal tap behavior. */
@SuppressLint("ViewConstructor") // Programmatic-only: the enclosing post supplies its public group metadata.
public final class CommunityGroupLabel extends LinearLayout {
    public CommunityGroupLabel(Context context,long postId,JsonObject group){
        super(context);setTag("community-post-group-"+postId);
        setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);
        setClickable(false);setFocusable(false);
        String name=publicName(group);
        if(postId<=0||name==null){setVisibility(GONE);return;}

        setMinimumHeight(dp(context,28));setPadding(dp(context,8),dp(context,5),dp(context,8),dp(context,5));
        setBackground(round(context,SOFT,10,0));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentDescription("모임: "+name);
        IconView icon=new IconView(context,"community",BLUE);
        addView(icon,new LayoutParams(dp(context,16),dp(context,16)));
        TextView prefix=text(context,"모임 ·",11,BLUE,false);
        prefix.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams prefixSize=new LayoutParams(-2,-2);prefixSize.leftMargin=dp(context,6);addView(prefix,prefixSize);
        TextView title=text(context,name,12,BLUE,true);title.setTag("community-post-group-name-"+postId);
        title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);
        title.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams titleSize=new LayoutParams(0,-2,1);titleSize.leftMargin=dp(context,4);addView(title,titleSize);
    }

    private static String publicName(JsonObject group){
        if(group==null)return null;
        JsonElement id=group.get("id"),name=group.get("name");
        if(id==null||!id.isJsonPrimitive()||!id.getAsJsonPrimitive().isNumber()
                ||name==null||!name.isJsonPrimitive()||!name.getAsJsonPrimitive().isString())return null;
        try{if(id.getAsBigDecimal().longValueExact()<=0)return null;}
        catch(ArithmeticException|NumberFormatException invalid){return null;}
        String clean=name.getAsString().trim();return clean.isEmpty()?null:clean;
    }
}
