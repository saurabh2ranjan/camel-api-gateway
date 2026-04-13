package com.gateway;

import org.apache.camel.CamelContext;
import org.apache.camel.EndpointInject;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.AdviceWith;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.test.spring.junit5.CamelSpringBootTest;
import org.apache.camel.test.spring.junit5.UseAdviceWith;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PHASE 2 — Testing Recipient List, Routing Slip, and Scatter-Gather.
 *
 * Key AdviceWith patterns used here:
 *
 *   interceptSendToEndpoint("direct:X")
 *     — intercepts when any route tries to send to direct:X
 *     — combined with skipSendToOriginalEndpoint() to avoid real processing
 *     — then redirect to a mock for assertion
 *
 * For Scatter-Gather we DON'T intercept — the stub direct: routes
 * already return controlled JSON, so we just assert on the merged body.
 *
 * IMPORTANT: Each test modifies the CamelContext before starting it.
 * With @UseAdviceWith, camelContext.start() must be called in every test.
 * The context is reset between tests by the test framework.
 */
@CamelSpringBootTest
@SpringBootTest
@UseAdviceWith
@ActiveProfiles("test")
class Phase2RouteTest {

    @Autowired CamelContext camelContext;
    @Autowired ProducerTemplate producerTemplate;

    @EndpointInject("mock:order")     MockEndpoint mockOrder;
    @EndpointInject("mock:audit")     MockEndpoint mockAudit;
    @EndpointInject("mock:validate")  MockEndpoint mockValidate;
    @EndpointInject("mock:enrich")    MockEndpoint mockEnrich;

    // The Spring context is shared across all tests in this class.
    // MockEndpoints accumulate messages across tests unless explicitly reset.
    // Reset before each test so assertions reflect only the current test's messages.
    @BeforeEach
    void resetMocks() {
        MockEndpoint.resetMocks(camelContext);
    }

    // ----------------------------------------------------------------
    // TEST 1: Recipient List — fan-out to both services
    //
    // We intercept the two stub routes and redirect to mocks.
    // Then verify both mocks received exactly one message.
    // ----------------------------------------------------------------
    @Test
    void recipientList_shouldSendToAllListedServices() throws Exception {
        AdviceWith.adviceWith(camelContext, "route-recipient-list", advice -> {
            advice.interceptSendToEndpoint("direct:orderService")
                  .skipSendToOriginalEndpoint()
                  .to("mock:order");
            advice.interceptSendToEndpoint("direct:auditService")
                  .skipSendToOriginalEndpoint()
                  .to("mock:audit");
        });

        camelContext.start();

        mockOrder.expectedMessageCount(1);
        mockAudit.expectedMessageCount(1);
        // Both mocks should receive the same original body
        mockOrder.expectedBodiesReceived("{\"item\":\"Widget\"}");
        mockAudit.expectedBodiesReceived("{\"item\":\"Widget\"}");

        producerTemplate.sendBodyAndHeader(
            "direct:fanOutToServices",
            "{\"item\":\"Widget\"}",
            "targetServices", "direct:orderService,direct:auditService"
        );

        mockOrder.assertIsSatisfied();
        mockAudit.assertIsSatisfied();
    }

    // ----------------------------------------------------------------
    // TEST 2: Recipient List — only services in the header are called
    //
    // If targetServices only lists orderService, auditService gets zero messages.
    // This proves the list is truly dynamic — adding/removing from the header
    // changes who gets the message.
    // ----------------------------------------------------------------
    @Test
    void recipientList_shouldOnlySendToServicesInHeader() throws Exception {
        AdviceWith.adviceWith(camelContext, "route-recipient-list", advice -> {
            advice.interceptSendToEndpoint("direct:orderService")
                  .skipSendToOriginalEndpoint()
                  .to("mock:order");
            advice.interceptSendToEndpoint("direct:auditService")
                  .skipSendToOriginalEndpoint()
                  .to("mock:audit");
        });

        camelContext.start();

        mockOrder.expectedMessageCount(1);
        mockAudit.expectedMessageCount(0); // NOT in the header — should not be called

        producerTemplate.sendBodyAndHeader(
            "direct:fanOutToServices",
            "{\"item\":\"Widget\"}",
            "targetServices", "direct:orderService"   // only one service
        );

        mockOrder.assertIsSatisfied();
        mockAudit.assertIsSatisfied();
    }

    // ----------------------------------------------------------------
    // TEST 3: Routing Slip — steps execute in order, exchange flows through
    //
    // We send a slip of "direct:validate,direct:enrich".
    // After completion, the exchange should have:
    //   - property "validated" = true  (set by validate step)
    //   - header  "X-Enriched" = "true" (set by enrich step)
    // ----------------------------------------------------------------
    @Test
    void routingSlip_shouldExecuteStepsInOrderAndPassExchangeThrough() throws Exception {
        AdviceWith.adviceWith(camelContext, "route-routing-slip", advice -> {
            // No interception — we want the real stub steps to run
            // so we can assert on the Exchange state they produce
        });

        camelContext.start();

        var result = producerTemplate.request(
            "direct:processWithSlip",
            exchange -> {
                exchange.getMessage().setBody("{\"data\":\"test\"}");
                exchange.getMessage().setHeader("routingSlip", "direct:validate,direct:enrich");
            }
        );

        // validate step sets this property
        assertThat(result.getProperty("validated", Boolean.class)).isTrue();
        // enrich step sets this header
        assertThat(result.getMessage().getHeader("X-Enriched")).isEqualTo("true");
        assertThat(result.getMessage().getHeader("X-Timestamp")).isNotNull();
    }

    // ----------------------------------------------------------------
    // TEST 4: Scatter-Gather — all branches run, responses are merged
    //
    // No interception needed — the stub routes return controlled JSON.
    // We just assert that the aggregated body contains all three keys.
    // ----------------------------------------------------------------
    @Test
    void scatterGather_shouldMergeAllThreeBranchResponses() throws Exception {
        AdviceWith.adviceWith(camelContext, "route-scatter-gather", advice -> {});

        camelContext.start();

        String result = producerTemplate.requestBody(
            "direct:scatterGather",
            "{\"productId\":\"WP-001\"}",
            String.class
        );

        // All three branches contributed to the merged JSON
        assertThat(result).contains("pricing");
        assertThat(result).contains("inventory");
        assertThat(result).contains("catalog");

        // Spot-check actual values
        assertThat(result).contains("29.99");
        assertThat(result).contains("142");
        assertThat(result).contains("Widget Pro");
    }

    // ----------------------------------------------------------------
    // TEST 5: Scatter-Gather — order doesn't matter, all keys present
    //
    // parallelProcessing() means branches complete in non-deterministic order.
    // The aggregated result must contain all keys regardless of order.
    // ----------------------------------------------------------------
    @Test
    void scatterGather_mergedResultContainsAllKeysRegardlessOfOrder() throws Exception {
        AdviceWith.adviceWith(camelContext, "route-scatter-gather", advice -> {});

        camelContext.start();

        for (int i = 0; i < 5; i++) {
            String result = producerTemplate.requestBody(
                "direct:scatterGather",
                "{\"run\":" + i + "}",
                String.class
            );
            // Run multiple times — parallel order varies, result must always be complete
            assertThat(result).contains("pricing");
            assertThat(result).contains("inventory");
            assertThat(result).contains("catalog");
        }
    }
}
