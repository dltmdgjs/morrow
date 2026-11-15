package com.daniel.health.morrow.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import com.daniel.health.morrow.remote.ApiError;
import org.junit.Test;

public final class CommunityPublicationCopyTest {
    @Test public void uncertainNewPostUsesOneUserFacingMessage() {
        ApiError failure = new ApiError(0, "NETWORK_ERROR",
                "서버에 연결하지 못했어요. 연결과 서버 주소를 확인해 주세요.");
        String message = CommunityScreen.publicationFailureMessage(failure, false);
        assertEquals("게시 여부를 확인하지 못했어요. 다시 시도해 주세요.", message);
        assertFalse(message.contains("같은 요청"));
        assertFalse(message.contains("서버 주소"));
    }

    @Test public void malformedNewPostResponseStillExplainsUncertainPublication() {
        ApiError failure = new ApiError(0, "INVALID_RESPONSE", "서버 응답을 확인하지 못했어요.");
        assertEquals("게시 여부를 확인하지 못했어요. 다시 시도해 주세요.",
                CommunityScreen.publicationFailureMessage(failure, false));
    }

    @Test public void editKeepsItsExistingUncertainSaveWarning() {
        ApiError failure = new ApiError(0, "NETWORK_ERROR", "연결하지 못했어요.");
        assertEquals("연결하지 못했어요. 저장 여부를 확인하지 못했어요. 글을 다시 열어 변경 내용을 확인해 주세요.",
                CommunityScreen.publicationFailureMessage(failure, true));
    }

    @Test public void confirmedHttpFailureKeepsItsSpecificExplanation() {
        ApiError failure = new ApiError(409, "EDIT_CONFLICT", "다른 곳에서 수정한 글이에요.");
        assertEquals(failure.message, CommunityScreen.publicationFailureMessage(failure, false));
        assertEquals(failure.message, CommunityScreen.publicationFailureMessage(failure, true));
    }
}
