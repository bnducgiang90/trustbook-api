package org.klkt.klktaccouting.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class PortalUnitConfiguration implements WebMvcConfigurer {
    private final SampleContextInterceptor sampleContext;
    private final PortalUnitInterceptor units;
    private final SubscriptionAccess subscriptions;

    PortalUnitConfiguration(SampleContextInterceptor sampleContext, PortalUnitInterceptor units,
                            SubscriptionAccess subscriptions) {
        this.sampleContext = sampleContext;
        this.units = units;
        this.subscriptions = subscriptions;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // QA-07: Isolate X-Portal-Sample BEFORE unit resolution and subscription checks so real MST data is never touched.
        registry.addInterceptor(sampleContext).addPathPatterns("/api/portal/**", "/api/dm/**", "/api/cate/**", "/api/core/**", "/api/purchases/**");
        // Catalog screens (/api/dm/**) read and write through procedures that take the unit from user.tax_code,
        // so a selected unit must reach them as well, or they would work on the home unit.
        registry.addInterceptor(units).addPathPatterns("/api/portal/**", "/api/dm/**");
        registry.addInterceptor(subscriptions).addPathPatterns("/api/portal/**","/api/dm/**","/api/cate/**","/api/core/**","/api/purchases/**","/api/commerce/cash/**");
    }
}
