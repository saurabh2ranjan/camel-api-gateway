package com.gateway.routes;

import org.apache.camel.builder.RouteBuilder;
import org.springframework.stereotype.Component;

/**
 * PHASE 1 — Java DSL core patterns + internals demonstration.
 *
 * READ THIS BEFORE THE CODE:
 *
 * When Spring Boot starts, CamelAutoConfiguration detects all RouteBuilder
 * beans and calls configure() on each one ONCE. The DSL calls (from, to,
 * process, filter, etc.) do NOT execute business logic at this point —
 * they build a RouteDefinition tree (a graph of ProcessorDefinition nodes).
 *
 * After configure() returns, Camel compiles that tree into a linked chain
 * of Processor objects and starts the Consumer (the "from" endpoint).
 *
 * At runtime, each incoming message becomes an Exchange that flows through
 * the compiled Processor chain. configure() is NEVER called again.
 *
 * WHY {{...}} INSTEAD OF GatewayConfig.serviceUrl()?
 *
 * configure() runs DURING Spring context initialization, before
 * @ConfigurationProperties binding completes. Calling gatewayConfig.serviceUrl()
 * at DSL build time hits a null services map and throws NPE.
 *
 * Camel's {{property.key}} placeholder is resolved at ROUTE STARTUP time
 * (after the full context is ready), not at DSL build time. It reads from
 * Spring Boot's Environment — so application.yml values are available.
 * This is the correct Camel-idiomatic approach for embedding config in routes.
 *
 * WHY NO REST DSL IN THIS CLASS?
 *
 * Camel REST DSL "inlines" the body of any direct: target route into the
 * REST route and assigns it the SAME routeId. Two routes with the same id
 * cannot coexist — the REST route silently overwrites the direct route,
 * so direct:contentBasedRoute never gets a consumer registered.
 *
 * Solution: separate concerns. This class is pure routing logic, testable
 * via direct: endpoints. The HTTP layer lives in RestApiRoute and simply
 * delegates to this class's direct: endpoints.
 */
@Component
public class GatewayRoute extends RouteBuilder {

    @Override
    public void configure() {

        // ----------------------------------------------------------------
        // ROUTE 1: Simple proxy — static destination resolved at route startup
        //
        // {{gateway.services.order-service}} is a Camel property placeholder.
        // Resolved ONCE when the route starts (not per exchange, not at DSL
        // build time). Camel reads it from Spring's Environment, which includes
        // all application.yml values. Safe: no NPE risk during configure().
        // ----------------------------------------------------------------
        from("direct:proxyToOrderService")
            .routeId("route-proxy-order")
            .log("Proxying to order-service: ${header.CamelHttpPath}")
            .removeHeaders("CamelHttp*")
            .to("{{gateway.services.order-service}}?bridgeEndpoint=true");


        // ----------------------------------------------------------------
        // ROUTE 2: Dynamic destination resolved per exchange using toD()
        // ----------------------------------------------------------------
        from("direct:dynamicProxy")
            .routeId("route-dynamic-proxy")
            .log("Dynamic routing to: ${header.targetService}")
            .toD("${header.targetService}?bridgeEndpoint=true");


        // ----------------------------------------------------------------
        // ROUTE 3: Content-Based Router (CBR)
        // ----------------------------------------------------------------
        from("direct:contentBasedRoute")
            .routeId("route-cbr")
            .choice()
                .when(header("type").isEqualTo("order"))
                    .log("Routing to order handler")
                    .to("direct:proxyToOrderService")
                .when(header("type").isEqualTo("inventory"))
                    .log("Routing to inventory handler")
                    .to("{{gateway.services.inventory-service}}?bridgeEndpoint=true")
                .otherwise()
                    .log("Unknown type: ${header.type}")
                    .setHeader("CamelHttpResponseCode", constant(400))
                    .setBody(constant("{\"error\": \"Unknown service type\"}"))
            .end();
    }
}
