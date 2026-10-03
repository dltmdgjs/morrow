package com.example.myserver.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerMapping;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MemberOwnershipInterceptorTest {
    private final MemberOwnershipInterceptor interceptor = new MemberOwnershipInterceptor(
            new MemberAccessGuard(),
            new SecurityErrorWriter(new ObjectMapper()));

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void asyncRedispatchDoesNotRepeatOwnershipCheck() throws Exception {
        MockHttpServletRequest request = memberRequest(2L);
        request.setDispatcherType(DispatcherType.ASYNC);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, new Object())).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void synchronousMismatchIsRejected() throws Exception {
        authenticate(1L);
        MockHttpServletRequest request = memberRequest(2L);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, new Object())).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("\"status\":403");
    }

    private static MockHttpServletRequest memberRequest(long memberId) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/members/" + memberId);
        request.setAttribute(
                HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,
                Map.of("id", Long.toString(memberId)));
        return request;
    }

    private static void authenticate(long memberId) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        new AuthenticatedMember(memberId),
                        null,
                        List.of()));
    }
}
