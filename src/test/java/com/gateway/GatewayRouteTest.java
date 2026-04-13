package com.gateway;

import org.apache.camel.CamelContext;
import org.apache.camel.EndpointInject;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.AdviceWith;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.test.spring.junit5.CamelSpringBootTest;
import org.apache.camel.test.spring.junit5.UseAdviceWith;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PHASE 1 — Camel Testing Fundamentals.
 *
 * Key concepts:
 *
 * 1. @CamelSpringBootTest — loads the full Spring + Camel context.
 *    Registers CamelContext, all RouteBuilders, all Camel beans.
 *
 * 2. @UseAdviceWith — tells Camel NOT to auto-start. You must call
 *    camelContext.start() manually after AdviceWith modifications.
 *    Essential for intercepting/replacing endpoints in tests.
 *
 * 3.
 *
 * — lets you surgically modify a route for a test:
 *    replace a real HTTP endpoint with a mock, intercept processors,
 *    weave in additional logic. Does NOT require changing production code.
 *
 * 4. MockEndpoint — a test-only endpoint that records messages and
 *    lets you assert on them. Use mock:name to refer to it.
 */
@CamelSpringBootTest
@SpringBootTest
@UseAdviceWith
@ActiveProfiles("test")
class GatewayRouteTest {

    @Autowired
    private CamelContext camelContext;

    @Autowired
    private ProducerTemplate producerTemplate;

    @EndpointInject("mock:orderService")
    private MockEndpoint mockOrderService;

    @Test
    void contentBasedRouter_shouldRouteOrderTypeToOrderService() throws Exception {
        // INTERCEPT: replace the real HTTP call with a mock endpoint
        AdviceWith.adviceWith(camelContext, "route-cbr", advice ->
            advice.interceptSendToEndpoint("direct:proxyToOrderService")
                  .skipSendToOriginalEndpoint()
                  .to("mock:orderService")
        );

        camelContext.start();

        // EXPECT: mock receives exactly 1 message
        mockOrderService.expectedMessageCount(1);
        mockOrderService.expectedHeaderReceived("type", "order");

        // ACT: send a message with type=order header
        producerTemplate.sendBodyAndHeader("direct:contentBasedRoute",
                "{\"orderId\": 42}", "type", "order");

        // ASSERT: verify mock expectations
        mockOrderService.assertIsSatisfied();
    }

    @Test
    void contentBasedRouter_unknownType_shouldReturn400() throws Exception {
        AdviceWith.adviceWith(camelContext, "route-cbr", advice -> {
            // no intercept needed — the otherwise() branch sets headers inline
        });

        camelContext.start();

        var result = producerTemplate.requestBodyAndHeader(
                "direct:contentBasedRoute", "{}", "type", "unknown", String.class);

        assertThat(result).contains("Unknown service type");
    }
}
