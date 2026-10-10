package com.daniel.health.morrow.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.core.view.ViewCompat;
import com.daniel.health.morrow.R;
import com.daniel.health.morrow.data.MissionCollection;
import java.util.List;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Compact real-action list. Record editors and health-record writes are never mission actions. */
public final class MissionCollectionView extends LinearLayout {
    public interface Listener {
        void onDetails(MissionCollection.Item item);
        void onComplete(MissionCollection.Item item);
        void onRetry();
    }
    public MissionCollectionView(Context context){this(context,null);}
    public MissionCollectionView(Context context,AttributeSet attributes){this(context,attributes,0);}
    public MissionCollectionView(Context context,AttributeSet attributes,int style){
        super(context,attributes,style);setOrientation(VERTICAL);
        int padding=dp(context,14);setPadding(padding,padding,padding,padding);
        setBackground(round(context,WHITE,20,LINE));setTag("mission-collection");
    }
    public void update(MissionCollection collection,boolean busy,long busyItemId,String error,boolean paused,Listener listener){
        removeAllViews();Context context=getContext();
        boolean unavailable=collection==null && error!=null && !error.isEmpty();
        LinearLayout header=row(context);
        TextView heading=text(context,context.getString(R.string.mission_heading),17,INK,true);
        ViewCompat.setAccessibilityHeading(heading,true);header.addView(heading,new LayoutParams(0,-2,1));
        TextView progress=text(context,collection==null || collection.isPending()?context.getString(unavailable?R.string.mission_unavailable:R.string.mission_preparing)
                :context.getString(R.string.mission_progress,collection.completedCount,collection.totalCount),12,BLUE,true);
        progress.setTag("mission-progress");header.addView(progress);addView(header);
        if(collection==null || collection.isPending()){
            TextView preparing=text(context,context.getString(unavailable?R.string.mission_unavailable_description:R.string.mission_preparing_description),13,MUTED,false);
            preparing.setTag("mission-pending");add(this,preparing,10);
        }else{
            group(context,collection.itemsOfKind("BASIC"),R.string.mission_basic,"mission-group-basic",busy,busyItemId,listener);
            group(context,collection.itemsOfKind("PERSONAL"),R.string.mission_personal,"mission-group-personal",busy,busyItemId,listener);
        }
        TextView reward=text(context,context.getString(collection!=null && collection.dailyRewardAwarded
                ?R.string.mission_reward_awarded:R.string.mission_reward_rule,collection==null?10:collection.dailyRewardXp),11,MUTED,false);
        reward.setTag("mission-reward");add(this,reward,8);
        if(error!=null && !error.isEmpty()){
            TextView failure=text(context,error,12,0xff9B4033,false);failure.setTag("mission-error");add(this,failure,10);
        }
        if(paused)add(this,text(context,context.getString(R.string.mission_delayed),12,MUTED,false),8);
        if(!busy && (paused || (error!=null && !error.isEmpty()) || collection==null)){
            ActionButton retry=button(context,context.getString(R.string.mission_retry),false,listener::onRetry);
            retry.setTag("mission-retry");LayoutParams params=new LayoutParams(-2,-2);params.topMargin=dp(context,6);addView(retry,params);
        }
    }
    private void group(Context context,List<MissionCollection.Item> items,int label,String tag,boolean busy,long busyItemId,Listener listener){
        if(items.isEmpty())return;
        TextView group=text(context,context.getString(label),12,MUTED,true);group.setTag(tag);
        ViewCompat.setAccessibilityHeading(group,true);add(this,group,10);
        for(MissionCollection.Item item:items){
            LinearLayout line=row(context);line.setPadding(0,dp(context,3),0,dp(context,3));line.setTag("mission-item-"+item.id);
            LinearLayout words=column(context);words.setMinimumHeight(dp(context,48));words.setGravity(Gravity.CENTER_VERTICAL);
            TextView title=text(context,item.title,14,INK,true);title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);words.addView(title);
            TextView category=text(context,context.getString(R.string.mission_category_details,category(context,item.category)),11,MUTED,false);add(words,category,3);
            words.setTag("mission-details-"+item.id);words.setFocusable(true);
            words.setContentDescription(context.getString(R.string.mission_details_accessibility,item.title,category(context,item.category)));
            ViewCompat.setScreenReaderFocusable(words,true);words.setOnClickListener(v->listener.onDetails(item));
            LayoutParams wordParams=new LayoutParams(0,-2,1);wordParams.rightMargin=dp(context,8);line.addView(words,wordParams);
            String labelText=context.getString(item.isCompleted()?R.string.mission_done:busyItemId==item.id?R.string.mission_completing:R.string.mission_complete);
            MissionButton complete=new MissionButton(context);complete.setText(labelText);complete.completedTone(item.isCompleted());
            complete.setOnClickListener(v->{if(complete.isEnabled())listener.onComplete(item);});
            complete.setTag("mission-complete-"+item.id);
            complete.setContentDescription(context.getString(item.isCompleted()?R.string.mission_done_accessibility:R.string.mission_complete_accessibility,item.title));
            complete.setEnabled(!busy && !item.isCompleted());complete.setAlpha(item.isCompleted()?1:busy?.55f:1);
            line.addView(complete,new LayoutParams(-2,-2));add(this,line,0);
        }
    }

    /** A 32dp pill inside a real 48dp button; large accessibility text may grow it without clipping. */
    public static final class MissionButton extends AppCompatTextView {
        public MissionButton(Context context){this(context,null);}
        public MissionButton(Context context,AttributeSet attributes){this(context,attributes,0);}
        public MissionButton(Context context,AttributeSet attributes,int style){
            super(context,attributes,style);
            setTextSize(12);setGravity(Gravity.CENTER);setIncludeFontPadding(false);setSingleLine(true);
            setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            setMinimumHeight(dp(context,48));setMinimumWidth(dp(context,56));
            setClickable(true);setFocusable(true);setElevation(0);setStateListAnimator(null);
            completedTone(false);
        }
        private void completedTone(boolean completed){
            Context context=getContext();int inset=dp(context,8);
            InsetDrawable surface=new InsetDrawable(round(context,completed?WHITE:BLUE,10,completed?LINE:0),0,inset,0,inset);
            InsetDrawable mask=new InsetDrawable(round(context,WHITE,10,0),0,inset,0,inset);
            setBackground(new RippleDrawable(ColorStateList.valueOf(0x223458E5),surface,mask));
            setTextColor(completed?MUTED:WHITE);
            // Padding matches the background inset: the label never paints outside the small surface.
            setPadding(dp(context,12),inset,dp(context,12),inset);
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info){
            super.onInitializeAccessibilityNodeInfo(info);info.setClassName("android.widget.Button");
        }
    }
    public static String category(Context context,String category){
        int label;
        switch(category){case "ACTIVITY":label=R.string.mission_category_activity;break;case "NUTRITION":label=R.string.mission_category_nutrition;break;
            case "HYDRATION":label=R.string.mission_category_hydration;break;default:label=R.string.mission_category_recovery;}
        return context.getString(label);
    }
}
