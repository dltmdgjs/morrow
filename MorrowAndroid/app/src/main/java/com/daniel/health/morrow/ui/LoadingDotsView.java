package com.daniel.health.morrow.ui;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
/** Small custom loading indicator; stops animation when not visible. */
public final class LoadingDotsView extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private ValueAnimator animator;
    private float phase;
    public LoadingDotsView(Context context){super(context);paint.setColor(DesignUi.BLUE);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
    @Override protected void onAttachedToWindow(){super.onAttachedToWindow();update();}
    @Override protected void onDetachedFromWindow(){if(animator!=null)animator.cancel();super.onDetachedFromWindow();}
    @Override protected void onVisibilityChanged(View changed,int visibility){super.onVisibilityChanged(changed,visibility);update();}
    private void update(){if(isAttachedToWindow() && isShown()){if(animator==null){animator=ValueAnimator.ofFloat(0,3);animator.setDuration(1100);animator.setRepeatCount(ValueAnimator.INFINITE);animator.addUpdateListener(v->{phase=(float)v.getAnimatedValue();invalidate();});}if(!animator.isStarted())animator.start();}else if(animator!=null)animator.cancel();}
    @Override protected void onDraw(Canvas c){float r=getWidth()/12f;for(int i=0;i<3;i++){paint.setAlpha((int)(80+175*Math.max(0,1-Math.abs(phase-i))));c.drawCircle(getWidth()*(i+1)/4f,getHeight()/2f,r,paint);}}
}
