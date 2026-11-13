package com.daniel.health.morrow.remote;

import org.junit.Test;
import static org.junit.Assert.*;

/** Pure scoped decision tests: no Android preferences, credentials, network, or account data. */
public final class FoodPhotoConsentStoreTest {
    private static final String ORIGIN = "https://photo-consent.example.test/";

    @Test public void absentGrantedWithdrawnAndUnknownPositiveVersionsRemainDistinct() {
        FoodPhotoConsentStore store = new FoodPhotoConsentStore.Memory();
        assertEquals(0, store.read(ORIGIN, 17));
        store.write(ORIGIN, 17, 1); assertEquals(1, store.read(ORIGIN, 17));
        store.write(ORIGIN, 17, 99); assertEquals(99, store.read(ORIGIN, 17));
        store.write(ORIGIN, 17, -1); assertEquals(-1, store.read(ORIGIN, 17));
        store.write(ORIGIN, 17, 0); assertEquals(0, store.read(ORIGIN, 17));
    }

    @Test public void memberSchemeHostPortAndBasePathAreSeparateWhileEquivalentUrlsShareOneDecision() {
        FoodPhotoConsentStore store = new FoodPhotoConsentStore.Memory(); store.write(ORIGIN, 17, 1);
        assertEquals(1, store.read("https://PHOTO-CONSENT.example.test:443/", 17));
        assertEquals(0, store.read(ORIGIN, 18));
        for (String other : new String[]{"http://photo-consent.example.test/", "https://other.example.test/",
                "https://photo-consent.example.test:8443/", "https://photo-consent.example.test/a/",
                "https://photo-consent.example.test/b/"}) {
            assertEquals(0, store.read(other, 17)); store.write(other, 17, -1);
            assertEquals(-1, store.read(other, 17)); assertEquals(1, store.read(ORIGIN, 17));
        }
    }

    @Test public void eachDefaultMemoryInstanceIsIndependentAndDoesNotImportOtherPermissions() {
        FoodPhotoConsentStore first = new FoodPhotoConsentStore.Memory(), second = new FoodPhotoConsentStore.Memory();
        first.write(ORIGIN, 17, 1); assertEquals(0, second.read(ORIGIN, 17));
        second.write(ORIGIN, 17, -1); assertEquals(1, first.read(ORIGIN, 17));
    }

    @Test public void invalidScopeAndNegativeVersionsDoNotReplaceAnExistingGrant() {
        FoodPhotoConsentStore store = new FoodPhotoConsentStore.Memory(); store.write(ORIGIN, 17, 1);
        for (String invalid : new String[]{"not a URL", "https://user:password@photo-consent.example.test/",
                "https://photo-consent.example.test/?token=private", "https://photo-consent.example.test/#private"}) {
            expectInvalid(() -> store.write(invalid, 17, -1)); expectInvalid(() -> store.read(invalid, 17));
        }
        expectInvalid(() -> store.write(ORIGIN, 0, 1)); expectInvalid(() -> store.read(ORIGIN, -1));
        expectInvalid(() -> store.write(ORIGIN, 17, -2)); assertEquals(1, store.read(ORIGIN, 17));
    }

    private static void expectInvalid(Runnable action) {
        try { action.run(); fail("Invalid consent scope/version must be rejected"); }
        catch (IllegalArgumentException expected) { }
    }
}
