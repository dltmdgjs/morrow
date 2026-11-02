package com.daniel.health.morrow;

import android.content.Intent;
import android.os.Bundle;
import android.widget.FrameLayout;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.daniel.health.morrow.data.RecordSaveEvent;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.function.BooleanSupplier;

/** Compatibility entry point; the same photo editor is also embedded in RecordActivity. */
public final class PhotoMealActivity extends AppCompatActivity implements PhotoMealFragment.Host {
    private Completion completion;
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        HealthGateway gateway = HealthGateway.get(this);
        if (!gateway.hasSession()) { finish(); return; }
        completion = new ViewModelProvider(this).get(Completion.class);
        if (completion.session == null) completion.session = gateway.sessionValidity();
        if (!completion.session.getAsBoolean()) { finish(); return; }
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
    @Override public void onPhotoSaveFeedback(JsonObject feedback) {
        if (completion != null && completion.session.getAsBoolean())
            completion.feedback = feedback == null ? null : feedback.deepCopy();
    }
    @Override public void onPhotoFinished(boolean saved, boolean uncertain, LocalDate date) {
        if (completion == null || !completion.session.getAsBoolean()) { setResult(RESULT_CANCELED); finish(); return; }
        if (saved || uncertain) {
            Intent result = new Intent();
            if (uncertain) result.putExtra("photoSaveUncertain", true).putExtra("photoRecordDate", date.toString());
            else {
                if (completion.event == null) completion.event = RecordSaveEvent.confirmed("FOOD", "CREATED", date, completion.feedback);
                result.putExtra(RecordSaveEvent.RESULT_EXTRA, completion.event.toJson());
            }
            setResult(RESULT_OK, result);
        }
        finish();
    }
    /** Transient completion only; never persists account data in saved-instance bundles. */
    public static final class Completion extends ViewModel {
        BooleanSupplier session;
        JsonObject feedback;
        RecordSaveEvent event;
    }
}
