package com.daniel.health.morrow.ui;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.CommunityGateway;
import com.daniel.health.morrow.remote.HealthGateway;
import java.util.function.BooleanSupplier;
import java.util.Locale;
import retrofit2.Call;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Full-size, account-bound photo display. No export, original-file mutation, or new dependency. */
public final class CommunityPhotoViewer {
    private CommunityPhotoViewer(){}
    public static void show(AppCompatActivity activity,CommunityGateway gateway,long postId,BooleanSupplier active){
        if(activity.isFinishing()||postId<=0||!active.getAsBoolean())return;
        Viewer viewer=new Viewer(activity,gateway,postId,active);viewer.show();
    }
    private static final class Viewer implements DefaultLifecycleObserver {
        private final AppCompatActivity activity;private final CommunityGateway gateway;
        private final long postId;private final BooleanSupplier active;private final Dialog dialog;
        private final ZoomablePhotoView photo;private final TextView status,scale;
        private final ActionButton retry,smaller,fit,larger;
        private final Handler main=new Handler(Looper.getMainLooper());
        private final Runnable sessionGuard=this::checkSession;
        private Call<?> request;private boolean dismissed;private int revision;
        Viewer(AppCompatActivity activity,CommunityGateway gateway,long postId,BooleanSupplier active){
            this.activity=activity;this.gateway=gateway;this.postId=postId;this.active=active;
            dialog=new Dialog(activity);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout root=column(activity);root.setTag("community-photo-viewer");root.setBackgroundColor(BG);
            LinearLayout header=row(activity);header.setPadding(dp(activity,12),dp(activity,4),dp(activity,16),dp(activity,4));
            FrameLayout close=new FrameLayout(activity);close.setTag("community-photo-close");close.setContentDescription("사진 닫기");close.setFocusable(true);
            close.addView(new IconView(activity,"back",INK),new FrameLayout.LayoutParams(dp(activity,22),dp(activity,22),Gravity.CENTER));
            close.setOnClickListener(v->dialog.dismiss());header.addView(close,new LinearLayout.LayoutParams(dp(activity,48),dp(activity,48)));
            header.addView(text(activity,"사진",18,INK,true),new LinearLayout.LayoutParams(0,-2,1));
            scale=text(activity,"",12,MUTED,false);scale.setTag("community-photo-scale");header.addView(scale);root.addView(header);
            FrameLayout stage=new FrameLayout(activity);photo=new ZoomablePhotoView(activity);photo.setTag("community-photo-zoom");
            stage.addView(photo,new FrameLayout.LayoutParams(-1,-1));
            LinearLayout message=column(activity);message.setGravity(Gravity.CENTER);message.setPadding(dp(activity,24),0,dp(activity,24),0);
            status=text(activity,"사진을 불러오고 있어요",14,MUTED,false);status.setGravity(Gravity.CENTER);status.setTag("community-photo-status");message.addView(status);
            retry=button(activity,"다시 불러오기",false,this::load);retry.setTag("community-photo-retry");add(message,retry,12);retry.setVisibility(View.GONE);
            stage.addView(message,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER));root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
            LinearLayout controls=row(activity);controls.setGravity(Gravity.CENTER);controls.setPadding(dp(activity,24),dp(activity,8),dp(activity,24),dp(activity,12));
            smaller=button(activity,"−",false,photo::zoomOut);smaller.setTag("community-photo-zoom-out");smaller.setContentDescription("사진 축소");
            fit=button(activity,"맞춤",false,photo::resetZoom);fit.setTag("community-photo-fit");
            larger=button(activity,"+",false,photo::zoomIn);larger.setTag("community-photo-zoom-in");larger.setContentDescription("사진 확대");
            controls.addView(smaller,new LinearLayout.LayoutParams(dp(activity,56),dp(activity,48)));
            LinearLayout.LayoutParams middle=new LinearLayout.LayoutParams(dp(activity,88),dp(activity,48));middle.setMargins(dp(activity,8),0,dp(activity,8),0);controls.addView(fit,middle);
            controls.addView(larger,new LinearLayout.LayoutParams(dp(activity,56),dp(activity,48)));root.addView(controls);
            photo.onZoomChanged(()->{float value=photo.relativeScale();scale.setText(String.format(Locale.KOREAN,"%d%%",Math.round(value*100)));smaller.setEnabled(value>1.01f);larger.setEnabled(value<3.99f);});
            dialog.setContentView(root);dialog.setOnDismissListener(ignored->release());
            ViewCompat.setOnApplyWindowInsetsListener(root,(view,insets)->{Insets bars=insets.getInsets(WindowInsetsCompat.Type.systemBars()|WindowInsetsCompat.Type.displayCutout());view.setPadding(bars.left,bars.top,bars.right,bars.bottom);return insets;});
        }
        void show(){
            activity.getLifecycle().addObserver(this);dialog.show();Window window=dialog.getWindow();
            if(window!=null){window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));window.setLayout(-1,-1);window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);WindowCompat.setDecorFitsSystemWindows(window,false);WindowCompat.getInsetsController(window,window.getDecorView()).setAppearanceLightStatusBars(true);WindowCompat.getInsetsController(window,window.getDecorView()).setAppearanceLightNavigationBars(true);ViewCompat.requestApplyInsets(window.getDecorView());}
            load();checkSession();
        }
        private void checkSession(){
            if(dismissed)return;
            if(activity.isFinishing()||!active.getAsBoolean()){dialog.dismiss();return;}
            // Gateway discards callbacks for invalid sessions, so do not depend on a callback to close.
            main.postDelayed(sessionGuard,500);
        }
        private boolean valid(int expected){
            if(dismissed||expected!=revision||!dialog.isShowing())return false;
            if(activity.isFinishing()||!active.getAsBoolean()){dialog.dismiss();return false;}
            return true;
        }
        void load(){
            if(dismissed||!active.getAsBoolean()){dialog.dismiss();return;}
            if(request!=null)request.cancel();int expected=++revision;
            status.setText("사진을 불러오고 있어요");status.setVisibility(View.VISIBLE);retry.setVisibility(View.GONE);smaller.setEnabled(false);fit.setEnabled(false);larger.setEnabled(false);
            final boolean[] finished={false};
            Call<?> started=gateway.image(postId,new HealthGateway.Callback<byte[]>(){
                @Override public void onSuccess(byte[] bytes){
                    finished[0]=true;
                    if(!valid(expected))return;request=null;
                    Bitmap bitmap;try{BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,bounds);BitmapFactory.Options sampled=new BitmapFactory.Options();sampled.inSampleSize=1;while(Math.max(bounds.outWidth,bounds.outHeight)/sampled.inSampleSize>2400)sampled.inSampleSize*=2;bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length,sampled);}catch(RuntimeException|OutOfMemoryError failure){bitmap=null;}
                    if(bitmap==null){failed(expected);return;}photo.setImageBitmap(bitmap);photo.resetZoom();fit.setEnabled(true);status.setVisibility(View.GONE);
                }
                @Override public void onError(ApiError error){finished[0]=true;if(valid(expected)){request=null;failed(expected);}}
            });
            if(!finished[0]&&valid(expected))request=started;else if(started!=null&&dismissed)started.cancel();
        }
        private void failed(int expected){if(!valid(expected))return;status.setText("사진을 불러오지 못했어요");status.setVisibility(View.VISIBLE);retry.setVisibility(View.VISIBLE);}
        @Override public void onStop(LifecycleOwner owner){dialog.dismiss();}
        @Override public void onDestroy(LifecycleOwner owner){dialog.dismiss();}
        private void release(){if(dismissed)return;dismissed=true;revision++;main.removeCallbacks(sessionGuard);if(request!=null)request.cancel();request=null;photo.onZoomChanged(null);photo.setImageDrawable(null);activity.getLifecycle().removeObserver(this);}
    }
}
