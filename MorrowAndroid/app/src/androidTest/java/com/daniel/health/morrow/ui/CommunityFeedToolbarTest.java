package com.daniel.health.morrow.ui;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.RippleDrawable;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.MainActivity;
import com.daniel.health.morrow.R;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Synthetic toolbar only. No session, stored data, gateway, private image, or network is used. */
@RunWith(AndroidJUnit4.class)
public final class CommunityFeedToolbarTest {
    private static final String[] VIEWS = {"ALL", "FOLLOWING", "SAVED", "MINE"};
    private static final String[] CATEGORIES = {"ALL", "MEAL", "EXERCISE", "QUESTION"};
    private Context target;
    private ActivityScenario<MainActivity> host;
    private Fixture mounted;

    @Before public void isolatedPackageOnly() {
        target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
    }
    @After public void releaseSyntheticWindowsOnly() {
        if (host != null) {
            host.onActivity(activity -> { if (mounted != null) mounted.dismiss(); });
            host.close();
        }
    }

    @Test public void standardFontKeepsFullFiltersAndAlignedTouchTargetsAtPhoneWidths() {
        verifyAllLabelsAndGeometry(1f);
    }

    @Test public void largeFontKeepsFullFiltersAndAlignedTouchTargetsAtPhoneWidths() {
        verifyAllLabelsAndGeometry(1.8f);
    }

