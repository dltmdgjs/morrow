package com.example.myserver.service.chatguard;

import com.example.myserver.service.ChatPresentationAssembler;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ChatMealPresentationToolsTest {
    private final ChatPresentationAssembler.Attempt attempt = mock(ChatPresentationAssembler.Attempt.class);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test void toolsAreOnlyCatalogReadAndLocalPresentationSelection() {
        var tools = ChatMealPresentationTools.callbacks(attempt, mapper);
        assertThat(tools).extracting(t -> t.getToolDefinition().name()).containsExactly("searchMealCatalog", "showMealOptions");
        assertThat(tools).allSatisfy(t -> assertThat(t.getToolDefinition().description()).contains("저장하지"));
    }

    @Test void catalogSearchIsBoundedAndDoesNotAcceptExtraArgumentsOrUserIds() {
        var search = ChatMealPresentationTools.callbacks(attempt, mapper).get(0);
        when(attempt.searchMealCandidates("두부덮밥")).thenReturn(List.of());
        assertThat(search.call("{\"keyword\":\"두부덮밥\",\"memberId\":999}")).isEqualTo("[]");
        verifyNoInteractions(attempt);
        for (int i = 0; i < 8; i++) search.call("{\"keyword\":\"두부덮밥\"}");
        verify(attempt, times(2)).searchMealCandidates("두부덮밥"); // Invalid calls also consume budget.
        verify(attempt, never()).selectMeals(any());
    }

    @Test void structuredMealReferencesReachAssemblerWithoutNutritionOrWrites() {
        var select = ChatMealPresentationTools.callbacks(attempt, mapper).get(1);
        when(attempt.selectMeals(any())).thenReturn(List.of());
        String request = "{\"meals\":[{\"foodMasterId\":21,\"amount\":175.5,\"reason\":\"단백질을 더할 수 있는 식사 후보예요.\"}]}";
        assertThat(select.call(request)).isEqualTo("[]");
        verify(attempt).selectMeals(List.of(new ChatPresentationAssembler.MealSelection(21L, 175.5,
                "단백질을 더할 수 있는 식사 후보예요.")));
        select.call(request);
        verify(attempt, times(1)).selectMeals(any());
    }

    @Test void invalidSelectionsCannotSupplyInventedNutrition() {
        for (String request : List.of("invalid", "{\"meals\":[]}",
                "{\"meals\":[{\"foodMasterId\":21,\"amount\":0,\"reason\":\"x\"}]}",
                "{\"meals\":[{\"foodMasterId\":-1,\"amount\":100,\"reason\":\"x\"}]}",
                "{\"meals\":[{\"foodMasterId\":21,\"amount\":100,\"reason\":\"x\",\"calories\":1}]}",
                "{\"meals\":[{\"foodMasterId\":21,\"amount\":1e500,\"reason\":\"x\"}]}")) {
            ChatMealPresentationTools.callbacks(attempt, mapper).get(1).call(request);
        }
        verifyNoInteractions(attempt);
    }

    @Test void unavailableOptionalCatalogLeavesTextPathAvailable() {
        when(attempt.searchMealCandidates("두부")).thenThrow(new IllegalStateException("private data must not escape"));
        String response = ChatMealPresentationTools.callbacks(attempt, mapper).get(0).call("{\"keyword\":\"두부\"}");
        assertThat(response).contains("UNAVAILABLE").doesNotContain("private data");
    }
}
