package com.daniel.health.morrow.ui;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import androidx.core.view.ViewCompat;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Custom community list gestures. Refresh never starts until a top-origin pull is released. */
@SuppressLint("ViewConstructor") // Programmatic-only: each pane requires its account-bound refresh callbacks.
public final class CommunityScrollPane extends FrameLayout {
    private final PullScroll scroll;
    private final FrameLayout indicator,top;
    private final IconView refreshIcon;
    private final BooleanSupplier allowed;
    private final Runnable refresh;
    private ObjectAnimator spinner;
    private boolean active,busy,refreshing,released,topShown;

    public CommunityScrollPane(Context context,String tagPrefix,BooleanSupplier allowed,Runnable refresh){
        super(context);this.allowed=Objects.requireNonNull(allowed);this.refresh=Objects.requireNonNull(refresh);
        setClipChildren(false);setTag(tagPrefix+"-pane");
        scroll=new PullScroll(context);scroll.setTag(tagPrefix+"-scroll");scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        addView(scroll,new LayoutParams(-1,-1));
        indicator=new FrameLayout(context);indicator.setTag(tagPrefix+"-pull-indicator");
        indicator.setBackground(round(context,WHITE,24,LINE));indicator.setElevation(d(4));
        indicator.setContentDescription("아래로 당겨 새로고침");indicator.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        refreshIcon=new IconView(context,"refresh",BLUE);indicator.addView(refreshIcon,new LayoutParams(d(22),d(22),Gravity.CENTER));
        LayoutParams progress=new LayoutParams(d(40),d(40),Gravity.TOP|Gravity.CENTER_HORIZONTAL);progress.topMargin=d(8);
        addView(indicator,progress);indicator.setVisibility(GONE);
        top=new FrameLayout(context);top.setTag(tagPrefix+"-scroll-top");top.setBackground(round(context,WHITE,24,LINE));
        top.setElevation(d(5));top.setContentDescription("맨 위로");top.setClickable(true);top.setFocusable(true);
        IconView arrow=new IconView(context,"back",BLUE);arrow.setRotation(90f);
        arrow.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        top.addView(arrow,new LayoutParams(d(23),d(23),Gravity.CENTER));
        LayoutParams jump=new LayoutParams(d(48),d(48),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);jump.bottomMargin=d(16);
        addView(top,jump);top.setVisibility(GONE);top.setAlpha(0f);
        top.setOnClickListener(view->{if(!eligible()){updateTop();return;}if(motion())scroll.smoothScrollTo(0,0);else scroll.scrollTo(0,0);});
        ViewCompat.addAccessibilityAction(scroll,"새로고침",(view,args)->requestRefresh());
    }
    public ScrollView scroll(){return scroll;}
    /** Loading blocks duplicate gestures. Only user refreshes show the refresh indicator. */
    public void setBusy(boolean value){busy=value;if(!value){refreshing=false;resetPull();}else if(refreshing)showRefreshing();}
    public void setActive(boolean value){active=value;if(!value){refreshing=false;scroll.abortPull();resetPull();}updateTop();}
    public void release(){if(released)return;released=true;active=false;refreshing=false;scroll.abortPull();resetPull();hideTop();}

    private boolean eligible(){return !released&&active&&isAttachedToWindow()&&isShown()&&allowed.getAsBoolean();}
    private boolean requestRefresh(){
        if(!eligible()){refreshing=false;resetPull();return false;}if(busy)return false;
        busy=true;refreshing=true;showRefreshing();
        try{refresh.run();}catch(RuntimeException failure){busy=false;refreshing=false;resetPull();throw failure;}
        return true;
    }
    private void pull(float distance){
        if(!eligible()||busy)return;
        float drag=Math.min(d(64),Math.max(0,distance)*.45f);
        scroll.setTranslationY(Math.min(d(36),drag*.6f));
        indicator.setVisibility(VISIBLE);indicator.setAlpha(Math.min(1,drag/d(24)));
        indicator.setTranslationY(drag*.45f);refreshIcon.setRotation(Math.min(240,distance/d(72)*240));
        indicator.setContentDescription(distance>=d(72)?"놓으면 새로고침":"아래로 당겨 새로고침");
    }
    private void showRefreshing(){
        scroll.setTranslationY(0f);indicator.setTranslationY(0f);indicator.setAlpha(1f);indicator.setVisibility(VISIBLE);
        indicator.setContentDescription("새로고침 중");
        if(spinner==null&&motion()){
            spinner=ObjectAnimator.ofFloat(refreshIcon,View.ROTATION,0f,360f);spinner.setDuration(850);
            spinner.setRepeatCount(ValueAnimator.INFINITE);spinner.setInterpolator(new LinearInterpolator());spinner.start();
        }
    }
    private void resetPull(){
        if(scroll!=null)scroll.setTranslationY(0f);
        if(spinner!=null){spinner.cancel();spinner=null;}
        if(indicator!=null){indicator.setVisibility(GONE);indicator.setTranslationY(0f);indicator.setAlpha(1f);}
        if(refreshIcon!=null)refreshIcon.setRotation(0f);
    }
    private void updateTop(){
        if(top==null||scroll==null)return;
        boolean show=eligible()&&scroll.getScrollY()>=Math.max(d(240),scroll.getHeight()*.65f);
        if(show==topShown)return;topShown=show;top.animate().cancel();
        if(show){top.setVisibility(VISIBLE);if(motion())top.animate().alpha(1f).setDuration(140).start();else top.setAlpha(1f);}
        else if(motion()&&top.getVisibility()==VISIBLE){top.animate().alpha(0f).setDuration(120).withEndAction(()->{if(!topShown)top.setVisibility(GONE);}).start();}
        else{top.setAlpha(0f);top.setVisibility(GONE);}
    }
    private void hideTop(){if(top==null)return;topShown=false;top.animate().cancel();top.setAlpha(0f);top.setVisibility(GONE);}
    @Override protected void onVisibilityChanged(View view,int visibility){super.onVisibilityChanged(view,visibility);if(!isShown()){if(scroll!=null)scroll.abortPull();refreshing=false;resetPull();hideTop();}else updateTop();}
    @Override protected void onWindowVisibilityChanged(int visibility){super.onWindowVisibilityChanged(visibility);if(visibility!=VISIBLE){if(scroll!=null)scroll.abortPull();refreshing=false;resetPull();hideTop();}else updateTop();}
    @Override protected void onDetachedFromWindow(){if(scroll!=null)scroll.abortPull();refreshing=false;resetPull();hideTop();super.onDetachedFromWindow();}
    private int d(int value){return dp(getContext(),value);}
    private static boolean motion(){return ValueAnimator.areAnimatorsEnabled();}

