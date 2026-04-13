package com.gateway.routes;

import org.apache.camel.builder.RouteBuilder;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * PHASE 1 — REST DSL entry points.
 *
 * This class is deliberately separate from GatewayRoute.
 *
 * Camel REST DSL "inlines" the body of any direct: target route into the
 * generated REST route and assigns it the SAME routeId. If both lived in
 * the same RouteBuilder, the REST route would overwrite the direct route,
 * leaving no consumer on direct:contentBasedRoute.
 *
 * By isolating REST DSL here, these routes are pure forwarders:
 *   HTTP consumer → To[direct:X]
 * The routing logic stays in GatewayRoute, independently testable via
 * direct: endpoints without spinning up an HTTP server.
 *
 * This matches the single-responsibility principle:
 *   RestApiRoute  — defines the public HTTP API contract
 *   GatewayRoute  — implements the routing logic
 */
@Component
@Profile("!test")  // REST DSL inlines direct: route bodies and overwrites their routeIds
                   // — this breaks direct: consumers in tests. Exclude REST layer from
                   // test context; unit tests hit the direct: routes directly.
public class RestApiRoute extends RouteBuilder {

    @Override
    public void configure() {

        rest("/gateway")
            .get("/orders/{orderId}")
                .routeId("rest-get-orders")
                .description("Proxy GET to order-service")
                .to("direct:proxyToOrderService")

            .post("/route")
                .routeId("rest-post-route")
                .description("Dynamic routing based on 'type' header")
                .to("direct:contentBasedRoute");
    }
}
