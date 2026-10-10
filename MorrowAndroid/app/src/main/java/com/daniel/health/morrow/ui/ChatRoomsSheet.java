package com.daniel.health.morrow.ui;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.gson.JsonObject;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import static com.daniel.health.morrow.data.Jsons.*;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** On-demand room picker; never fetches data or mutates a conversation by itself. */
public final class ChatRoomsSheet extends LinearLayout {
    public interface Listener {
        void onOpen(long id,String title);
        void onDelete(long id);
        void onRefresh();
        void onMore();
    }
    private final Listener listener;
    private BottomSheetDialog dialog;
    private String snapshot;
    private int revision;
    /** Preview-only constructor; real screens supply their explicit room actions. */
    public ChatRoomsSheet(Context context){this(context,new Listener(){
        public void onOpen(long id,String title){}
        public void onDelete(long id){}
        public void onRefresh(){}
        public void onMore(){}
    });}
    public ChatRoomsSheet(Context context,Listener listener){
        super(context);this.listener=listener;setOrientation(VERTICAL);setTag("chat-rooms-sheet");
    }
    public BottomSheetDialog open(){
        dialog=SheetSupport.open(getContext(),"채팅 목록",null,this);return dialog;
    }
    public void update(List<JsonObject> rooms,boolean loading,boolean hasMore,String error,boolean blocked){
        String next=loading+"|"+hasMore+"|"+blocked+"|"+error+"|"+rooms;
        if(next.equals(snapshot))return; // Health/mission updates must not reset scroll or focus.
        snapshot=next;int change=++revision;
        ScrollView scroll=containingScroll();int position=scroll==null?0:scroll.getScrollY();
        View focus=findFocus();Object focusedTag=focus==null?null:focus.getTag();
        removeAllViews();Context context=getContext();boolean busy=loading || blocked;
        LinearLayout toolbar=row(context);
        TextView summary=text(context,loading?"불러오는 중":"최근 채팅",13,MUTED,true);
        if(loading)summary.setTag("chat-rooms-loading");
        toolbar.addView(summary,new LayoutParams(0,-2,1));
        View refresh=icon(context,"refresh","채팅 목록 새로고침",listener::onRefresh);refresh.setTag("chat-rooms-refresh");refresh.setEnabled(!busy);refresh.setAlpha(busy?.4f:1);
        toolbar.addView(refresh,new LayoutParams(dp(context,48),dp(context,48)));addView(toolbar);
        if(error!=null && !error.isEmpty()){
            TextView failure=text(context,error,13,0xff9B4033,false);failure.setTag("chat-rooms-error");add(this,failure,8);
        }
        if(rooms.isEmpty() && !loading && (error==null || error.isEmpty())){
            LinearLayout empty=column(context);empty.setTag("chat-rooms-empty");
            empty.addView(text(context,"아직 채팅이 없습니다.",15,INK,true));
            add(empty,text(context,"새 채팅이나 추천 항목으로 대화를 시작하세요.",13,MUTED,false),8);add(this,empty,16);
        }
        for(JsonObject room:rooms){
            long roomId=id(room);if(roomId<=0)continue;
            String title=str(room,"title","채팅");
            LinearLayout line=row(context);line.setPadding(dp(context,12),dp(context,6),dp(context,4),dp(context,6));line.setBackground(round(context,BG,14,0));
            LinearLayout words=column(context);words.setMinimumHeight(dp(context,48));words.setGravity(Gravity.CENTER_VERTICAL);
            TextView name=text(context,title,14,INK,true);name.setMaxLines(2);name.setEllipsize(TextUtils.TruncateAt.END);words.addView(name);
            String updated=date(str(room,"updatedAt"));if(!updated.isEmpty())add(words,text(context,updated,11,MUTED,false),5);
            words.setTag("chat-room-open-"+roomId);words.setContentDescription("채팅 열기 "+title);words.setFocusable(true);ViewCompat.setScreenReaderFocusable(words,true);
            words.setOnClickListener(v->listener.onOpen(roomId,title));words.setEnabled(!busy);words.setAlpha(busy?.55f:1);
            line.addView(words,new LayoutParams(0,-2,1));
            View delete=icon(context,"trash","채팅 삭제 "+title,()->listener.onDelete(roomId));delete.setTag("chat-room-delete-"+roomId);delete.setEnabled(!busy);delete.setAlpha(busy?.4f:1);
            line.addView(delete,new LayoutParams(dp(context,48),dp(context,48)));add(this,line,8);
        }
        if(hasMore){
            ActionButton more=button(context,"이전 채팅 더 보기",false,listener::onMore);more.setTag("chat-rooms-more");more.setEnabled(!busy);add(this,more,12);
        }
        TextView legacy=text(context,"이전 버전 대화 보기",12,MUTED,false);legacy.setMinHeight(dp(context,48));legacy.setGravity(Gravity.CENTER_VERTICAL);
        legacy.setTag("chat-rooms-legacy");legacy.setContentDescription("이전 버전 대화 보기");legacy.setFocusable(true);legacy.setEnabled(!busy);
        legacy.setOnClickListener(v->listener.onOpen(0,"이전 대화"));add(this,legacy,12);
        post(()->{
            if(change!=revision)return;
            resize();ScrollView current=containingScroll();if(current!=null)current.scrollTo(0,position);
            if(focusedTag!=null){View restored=findViewWithTag(focusedTag);if(restored!=null && restored.isEnabled())restored.requestFocus();}
            // Unchanged snapshots preserve the existing accessibility node above. After
            // actual content changes, let the screen reader choose focus rather than forcing it.
        });
    }
    private void resize(){
        if(dialog==null || !dialog.isShowing() || !(getParent() instanceof View))return;
        FrameLayout sheet=dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if(sheet==null)return;
        View page=(View)getParent();int maximum=Math.round(getResources().getDisplayMetrics().heightPixels*.88f);
        // A list arriving after the sheet opens must use its new natural height, not the
        // old loading layout. Keep the surrounding ScrollView for long paginated lists.
        if(sheet.getWidth()>0)page.measure(MeasureSpec.makeMeasureSpec(sheet.getWidth(),MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
        int height=page.getMeasuredHeight();if(height>0){sheet.getLayoutParams().height=Math.min(height,maximum);sheet.requestLayout();}
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
    }
    private ScrollView containingScroll(){
        android.view.ViewParent parent=getParent();while(parent instanceof View){if(parent instanceof ScrollView)return (ScrollView)parent;parent=parent.getParent();}return null;
    }
    private static View icon(Context context,String name,String description,Runnable action){
        FrameLayout button=new FrameLayout(context);button.addView(new IconView(context,name,MUTED),new FrameLayout.LayoutParams(dp(context,20),dp(context,20),Gravity.CENTER));
        button.setContentDescription(description);button.setFocusable(true);button.setOnClickListener(v->action.run());ViewCompat.setScreenReaderFocusable(button,true);return button;
    }
    private static String date(String value){
        if(value.isEmpty())return "";
        DateTimeFormatter format=DateTimeFormatter.ofPattern("M월 d일 HH:mm");
        try{return OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.of("Asia/Seoul")).format(format);}
        catch(java.time.format.DateTimeParseException noOffset){
            try{return LocalDateTime.parse(value).format(format);}
            catch(java.time.format.DateTimeParseException invalid){return value.replace("T"," ").split("\\.")[0];}
        }
    }
}
