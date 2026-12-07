package org.klkt.klktaccouting.portal;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class PortalUnitConfiguration implements WebMvcConfigurer {
    private final PortalUnitInterceptor units;
    private final org.klkt.klktaccouting.commerce.SubscriptionAccess subscriptions;

    PortalUnitConfiguration(PortalUnitInterceptor units,org.klkt.klktaccouting.commerce.SubscriptionAccess subscriptions) {
        this.units = units;
        this.subscriptions=subscriptions;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(units).addPathPatterns("/api/portal/**", "/api/dm/accounts", "/api/dm/accounts/details");
        registry.addInterceptor(subscriptions).addPathPatterns("/api/portal/**","/api/dm/**","/api/cate/**","/api/core/**","/api/purchases/**","/api/commerce/cash/**");
    }
}
