package com.daniel.health.morrow;

import android.content.Intent;
import android.os.Bundle;
import android.widget.FrameLayout;
import androidx.appcompat.app.AppCompatActivity;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.ui.DesignUi;
import java.time.LocalDate;

/** Compatibility entry point; the same photo editor is also embedded in RecordActivity. */
public final class PhotoMealActivity extends AppCompatActivity implements PhotoMealFragment.Host {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!HealthGateway.get(this).hasSession()) { finish(); return; }
        DesignUi.Screen screen = DesignUi.screen(this);
        FrameLayout container = new FrameLayout(this); container.setId(R.id.photo_meal_container);
        screen.content.addView(container, new android.widget.LinearLayout.LayoutParams(-1, -2));
        if (savedInstanceState == null) {
            LocalDate date;
            try { date = LocalDate.parse(getIntent().getStringExtra("date")); }
            catch (Exception invalid) { date = LocalDate.now(); }
            getSupportFragmentManager().beginTransaction()
                    .add(R.id.photo_meal_container, PhotoMealFragment.newInstance(date,
                            getIntent().getStringExtra("mealType"), false), PhotoMealFragment.TAG).commitNow();
        }
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                PhotoMealFragment fragment = photo();
                if (fragment == null) finish(); else fragment.requestClose();
            }
        });
    }
    private PhotoMealFragment photo() {
        return (PhotoMealFragment) getSupportFragmentManager().findFragmentByTag(PhotoMealFragment.TAG);
    }
    @Override public void onPhotoStateChanged() { }
    @Override public void onPhotoFinished(boolean saved, boolean uncertain, LocalDate date) {
        if (saved || uncertain) {
            Intent result = new Intent();
            if (uncertain) result.putExtra("photoSaveUncertain", true).putExtra("photoRecordDate", date.toString());
            setResult(RESULT_OK, result);
        }
        finish();
    }
}
