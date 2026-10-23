package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import com.google.gson.Gson;
import java.time.Instant;
import org.junit.Test;
import static org.junit.Assert.*;

public final class SessionSnapshotTest {
    @Test public void rotationRetainsAccountScopeAndChangesTokenPair() {
        SessionSnapshot first = SessionSnapshot.validate(response(7, "one"), null);
        SessionSnapshot rotated = SessionSnapshot.validate(response(7, "two"), first);
        assertTrue(first.sameSession(rotated));
        assertFalse(first.sameTokens(rotated));
        assertEquals(first.sessionKey, rotated.sessionKey);
    }

    @Test public void separateLoginHasNewScopeEvenForTheSameMember() {
        SessionSnapshot first = SessionSnapshot.validate(response(7, "one"), null);
        SessionSnapshot second = SessionSnapshot.validate(response(7, "two"), null);
        assertFalse(first.sameSession(second));
    }

    @Test public void memberIdentityAndExpirationAreMandatory() {
        JsonObject noMember = response(7, "fixture"); noMember.remove("member"); invalid(noMember, null);
        JsonObject fractional = response(7, "fixture"); fractional.getAsJsonObject("member").addProperty("id", 7.5);
        invalid(fractional, null);
        JsonObject noProfile = response(7, "fixture"); noProfile.getAsJsonObject("member").remove("profileCompleted");
        invalid(noProfile, null);
        JsonObject wrongDate = response(7, "fixture"); wrongDate.addProperty("accessTokenExpiresAt", "not-an-instant");
        invalid(wrongDate, null);
        JsonObject expired = response(7, "fixture"); expired.addProperty("accessTokenExpiresAt", Instant.now().minusSeconds(1).toString());
        invalid(expired, null);
    }

    @Test public void refreshCannotChangeMemberAndTokensCannotInjectHeaders() {
        SessionSnapshot current = SessionSnapshot.validate(response(7, "one"), null);
        invalid(response(9, "two"), current);
        JsonObject injection = response(7, "fixture"); injection.addProperty("accessToken", "fixture\r\nX-Header:value");
        invalid(injection, null);
        JsonObject blank = response(7, "fixture"); blank.addProperty("refreshToken", " "); invalid(blank, null);
    }

    @Test public void callerCannotMutateValidatedMember() {
        JsonObject response = response(7, "one");
        SessionSnapshot snapshot = SessionSnapshot.validate(response, null);
        response.getAsJsonObject("member").addProperty("id", 9);
        assertEquals(7, snapshot.member.get("id").getAsLong());
    }

    @Test public void authenticationNeverGrantsLocalMenuComparisonPermission() {
        JsonObject response = response(7, "one"); response.addProperty("menuComparisonConsentVersion", 1);
        SessionSnapshot snapshot = SessionSnapshot.validate(response, null);
        assertEquals(0, snapshot.menuComparisonConsentVersion);
        SessionSnapshot granted = snapshot.withMenuComparisonConsent(1);
        assertEquals(0, SessionSnapshot.validate(response(7, "new-login"), null).menuComparisonConsentVersion);
        assertFalse(granted.sameSession(SessionSnapshot.validate(response(7, "new-login"), null)));
    }

    @Test public void rotationAndMemberRefreshRetainTheSameSessionsPermission() {
        SessionSnapshot granted = SessionSnapshot.validate(response(7, "one"), null).withMenuComparisonConsent(1);
        SessionSnapshot rotated = SessionSnapshot.validate(response(7, "two"), granted);
        assertEquals(1, rotated.menuComparisonConsentVersion);
        JsonObject member = rotated.member.deepCopy(); member.addProperty("name", "수정한 회원");
        assertEquals(1, rotated.withMember(member).menuComparisonConsentVersion);
        assertEquals(0, granted.withMenuComparisonConsent(0).menuComparisonConsentVersion);
        assertEquals(1, granted.menuComparisonConsentVersion);
    }

    @Test public void oldEncryptedSessionJsonDefaultsToNoConsentAndNewJsonRoundTrips() {
        Gson gson = new Gson();
        SessionSnapshot granted = SessionSnapshot.validate(response(7, "one"), null).withMenuComparisonConsent(1);
        JsonObject json = gson.toJsonTree(granted).getAsJsonObject();
        assertEquals(1, gson.fromJson(json, SessionSnapshot.class).menuComparisonConsentVersion);
        json.remove("menuComparisonConsentVersion");
        assertEquals(0, gson.fromJson(json, SessionSnapshot.class).menuComparisonConsentVersion);
    }

    @Test public void aDeclinedDecisionRoundTripsWithoutBecomingAgreement() {
        Gson gson = new Gson();
        SessionSnapshot declined = SessionSnapshot.validate(response(7, "one"), null)
                .withMenuComparisonConsent(-1).withMealGuidanceConsent(2);
        SessionSnapshot restored = gson.fromJson(gson.toJson(declined), SessionSnapshot.class);
        assertEquals(-1, restored.menuComparisonConsentVersion);
        assertEquals(2, restored.mealGuidanceConsentVersion);
        assertTrue(declined.sameSession(restored));
    }

    @Test public void rotationAndMemberRefreshRetainDeclineButNewLoginDoesNotInheritIt() {
        SessionSnapshot declined = SessionSnapshot.validate(response(7, "one"), null).withMenuComparisonConsent(-1);
        SessionSnapshot rotated = SessionSnapshot.validate(response(7, "two"), declined);
        assertEquals(-1, rotated.menuComparisonConsentVersion);
        JsonObject member = rotated.member.deepCopy(); member.addProperty("name", "수정한 회원");
        assertEquals(-1, rotated.withMember(member).menuComparisonConsentVersion);
        assertEquals(0, SessionSnapshot.validate(response(7, "new-login"), null).menuComparisonConsentVersion);
        assertEquals(0, SessionSnapshot.validate(response(8, "other-account"), null).menuComparisonConsentVersion);
    }

    @Test public void unsupportedConsentVersionsCannotBeGranted() {
        SessionSnapshot snapshot = SessionSnapshot.validate(response(7, "one"), null);
        for (int version : new int[]{-2, 2, Integer.MAX_VALUE}) {
            try { snapshot.withMenuComparisonConsent(version); fail("Unsupported consent accepted"); }
            catch (IllegalArgumentException expected) { }
        }
    }

    private static JsonObject response(long id, String suffix) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("profileCompleted", false);
        JsonObject response = new JsonObject(); response.add("member", member);
        response.addProperty("accessToken", "synthetic-access-" + suffix);
        response.addProperty("refreshToken", "synthetic-refresh-" + suffix);
        response.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(300).toString());
        response.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(600).toString()); return response;
    }

    private static void invalid(JsonObject response, SessionSnapshot previous) {
        try { SessionSnapshot.validate(response, previous); fail("Invalid session accepted"); }
        catch (RuntimeException expected) { }
    }
}
