package com.daniel.health.morrow.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.util.function.Consumer;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Optional, purpose-specific choices only. The host saves consent after explicit confirmation. */
public final class DiningConsentChoices extends LinearLayout {
    private final ToggleRow manual;
    private final ToggleRow guidance;

    public DiningConsentChoices(Context context, boolean manualNeeded, boolean guidanceNeeded) {
        super(context);
        setOrientation(VERTICAL);
        setSaveEnabled(false);
        if (!manualNeeded && !guidanceNeeded) {
            manual = null;
            guidance = null;
            setVisibility(GONE);
            return;
        }

        add(this, text(context, "기록 활용 (선택)", 15, INK, true), 0);
        add(this, text(context, "선택한 기능에 필요한 기록과 공식 메뉴 정보를 서버를 통해 OpenAI에 보내요.",
                12, MUTED, false), 6);
        manual = manualNeeded ? choice("내 기록으로 메뉴 비교", "dining-consent-manual",
                "메뉴 비교에 필요한 기록 요약과 공식 메뉴 정보를 활용해요.") : null;
        guidance = guidanceNeeded ? choice("내 기록에 맞춘 식당·메뉴 추천", "dining-consent-guidance",
                "주변 식당을 검색할 때 기록을 참고해 추천해요.") : null;

        LinearLayout details = column(context);
        details.setTag("dining-consent-details-body");
        details.setBackground(round(context, BG, 12, 0));
        details.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
        add(details, text(context, "선택한 기능에 필요한 정보가 서버에서 OpenAI로 전송돼요.",
                12, INK, false), 0);
        if (manualNeeded) {
            add(details, text(context, "내 기록으로 메뉴 비교", 12, INK, true), 12);
            add(details, text(context, "목표 칼로리, 오늘·최근 식사 영양 요약, 확인된 공식 메뉴 정보",
                    12, MUTED, false), 6);
        }
        if (guidanceNeeded) {
            add(details, text(context, "내 기록에 맞춘 식당·메뉴 추천", 12, INK, true), 12);
            add(details, text(context,
                    "저장한 목표·목표 영양 수치와 체중 목표 방향\n"
                            + "오늘·어제·최근 7일의 음식명·끼니·영양 요약\n"
                            + "운동명·시간·소모 칼로리\n"
                            + "확인된 공식 메뉴명·공개 영양 정보", 12, MUTED, false), 6);
        }
        add(details, text(context,
                "이름·이메일·회원 ID·현재 위치·Google 식당 정보·사진·리뷰는 AI에 보내지 않아요.",
                12, MUTED, false), 12);
        details.setVisibility(GONE);

        ActionButton disclosure = button(context, "전송 내용 보기", false, () -> { });
        disclosure.setTag("dining-consent-details");
        disclosure.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        disclosure.setTextColor(BLUE);
        disclosure.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        disclosure.setContentDescription("전송 내용 보기, 접힘");
        disclosure.setOnClickListener(view -> {
            boolean expanded = details.getVisibility() != View.VISIBLE;
            details.setVisibility(expanded ? View.VISIBLE : View.GONE);
            disclosure.setText(expanded ? "전송 내용 접기" : "전송 내용 보기");
            disclosure.setContentDescription(expanded ? "전송 내용 접기, 펼쳐짐" : "전송 내용 보기, 접힘");
        });
        add(this, disclosure, 8);
        add(this, details, 4);
        add(this, text(context, "선택하지 않아도 일반 검색을 이용할 수 있어요. 설정에서 언제든 바꿀 수 있어요.",
                12, MUTED, false), 10);
    }

    public boolean manualSelected() { return manual != null && manual.isChecked(); }
    public boolean guidanceSelected() { return guidance != null && guidance.isChecked(); }

    /** No consent is saved by the component itself; only the explicit save action confirms. */
    public static BottomSheetDialog show(Context context, boolean manualNeeded, boolean guidanceNeeded,
                                         Consumer<DiningConsentChoices> confirm, Runnable decline) {
        DiningConsentChoices choices = new DiningConsentChoices(context, manualNeeded, guidanceNeeded);
        LinearLayout body = column(context);
        add(body, choices, 0);
        BottomSheetDialog[] dialog = new BottomSheetDialog[1];
        boolean[] resolved = {false};
        ActionButton save = button(context, "선택 저장", true, () -> {
            if (resolved[0]) return;
            resolved[0] = true;
            dialog[0].dismiss();
            confirm.accept(choices);
        });
        save.setTag("dining-consent-save");
        add(body, save, 20);
        ActionButton general = button(context, "일반 검색만 이용", false, () -> dialog[0].dismiss());
        general.setTag("dining-consent-decline");
        add(body, general, 6);
        dialog[0] = SheetSupport.open(context, "주변 식당 이용 설정", null, body);
        dialog[0].setOnDismissListener(ignored -> {
            if (resolved[0]) return;
            resolved[0] = true;
            decline.run();
        });
        return dialog[0];
    }

    private ToggleRow choice(String label, String tag, String description) {
        ToggleRow toggle = toggle(getContext(), label, false, selected -> { });
        toggle.setTag(tag);
        toggle.setSaveEnabled(false);
        add(this, toggle, 6);
        TextView note = text(getContext(), description, 12, MUTED, false);
        note.setPadding(dp(getContext(), 36), 0, 0, 0);
        add(this, note, 0);
        return toggle;
    }
}
