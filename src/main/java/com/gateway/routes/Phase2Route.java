package com.gateway.routes;

import com.gateway.aggregator.JsonMergeAggregationStrategy;
import org.apache.camel.builder.RouteBuilder;
import org.springframework.stereotype.Component;

/**
 * PHASE 2 — Advanced Routing EIPs
 *
 * Three patterns, each solving a different fan-out problem:
 *
 *   1. Recipient List  — "send to this dynamic list of services"
 *      The CALLER decides who gets the message, at send time.
 *      One message body, N destinations, sequential by default.
 *
 *   2. Routing Slip    — "follow this processing chain"
 *      The message itself carries the route it should follow.
 *      Each step can modify the exchange before passing it on.
 *
 *   3. Scatter-Gather  — "ask everyone, merge the answers"
 *      Fan out in PARALLEL to N services, wait for all,
 *      aggregate responses into one. Timeout protects you
 *      if a downstream service is slow or down.
 *
 * All three use stub direct: routes so you can run them without
 * any real downstream services.
 */
@Component
public class Phase2Route extends RouteBuilder {

    private final JsonMergeAggregationStrategy jsonMerge;

    public Phase2Route(JsonMergeAggregationStrategy jsonMerge) {
        this.jsonMerge = jsonMerge;
    }

    @Override
    public void configure() {

        // ----------------------------------------------------------------
        // PATTERN 1: Recipient List
        //
        // Problem: at runtime, you don't know which services need this
        // message. The caller knows — they pass a comma-separated list
        // in a header.
        //
        // Compare to CBR: CBR picks ONE branch based on content.
        // Recipient List sends to MULTIPLE destinations, all of them.
        //
        // recipientList(header("targetServices"))
        //   — evaluates the header as a comma-delimited list of endpoint URIs
        //   — sends the same exchange to each, in order
        //   — by default: sequential. Add .parallelProcessing() for concurrent.
        //
        // The exchange body after recipientList() is the body returned
        // by the LAST recipient (sequential mode).
        // ----------------------------------------------------------------
        from("direct:fanOutToServices")
            .routeId("route-recipient-list")
            .log("Fan-out to: ${header.targetServices}")
            .recipientList(header("targetServices"))
                .delimiter(",")
            .end()
            .log("Recipient list complete. Final body: ${body}");


        // ----------------------------------------------------------------
        // PATTERN 2: Routing Slip
        //
        // Problem: a message needs to pass through a variable processing
        // pipeline. The pipeline is decided by the caller or an upstream
        // system — not hardcoded in the route.
        //
        // The "slip" is a header containing a comma-separated list of
        // endpoint URIs. Camel visits each URI in order, passing the
        // Exchange through. Each step can read/modify the Exchange.
        //
        // Difference from Recipient List:
        //   - Recipient List: sends the SAME exchange to all recipients
        //     (each gets the original input, no chaining)
        //   - Routing Slip: CHAINS — each step receives the output of the
        //     previous step. It's a pipeline, not a broadcast.
        // ----------------------------------------------------------------
        from("direct:processWithSlip")
            .routeId("route-routing-slip")
            .log("Routing slip: ${header.routingSlip}")
            .routingSlip(header("routingSlip"), ",")
            .log("Slip complete. Body: ${body}, Validated: ${exchangeProperty.validated}");


        // ----------------------------------------------------------------
        // PATTERN 3: Scatter-Gather (Multicast + AggregationStrategy)
        //
        // Problem: you need data from multiple services to compose one
        // response. Calling them sequentially wastes time — if each takes
        // 200ms, three calls = 600ms. In parallel: still ~200ms.
        //
        // multicast()  — sends the exchange to each endpoint
        // .parallelProcessing() — uses Camel's default thread pool (10 threads)
        //                         each branch runs concurrently
        // .timeout(5000) — if any branch takes > 5s, Camel cancels it and
        //                  aggregates whatever came back. No hanging forever.
        // jsonMerge    — your AggregationStrategy, called once per branch result
        //
        // After .end(), the exchange body contains the aggregated result.
        // ----------------------------------------------------------------
        from("direct:scatterGather")
            .routeId("route-scatter-gather")
            .log("Scatter-gather for: ${body}")
            .multicast(jsonMerge)
                .parallelProcessing()
                .timeout(5000)
                .to("direct:pricingService",
                    "direct:inventoryService",
                    "direct:catalogService")
            .end()
            .log("Aggregated response: ${body}");


        // ----------------------------------------------------------------
        // STUB ROUTES — simulate downstream services
        // In a real system these would be HTTP calls to actual services.
        // Stubs let you develop and test routing logic independently.
        // ----------------------------------------------------------------

        // Stub: used by Recipient List
        from("direct:orderService")
            .routeId("route-stub-order")
            .log("  [order-service] received: ${body}")
            .setBody(constant("{\"service\":\"order\",\"status\":\"accepted\"}"));

        from("direct:auditService")
            .routeId("route-stub-audit")
            .log("  [audit-service] received: ${body}")
            .setBody(constant("{\"service\":\"audit\",\"status\":\"logged\"}"));

        // Stubs: used by Routing Slip steps
        from("direct:validate")
            .routeId("route-step-validate")
            .log("  [validate] checking body...")
            .setProperty("validated", constant(true));
        //   ^^ setProperty stores on the Exchange, not the message.
        //      Properties survive the entire route. Headers are message-level.

        from("direct:enrich")
            .routeId("route-step-enrich")
            .log("  [enrich] adding metadata...")
            .setHeader("X-Enriched", constant("true"))
            .setHeader("X-Timestamp", simple("${date:now:yyyy-MM-dd'T'HH:mm:ss}"));

        from("direct:transform")
            .routeId("route-step-transform")
            .log("  [transform] wrapping body...")
            .setBody(simple("{\"wrapped\":true,\"data\":${body}}"));

        // Stubs: used by Scatter-Gather
        from("direct:pricingService")
            .routeId("route-stub-pricing")
            .log("  [pricing-service] called")
            .setBody(constant("{\"pricing\":{\"price\":29.99,\"currency\":\"USD\"}}"));

        from("direct:inventoryService")
            .routeId("route-stub-inventory")
            .log("  [inventory-service] called")
            .setBody(constant("{\"inventory\":{\"stock\":142,\"warehouse\":\"US-EAST\"}}"));

        from("direct:catalogService")
            .routeId("route-stub-catalog")
            .log("  [catalog-service] called")
            .setBody(constant("{\"catalog\":{\"name\":\"Widget Pro\",\"sku\":\"WP-001\"}}"));
    }
}
