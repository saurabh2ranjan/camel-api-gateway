package com.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import lombok.Data;
import java.util.Map;

/**
 * Binds gateway.services.* from application.yml so routes can inject
 * downstream URLs without hardcoding strings in RouteBuilders.
 *
 * Why a config class and not @Value?
 * Routes are built once at startup. A config bean is type-safe,
 * testable, and lets us swap URLs per Spring profile without
 * touching route logic.
 *
 * Why @Component and not @Configuration?
 * @Configuration creates a CGLIB subclass proxy. ConfigurationProperties
 * binding (via ConfigurationPropertiesBindingPostProcessor) sets fields
 * on the real instance, but Camel's route builder fires early enough
 * that the proxy and real-instance field state can diverge before binding
 * completes. @Component is a plain bean — no proxy — binding is
 * always visible to all dependents.
 */
@Data
@ConfigurationProperties(prefix = "gateway")
public class GatewayConfig {

    private Map<String, String> services;

    public String serviceUrl(String serviceName) {
        String url = services.get(serviceName);
        if (url == null) {
            throw new IllegalArgumentException("No URL configured for service: " + serviceName);
        }
        return url;
    }
}
