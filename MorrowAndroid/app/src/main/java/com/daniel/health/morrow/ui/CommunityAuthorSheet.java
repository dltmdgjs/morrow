package com.daniel.health.morrow.ui;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.CommunityGateway;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import retrofit2.Call;
import static com.daniel.health.morrow.data.Jsons.*;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Account-scoped public author details. Anonymous publications never open this component. */
final class CommunityAuthorSheet {
    private final AppCompatActivity activity;
    private final CommunityGateway gateway;
    private final BooleanSupplier active,session;
    private final Runnable unauthorized,changed;
    private final Consumer<JsonObject> block;
    private final Set<Sheet> sheets=new HashSet<>();
    private final List<Call<?>> calls=new ArrayList<>();
    private boolean released;

    CommunityAuthorSheet(AppCompatActivity activity,CommunityGateway gateway,BooleanSupplier active,
            Runnable unauthorized,Runnable changed,Consumer<JsonObject> block){
        this.activity=Objects.requireNonNull(activity);this.gateway=Objects.requireNonNull(gateway);
        this.active=Objects.requireNonNull(active);this.session=gateway.sessionValidity();
        this.unauthorized=Objects.requireNonNull(unauthorized);this.changed=Objects.requireNonNull(changed);
        this.block=Objects.requireNonNull(block);
    }

    void showAuthor(long authorId){
        if(!valid()||authorId<=0)return;
        Sheet sheet=new Sheet();sheet.show();load(sheet,authorId);
    }

    private void load(Sheet sheet,long authorId){
        if(!sheet.open()||!valid())return;
        if(sheet.read!=null)sheet.read.cancel();
        sheet.content.removeAllViews();sheet.content.addView(copy("프로필을 불러오고 있어요",13,MUTED,false));
        sheet.read=gateway.author(authorId,callback(value->{if(sheet.open())render(sheet,value,authorId);},failure->{
            if(!sheet.open())return;sheet.content.removeAllViews();sheet.content.addView(copy(failure.message,13,MUTED,false));
            ActionButton retry=button(activity,"다시 불러오기",false,()->load(sheet,authorId));retry.setTag("community-author-retry");add(sheet.content,retry,10);
        }));track(sheet.read);
    }

    private void render(Sheet sheet,JsonObject value,long authorId){
        sheet.content.removeAllViews();sheet.actions.removeAllViews();sheet.message("");
        sheet.content.addView(copy(str(object(value,"author"),"nickname","사용자"),22,INK,true));
        add(sheet.content,copy("게시글 "+integer(num(value,"postCount"))+" · 팔로워 "+integer(num(value,"followerCount"))+" · 팔로잉 "+integer(num(value,"followingCount")),12,MUTED,false),12);
        if(bool(value,"mine")){add(sheet.content,copy("내 커뮤니티 프로필이에요.",12,MUTED,false),10);return;}
        if(!bool(value,"canFollow")){add(sheet.content,copy("지금은 이 프로필을 팔로우할 수 없어요.",12,MUTED,false),10);return;}
        boolean followed=bool(value,"following");
        ActionButton action=button(activity,followed?"팔로잉":"팔로우",!followed,()->{
            if(!valid()||!sheet.open()||sheet.busy)return;sheet.lock(true);
            track(gateway.follow(authorId,!followed,callback(updated->{
                if(!sheet.open())return;sheet.lock(false);render(sheet,updated,authorId);changed.run();
            },failure->{if(sheet.open()){sheet.lock(false);sheet.message(failure.message);}})));
        });action.setTag("community-author-follow");sheet.actions.addView(action);
        TextView blockButton=copy("사용자 차단",12,MUTED,false);blockButton.setMinimumHeight(d(48));blockButton.setGravity(Gravity.CENTER);blockButton.setTag("community-author-block");blockButton.setFocusable(true);blockButton.setOnClickListener(ignored->{if(valid()&&!sheet.busy){sheet.dismiss();block.accept(object(value,"author"));}});add(sheet.actions,blockButton,2);
    }

