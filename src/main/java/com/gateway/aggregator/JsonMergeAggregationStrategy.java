package com.gateway.aggregator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.camel.AggregationStrategy;
import org.apache.camel.Exchange;
import org.springframework.stereotype.Component;

/**
 * PHASE 2 — Custom AggregationStrategy for Scatter-Gather.
 *
 * AggregationStrategy is the "reducer" half of Scatter-Gather.
 * Camel calls aggregate() once per incoming exchange, passing:
 *   - oldExchange: the accumulated result so far (null on the first call)
 *   - newExchange: the next completed exchange from a multicast branch
 *
 * Your job: merge newExchange into oldExchange and return the result.
 * The returned exchange becomes the new oldExchange on the next call.
 *
 * This implementation merges JSON objects from each branch into one
 * flat JSON document:
 *
 *   Branch 1 body: {"pricing":  {"price": 29.99}}
 *   Branch 2 body: {"inventory":{"stock": 142}}
 *   Branch 3 body: {"catalog":  {"name": "Widget Pro"}}
 *   Aggregated:    {"pricing":{...},"inventory":{...},"catalog":{...}}
 *
 * Thread safety: Camel guarantees that aggregate() is called serially
 * (not concurrently) per aggregation group, so no synchronization needed.
 * The ObjectMapper is stateless and thread-safe across groups.
 */
@Component
public class JsonMergeAggregationStrategy implements AggregationStrategy {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public Exchange aggregate(Exchange oldExchange, Exchange newExchange) {
        // First branch — nothing to merge yet, use newExchange as the seed
        if (oldExchange == null) {
            return newExchange;
        }

        try {
            String oldBody = oldExchange.getMessage().getBody(String.class);
            String newBody = newExchange.getMessage().getBody(String.class);

            ObjectNode merged = objectMapper.createObjectNode();

            JsonNode oldNode = objectMapper.readTree(oldBody);
            JsonNode newNode = objectMapper.readTree(newBody);

            // setAll() copies all fields from the source into merged
            if (oldNode.isObject()) merged.setAll((ObjectNode) oldNode);
            if (newNode.isObject()) merged.setAll((ObjectNode) newNode);

            oldExchange.getMessage().setBody(objectMapper.writeValueAsString(merged));
            return oldExchange;

        } catch (Exception e) {
            // Propagate as Camel exception — onException handlers in Phase 3 will catch this
            throw new RuntimeException("JSON merge failed in aggregation", e);
        }
    }
}
