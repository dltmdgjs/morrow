package com.example.myserver.service;

import com.example.myserver.dto.ai.AiFeedbackResponse;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.health.HealthSummaryResponse;
import com.example.myserver.exception.AiProviderUnavailableException;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AiFeedbackServiceTest {

    @Test
    void delegatesContextMappingAndReturnsFakeResult() {
        AiHealthContextService healthContexts = mock(AiHealthContextService.class);
        AiHealthContextMapper mapper = mock(AiHealthContextMapper.class);
        AiFeedbackGenerator generator = mock(AiFeedbackGenerator.class);
        AiHealthContext context = contextWithCurrentPeriod();
        AiFeedbackResponse expected = feedback();
        when(healthContexts.create(42L)).thenReturn(context);
        when(mapper.map(context)).thenReturn("context");
        when(generator.generate("context")).thenReturn(expected);

        var service = new AiFeedbackService(healthContexts, mapper, generator);

        assertThat(service.generate(42L)).isSameAs(expected);
        verify(healthContexts).create(42L);
        verify(mapper).map(context);
        verify(generator).generate("context");
    }

    @Test
    void preservesProviderFailure() {
        AiHealthContextService healthContexts = mock(AiHealthContextService.class);
        AiHealthContextMapper mapper = mock(AiHealthContextMapper.class);
        AiFeedbackGenerator generator = mock(AiFeedbackGenerator.class);
        AiHealthContext context = mock(AiHealthContext.class);
        when(healthContexts.create(7L)).thenReturn(context);
        when(mapper.map(context)).thenReturn("context");
        when(generator.generate("context")).thenThrow(new AiProviderUnavailableException());

        var service = new AiFeedbackService(healthContexts, mapper, generator);

        assertThatThrownBy(() -> service.generate(7L))
                .isInstanceOf(AiProviderUnavailableException.class);
    }

    @Test
    void doesNotMapOrCallProviderWhenContextCreationFails() {
        AiHealthContextService healthContexts = mock(AiHealthContextService.class);
        AiHealthContextMapper mapper = mock(AiHealthContextMapper.class);
        AiFeedbackGenerator generator = mock(AiFeedbackGenerator.class);
        when(healthContexts.create(9L)).thenThrow(new IllegalStateException("context failure"));
        var service = new AiFeedbackService(healthContexts, mapper, generator);

        assertThatThrownBy(() -> service.generate(9L)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(mapper, generator);
    }

    private static AiHealthContext contextWithCurrentPeriod() {
        AiHealthContext context = mock(AiHealthContext.class);
        HealthSummaryResponse summary = mock(HealthSummaryResponse.class);
        HealthSummaryResponse.Period period = new HealthSummaryResponse.Period(
                LocalDate.of(2026, 8, 6),
                LocalDate.of(2026, 8, 12),
                7);
        when(context.currentPeriod()).thenReturn(summary);
        when(summary.period()).thenReturn(period);
        return context;
    }

    private static AiFeedbackResponse feedback() {
        return new AiFeedbackResponse("종합", "체중", "식단", "운동", "데이터 안내");
    }
}