    private <T> HealthGateway.Callback<T> callback(Consumer<T> success,Consumer<ApiError> failure){
        return new HealthGateway.Callback<T>(){
            public void onSuccess(T value){if(valid())success.accept(value);}
            public void onError(ApiError error){if(!valid())return;if(error.isUnauthorized())unauthorized.run();else failure.accept(error);}
        };
    }
    private boolean valid(){return !released&&active.getAsBoolean()&&session.getAsBoolean();}
    private void track(Call<?> call){if(call!=null)calls.add(call);}
    void release(){if(released)return;released=true;for(Sheet sheet:new ArrayList<>(sheets))sheet.dismiss();sheets.clear();for(Call<?> call:calls)call.cancel();calls.clear();}

    private final class Sheet {
        final Dialog dialog=new Dialog(activity);
        final LinearLayout content=column(activity),actions=column(activity);
        final ProfileScrollView scroll=new ProfileScrollView();
        final TextView notice=copy("",12,BLUE,false);
        final FrameLayout close=new FrameLayout(activity);
        Call<?> read;boolean busy;
        Sheet(){
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);LinearLayout shell=column(activity);shell.setPadding(d(18),d(12),d(18),d(18));shell.setBackground(round(activity,WHITE,22,0));
            LinearLayout header=row(activity);TextView title=copy("커뮤니티 프로필",19,INK,true);ViewCompat.setAccessibilityHeading(title,true);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
            close.setTag("community-author-close");close.setContentDescription("닫기");close.setFocusable(true);close.addView(new IconView(activity,"close",INK),new FrameLayout.LayoutParams(d(20),d(20),Gravity.CENTER));close.setOnClickListener(ignored->dismiss());header.addView(close,new LinearLayout.LayoutParams(d(48),d(48)));shell.addView(header);
            scroll.setNestedScrollingEnabled(false);scroll.setVerticalScrollBarEnabled(false);content.setPadding(0,d(8),0,d(8));scroll.addView(content);shell.addView(scroll,new LinearLayout.LayoutParams(-1,-2));notice.setVisibility(View.GONE);add(shell,notice,4);add(shell,actions,10);
            dialog.setContentView(shell);dialog.setOnDismissListener(ignored->{sheets.remove(this);if(read!=null)read.cancel();read=null;});
        }
        boolean open(){return !released&&dialog.isShowing();}
        void show(){if(!valid())return;sheets.add(this);dialog.show();Window window=dialog.getWindow();if(window!=null){window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));window.setLayout(Math.min(d(560),activity.getResources().getDisplayMetrics().widthPixels-d(32)),WindowManager.LayoutParams.WRAP_CONTENT);window.setGravity(Gravity.CENTER);window.getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(()->{if(!open())return;android.graphics.Rect available=new android.graphics.Rect();window.getDecorView().getWindowVisibleDisplayFrame(available);int maximum=Math.max(d(80),Math.min((int)(activity.getResources().getDisplayMetrics().heightPixels*.58f),available.height()-actions.getMeasuredHeight()-d(130)));scroll.maximum(maximum);});}}
        void lock(boolean value){busy=value;enabled(content,!value);enabled(actions,!value);close.setEnabled(!value);dialog.setCancelable(!value);dialog.setCanceledOnTouchOutside(!value);}
        void message(String value){notice.setText(value);notice.setVisibility(value==null||value.isEmpty()?View.GONE:View.VISIBLE);}
        void dismiss(){dialog.dismiss();}
    }
    private final class ProfileScrollView extends ScrollView {
        private int maximum=(int)(activity.getResources().getDisplayMetrics().heightPixels*.58f);
        ProfileScrollView(){super(activity);}
        void maximum(int value){if(value!=maximum){maximum=value;requestLayout();}}
        @Override protected void onMeasure(int width,int height){if(MeasureSpec.getMode(height)==MeasureSpec.EXACTLY){super.onMeasure(width,height);return;}int available=MeasureSpec.getMode(height)==MeasureSpec.UNSPECIFIED?maximum:Math.min(maximum,MeasureSpec.getSize(height));super.onMeasure(width,MeasureSpec.makeMeasureSpec(Math.max(0,available),MeasureSpec.AT_MOST));}
    }
    private static void enabled(View view,boolean enabled){view.setEnabled(enabled);if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)enabled(group.getChildAt(i),enabled);}}
    private TextView copy(String value,int size,int color,boolean bold){return text(activity,value,size,color,bold);}
    private int d(int value){return dp(activity,value);}
}