    private final class PullScroll extends ScrollView {
        private final int slop;
        private float startX,startY,distance;
        private boolean fromTop,pulling,rejected,tapCandidate;
        PullScroll(Context context){super(context);slop=ViewConfiguration.get(context).getScaledTouchSlop();}
        private void begin(MotionEvent event){startX=event.getX();startY=event.getY();distance=0;pulling=false;rejected=false;tapCandidate=true;fromTop=eligible()&&!busy&&!canScrollVertically(-1);}
        private boolean claim(MotionEvent event){
            float dx=event.getX()-startX,dy=event.getY()-startY;
            if(Math.abs(dx)>slop||Math.abs(dy)>slop)tapCandidate=false;
            if(!fromTop||rejected||!eligible()||busy)return false;
            if(!pulling&&Math.abs(dx)>slop&&Math.abs(dx)>Math.abs(dy)){rejected=true;return false;}
            if(!pulling&&dy< -slop){rejected=true;return false;}
            if(!pulling&&dy>slop&&dy>Math.abs(dx)*1.2f){pulling=true;getParent().requestDisallowInterceptTouchEvent(true);}
            if(pulling){distance=Math.max(0,dy-slop);pull(distance);return true;}return false;
        }
        void abortPull(){fromTop=false;pulling=false;rejected=true;tapCandidate=false;distance=0;if(refreshing&&eligible())showRefreshing();else resetPull();}
        @Override public boolean onInterceptTouchEvent(MotionEvent event){
            int action=event.getActionMasked();if(action==MotionEvent.ACTION_DOWN)begin(event);
            if(event.getPointerCount()>1||action==MotionEvent.ACTION_POINTER_DOWN){abortPull();return false;}
            if(action==MotionEvent.ACTION_MOVE&&claim(event))return true;
            if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){if(!pulling)fromTop=false;}
            return super.onInterceptTouchEvent(event);
        }
        @Override public boolean onTouchEvent(MotionEvent event){
            int action=event.getActionMasked();if(action==MotionEvent.ACTION_DOWN)begin(event);
            if(event.getPointerCount()>1||action==MotionEvent.ACTION_POINTER_DOWN){boolean consumed=pulling;abortPull();return consumed||super.onTouchEvent(event);}
            if(action==MotionEvent.ACTION_MOVE&&claim(event))return true;
            if(action==MotionEvent.ACTION_UP&&pulling){boolean trigger=distance>=d(72);abortPull();if(trigger)requestRefresh();return true;}
            if(action==MotionEvent.ACTION_CANCEL){boolean consumed=pulling;abortPull();return consumed||super.onTouchEvent(event);}
            if(pulling&&!eligible()){abortPull();return true;}
            if(action==MotionEvent.ACTION_UP){
                if(tapCandidate&&Math.abs(event.getX()-startX)<=slop&&Math.abs(event.getY()-startY)<=slop)performClick();
                tapCandidate=false;
            }
            return super.onTouchEvent(event);
        }
        /** Normal taps retain ScrollView semantics; refresh is a separate accessibility action. */
        @Override public boolean performClick(){return super.performClick();}
        @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect){
            int normal=super.computeScrollDeltaToGetChildRectOnScreen(rect);
            if(!eligible()||getChildCount()==0)return normal;
            int height=getHeight(),safeHeight=height-getPaddingTop()-getPaddingBottom()-d(80);
            int destination=getScrollY()+normal;
            if(safeHeight<=0||rect.height()>safeHeight||destination<Math.max(d(240),height*.65f))return normal;
            // ScrollView normally reveals targets at the bottom edge, behind our floating arrow.
            // Reserve the arrow's 64dp footprint plus 16dp spacing only for focus/reveal requests.
            int safeBottom=destination+height-getPaddingBottom()-d(80);
            if(rect.bottom>safeBottom)destination+=rect.bottom-safeBottom;
            int limit=Math.max(0,getChildAt(0).getBottom()-height+getPaddingBottom());
            return Math.min(limit,Math.max(0,destination))-getScrollY();
        }
        @Override protected void onScrollChanged(int x,int y,int oldX,int oldY){super.onScrollChanged(x,y,oldX,oldY);updateTop();}
        @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight){super.onSizeChanged(width,height,oldWidth,oldHeight);updateTop();}
    }
}
