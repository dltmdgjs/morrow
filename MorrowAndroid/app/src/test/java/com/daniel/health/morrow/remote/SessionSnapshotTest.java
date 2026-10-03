package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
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
