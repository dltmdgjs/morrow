package com.example.myserver.config;

import com.example.myserver.security.MemberOwnershipInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
public class WebMvcConfig implements WebMvcConfigurer {
    private final MemberOwnershipInterceptor memberOwnershipInterceptor;

    public WebMvcConfig(MemberOwnershipInterceptor memberOwnershipInterceptor) {
        this.memberOwnershipInterceptor = memberOwnershipInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(memberOwnershipInterceptor).addPathPatterns("/api/members/**");
    }
}
