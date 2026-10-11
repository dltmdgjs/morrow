package com.daniel.health.morrow.data;

import java.io.IOException;
import org.junit.Test;
import static org.junit.Assert.*;

public final class FoodPhotoImageSizingTest {
    @Test public void samplingBoundsDecodeBeforeFinal1600Scale() {
        assertEquals(1, FoodPhotoImage.sampleSize(1600, 900, 1600));
        assertEquals(1, FoodPhotoImage.sampleSize(3200, 1800, 1600));
        assertEquals(2, FoodPhotoImage.sampleSize(6400, 3600, 1600));
        assertEquals(4, FoodPhotoImage.sampleSize(12000, 6000, 1600));
        assertEquals(16, FoodPhotoImage.sampleSize(30000, 1000, 1600));
    }

    @Test public void corruptDimensionsHugeDimensionsAndPixelBombsAreRejected() throws Exception {
        FoodPhotoImage.validateBounds(10000, 10000);
        for (int[] dimensions : new int[][]{{0, 20}, {-1, 200}, {30001, 1}, {10001, 10000}, {Integer.MAX_VALUE, Integer.MAX_VALUE}}) {
            try { FoodPhotoImage.validateBounds(dimensions[0], dimensions[1]); fail("Expected bounded image validation"); }
            catch (IOException expected) { assertNotNull(expected.getMessage()); }
        }
    }
}
