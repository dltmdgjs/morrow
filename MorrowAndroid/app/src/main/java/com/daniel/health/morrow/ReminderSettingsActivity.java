package com.daniel.health.morrow;

import android.Manifest;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.reminders.LocalReminderManager;
import com.daniel.health.morrow.reminders.ReminderPolicy;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.IconButton;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Device-local, explicit opt-in reminders. This screen never requests health records or AI. */
public final class ReminderSettingsActivity extends AppCompatActivity {
    private final Map<ReminderPolicy.Kind, ToggleRow> toggles = new EnumMap<>(ReminderPolicy.Kind.class);
    private final Map<ReminderPolicy.Kind, ActionButton> times = new EnumMap<>(ReminderPolicy.Kind.class);
    private HealthGateway api;
    private LocalReminderManager reminders;
    private BooleanSupplier accountSession = () -> false;
    private ReminderPolicy.Kind awaitingPermission;
    private LinearLayout permissionNotice;
    private TextView feedback;
    private Dialog timeDialog;

    private final ActivityResultLauncher<String> permission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                ReminderPolicy.Kind kind = awaitingPermission;
                awaitingPermission = null;
                if (kind == null || !currentSession()) return;
                if (granted && reminders.notificationsAllowed()) {
                    saveEnabled(kind, true);
                } else {
                    message("알림은 켜지 않았어요. 원할 때 기기 알림 설정에서 허용할 수 있어요.");
                    refresh();
                }
            });

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        api = HealthGateway.get(this);
        reminders = LocalReminderManager.get(this);
        accountSession = api.sessionValidity();
        if (!currentSession()) return;
        build();
    }

    @Override protected void onResume() {
        super.onResume();
        if (reminders == null || !currentSession()) return;
        reminders.synchronize();
        refresh();
    }

    @Override protected void onDestroy() {
        if (timeDialog != null) timeDialog.dismiss();
        super.onDestroy();
    }

    private boolean currentSession() {
        if (api != null && api.hasSession() && accountSession.getAsBoolean()
                && reminders != null && reminders.hasSession()) return true;
        if (timeDialog != null) timeDialog.dismiss();
        if (!isFinishing()) finish();
        return false;
    }

    private void build() {
        DesignUi.Screen screen = screen(this);
        screen.root.setTag("reminder-settings-screen");
        LinearLayout page = screen.content;
        LinearLayout heading = row(this);
        heading.addView(new IconButton(this, "back", "뒤로", this::finish),
                new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));
        TextView title = text(this, "알림 설정", 24, INK, true);
        ViewCompat.setAccessibilityHeading(title, true);
        LinearLayout.LayoutParams titleLayout = new LinearLayout.LayoutParams(0, -2, 1);
        titleLayout.leftMargin = dp(this, 8); heading.addView(title, titleLayout);
        page.addView(heading);
        add(page, text(this, "필요한 알림만, 원하는 시간에 받아보세요.", 14, MUTED, false), 12);

        permissionNotice = column(this);
        permissionNotice.setTag("reminder-permission-notice");
        permissionNotice.setPadding(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 10));
        permissionNotice.setBackground(round(this, SOFT, 16, 0));
        permissionNotice.addView(text(this, "기기 알림이 꺼져 있어요", 14, INK, true));
        add(permissionNotice, text(this, "알림을 켤 때 권한을 확인해요. 이미 차단했다면 기기 설정에서 허용해 주세요.", 12, MUTED, false), 6);
        add(page, permissionNotice, 20);

        addKind(page, ReminderPolicy.Kind.RECORD, "기록 알림", "하루 기록을 확인할 시간을 알려드려요.");
        addKind(page, ReminderPolicy.Kind.WORKOUT, "운동 계획 알림", "오늘 마치지 않은 운동 계획이 있을 때 알려드려요.");
        addKind(page, ReminderPolicy.Kind.MISSION, "미션 알림", "오늘 완료하지 않은 미션이 있을 때 알려드려요.");
        feedback = text(this, "", 12, BLUE, false);
        feedback.setTag("reminder-feedback");
        ViewCompat.setAccessibilityLiveRegion(feedback, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(page, feedback, 12);
        add(page, text(this, "선택한 시간 이후에 알림을 보내며, 절전 모드에서는 늦어질 수 있어요.", 12, MUTED, false), 16);
        add(page, text(this, "시간은 한국 시간 기준이에요.", 12, MUTED, false), 8);
        add(page, text(this, "운동 계획과 미션은 앱에서 확인한 오늘 항목을 기준으로 해요.", 12, MUTED, false), 8);
        add(page, text(this, "설정은 이 기기에 계정별로 저장돼요. 로그아웃하면 알림이 중단돼요.", 12, MUTED, false), 8);
        // Android can block only one channel while the app-wide permission remains enabled.
        // Keep its recovery route available independently of the global-permission notice.
        ActionButton system = button(this, "기기 알림 설정", false, this::openSystemSettings);
        system.setTag("reminder-system-settings"); add(page, system, 16);
        refresh();
    }

    private void addKind(LinearLayout page, ReminderPolicy.Kind kind, String title, String description) {
        String key = key(kind);
        LinearLayout card = column(this);
        card.setTag("reminder-" + key + "-card");
        card.setPadding(dp(this, 16), dp(this, 8), dp(this, 16), dp(this, 12));
        card.setBackground(round(this, WHITE, 18, 0));
        ToggleRow toggle = DesignUi.toggle(this, title, false, checked -> toggle(kind, checked));
        toggle.setTag("reminder-" + key + "-toggle"); toggles.put(kind, toggle); card.addView(toggle);
        add(card, text(this, description, 12, MUTED, false), 0);
        LinearLayout time = row(this);
        TextView label = text(this, "알림 시간", 13, MUTED, false);
        time.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        ActionButton value = button(this, "", false, () -> chooseTime(kind));
        value.setMinWidth(dp(this, 88)); value.setMinimumWidth(dp(this, 88));
        value.setPadding(dp(this, 20), value.getPaddingTop(), dp(this, 20), value.getPaddingBottom());
        value.setTag("reminder-" + key + "-time"); times.put(kind, value);
        time.addView(value, new LinearLayout.LayoutParams(-2, -2)); add(card, time, 12);
        add(page, card, 14);
    }

    private void refresh() {
        if (feedback == null || !currentSession()) return;
        ReminderPolicy.Settings settings = reminders.settings();
        for (ReminderPolicy.Kind kind : ReminderPolicy.Kind.values()) {
            toggles.get(kind).setChecked(settings.enabled(kind));
            ActionButton button = times.get(kind);
            button.setText(format(settings.minute(kind)));
            button.setContentDescription(label(kind) + " 시간 " + format(settings.minute(kind)) + ", 변경");
        }
        permissionNotice.setVisibility(reminders.notificationsAllowed() ? View.GONE : View.VISIBLE);
    }

    private void toggle(ReminderPolicy.Kind kind, boolean checked) {
        if (!currentSession()) return;
        if (!checked) { saveEnabled(kind, false); return; }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            // A permission result is deliberately not restored into another activity/session.
            awaitingPermission = kind;
            refresh();
            permission.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        if (!reminders.notificationsAllowed()) {
            refresh(); message("기기 알림 설정에서 알림을 허용한 뒤 다시 켜주세요.");
            openSystemSettings(); return;
        }
        saveEnabled(kind, true);
    }

    private void saveEnabled(ReminderPolicy.Kind kind, boolean enabled) {
        if (!currentSession()) return;
        if (!reminders.setEnabled(kind, enabled)) message("설정을 저장하지 못했어요. 다시 시도해 주세요.");
        else message(label(kind) + (enabled ? "을 켰어요." : "을 껐어요."));
        refresh();
    }

    private void chooseTime(ReminderPolicy.Kind kind) {
        if (!currentSession()) return;
        if (timeDialog != null) timeDialog.dismiss();
        int minutes = reminders.settings().minute(kind);
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout body = column(this);
        body.setPadding(dp(this, 20), dp(this, 14), dp(this, 20), dp(this, 20));
        body.setBackground(round(this, WHITE, 22, 0));
        LinearLayout title = row(this);
        TextView heading = text(this, label(kind) + " 시간", 20, INK, true);
        ViewCompat.setAccessibilityHeading(heading, true);
        title.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        title.addView(new IconButton(this, "close", "닫기", dialog::dismiss), new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));
        body.addView(title);
        TextView guide = text(this, "위아래로 넘기거나 숫자를 눌러 선택하세요.", 12, MUTED, false);
        add(body, guide, 8);
        LinearLayout wheels = row(this);
        TimeWheel hour = new TimeWheel(24, minutes / 60, "시"); hour.setTag("reminder-hour-wheel");
        TimeWheel minute = new TimeWheel(60, minutes % 60, "분"); minute.setTag("reminder-minute-wheel");
        wheels.addView(hour, new LinearLayout.LayoutParams(0, -2, 1));
        TextView colon = text(this, ":", 24, MUTED, true); colon.setPadding(dp(this, 8), 0, dp(this, 8), 0);
        wheels.addView(colon); wheels.addView(minute, new LinearLayout.LayoutParams(0, -2, 1));
        add(body, wheels, 18);
        LinearLayout actions = row(this);
        ActionButton cancel = button(this, "취소", false, dialog::dismiss); cancel.setTag("reminder-time-cancel");
        ActionButton save = button(this, "적용", true, () -> {
            if (!currentSession()) return;
            if (!reminders.setMinute(kind, hour.value() * 60 + minute.value())) {
                message("시간을 저장하지 못했어요. 다시 시도해 주세요."); return;
            }
            dialog.dismiss(); refresh(); message("알림 시간을 변경했어요.");
        });
        save.setTag("reminder-time-save");
        actions.addView(cancel, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams saveLayout = new LinearLayout.LayoutParams(0, -1, 1); saveLayout.leftMargin = dp(this, 8);
        actions.addView(save, saveLayout); add(body, actions, 18);
        ScrollView viewport = new ScrollView(this);
        viewport.setFillViewport(false); viewport.setVerticalScrollBarEnabled(false); viewport.addView(body);
        dialog.setContentView(viewport); timeDialog = dialog;
        dialog.setOnDismissListener(unused -> { if (timeDialog == dialog) timeDialog = null; });
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setDimAmount(.35f);
            int width = Math.min(getResources().getDisplayMetrics().widthPixels - dp(this, 40), dp(this, 420));
            int height = getResources().getDisplayMetrics().heightPixels;
            body.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            window.setLayout(width, Math.min(body.getMeasuredHeight(), height * 85 / 100));
            window.setGravity(Gravity.CENTER);
        }
    }

    private void openSystemSettings() {
        if (!currentSession()) return;
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        try { startActivity(intent); }
        catch (RuntimeException unavailable) { message("기기 설정에서 morrow의 알림을 확인해 주세요."); }
    }

    private void message(String value) {
        if (feedback != null) feedback.setText(value);
        if (timeDialog != null) Toast.makeText(this, value, Toast.LENGTH_SHORT).show();
    }

    private static String key(ReminderPolicy.Kind kind) { return kind.name().toLowerCase(Locale.ROOT); }
    private static String label(ReminderPolicy.Kind kind) {
        switch (kind) {
            case WORKOUT: return "운동 계획 알림";
            case MISSION: return "미션 알림";
            default: return "기록 알림";
        }
    }
    private static String format(int minute) { return String.format(Locale.KOREAN, "%02d:%02d", minute / 60, minute % 60); }

    /** Scrollable app-native wheel; no platform TimePicker, NumberPicker or nested sheet drag. */
    private final class TimeWheel extends ScrollView {
        private final TextView[] rows;
        private final int rowHeight;
        private final String suffix;
        private int selected;
        private boolean touching;
        private final Runnable settle;

        TimeWheel(int count, int initial, String suffix) {
            super(ReminderSettingsActivity.this);
            this.suffix = suffix; selected = initial;
            rowHeight = Math.max(dp(getContext(), 48), Math.round(42 * getResources().getDisplayMetrics().scaledDensity));
            settle = () -> { if (!touching) smoothScrollTo(0, selected * rowHeight); };
            rows = new TextView[count]; setVerticalScrollBarEnabled(false); setOverScrollMode(OVER_SCROLL_NEVER);
            setBackground(round(getContext(), BG, 16, 0)); setContentDescription(suffix + " 선택");
            LinearLayout list = column(getContext()); list.setPadding(0, rowHeight, 0, rowHeight);
            for (int i = 0; i < count; i++) {
                final int value = i;
                TextView item = text(getContext(), String.format(Locale.KOREAN, "%02d", i), 22, MUTED, false);
                item.setGravity(Gravity.CENTER); item.setClickable(true); item.setFocusable(true);
                item.setContentDescription(i + suffix);
                item.setOnClickListener(unused -> { touching = false; select(value); smoothScrollTo(0, value * rowHeight); });
                rows[i] = item; list.addView(item, new LinearLayout.LayoutParams(-1, rowHeight));
            }
            addView(list, new ScrollView.LayoutParams(-1, -2));
            select(initial); post(() -> scrollTo(0, initial * rowHeight));
        }

        @Override protected void onMeasure(int width, int height) {
            super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(rowHeight * 3, View.MeasureSpec.EXACTLY));
        }

        @Override protected void onScrollChanged(int left, int top, int oldLeft, int oldTop) {
            super.onScrollChanged(left, top, oldLeft, oldTop);
            if (rows == null) return;
            select(Math.max(0, Math.min(rows.length - 1, Math.round(top / (float) rowHeight))));
            removeCallbacks(settle); if (!touching) postDelayed(settle, 150);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                touching = true; removeCallbacks(settle);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            }
            boolean consumed = super.onTouchEvent(event);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                touching = false; removeCallbacks(settle); postDelayed(settle, 150);
                if (action == MotionEvent.ACTION_UP) performClick();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            }
            return consumed;
        }

        @Override public boolean performClick() { return super.performClick(); }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                touching = true; removeCallbacks(settle);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                touching = false; removeCallbacks(settle); postDelayed(settle, 150);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            }
            return super.onInterceptTouchEvent(event);
        }

        private void select(int value) {
            selected = value;
            for (int i = 0; i < rows.length; i++) {
                rows[i].setSelected(i == selected); rows[i].setTextColor(i == selected ? BLUE : MUTED);
                rows[i].setBackground(i == selected ? round(getContext(), SOFT, 12, 0) : null);
                rows[i].setContentDescription(i + suffix + (i == selected ? ", 선택됨" : ""));
            }
        }
        int value() { return selected; }
        @Override protected void onDetachedFromWindow() { removeCallbacks(settle); super.onDetachedFromWindow(); }
    }
}
