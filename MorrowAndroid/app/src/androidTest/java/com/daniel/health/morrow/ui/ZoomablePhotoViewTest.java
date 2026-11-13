package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.MotionEvent;
import android.view.View;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.R;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Synthetic pixels in a detached view. Never reads a photo, account, preferences, or network. */
@RunWith(AndroidJUnit4.class)
public final class ZoomablePhotoViewTest {
    private Context context;
    @Before public void isolatedPackageOnly(){
        Context target=InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e",target.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        context=new ContextThemeWrapper(target,R.style.Theme_Morrow);
    }
    @Test public void initialImageFitsInsideTheViewportAndCanReturnToFit(){main(()->{
        Bitmap image=image(1000,500);ZoomablePhotoView view=view(image,320,480);
        assertEquals(1f,view.relativeScale(),.001f);RectF initial=bounds(view);assertEquals(320,initial.width(),.01f);assertEquals(160,initial.height(),.01f);assertEquals(160,initial.top,.01f);
        view.zoomIn();assertEquals(1.5f,view.relativeScale(),.01f);view.resetZoom();assertEquals(initial,bounds(view));assertEquals(Color.rgb(55,145,120),image.getPixel(500,250));view.setImageDrawable(null);image.recycle();
    });}
    @Test public void zoomControlsHaveFiniteBoundsAndNeverShrinkBelowFit(){main(()->{
        Bitmap image=image(800,1200);ZoomablePhotoView view=view(image,320,480);AtomicInteger changes=new AtomicInteger();view.onZoomChanged(changes::incrementAndGet);
        for(int i=0;i<20;i++)view.zoomIn();assertEquals(4f,view.relativeScale(),.001f);assertCoveredOrCentered(view);
        for(int i=0;i<20;i++)view.zoomOut();assertEquals(1f,view.relativeScale(),.001f);assertTrue(changes.get()>0);assertCoveredOrCentered(view);view.setImageDrawable(null);image.recycle();
    });}
    @Test public void draggingAZoomedImageDoesNotExposeBlankEdges(){main(()->{
        Bitmap image=image(1200,800);ZoomablePhotoView view=view(image,320,480);for(int i=0;i<4;i++)view.zoomIn();float scale=view.relativeScale();
        long down=SystemClock.uptimeMillis();touch(view,down,down,MotionEvent.ACTION_DOWN,160,240);touch(view,down,down+30,MotionEvent.ACTION_MOVE,300,450);touch(view,down,down+60,MotionEvent.ACTION_MOVE,900,1000);touch(view,down,down+90,MotionEvent.ACTION_UP,900,1000);
        assertEquals(scale,view.relativeScale(),.001f);assertCoveredOrCentered(view);view.setImageDrawable(null);image.recycle();
    });}
    @Test public void replacingTheImageAndResizingResetTheOldTransform(){main(()->{
        Bitmap first=image(1000,500),second=image(500,1000);ZoomablePhotoView view=view(first,320,480);view.zoomIn();view.zoomIn();
        view.setImageBitmap(second);assertEquals(1f,view.relativeScale(),.001f);assertCoveredOrCentered(view);
        layout(view,480,320);assertEquals(1f,view.relativeScale(),.001f);assertCoveredOrCentered(view);view.setImageDrawable(null);first.recycle();second.recycle();
    });}
    @Test public void doubleTapTogglesZoomWithoutChangingTheUnderlyingPixels(){main(()->{
        Bitmap image=image(900,900);ZoomablePhotoView view=view(image,320,480);long now=SystemClock.uptimeMillis();
        tap(view,now,150,230);tap(view,now+100,150,230);assertTrue(view.relativeScale()>2f);assertCoveredOrCentered(view);
        tap(view,now+800,150,230);tap(view,now+900,150,230);assertEquals(1f,view.relativeScale(),.01f);assertEquals(Color.rgb(55,145,120),image.getPixel(0,0));view.setImageDrawable(null);image.recycle();
    });}
    private ZoomablePhotoView view(Bitmap image,int width,int height){ZoomablePhotoView view=new ZoomablePhotoView(context);view.setImageBitmap(image);layout(view,width,height);return view;}
    private static void layout(View view,int width,int height){view.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));view.layout(0,0,width,height);}
    private static Bitmap image(int width,int height){Bitmap image=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);image.eraseColor(Color.rgb(55,145,120));return image;}
    private static RectF bounds(ZoomablePhotoView view){RectF bounds=new RectF(0,0,view.getDrawable().getIntrinsicWidth(),view.getDrawable().getIntrinsicHeight());view.getImageMatrix().mapRect(bounds);return bounds;}
    private static void assertCoveredOrCentered(ZoomablePhotoView view){RectF b=bounds(view);if(b.width()>view.getWidth()+.1f){assertTrue(b.left<=.1f);assertTrue(b.right>=view.getWidth()-.1f);}else assertEquals(view.getWidth()/2f,b.centerX(),.1f);if(b.height()>view.getHeight()+.1f){assertTrue(b.top<=.1f);assertTrue(b.bottom>=view.getHeight()-.1f);}else assertEquals(view.getHeight()/2f,b.centerY(),.1f);}
    private static void tap(ZoomablePhotoView view,long time,float x,float y){touch(view,time,time,MotionEvent.ACTION_DOWN,x,y);touch(view,time,time+20,MotionEvent.ACTION_UP,x,y);}
    private static void touch(ZoomablePhotoView view,long down,long time,int action,float x,float y){MotionEvent event=MotionEvent.obtain(down,time,action,x,y,0);try{view.onTouchEvent(event);}finally{event.recycle();}}
    private static void main(Runnable action){InstrumentationRegistry.getInstrumentation().runOnMainSync(action);}
}
