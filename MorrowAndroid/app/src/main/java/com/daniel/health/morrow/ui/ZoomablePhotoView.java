package com.daniel.health.morrow.ui;

import android.content.Context;
import android.annotation.SuppressLint;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import androidx.appcompat.widget.AppCompatImageView;

/** One transient photo: fit, bounded pinch/double-tap zoom, and pan without changing its bytes. */
@SuppressLint("ViewConstructor") // Programmatic photo viewer only; never inflated from XML.
public final class ZoomablePhotoView extends AppCompatImageView {
    private static final float MAX_RELATIVE_SCALE=4f;
    private final Matrix transform=new Matrix();
    private final float[] values=new float[9];
    private final RectF mapped=new RectF();
    private final ScaleGestureDetector pinch;
    private final GestureDetector gestures;
    private float fit=1f;
    private Runnable changed=()->{};

    public ZoomablePhotoView(Context context){
        super(context);setScaleType(ScaleType.MATRIX);setFocusable(true);
        setContentDescription("사진. 두 손가락으로 확대하거나 두 번 눌러 확대할 수 있어요.");
        pinch=new ScaleGestureDetector(context,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            @Override public boolean onScale(ScaleGestureDetector detector){
                zoom(relativeScale()*detector.getScaleFactor(),detector.getFocusX(),detector.getFocusY());return true;
            }
        });
        gestures=new GestureDetector(context,new GestureDetector.SimpleOnGestureListener(){
            @Override public boolean onDown(MotionEvent event){return getDrawable()!=null;}
            @Override public boolean onSingleTapConfirmed(MotionEvent event){return performClick();}
            @Override public boolean onDoubleTap(MotionEvent event){
                if(relativeScale()>1.05f)resetZoom();else zoom(2.5f,event.getX(),event.getY());return true;
            }
            @Override public boolean onScroll(MotionEvent down,MotionEvent current,float dx,float dy){
                if(pinch.isInProgress()||relativeScale()<=1.001f)return false;
                transform.postTranslate(-dx,-dy);apply();return true;
            }
        });
    }
    public void onZoomChanged(Runnable listener){changed=listener==null?()->{}:listener;}
    public float relativeScale(){
        if(transform==null||fit<=0)return 1f;
        transform.getValues(values);return values[Matrix.MSCALE_X]/fit;
    }
    public void zoomIn(){zoom(relativeScale()*1.5f,getWidth()/2f,getHeight()/2f);}
    public void zoomOut(){zoom(relativeScale()/1.5f,getWidth()/2f,getHeight()/2f);}
    public void resetZoom(){
        if(transform==null)return;
        Drawable image=getDrawable();int width=getWidth()-getPaddingLeft()-getPaddingRight();
        int height=getHeight()-getPaddingTop()-getPaddingBottom();
        if(image==null||image.getIntrinsicWidth()<=0||image.getIntrinsicHeight()<=0||width<=0||height<=0)return;
        fit=Math.min(width/(float)image.getIntrinsicWidth(),height/(float)image.getIntrinsicHeight());
        transform.setScale(fit,fit);apply();
    }
    @Override public void setImageDrawable(Drawable image){super.setImageDrawable(image);if(transform!=null)resetZoom();}
    @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight){super.onSizeChanged(width,height,oldWidth,oldHeight);resetZoom();}
    private void zoom(float relative,float x,float y){
        if(getDrawable()==null||!Float.isFinite(relative))return;
        float current=relativeScale();if(current<=0)return;
        float target=Math.max(1f,Math.min(MAX_RELATIVE_SCALE,relative));
        transform.postScale(target/current,target/current,x-getPaddingLeft(),y-getPaddingTop());apply();
    }
    private void apply(){
        Drawable image=getDrawable();if(image==null)return;
        int width=getWidth()-getPaddingLeft()-getPaddingRight(),height=getHeight()-getPaddingTop()-getPaddingBottom();
        mapped.set(0,0,image.getIntrinsicWidth(),image.getIntrinsicHeight());transform.mapRect(mapped);
        float dx=mapped.width()<=width?(width-mapped.width())/2f-mapped.left:mapped.left>0?-mapped.left:mapped.right<width?width-mapped.right:0;
        float dy=mapped.height()<=height?(height-mapped.height())/2f-mapped.top:mapped.top>0?-mapped.top:mapped.bottom<height?height-mapped.bottom:0;
        transform.postTranslate(dx,dy);setImageMatrix(transform);changed.run();
    }
    @SuppressLint("ClickableViewAccessibility") // GestureDetector calls performClick only for a confirmed single tap.
    @Override public boolean onTouchEvent(MotionEvent event){
        if(getDrawable()==null)return false;
        if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(event.getPointerCount()>1||relativeScale()>1.001f);
        pinch.onTouchEvent(event);gestures.onTouchEvent(event);return true;
    }
    @Override public boolean performClick(){super.performClick();return true;}
}
