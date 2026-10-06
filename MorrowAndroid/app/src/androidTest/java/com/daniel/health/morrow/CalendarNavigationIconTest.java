package com.daniel.health.morrow;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.view.View;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.IconView;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Icon-only fixtures: no Activity, account, session, gateway, HTTP or device-setting changes. */
@RunWith(AndroidJUnit4.class)
public final class CalendarNavigationIconTest {
    @Before public void requireDisposablePackage() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void navigationArrowsMirrorWithTheSameSizeAndStrokeAt21And32Dp() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
            for (int sizeDp : new int[]{21, 32}) {
                try (Icon left = render(context, "arrow-left", sizeDp);
                     Icon right = render(context, "arrow", sizeDp)) {
                    int expectedSize = DesignUi.dp(context, sizeDp);
                    assertEquals(expectedSize, left.view.getMeasuredWidth());
                    assertEquals(expectedSize, left.view.getMeasuredHeight());
                    assertEquals(left.bitmap.getWidth(), right.bitmap.getWidth());
                    assertEquals(left.bitmap.getHeight(), right.bitmap.getHeight());
                    assertMirrored(left.bitmap, right.bitmap);
                    Rect leftBounds = inkBounds(left.bitmap), rightBounds = inkBounds(right.bitmap);
                    assertEquals(new Rect(expectedSize - rightBounds.right, rightBounds.top,
                            expectedSize - rightBounds.left, rightBounds.bottom), leftBounds);

                    // The center column crosses only the shaft, not either diagonal arrowhead.
                    double leftStroke = alphaColumnWidth(left.bitmap, expectedSize / 2);
                    double rightStroke = alphaColumnWidth(right.bitmap, expectedSize / 2);
                    assertEquals(leftStroke, rightStroke, .02);
                    assertEquals("The existing right-arrow 1.8-unit stroke is retained",
                            1.8 * expectedSize / 24.0, leftStroke, 1.0);
                    assertEquals(DesignUi.INK, left.bitmap.getPixel(expectedSize / 2, expectedSize / 2));
                    assertEquals(DesignUi.INK, right.bitmap.getPixel(expectedSize / 2, expectedSize / 2));
                }
            }
        });
    }

    @Test public void leftArrowKeepsTheRightArrowShaftInsteadOfTheBackChevron() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
            try (Icon left = render(context, "arrow-left", 21);
                 Icon right = render(context, "arrow", 21);
                 Icon chevron = render(context, "back", 21);
                 Icon unknown = render(context, "not-a-navigation-icon", 21)) {
                int middle = left.bitmap.getWidth() / 2;
                assertEquals(255, Color.alpha(left.bitmap.getPixel(middle, middle)));
                assertEquals(255, Color.alpha(right.bitmap.getPixel(middle, middle)));
                assertEquals("A chevron has no horizontal shaft", 0, Color.alpha(chevron.bitmap.getPixel(middle, middle)));
                assertTrue(alphaCoverage(left.bitmap) > alphaCoverage(chevron.bitmap));
                assertEquals("An unknown icon must not be mistaken for a rendered arrow", 0, alphaCoverage(unknown.bitmap));
                for (Icon icon : new Icon[]{left, right}) {
                    assertEquals("Keep custom vector drawing, not a stock button/image", IconView.class, icon.view.getClass());
                    assertNull(icon.view.getBackground());
                    assertEquals(1f, icon.view.getAlpha(), 0f);
                    assertFalse(icon.view.isClickable());
                    assertFalse(icon.view.isFocusable());
                    assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, icon.view.getImportantForAccessibility());
                }
            }
        });
    }

    private static Icon render(Context context, String glyph, int sizeDp) {
        IconView view = new IconView(context, glyph, DesignUi.INK);
        int size = DesignUi.dp(context, sizeDp);
        int exact = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY);
        view.measure(exact, exact);
        view.layout(0, 0, size, size);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        return new Icon(view, bitmap);
    }

    private static void assertMirrored(Bitmap left, Bitmap right) {
        long difference = 0;
        for (int y = 0; y < left.getHeight(); y++) {
            for (int x = 0; x < left.getWidth(); x++) {
                difference += Math.abs(Color.alpha(left.getPixel(x, y))
                        - Color.alpha(right.getPixel(right.getWidth() - 1 - x, y)));
            }
        }
        long coverage = alphaCoverage(left);
        assertTrue("Both arrow names must render visible geometry", coverage > 0 && alphaCoverage(right) > 0);
        // Permit subpixel anti-aliasing differences, but not different arrow shapes or thickness.
        assertTrue("Mirrored alpha differs by less than 1% of ink: " + difference + "/" + coverage,
                difference <= coverage * .01);
    }

    private static Rect inkBounds(Bitmap bitmap) {
        int left = bitmap.getWidth(), top = bitmap.getHeight(), right = 0, bottom = 0;
        for (int y = 0; y < bitmap.getHeight(); y++) {
            for (int x = 0; x < bitmap.getWidth(); x++) {
                if (Color.alpha(bitmap.getPixel(x, y)) == 0) continue;
                left = Math.min(left, x); top = Math.min(top, y);
                right = Math.max(right, x + 1); bottom = Math.max(bottom, y + 1);
            }
        }
        return new Rect(left, top, right, bottom);
    }

    private static long alphaCoverage(Bitmap bitmap) {
        long coverage = 0;
        for (int y = 0; y < bitmap.getHeight(); y++) {
            for (int x = 0; x < bitmap.getWidth(); x++) coverage += Color.alpha(bitmap.getPixel(x, y));
        }
        return coverage;
    }

    private static double alphaColumnWidth(Bitmap bitmap, int x) {
        double coverage = 0;
        for (int y = 0; y < bitmap.getHeight(); y++) coverage += Color.alpha(bitmap.getPixel(x, y)) / 255.0;
        return coverage;
    }

    private static final class Icon implements AutoCloseable {
        final IconView view;
        final Bitmap bitmap;
        Icon(IconView view, Bitmap bitmap) { this.view = view; this.bitmap = bitmap; }
        @Override public void close() { bitmap.recycle(); }
    }
}
