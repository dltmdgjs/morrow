package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.DiningConsentChoices;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Isolated UI fixtures only: no account, preferences, GPS, map, or HTTP. */
@RunWith(AndroidJUnit4.class)
public final class DiningConsentChoicesLayoutTest {
    @Before public void requireDisposablePackageWithoutLocationPermissions() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertEquals(PackageManager.PERMISSION_DENIED,
                target.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED,
                target.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
    }

    @Test public void theOnlyOptionalChoiceStartsUncheckedAndTransmissionDetailsStartCollapsed() {
        main(() -> {
            DiningConsentChoices view = choices(1f);
            assertFalse(view.guidanceSelected());
            assertNull(view.findViewWithTag("dining-consent-manual"));
            assertEquals(1, countText(view, "맞춤 식당·메뉴 추천"));
            assertTrue(text(view).contains("기록 활용 (선택)"));
            assertTrue(text(view).contains("선택하지 않아도 일반 검색을 이용할 수 있어요."));
            assertEquals(View.GONE, view.findViewWithTag("dining-consent-details-body").getVisibility());
            assertEquals("전송 내용 보기, 접힘", view.findViewWithTag("dining-consent-details").getContentDescription());
        });
    }

    @Test public void theSingleChoiceCanBeSelectedAndRevokedWithAccessibleState() {
        main(() -> {
            DiningConsentChoices view = choices(1f);
            View guidance = view.findViewWithTag("dining-consent-guidance");
            assertCheckable(guidance, false);
            guidance.performClick();
            assertTrue(view.guidanceSelected());
            assertCheckable(guidance, true);
            guidance.performClick();
            assertFalse(view.guidanceSelected());
            assertCheckable(guidance, false);
            assertNull(view.findViewWithTag("dining-consent-manual"));
        });
    }

    @Test public void aNewViewDoesNotInheritAnUnconfirmedChoiceFromAnotherView() {
        main(() -> {
            DiningConsentChoices first = choices(1f);
            first.findViewWithTag("dining-consent-guidance").performClick();
            assertTrue(first.guidanceSelected());
            DiningConsentChoices second = choices(1f);
            assertEquals(View.VISIBLE, second.getVisibility());
            assertFalse(second.guidanceSelected());
            assertNull(second.findViewWithTag("dining-consent-manual"));
            assertEquals(1, countText(second, "맞춤 식당·메뉴 추천"));
        });
    }

    @Test public void inlineDetailsExplainTheAutomaticPayloadWithoutChangingTheSelectedChoice() {
        main(() -> {
            DiningConsentChoices view = choices(1f);
            view.findViewWithTag("dining-consent-guidance").performClick();
            View disclosure = view.findViewWithTag("dining-consent-details");
            disclosure.performClick();
            View details = view.findViewWithTag("dining-consent-details-body");
            assertEquals(View.VISIBLE, details.getVisibility());
            String copy = text(details);
            assertTrue(copy.contains("서버에서 OpenAI로 전송"));
            assertTrue(copy.contains("오늘·어제·최근 7일의 음식명·끼니·영양 요약"));
            assertTrue(copy.contains("운동명·시간·소모 칼로리"));
            assertTrue(copy.contains("저장한 목표·목표 영양 수치와 체중 목표 방향"));
            assertTrue(copy.contains("확인된 공식 메뉴명·공개 영양 정보"));
            assertTrue(copy.contains("이름·이메일·회원 ID·현재 위치·Google 식당 정보·사진·리뷰는 AI에 보내지 않아요."));
            assertFalse(copy.contains("내 기록으로 메뉴 비교"));
            assertTrue(view.guidanceSelected());
            disclosure.performClick();
            assertEquals(View.GONE, details.getVisibility());
            assertTrue(view.guidanceSelected());
        });
    }

    @Test public void unifiedCopyHasNoLegacyManualPurposeOrDeletedComparisonButton() {
        main(() -> {
            DiningConsentChoices view = choices(1f);
            String copy = text(view);
            assertFalse(copy.contains("내 기록으로 메뉴 비교"));
            assertFalse(copy.contains("메뉴 비교 전송 설정"));
            assertFalse(copy.contains("식사 선택 안내 전송 설정"));
            assertFalse(copy.contains("직접 메뉴 비교를 누를 때"));
            assertNull(view.findViewWithTag("dining-consent-manual"));
            assertTrue(copy.contains("설정에서 언제든 바꿀 수 있어요."));
        });
    }

    @Test public void choicesAndExpandedDetailsRemainReadableOnNarrowLargeTextLayout() {
        main(() -> {
            DiningConsentChoices view = choices(1.8f);
            measure(view, 272);
            assertFits(view);
            assertTrue(view.findViewWithTag("dining-consent-guidance").getHeight() >= DesignUi.dp(view.getContext(), 48));
            assertTrue(view.findViewWithTag("dining-consent-details").getHeight() >= DesignUi.dp(view.getContext(), 48));
            view.findViewWithTag("dining-consent-details").performClick();
            measure(view, 272);
            assertFits(view);
            assertTrue(view.findViewWithTag("dining-consent-details-body").getHeight() > 0);
        });
    }

