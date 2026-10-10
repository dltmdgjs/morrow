package com.daniel.health.morrow.data;

import org.junit.Test;
import static org.junit.Assert.*;

/** Pure URL checks: no network, API credentials, DNS or Android runtime is used. */
public final class ExerciseMediaUrlsTest {
    @Test public void onlyTheVerifiedOfficialHttpMediaHostIsUpgradedToHttps() {
        assertEquals("https://openapi.kspo.or.kr/web/video/0AUDLJ08S_00173.mp4",
                ExerciseMediaUrls.videoUrl("http://openapi.kspo.or.kr/web/video/0AUDLJ08S_00173.mp4"));
        assertEquals("https://openapi.kspo.or.kr/web/video/clip.mp4",
                ExerciseMediaUrls.videoUrl("http://openapi.kspo.or.kr:80/web/video/clip.mp4"));
        assertEquals("https://openapi.kspo.or.kr/web/image/scene.jpg",
                ExerciseMediaUrls.imageUrl("http://openapi.kspo.or.kr/web/image/scene.jpg"));
        assertNull(ExerciseMediaUrls.videoUrl("http://media.kspo.or.kr/clip.mp4"));
        assertNull(ExerciseMediaUrls.httpsUrl("http://example.org/clip.mp4"));
        assertNull(ExerciseMediaUrls.videoUrl("http://openapi.kspo.or.kr.example.org/clip.mp4"));
    }

    @Test public void completeHttpsUrlsPreservePathEscapesAndQueryExactlyOnce() {
        String url = "https://media.kspo.or.kr/videos/%EC%8A%A4%EC%BF%BC%ED%8A%B8%20%2B%20%26.MP4?file=a%2Fb%26c&v=1+2";
        assertEquals(url, ExerciseMediaUrls.httpsUrl(url));
        assertEquals(url, ExerciseMediaUrls.videoUrl(url));
        assertFalse(ExerciseMediaUrls.videoUrl(url).contains("%2520"));
        assertEquals("https://example.org/image%20one.jpeg?size=300&v=a%2Bb",
                ExerciseMediaUrls.imageUrl("https://example.org/image%20one.jpeg?size=300&v=a%2Bb"));
    }

    @Test public void progressiveVideoExtensionsAreRecognizedWithoutGuessingFromQuery() {
        for (String extension : new String[]{"mp4", "m4v", "webm", "mov", "avi", "mpeg", "mpg"}) {
            String value = "https://example.org/fixture." + extension;
            assertEquals(extension, value, ExerciseMediaUrls.videoUrl(value));
        }
        for (String value : new String[]{"https://openapi.kspo.or.kr/web/video/",
                "https://example.org/error.html", "https://example.org/view?file=clip.mp4",
                "https://apis.data.go.kr/B551014/SRVC_TODZ_VDO_PKG/TODZ_VDO_TRNG_VIDEO_I?resultType=json",
                "https://example.org/clip.mp4/", "https://example.org/scene.jpg",
                "https://example.org/clip.m3u8", "https://example.org/clip.mpd"}) {
            assertNull(value, ExerciseMediaUrls.videoUrl(value));
        }
    }

    @Test public void imageFormatsAreIndependentOfPlayableVideoFormats() {
        for (String extension : new String[]{"jpg", "jpeg", "png", "webp", "gif"}) {
            String value = "https://example.org/scene." + extension;
            assertEquals(extension, value, ExerciseMediaUrls.imageUrl(value));
        }
        for (String value : new String[]{"https://example.org/images/", "https://example.org/scene.svg",
                "https://example.org/clip.mp4", "https://example.org/image.html",
                "https://example.org/images?file=scene.jpg"}) {
            assertNull(value, ExerciseMediaUrls.imageUrl(value));
        }
    }

    @Test public void sensitiveLocalAndMalformedUrlsFailClosed() {
        for (String url : new String[]{null, "", "javascript:alert(1)", "content://media/clip.mp4",
                "file:///sdcard/clip.mp4", "intent://clip.mp4", "https://user:secret@example.org/clip.mp4",
                "https://example.org/clip.mp4#fragment", "https://localhost/clip.mp4",
                "https://10.0.2.2/clip.mp4", "https://127.0.0.1/clip.mp4", "https://[::1]/clip.mp4",
                "https://0x7f.0x0.0x0.0x1/clip.mp4", "https://internal.local/clip.mp4",
                "https://host.home.arpa/clip.mp4", "https://private.internal/clip.mp4",
                "https://example.org:8080/clip.mp4", "https://example.org/clip\n.mp4",
                "https://example.org/clip%0A.mp4", "https://example.org/clip.mp4?x=%0D%0A",
                "https://example.org/clip.mp4#", "https://example.org/clip%XY.mp4",
                "https://example.org /clip.mp4", "https://example.org./clip.mp4"}) {
            assertNull(String.valueOf(url), ExerciseMediaUrls.httpsUrl(url));
            assertNull(String.valueOf(url), ExerciseMediaUrls.videoUrl(url));
            assertNull(String.valueOf(url), ExerciseMediaUrls.imageUrl(url));
        }
    }

    @Test public void mimeTypesUseTheValidatedFilenameRatherThanQueryParameters() {
        assertEquals("video/mp4", ExerciseMediaUrls.mimeType("https://example.org/clip.mp4"));
        assertEquals("video/mp4", ExerciseMediaUrls.mimeType("https://example.org/clip.m4v"));
        assertEquals("video/webm", ExerciseMediaUrls.mimeType("https://example.org/clip.webm?type=video/mp4"));
        assertEquals("video/quicktime", ExerciseMediaUrls.mimeType("https://example.org/clip.mov"));
        assertEquals("video/x-msvideo", ExerciseMediaUrls.mimeType("https://example.org/clip.avi"));
        assertEquals("video/mpeg", ExerciseMediaUrls.mimeType("https://example.org/clip.mpeg"));
        assertEquals("video/mpeg", ExerciseMediaUrls.mimeType("https://example.org/clip.mpg"));
        assertNull(ExerciseMediaUrls.mimeType("https://example.org/view?name=clip.mp4"));
        assertNull(ExerciseMediaUrls.mimeType("file:///sdcard/clip.mp4"));
        assertNull(ExerciseMediaUrls.mimeType(null));
    }
}