    @Test public void writingUsesAnUnfilledPencilAndBothActionsKeepTheirExistingClickContracts() {
        main(() -> {
            Fixture fixture = fixture(1f); layout(fixture.toolbar, 320);
            View compose = required(fixture.toolbar, "community-compose"), manage = required(fixture.toolbar, "community-manage");
            assertTrue("Only an unfilled press-feedback background is allowed", compose.getBackground() == null || compose.getBackground() instanceof RippleDrawable);
            assertEquals("글 작성", compose.getContentDescription().toString());
            IconView pencil = firstIcon(compose); assertNotNull("The writing action remains an icon", pencil);
            assertEquals("pencil", iconName(pencil));
            assertNull("The icon itself must not supply a second background", pencil.getBackground());
            Bitmap image = Bitmap.createBitmap(pencil.getWidth(), pencil.getHeight(), Bitmap.Config.ARGB_8888);
            Bitmap plus = Bitmap.createBitmap(pencil.getWidth(), pencil.getHeight(), Bitmap.Config.ARGB_8888);
            Bitmap action = Bitmap.createBitmap(compose.getWidth(), compose.getHeight(), Bitmap.Config.ARGB_8888);
            try {
                pencil.draw(new Canvas(image)); int ink = 0, clear = 0;
                for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                    if (Color.alpha(image.getPixel(x, y)) > 0) ink++; else clear++;
                }
                assertTrue("The pencil must actually draw visible strokes", ink > 0);
                assertTrue("The pencil is line artwork rather than a solid tile", clear > ink);
                IconView oldPlus = new IconView(fixture.toolbar.getContext(), "plus", DesignUi.INK);
                oldPlus.measure(View.MeasureSpec.makeMeasureSpec(pencil.getWidth(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(pencil.getHeight(), View.MeasureSpec.EXACTLY));
                oldPlus.layout(0, 0, pencil.getWidth(), pencil.getHeight()); oldPlus.draw(new Canvas(plus));
                assertFalse("The writing glyph must not remain the previous plus icon", image.sameAs(plus));
                compose.setPressed(false); compose.jumpDrawablesToCurrentState(); compose.draw(new Canvas(action));
                Rect icon = relativeBounds((ViewGroup) compose, pencil);
                for (int y = 0; y < action.getHeight(); y++) for (int x = 0; x < action.getWidth(); x++)
                    if (!icon.contains(x, y)) assertEquals("The idle action has no filled circle, outline, or tile", 0, Color.alpha(action.getPixel(x, y)));
            } finally { image.recycle(); plus.recycle(); action.recycle(); }
            assertTrue(compose.performClick()); assertTrue(manage.performClick());
            assertEquals(1, fixture.composes.get()); assertEquals(1, fixture.managements.get());
            assertTrue("Actions must not silently change the selected feed", fixture.views.isEmpty());
            assertTrue(fixture.categories.isEmpty());
            assertEquals("ALL", fixture.view.value()); assertEquals("ALL", fixture.category.value());
            fixture.dismiss();
        });
    }

    @Test public void theToolbarDropdownsStillSelectIndependentlyAndLeaveWritingAndManagementReachable() {
        host = ActivityScenario.launch(MainActivity.class);
        host.onActivity(activity -> {
            mounted = fixture(activity, 1.8f);
            FrameLayout root = new FrameLayout(activity); root.setBackgroundColor(DesignUi.BG);
            FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(DesignUi.dp(activity, 320), -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            position.topMargin = DesignUi.dp(activity, 64); root.addView(mounted.toolbar, position);
            activity.setContentView(root);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        onView(withTagValue(is((Object) "community-view-filter"))).perform(click());
        onView(withTagValue(is((Object) "community-view-option-FOLLOWING"))).inRoot(isPlatformPopup()).perform(click());
        onView(withTagValue(is((Object) "community-category-filter"))).perform(click());
        onView(withTagValue(is((Object) "community-category-option-MEAL"))).inRoot(isPlatformPopup()).perform(click());
        host.onActivity(activity -> {
            assertEquals(List.of("FOLLOWING"), mounted.views); assertEquals(List.of("MEAL"), mounted.categories);
            assertEquals("FOLLOWING", mounted.view.value()); assertEquals("MEAL", mounted.category.value());
            assertFalse(mounted.view.expanded()); assertFalse(mounted.category.expanded());
            assertTrue(required(mounted.toolbar, "community-compose").performClick());
            assertTrue(required(mounted.toolbar, "community-manage").performClick());
            assertEquals(1, mounted.composes.get()); assertEquals(1, mounted.managements.get());
            assertGeometry(mounted); assertTextFits(requiredLabel(mounted.toolbar, "community-view-label"));
            assertTextFits(requiredLabel(mounted.toolbar, "community-category-label"));
        });
    }

    private void verifyAllLabelsAndGeometry(float fontScale) {
        main(() -> {
            for (int width : new int[]{320, 360, 412}) {
                Fixture fixture = fixture(fontScale);
                for (String view : VIEWS) for (String category : CATEGORIES) {
                    fixture.view.setValue(view); fixture.category.setValue(category); layout(fixture.toolbar, width);
                    assertGeometry(fixture);
                    assertTextFits(requiredLabel(fixture.toolbar, "community-view-label"));
                    assertTextFits(requiredLabel(fixture.toolbar, "community-category-label"));
                    assertEquals(fontScale, fixture.toolbar.getResources().getConfiguration().fontScale, .001f);
                }
                assertTrue("Programmatic rendering must not issue a filter callback", fixture.views.isEmpty());
                assertTrue(fixture.categories.isEmpty()); fixture.dismiss();
            }
        });
    }
    private static void assertGeometry(Fixture fixture) {
        View root = fixture.toolbar;
        View[] controls = {fixture.view, fixture.category, required(root, "community-compose"), required(root, "community-manage")};
        Rect previous = null; Integer center = null;
        for (View control : controls) {
            Rect current = relativeBounds((ViewGroup) root, control);
            assertTrue("Every control needs a complete 48dp touch height: " + control.getTag(), current.height() >= DesignUi.dp(control.getContext(), 48));
            assertTrue("No control may overflow the toolbar", new Rect(0, 0, root.getWidth(), root.getHeight()).contains(current));
            if (previous != null) assertTrue("Neighboring controls must not overlap", previous.right <= current.left);
            if (center != null) assertTrue("Actions and filters must share one horizontal center line", Math.abs(center - current.centerY()) <= 1);
            if (control != fixture.view && control != fixture.category)
                assertTrue("Icon actions need a full 48dp touch width", current.width() >= DesignUi.dp(control.getContext(), 48));
            previous = current; center = current.centerY();
        }
    }
    private Fixture fixture(float scale) { return fixture(target, scale); }
    private Fixture fixture(Context base, float scale) {
        Configuration config = new Configuration(base.getResources().getConfiguration()); config.fontScale = scale;
        ContextThemeWrapper themed = new ContextThemeWrapper(base, R.style.Theme_Morrow); themed.applyOverrideConfiguration(config);
        return new Fixture(themed);
    }
    private static final class Fixture {
        final CommunityFeedFilter view, category;
        final CommunityFeedToolbar toolbar;
        final List<String> views = new ArrayList<>(), categories = new ArrayList<>();
        final AtomicInteger composes = new AtomicInteger(), managements = new AtomicInteger();
        Fixture(Context context) {
            view = new CommunityFeedFilter(context, views::add); category = CommunityFeedFilter.categories(context, () -> true, categories::add);
            toolbar = new CommunityFeedToolbar(context, view, category, composes::incrementAndGet, managements::incrementAndGet);
        }
        void dismiss() { view.dismiss(); category.dismiss(); }
    }
    private static void layout(View view, int widthDp) {
        view.measure(View.MeasureSpec.makeMeasureSpec(DesignUi.dp(view.getContext(), widthDp), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
    }
    private static Rect relativeBounds(ViewGroup root, View view) {
        Rect result = new Rect(0, 0, view.getWidth(), view.getHeight()); root.offsetDescendantRectToMyCoords(view, result); return result;
    }
    private static void assertTextFits(TextView text) {
        Layout layout = text.getLayout(); assertNotNull(text.getText().toString(), layout);
        assertTrue("A selected label must not disappear", layout.getLineCount() > 0);
        int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
        for (int line = 0; line < layout.getLineCount(); line++) {
            assertEquals("No selected label may be ellipsized", 0, layout.getEllipsisCount(line));
            assertTrue("Horizontal clipping: " + text.getText(), layout.getLineMax(line) <= width + 1);
        }
        assertEquals("All of the selected label must be rendered", text.getText().length(), layout.getLineEnd(layout.getLineCount() - 1));
        assertTrue("Vertical clipping: " + text.getText(), layout.getHeight() <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
    }
    private static TextView requiredLabel(View root, String tag) { return (TextView) required(root, tag); }
    private static View required(View root, String tag) { View view = root.findViewWithTag(tag); assertNotNull(tag, view); return view; }
    private static IconView firstIcon(View root) {
        if (root instanceof IconView) return (IconView) root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            IconView found = firstIcon(((ViewGroup) root).getChildAt(i)); if (found != null) return found;
        }
        return null;
    }
    private static String iconName(IconView icon) {
        try { Field field = IconView.class.getDeclaredField("icon"); field.setAccessible(true); return (String) field.get(icon); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static void main(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
}
