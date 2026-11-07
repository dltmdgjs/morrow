package com.daniel.health.morrow.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import java.util.Objects;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Feed selectors and quiet, equally sized actions without a separate heading row. */
@SuppressLint("ViewConstructor")
public final class CommunityFeedToolbar extends LinearLayout {
    private final CommunityFeedFilter feedView,category;

    public CommunityFeedToolbar(Context context,CommunityFeedFilter feedView,
            CommunityFeedFilter category,Runnable compose,Runnable manage){
        super(context);
        this.feedView=Objects.requireNonNull(feedView);this.category=Objects.requireNonNull(category);
        setTag("community-feed-toolbar");setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);
        setPadding(d(20),d(10),d(20),d(4));setBaselineAligned(false);

        // Share the remaining width instead of squeezing one label behind a fixed category width.
        feedView.setPadding(0,0,d(4),0);category.setPadding(d(4),0,0,0);
        addView(feedView,new LayoutParams(0,-2,1));
        addView(category,new LayoutParams(0,-2,1));

        IconButton write=action(context,"pencil","글 작성","community-compose",compose);
        LayoutParams writePosition=new LayoutParams(d(48),d(48));writePosition.leftMargin=d(8);
        addView(write,writePosition);
        IconButton management=action(context,"more","커뮤니티 관리","community-manage",manage);
        LayoutParams managementPosition=new LayoutParams(d(48),d(48));managementPosition.leftMargin=d(4);
        addView(management,managementPosition);
    }

    public CommunityFeedFilter viewFilter(){return feedView;}
    public CommunityFeedFilter categoryFilter(){return category;}

    private IconButton action(Context context,String icon,String label,String tag,Runnable action){
        IconButton button=new IconButton(context,icon,label,Objects.requireNonNull(action));
        button.setTag(tag);
        View image=button.getChildAt(0);image.setTag(tag+"-icon");
        image.setLayoutParams(new FrameLayout.LayoutParams(d(21),d(21),Gravity.CENTER));
        return button;
    }
    private int d(int value){return dp(getContext(),value);}
}