    @Test public void sheetConfirmsOnlyAfterSaveAndDismissDoesNotAlsoDecline() {
        AtomicInteger saved = new AtomicInteger(), declined = new AtomicInteger();
        AtomicReference<DiningConsentChoices> selected = new AtomicReference<>();
        BottomSheetDialog[] sheet = {null};
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                sheet[0] = DiningConsentChoices.show(activity,
                        choices -> { saved.incrementAndGet(); selected.set(choices); }, declined::incrementAndGet);
                View root = sheet[0].getWindow().getDecorView();
                assertNull(root.findViewWithTag("dining-consent-manual"));
                root.findViewWithTag("dining-consent-guidance").performClick();
                assertEquals(0, saved.get());
                assertEquals(0, declined.get());
                root.findViewWithTag("dining-consent-save").performClick();
                assertFalse(sheet[0].isShowing());
            });
            idle();
            assertEquals(1, saved.get());
            assertTrue(selected.get().guidanceSelected());
            assertEquals(0, declined.get());
            host.onActivity(activity -> sheet[0].dismiss());
            idle();
            assertEquals(1, saved.get());
            assertEquals(0, declined.get());
        } finally { dismiss(sheet[0]); }
    }

    @Test public void generalSearchCloseAndCancellationEachDeclineExactlyOnceWithoutSaving() {
        AtomicInteger saved = new AtomicInteger(), declined = new AtomicInteger();
        BottomSheetDialog[] sheet = {null};
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            for (int route = 0; route < 3; route++) {
                final int action = route;
                host.onActivity(activity -> {
                    sheet[0] = DiningConsentChoices.show(activity,
                            choices -> saved.incrementAndGet(), declined::incrementAndGet);
                    View root = sheet[0].getWindow().getDecorView();
                    root.findViewWithTag("dining-consent-guidance").performClick();
                    if (action == 0) root.findViewWithTag("dining-consent-decline").performClick();
                    else if (action == 1) findDescription(root, "닫기").performClick();
                    else sheet[0].cancel();
                });
                idle();
                assertEquals(0, saved.get());
                assertEquals(route + 1, declined.get());
                host.onActivity(activity -> sheet[0].dismiss());
                idle();
                assertEquals(route + 1, declined.get());
            }
        } finally { dismiss(sheet[0]); }
    }

    @Test public void explicitSaveCanKeepTheOptionalRecommendationUnchecked() {
        AtomicInteger saved = new AtomicInteger(), declined = new AtomicInteger();
        BottomSheetDialog[] sheet = {null};
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                sheet[0] = DiningConsentChoices.show(activity, choices -> {
                    saved.incrementAndGet();
                    assertFalse(choices.guidanceSelected());
                }, declined::incrementAndGet);
                sheet[0].getWindow().getDecorView().findViewWithTag("dining-consent-save").performClick();
            });
            idle();
            assertEquals(1, saved.get());
            assertEquals(0, declined.get());
        } finally { dismiss(sheet[0]); }
    }

    private static DiningConsentChoices choices(float fontScale) {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ContextThemeWrapper context = new ContextThemeWrapper(target, R.style.Theme_Morrow);
        Configuration configuration = new Configuration(target.getResources().getConfiguration());
        configuration.fontScale = fontScale;
        context.applyOverrideConfiguration(configuration);
        return new DiningConsentChoices(context);
    }

    private static void measure(View view, int widthDp) {
        int width = DesignUi.dp(view.getContext(), widthDp);
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, width, view.getMeasuredHeight());
    }

    private static void assertCheckable(View view, boolean checked) {
        AccessibilityNodeInfo node = AccessibilityNodeInfo.obtain();
        try {
            view.onInitializeAccessibilityNodeInfo(node);
            assertTrue(node.isCheckable());
            assertEquals(checked, node.isChecked());
            assertEquals("android.widget.CheckBox", node.getClassName());
        } finally { node.recycle(); }
    }

    private static void assertFits(View view) {
        if (view.getVisibility() != View.VISIBLE) return;
        if (view instanceof TextView) {
            TextView copy = (TextView) view;
            Layout layout = copy.getLayout();
            assertNotNull("Text was not laid out: " + copy.getText(), layout);
            for (int index = 0; index < layout.getLineCount(); index++) {
                assertEquals("Ellipsized text: " + copy.getText(), 0, layout.getEllipsisCount(index));
                // Match Layout's visible glyph extent, not invisible trailing whitespace.
                assertTrue("Visible text exceeds its width: " + copy.getText()
                                + ", visible=" + layout.getLineMax(index) + ", width=" + layout.getWidth(),
                        layout.getLineMax(index) <= layout.getWidth() + 2);
            }
            assertEquals("Every source character is laid out", copy.getText().length(),
                    layout.getLineEnd(layout.getLineCount() - 1));
            assertTrue("Text exceeds its height: " + copy.getText(),
                    layout.getHeight() <= copy.getHeight() - copy.getCompoundPaddingTop() - copy.getCompoundPaddingBottom() + 2);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) assertFits(group.getChildAt(index));
        }
    }

    private static String text(View view) {
        StringBuilder result = new StringBuilder();
        if (view instanceof TextView) result.append(((TextView) view).getText());
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) result.append('\n').append(text(group.getChildAt(index)));
        }
        return result.toString();
    }

    private static int countText(View view, String expected) {
        int count = view instanceof TextView && expected.contentEquals(((TextView) view).getText()) ? 1 : 0;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) count += countText(group.getChildAt(index), expected);
        }
        return count;
    }

    private static View findDescription(View view, String description) {
        if (description.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = findDescription(group.getChildAt(index), description);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void dismiss(BottomSheetDialog dialog) {
        if (dialog != null) main(dialog::dismiss);
    }

    private static void idle() {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    private static void main(Runnable work) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(work);
    }
}
