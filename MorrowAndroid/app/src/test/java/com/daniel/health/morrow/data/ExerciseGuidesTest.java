package com.daniel.health.morrow.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ExerciseGuidesTest {
    @Test public void readsRealMetadataWithoutConvertingVideoLengthToTrainingTime() {
        ExerciseGuides value = ExerciseGuides.parse(json("{\"status\":\"READY\",\"exercises\":[{\"exerciseName\":\"스쿼트\",\"title\":\"스쿼트 기본 자세\",\"videoUrl\":\"https://media.kspo.or.kr/fixture.mp4\",\"description\":\"무릎 방향을 확인하세요.\",\"duration\":\"00:42\",\"bodyPart\":\"하체\",\"equipment\":\"맨몸\",\"sets\":\"3세트\",\"repetitions\":\"10회\"}]}"));
        assertEquals(ExerciseGuides.Status.READY, value.status); assertEquals(1, value.exercises.size());
        ExerciseGuides.Exercise exercise = value.exercises.get(0);
        assertEquals("스쿼트 기본 자세", exercise.title); assertEquals("00:42", exercise.duration);
        assertEquals("3세트", exercise.sets); assertEquals("10회", exercise.repetitions);
        assertEquals(ExerciseGuides.SOURCE_URL, exercise.sourceUrl); assertNull(exercise.imageUrl);
        try { value.exercises.clear(); fail("The response must be immutable"); }
        catch (UnsupportedOperationException expected) { }
    }
    @Test public void missingOptionalFieldsStayMissingAndExerciseNameIsTheTitleFallback() {
        ExerciseGuides value = ExerciseGuides.parse(json("{\"status\":\"READY\",\"exercises\":[{\"exerciseName\":\"플랭크\",\"videoUrl\":\"https://media.kspo.or.kr/p.mp4\",\"duration\":12}]}"));
        assertEquals("플랭크", value.exercises.get(0).title);
        assertEquals("", value.exercises.get(0).duration); assertEquals("", value.exercises.get(0).sets);
        assertEquals("", value.exercises.get(0).equipment);
    }
    @Test public void invalidCardsAreDroppedAndEmptyReadyIsNotRendered() {
        ExerciseGuides value = ExerciseGuides.parse(json("{\"status\":\"READY\",\"exercises\":[null,{\"title\":\"스쿼트\",\"videoUrl\":\"javascript:alert(1)\"},{\"videoUrl\":\"https://media.kspo.or.kr/p.mp4\"}]}"));
        assertEquals(ExerciseGuides.Status.NO_MATCH, value.status); assertTrue(value.exercises.isEmpty());
        assertEquals(ExerciseGuides.Status.UNAVAILABLE, ExerciseGuides.parse(json("{\"status\":\"NEW_STATUS\"}")).status);
        assertEquals(ExerciseGuides.Status.UNAVAILABLE, ExerciseGuides.parse(null).status);
    }
    @Test public void nonReadyEnvelopesCannotExposeInjectedCardsOrRawProviderError() {
        for (String status : new String[]{"NOT_CONFIGURED", "UNAVAILABLE", "NO_MATCH"}) {
            ExerciseGuides value = ExerciseGuides.parse(json("{\"status\":\"" + status + "\",\"message\":\"serviceKey=secret\",\"exercises\":[{\"title\":\"Injected\",\"videoUrl\":\"https://example.org/p.mp4\"}]}"));
            assertTrue(value.exercises.isEmpty());
            if (status.equals("UNAVAILABLE")) assertFalse(value.message.contains("secret"));
        }
    }
    @Test public void mediaLinksMustBePublicHttpUrlsWithoutCredentialsOrLocalAddresses() {
        assertEquals("https://media.kspo.or.kr/a.mp4?file=123", ExerciseGuides.safePublicUrl("https://media.kspo.or.kr/a.mp4?file=123"));
        assertEquals("http://media.kspo.or.kr/a.mp4", ExerciseGuides.safePublicUrl("http://media.kspo.or.kr/a.mp4"));
        for (String url : new String[]{"javascript:alert(1)", "content://media/a", "file:///sdcard/a", "intent://video", "https://user:secret@example.org/a", "http://localhost/a", "http://10.0.2.2/a", "https://127.0.0.1/a", "http://[::1]/a", "http://0x7f.0x0.0x0.0x1/a", "https://internal.local/a", "https://host.home.arpa/a", "https://example.org:8080/a", "https://example.org/\nsecret", "https://example.org /a", "https://example.org./a"})
            assertNull(url, ExerciseGuides.safePublicUrl(url));
    }
    private static JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
}
