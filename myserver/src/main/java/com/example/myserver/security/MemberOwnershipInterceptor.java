package com.example.myserver.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.util.Map;

@Component
public class MemberOwnershipInterceptor implements HandlerInterceptor {
    private final MemberAccessGuard accessGuard;
    private final SecurityErrorWriter errorWriter;

    public MemberOwnershipInterceptor(MemberAccessGuard accessGuard, SecurityErrorWriter errorWriter) {
        this.accessGuard = accessGuard;
        this.errorWriter = errorWriter;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (request.getDispatcherType() == DispatcherType.ASYNC
                || request.getDispatcherType() == DispatcherType.ERROR) {
            return true;
        }

        Long requestedMemberId = requestedMemberId(request);
        if (requestedMemberId == null) {
            return true;
        }

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthenticatedMember member)) {
            errorWriter.writeUnauthorized(response);
            return false;
        }

        try {
            accessGuard.assertSelf(member.memberId(), requestedMemberId);
            return true;
        } catch (AccessDeniedException denied) {
            errorWriter.writeForbidden(response);
            return false;
        }
    }

    private static Long requestedMemberId(HttpServletRequest request) {
        Object attribute = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (!(attribute instanceof Map<?, ?> variables)) {
            return null;
        }

        Object value = variables.containsKey("memberId") ? variables.get("memberId") : variables.get("id");
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(value.toString());
        } catch (NumberFormatException ignored) {
            // Let Spring MVC produce its normal path-variable conversion response.
            return null;
        }
    }
}
