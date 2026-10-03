package com.daniel.health.morrow;

import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import androidx.appcompat.app.AppCompatActivity;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.ui.OrbitView;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Value first, then account connection. A remembered account is always validated by AuthActivity. */
public final class WelcomeActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Explicit safe preview route used by screenshot tooling; no session is read or restored.
        if (getIntent().getBooleanExtra("design_preview", false)) { startActivity(new Intent(this, MainActivity.class)); finish(); return; }
        if (HealthGateway.get(this).hasSession()) { startActivity(new Intent(this, AuthActivity.class)); finish(); return; }
        LinearLayout page = screen(this).content;
        page.addView(text(this,"morrow",28,INK,true));
        add(page,text(this,"식사부터 운동까지,\n한곳에서 관리하세요.",28,INK,true),34);
        add(page,text(this,"섭취량과 목표를 확인하고\n건강 코치에게 필요한 정보를 물어보세요.",15,MUTED,false),16);
        page.addView(new OrbitView(this),new LinearLayout.LayoutParams(-1,dp(this,190)));
        add(page,button(this,"계정 만들기",true,()->startActivity(new Intent(this,AuthActivity.class).putExtra("sign_up",true))),24);
        add(page,button(this,"로그인",false,()->startActivity(new Intent(this,AuthActivity.class))),10);
        add(page,text(this,"기존 계정으로 로그인하면 저장한 기록을 불러옵니다.",12,MUTED,false),18);
    }
}
