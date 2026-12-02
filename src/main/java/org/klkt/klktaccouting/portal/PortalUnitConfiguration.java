package org.klkt.klktaccouting.portal;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class PortalUnitConfiguration implements WebMvcConfigurer {
    private final PortalUnitInterceptor units;

    PortalUnitConfiguration(PortalUnitInterceptor units) {
        this.units = units;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(units).addPathPatterns("/api/portal/**", "/api/dm/accounts", "/api/dm/accounts/details");
    }
}
