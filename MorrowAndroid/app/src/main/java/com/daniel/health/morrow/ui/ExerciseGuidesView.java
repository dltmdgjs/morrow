package com.daniel.health.morrow.ui;

import android.app.Activity;
import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.view.ViewCompat;
import com.daniel.health.morrow.data.ExerciseGuides;
import java.util.ArrayList;
import java.util.List;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Native, source-backed references. Programmatic-only view requires a verified response payload. */
@SuppressLint("ViewConstructor")
public final class ExerciseGuidesView extends LinearLayout {
    public ExerciseGuidesView(Context context, ExerciseGuides guides, Runnable retry) {
        super(context); setOrientation(VERTICAL); setTag("exercise-guides");
        if (guides == null || guides.status == ExerciseGuides.Status.NO_MATCH
                || guides.status == ExerciseGuides.Status.NOT_CONFIGURED) { setVisibility(GONE); return; }
        if (guides.status == ExerciseGuides.Status.UNAVAILABLE) {
            setPadding(0, dp(context, 12), 0, 0);
            TextView notice = text(context, "자세 영상을 잠시 불러오지 못했어요.", 12, MUTED, false);
            notice.setTag("exercise-guides-unavailable"); addView(notice);
            if (retry != null) {
                ActionButton button = button(context, "영상 다시 불러오기", false, retry);
                button.setTag("exercise-guides-retry"); add(this, button, 4);
            }
            return;
        }
        setPadding(0, dp(context, 16), 0, 0);
        TextView heading = text(context, "운동 자세 참고", 13, BLUE, true);
        ViewCompat.setAccessibilityHeading(heading, true); addView(heading);
        add(this, text(context, "공식 영상에서 동작을 확인해 보세요.", 12, MUTED, false), 5);
        for (int i = 0; i < guides.exercises.size(); i++) card(context, guides.exercises.get(i), i);
        TextView caution = text(context, "통증이 있으면 중단하고 전문가와 상담하세요.", 11, MUTED, false);
        add(this, caution, 10);
    }

    private void card(Context context, ExerciseGuides.Exercise exercise, int index) {
        LinearLayout card = column(context); card.setTag("exercise-guide-card-" + index);
        card.setPadding(dp(context, 14), dp(context, 14), dp(context, 14), dp(context, 10));
        card.setBackground(round(context, SOFT, 16, 0));
        LinearLayout header = row(context);
        IconView icon = new IconView(context, "activity", BLUE);
        icon.setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8));
        icon.setBackground(round(context, WHITE, 12, 0));
        header.addView(icon, new LinearLayout.LayoutParams(dp(context, 42), dp(context, 42)));
        TextView title = text(context, exercise.title, 15, INK, true); title.setTag("exercise-guide-title-" + index);
        ViewCompat.setAccessibilityHeading(title, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1);
        titleParams.leftMargin = dp(context, 10); header.addView(title, titleParams); card.addView(header);

        if (!exercise.bodyPart.isEmpty() || !exercise.equipment.isEmpty()) {
            LinearLayout chips = column(context);
            // Stacked small chips remain readable at large font scales and on narrow devices.
            if (!exercise.bodyPart.isEmpty()) chip(context, chips, "운동 부위 · " + exercise.bodyPart);
            if (!exercise.equipment.isEmpty()) chip(context, chips, "기구 · " + exercise.equipment);
            add(card, chips, 8);
        }
        List<String> metadata = new ArrayList<>();
        if (!exercise.sets.isEmpty()) metadata.add("세트 · " + exercise.sets);
        if (!exercise.repetitions.isEmpty()) metadata.add("반복 · " + exercise.repetitions);
        // Provider video length is not an exercise prescription or recommended training duration.
        if (!exercise.duration.isEmpty()) metadata.add("재생시간 · " + exercise.duration);
        if (!metadata.isEmpty()) add(card, text(context, String.join("\n", metadata), 12, MUTED, false), 10);
        if (!exercise.description.isEmpty()) {
            TextView description = text(context, exercise.description, 13, INK, false);
            description.setTextIsSelectable(true);
            add(card, description, 10);
        }
        ActionButton video = button(context, "자세 영상 보기", true, () -> open(context, exercise.videoUrl, true));
        video.setTag("exercise-guide-video-" + index);
        video.setContentDescription(exercise.title + " 자세 영상 보기 · 외부 앱에서 열기");
        add(card, video, 12);
        ActionButton source = button(context, "출처 · " + exercise.source + " ↗", false,
                () -> open(context, exercise.sourceUrl, false));
        source.setTag("exercise-guide-source-" + index);
        source.setContentDescription("국민체력100 공공데이터 출처 보기 · 외부 브라우저에서 열기");
        source.setTone(SOFT, MUTED, 0); source.setTextSize(11); add(card, source, 0);
        add(this, card, 10);
    }

    private static void chip(Context context, LinearLayout parent, String label) {
        TextView chip = text(context, label, 11, BLUE, false);
        chip.setPadding(dp(context, 9), dp(context, 6), dp(context, 9), dp(context, 6));
        chip.setBackground(round(context, WHITE, 8, 0));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.topMargin = dp(context, 4); parent.addView(chip, params);
    }

    private static void open(Context context, String url, boolean video) {
        String safe = ExerciseGuides.safePublicUrl(url);
        if (safe == null) return;
        Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(safe)).addCategory(Intent.CATEGORY_BROWSABLE);
        if (!(context instanceof Activity)) browser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { context.startActivity(browser); return; }
        catch (ActivityNotFoundException | SecurityException unavailable) { /* Try the system video handler. */ }
        if (video) {
            Intent player = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(safe), "video/*");
            if (!(context instanceof Activity)) player.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { context.startActivity(player); return; }
            catch (ActivityNotFoundException | SecurityException unavailable) { /* No app can open it. */ }
        }
        Toast.makeText(context, "링크를 열 수 있는 앱이 없어요.", Toast.LENGTH_SHORT).show();
    }
}
