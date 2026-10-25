package com.daniel.health.morrow;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.FrameLayout;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.ui.CommunityScreen;
import static com.daniel.health.morrow.ui.DesignUi.BG;

/** Authenticated full-page post detail. The feed Activity remains intact underneath. */
public final class CommunityPostActivity extends AppCompatActivity {
    public static final String POST_ID="communityPostId";
    public static final String POST_CHANGED="communityPostChanged",PLANS_CHANGED="communityPlansChanged";
    private CommunityScreen screen;private boolean postChanged,plansChanged;
    private final ActivityResultLauncher<String> photo=registerForActivityResult(new ActivityResultContracts.GetContent(),uri->{if(uri!=null&&screen!=null)screen.setPhoto(uri);});
    public static Intent intent(Context context,long postId){return new Intent(context,CommunityPostActivity.class).putExtra(POST_ID,postId);}
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);HealthGateway health=HealthGateway.get(this);long postId=getIntent().getLongExtra(POST_ID,0);
        if(!health.hasSession()||postId<=0){finish();return;}
        if(saved!=null){postChanged=saved.getBoolean(POST_CHANGED);plansChanged=saved.getBoolean(PLANS_CHANGED);}
        WindowCompat.setDecorFitsSystemWindows(getWindow(),false);FrameLayout root=new FrameLayout(this);root.setBackgroundColor(BG);setContentView(root);
        WindowCompat.getInsetsController(getWindow(),root).setAppearanceLightStatusBars(true);WindowCompat.getInsetsController(getWindow(),root).setAppearanceLightNavigationBars(true);
        ViewCompat.setOnApplyWindowInsetsListener(root,(view,insets)->{Insets bars=insets.getInsets(WindowInsetsCompat.Type.systemBars()|WindowInsetsCompat.Type.displayCutout());Insets ime=insets.getInsets(WindowInsetsCompat.Type.ime());view.setPadding(bars.left,bars.top,bars.right,Math.max(bars.bottom,ime.bottom));return insets;});
        screen=CommunityScreen.postDetail(this,health,()->photo.launch("image/*"),()->{setResult(RESULT_CANCELED);finish();},()->{postChanged=true;updateResult();},()->{plansChanged=true;updateResult();},postId,this::finish);
        root.addView(screen,new FrameLayout.LayoutParams(-1,-1));getOnBackPressedDispatcher().addCallback(this,new OnBackPressedCallback(true){@Override public void handleOnBackPressed(){finish();}});
        if(postChanged||plansChanged)updateResult();
    }
    private void updateResult(){setResult(RESULT_OK,new Intent().putExtra(POST_ID,getIntent().getLongExtra(POST_ID,0)).putExtra(POST_CHANGED,postChanged).putExtra(PLANS_CHANGED,plansChanged));}
    @Override protected void onResume(){super.onResume();if(screen!=null)screen.onVisible(true);}
    @Override protected void onStop(){if(screen!=null)screen.onVisible(false);super.onStop();}
    @Override protected void onDestroy(){if(screen!=null)screen.release();super.onDestroy();}
    @Override protected void onSaveInstanceState(Bundle saved){saved.putBoolean(POST_CHANGED,postChanged);saved.putBoolean(PLANS_CHANGED,plansChanged);super.onSaveInstanceState(saved);}
}
