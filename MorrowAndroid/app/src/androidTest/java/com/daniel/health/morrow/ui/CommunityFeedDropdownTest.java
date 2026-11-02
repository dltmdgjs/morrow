package com.daniel.health.morrow.ui;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.MainActivity;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Synthetic component fixture only: no account/session, server, API, location, or health data. */
@RunWith(AndroidJUnit4.class)
public final class CommunityFeedDropdownTest {
    private static final String[] VALUES = {"ALL", "FOLLOWING", "SAVED", "MINE"};
    private static final String[] LABELS = {"전체 글", "팔로잉 글", "저장한 글", "내 글"};
    private static final String[] CATEGORIES = {"ALL", "MEAL", "EXERCISE", "QUESTION"};
    private static final String[] CATEGORY_LABELS = {"전체", "식사", "운동", "질문"};
    private ActivityScenario<MainActivity> host;
    private Fixture fixture;

    @Before public void isolatedPreviewPackageOnly() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Never mount this fixture in the normal app", "com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
    }
    @After public void closeOnlyTheSyntheticActivity() { if (host != null) host.close(); }

    @Test public void initialAndProgrammaticSelectionsAreSilentAndTheChevronPrecedesTheLabel() {
        launch(1f);
        host.onActivity(activity -> {
            assertState("ALL", false); assertTrue(fixture.selected.isEmpty());
            assertTrue("The chevron belongs before the selected label", fixture.arrow().getRight() <= fixture.label().getLeft());
            assertTrue(fixture.filter.isClickable()); assertTrue(fixture.filter.isFocusable());
            assertTrue(fixture.filter.getHeight() >= DesignUi.dp(activity, 48));
            fixture.filter.setValue("SAVED"); assertState("SAVED", false);
            assertTrue("Rendering supplied state must not issue a selection callback", fixture.selected.isEmpty());
            try{fixture.filter.setValue("INTERESTS");fail("Removed personal-interest view must not be selectable");}
            catch(IllegalArgumentException expected){assertState("SAVED",false);}
        });
    }

    @Test public void theListIsAnUndimmedPopupDirectlyBelowTheTriggerNotACenteredDialog() throws Exception {
        launch(1f); open();
        AtomicReference<Rect> trigger = new AtomicReference<>();
        host.onActivity(activity -> { assertState("ALL", true); trigger.set(bounds(fixture.filter)); });
        onView(tag("community-view-options")).inRoot(isPlatformPopup()).check(matches(isDisplayed()));
        onView(tag("community-view-options")).inRoot(isPlatformPopup()).check((view, missing) -> {
            assertNull(missing); Rect list = bounds(view), anchor = trigger.get();
            assertTrue("The list must open below the selector", list.top >= anchor.bottom);
            assertTrue("The dropdown offset must stay compact", list.top - anchor.bottom <= DesignUi.dp(view.getContext(), 24));
            assertTrue("The dropdown should begin at the trigger's left edge", Math.abs(list.left - anchor.left) <= DesignUi.dp(view.getContext(), 12));
            assertTrue(list.width() >= DesignUi.dp(view.getContext(), 180));
            assertTrue(list.width() <= DesignUi.dp(view.getContext(), 280));
            assertTrue("This is a small list, not a full-height sheet", list.height() < view.getResources().getDisplayMetrics().heightPixels * .6f);
            View root = view.getRootView(); ViewGroup.LayoutParams params = root.getLayoutParams();
            assertTrue("Popup window parameters must be available", params instanceof WindowManager.LayoutParams);
            assertEquals("Opening a list must not dim the page", 0,
                    ((WindowManager.LayoutParams) params).flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            assertEquals(4,((ViewGroup)view).getChildCount());
            assertNull(view.findViewWithTag("community-view-option-INTERESTS"));
            for (int index = 0; index < VALUES.length; index++) assertOption(view, VALUES[index], LABELS[index], index == 0);
        });
        captureIfRequested("community-feed-dropdown-open.png");
        pick("SAVED");
        host.onActivity(activity -> assertState("SAVED", false));
        captureIfRequested("community-feed-dropdown-closed.png");
    }

    @Test public void eachNewChoiceEmitsOnceUpdatesTheLabelAndClosesWhileReselectingDoesNothing() {
        launch(1f);
        String[] choices = {"FOLLOWING", "SAVED", "MINE", "ALL"};
        for (int index = 0; index < choices.length; index++) {
            String value = choices[index]; int expected = index + 1;
            open(); pick(value);
            host.onActivity(activity -> {
                assertState(value, false); assertEquals(expected, fixture.selected.size());
                assertEquals(value, fixture.selected.get(expected - 1));
            });
        }
        open(); pick("ALL");
        host.onActivity(activity -> {
            assertState("ALL", false);
            assertEquals("Reselecting the current view must not reset feed scrolling", 4, fixture.selected.size());
        });
    }

    @Test public void identicalStateUpdatesKeepTheListOpenButAChangedValueDismissesWithoutEmitting() {
        launch(1f); open();
        host.onActivity(activity -> {
            fixture.filter.setValue("ALL"); assertState("ALL", true);
            fixture.filter.setValue("FOLLOWING"); assertState("FOLLOWING", false);
            assertTrue(fixture.selected.isEmpty());
        });
        open();
        onView(tag("community-view-options")).inRoot(isPlatformPopup()).check((view, missing) -> {
            assertNull(missing); assertOption(view, "FOLLOWING", "팔로잉 글", true);
            assertOption(view, "ALL", "전체 글", false);
        });
    }

    @Test public void outsideTapBackAndExplicitDismissCloseWithoutChangingTheSelection() {
        launch(1f); open();
        AtomicReference<Rect> outside = new AtomicReference<>(); host.onActivity(activity -> outside.set(bounds(fixture.outside)));
        tap(outside.get().exactCenterX(), outside.get().exactCenterY()); idle();
        host.onActivity(activity -> { assertState("ALL", false); assertTrue(fixture.selected.isEmpty()); });
        open(); pressBack(); idle();
        host.onActivity(activity -> { assertState("ALL", false); assertTrue(fixture.selected.isEmpty()); });
        open(); host.onActivity(activity -> fixture.filter.dismiss()); idle();
        host.onActivity(activity -> { assertState("ALL", false); assertTrue(fixture.selected.isEmpty()); });
    }

    @Test public void hidingDetachingAndBackgroundingTheFixtureDismissThePopup() {
        launch(1f); open();
        host.onActivity(activity -> fixture.filter.setVisibility(View.GONE)); idle();
        host.onActivity(activity -> { assertFalse(fixture.filter.expanded()); fixture.filter.setVisibility(View.VISIBLE); }); idle();
        open(); host.moveToState(Lifecycle.State.CREATED); idle();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> assertFalse(fixture.filter.expanded()));
        host.moveToState(Lifecycle.State.RESUMED); idle(); open();
        host.onActivity(activity -> {
            fixture.container.removeView(fixture.filter);
            assertFalse("A detached selector must not leak its window", fixture.filter.expanded());
            assertTrue(fixture.selected.isEmpty());
        });
    }

    @Test public void revokedSyntheticEligibilityAndDisabledOrDetachedTriggersCannotEmitAChoice() {
        launch(1f); open();
        host.onActivity(activity -> fixture.allowed.set(false)); pick("MINE");
        host.onActivity(activity -> {
            assertState("ALL", false); assertTrue(fixture.selected.isEmpty());
            fixture.filter.performClick(); assertFalse(fixture.filter.expanded());
            fixture.allowed.set(true); fixture.filter.setEnabled(false); fixture.filter.performClick();
            assertFalse(fixture.filter.expanded());
            CommunityFeedFilter detached = new CommunityFeedFilter(activity, value -> fail("Detached view must not emit"));
            detached.performClick(); assertFalse(detached.expanded());
        });
    }

    @Test public void a320DpFixtureWithLargeFontsKeepsFullLabelsAndCompleteTouchTargets() {
        launch(1.8f);
        host.onActivity(activity -> fixture.filter.setValue("FOLLOWING")); idle(); open();
        host.onActivity(activity -> {
            assertEquals(1.8f, fixture.label().getResources().getConfiguration().fontScale, .001f);
            assertTrue(fixture.filter.getWidth() <= DesignUi.dp(activity, 320));
            assertTextFits(fixture.label());
            assertTrue(fixture.arrow().getRight() <= fixture.label().getLeft());
        });
        onView(tag("community-view-options")).inRoot(isPlatformPopup()).check((view, missing) -> {
            assertNull(missing);
            assertTrue(bounds(view).width() <= DesignUi.dp(view.getContext(), 280));
            for (int index = 0; index < VALUES.length; index++) assertOption(view, VALUES[index], LABELS[index], index == 1);
        });
    }

    @Test public void categoryFactoryOffersExactlyFourCategoriesWithoutAnInterestChoice() {
        launch(1f, true);
        for (int index = 1; index < CATEGORIES.length; index++) {
            int selectedIndex = index; openCategory();
            onView(tag("community-category-options")).inRoot(isPlatformPopup()).check((view, missing) -> {
                assertNull(missing); assertEquals(4, ((ViewGroup) view).getChildCount());
                for (int i = 0; i < CATEGORIES.length; i++)
                    assertCategoryOption(view, CATEGORIES[i], CATEGORY_LABELS[i], i == selectedIndex - 1);
                assertNull(view.findViewWithTag("community-category-option-INTERESTS"));
            });
            onView(tag("community-category-option-" + CATEGORIES[index])).inRoot(isPlatformPopup()).perform(click()); idle();
            host.onActivity(activity -> {
                assertEquals(CATEGORIES[selectedIndex], fixture.category.value());
                assertEquals(CATEGORY_LABELS[selectedIndex], fixture.categoryLabel().getText().toString());
                assertFalse(fixture.category.expanded()); assertEquals(selectedIndex, fixture.categories.size());
                assertTrue("Changing a category must not select a feed view", fixture.selected.isEmpty());
            });
        }
        openCategory();onView(tag("community-category-option-ALL")).inRoot(isPlatformPopup()).perform(click());idle();
        host.onActivity(activity -> {assertEquals("ALL",fixture.category.value());assertEquals(4,fixture.categories.size());});
    }

    @Test public void categoryDropdownIsRightAlignedBelowItsTriggerAndDoesNotDimThePage() throws Exception {
        launch(1f, true);openCategory();AtomicReference<Rect> trigger=new AtomicReference<>();
        host.onActivity(activity -> trigger.set(bounds(fixture.category)));
        onView(tag("community-category-options")).inRoot(isPlatformPopup()).check((view, missing) -> {
            assertNull(missing);Rect options=bounds(view),anchor=trigger.get();
            assertTrue(options.top>=anchor.bottom);
            assertTrue("The category menu belongs to the right-hand trigger",Math.abs(options.right-anchor.right)<=DesignUi.dp(view.getContext(),12));
            ViewGroup.LayoutParams params=view.getRootView().getLayoutParams();assertTrue(params instanceof WindowManager.LayoutParams);
            assertEquals(0,((WindowManager.LayoutParams)params).flags&WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        });
        captureIfRequested("community-category-dropdown-open.png");
    }

    @Test public void bothDropdownsShareOne320DpRowWithReadableLargeFontLabelsAndIndependentChoices() throws Exception {
        launch(1.8f,true);
        host.onActivity(activity -> {fixture.filter.setValue("FOLLOWING");fixture.category.setValue("EXERCISE");});idle();
        host.onActivity(activity -> {
            Rect left=bounds(fixture.filter),right=bounds(fixture.category),container=bounds(fixture.container);
            assertEquals(left.top,right.top);assertTrue(left.right<=right.left);assertTrue(container.contains(left));assertTrue(container.contains(right));
            assertTrue(fixture.filter.getHeight()>=DesignUi.dp(activity,48));assertTrue(fixture.category.getHeight()>=DesignUi.dp(activity,48));
            assertTextFits(fixture.label());assertTextFits(fixture.categoryLabel());
            assertTrue(fixture.categoryArrow().getRight()<=fixture.categoryLabel().getLeft());
            assertEquals(1.8f,fixture.categoryLabel().getResources().getConfiguration().fontScale,.001f);
        });
        openCategory();
        onView(tag("community-category-options")).inRoot(isPlatformPopup()).check((view, missing) -> {
            assertNull(missing);for(int i=0;i<CATEGORIES.length;i++)assertCategoryOption(view,CATEGORIES[i],CATEGORY_LABELS[i],i==2);
        });
        onView(tag("community-category-option-MEAL")).inRoot(isPlatformPopup()).perform(click());idle();
        host.onActivity(activity -> {assertEquals("MEAL",fixture.category.value());assertEquals("FOLLOWING",fixture.filter.value());assertTrue(fixture.selected.isEmpty());});
        open();pick("SAVED");
        host.onActivity(activity -> {assertEquals("MEAL",fixture.category.value());assertEquals("SAVED",fixture.filter.value());assertEquals(1,fixture.categories.size());assertEquals(1,fixture.selected.size());});
        captureIfRequested("community-two-dropdowns-large-font.png");
    }

    private void launch(float fontScale) {
        launch(fontScale,false);
    }
    private void launch(float fontScale, boolean paired) {
        host = ActivityScenario.launch(MainActivity.class);
        host.onActivity(activity -> fixture = new Fixture(activity, fontScale, paired)); idle();
    }
    private void openCategory() {
        AtomicReference<Rect> anchor=new AtomicReference<>();
        host.onActivity(activity -> {assertFalse(fixture.category.expanded());anchor.set(bounds(fixture.category));});
        tap(anchor.get().exactCenterX(),anchor.get().exactCenterY());idle();
        host.onActivity(activity -> assertTrue(fixture.category.expanded()));
    }
    private void open() {
        AtomicReference<Rect> anchor = new AtomicReference<>();
        host.onActivity(activity -> { assertFalse(fixture.filter.expanded()); anchor.set(bounds(fixture.filter)); });
        tap(anchor.get().exactCenterX(), anchor.get().exactCenterY()); idle();
        host.onActivity(activity -> assertTrue("The real trigger tap must open the list", fixture.filter.expanded()));
    }
    private static void pick(String value) {
        onView(tag("community-view-option-" + value)).inRoot(isPlatformPopup()).perform(click()); idle();
    }
    private void assertState(String value, boolean expanded) {
        assertEquals(value, fixture.filter.value()); assertEquals(expanded, fixture.filter.expanded());
        int index = 0; while (!VALUES[index].equals(value)) index++;
        assertEquals(LABELS[index], fixture.label().getText().toString());
        assertEquals(expanded ? 90f : -90f, fixture.arrow().getRotation(), .001f);
        assertTrue(fixture.filter.getContentDescription().toString().contains(expanded ? "닫기" : "열기"));
    }
    private static void assertOption(View root, String value, String label, boolean selected) {
        assertOption(root,"community-view",value,label,selected);
    }
    private static void assertCategoryOption(View root,String value,String label,boolean selected) {
        assertOption(root,"community-category",value,label,selected);
    }
    private static void assertOption(View root,String namespace,String value,String label,boolean selected) {
        View option = root.findViewWithTag(namespace+"-option-" + value); assertNotNull(value, option);
        assertTrue(option.isClickable()); assertTrue(option.isFocusable()); assertEquals(selected, option.isSelected());
        assertTrue("Each option must retain its full touch target", option.getHeight() >= DesignUi.dp(option.getContext(), 48));
        TextView text = findText(option, label); assertNotNull(label, text); assertTextFits(text);
        View mark = option.findViewWithTag(namespace+"-check-" + value); assertNotNull(mark);
        assertEquals(selected ? View.VISIBLE : View.INVISIBLE, mark.getVisibility());
    }
    private static void assertTextFits(TextView text) {
        Layout layout = text.getLayout(); assertNotNull(text.getText().toString(), layout);
        int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
        for (int line = 0; line < layout.getLineCount(); line++) {
            assertEquals("The selected label must remain readable", 0, layout.getEllipsisCount(line));
            assertTrue("Horizontal text clipping: " + text.getText(), layout.getLineMax(line) <= width + 1);
        }
        assertTrue("Vertical text clipping: " + text.getText(), layout.getHeight() <= text.getHeight()
                - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
    }
    private static TextView findText(View view, String text) {
        if (view instanceof TextView && text.equals(((TextView) view).getText().toString())) return (TextView) view;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) {
            TextView found = findText(((ViewGroup) view).getChildAt(index), text); if (found != null) return found;
        }
        return null;
    }
    private static Matcher<View> tag(String value) { return withTagValue(is((Object) value)); }
    private static Rect bounds(View view) {
        Rect visible = new Rect(); assertTrue("Control must be laid out on screen", view.getGlobalVisibleRect(visible));
        // PopupWindow and Activity views have different root coordinate spaces.
        int[] position = new int[2]; view.getLocationOnScreen(position);
        return new Rect(position[0], position[1], position[0] + view.getWidth(), position[1] + view.getHeight());
    }
    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); SystemClock.sleep(120); }
    private static void tap(float x, float y) {
        long time = SystemClock.uptimeMillis(); inject(time, time, MotionEvent.ACTION_DOWN, x, y);
        SystemClock.sleep(40); inject(time, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y);
    }
    private static void inject(long down, long time, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, time, action, x, y, 0); event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { assertTrue(InstrumentationRegistry.getInstrumentation().getUiAutomation().injectInputEvent(event, true)); }
        finally { event.recycle(); }
    }
    private static void captureIfRequested(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("captureCommunityFeedDropdown"))) return;
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
    private static final class Fixture {
        final LinearLayout container; final CommunityFeedFilter filter,category; final View outside;
        final List<String> selected = new ArrayList<>(),categories=new ArrayList<>(); final AtomicBoolean allowed = new AtomicBoolean(true);
        Fixture(MainActivity activity, float scale, boolean paired) {
            Configuration configuration = new Configuration(activity.getResources().getConfiguration()); configuration.fontScale = scale;
            ContextThemeWrapper context = new ContextThemeWrapper(activity, activity.getTheme()); context.applyOverrideConfiguration(configuration);
            FrameLayout root = new FrameLayout(activity); root.setBackgroundColor(DesignUi.BG); activity.setContentView(root);
            TextView heading = DesignUi.text(context, "커뮤니티", 24, DesignUi.INK, true);
            FrameLayout.LayoutParams headingPosition = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            headingPosition.leftMargin = DesignUi.dp(activity, 24); headingPosition.topMargin = DesignUi.dp(activity, 72); root.addView(heading, headingPosition);
            container = DesignUi.column(context); FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(DesignUi.dp(activity, 320), -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            position.topMargin = DesignUi.dp(activity, 140); root.addView(container, position);
            filter = new CommunityFeedFilter(context, allowed::get, selected::add);
            category=CommunityFeedFilter.categories(context,allowed::get,categories::add);
            if(paired){LinearLayout row=DesignUi.row(context);row.addView(filter,new LinearLayout.LayoutParams(0,-2,1));category.setPadding(DesignUi.dp(context,8),0,DesignUi.dp(context,8),0);row.addView(category,new LinearLayout.LayoutParams(DesignUi.dp(context,88),-2));View refresh=new View(context);refresh.setContentDescription("새로고침 자리");row.addView(refresh,new LinearLayout.LayoutParams(DesignUi.dp(context,48),DesignUi.dp(context,48)));container.addView(row,new LinearLayout.LayoutParams(-1,-2));}
            else container.addView(filter, new LinearLayout.LayoutParams(-1, -2));
            TextView blank = DesignUi.text(context, "선택한 목록의 글이 표시됩니다.", 13, DesignUi.MUTED, false); blank.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams bottom = new FrameLayout.LayoutParams(-1, DesignUi.dp(activity, 48), Gravity.BOTTOM);
            bottom.bottomMargin = DesignUi.dp(activity, 100); root.addView(blank, bottom); outside = blank;
        }
        TextView label() { return filter.findViewWithTag("community-view-label"); }
        View arrow() { return filter.findViewWithTag("community-view-chevron"); }
        TextView categoryLabel(){return category.findViewWithTag("community-category-label");}
        View categoryArrow(){return category.findViewWithTag("community-category-chevron");}
    }
}
