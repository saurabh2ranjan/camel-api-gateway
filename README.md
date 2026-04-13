# camel-api-gateway

A production-grade API Gateway built entirely on **Apache Camel 4.6** and **Spring Boot 3.2**. This project is a learning-by-building curriculum that takes you from Camel fundamentals to production-level microservice routing patterns — one phase at a time.

---

## Tech Stack

| Technology | Version | Purpose |
|---|---|---|
| Java | 21 | Language |
| Spring Boot | 3.2.4 | Application framework |
| Apache Camel | 4.6.0 | Routing and integration engine |
| Jackson | (via Spring Boot) | JSON processing |
| Micrometer + Prometheus | (via Spring Boot) | Metrics |
| Lombok | latest | Boilerplate reduction |
| JUnit 5 + Camel Test | 4.6.0 | Testing |

---

## Project Structure

```
camel-api-gateway/
├── src/
│   ├── main/
│   │   ├── java/com/gateway/
│   │   │   ├── CamelApiGatewayApplication.java          # Spring Boot entry point
│   │   │   ├── config/
│   │   │   │   └── GatewayConfig.java                   # @ConfigurationProperties for service URLs
│   │   │   ├── aggregator/
│   │   │   │   └── JsonMergeAggregationStrategy.java    # Phase 2: Scatter-Gather merge logic
│   │   │   └── routes/
│   │   │       ├── GatewayRoute.java                    # Phase 1: proxy, dynamic proxy, CBR
│   │   │       ├── RestApiRoute.java                    # Phase 1: HTTP entry points (excluded in tests)
│   │   │       └── Phase2Route.java                     # Phase 2: Recipient List, Routing Slip, Scatter-Gather
│   │   └── resources/
│   │       └── application.yml                          # App config + downstream service URLs
│   └── test/
│       ├── java/com/gateway/
│       │   ├── GatewayRouteTest.java                    # Phase 1 tests
│       │   └── Phase2RouteTest.java                     # Phase 2 tests
│       └── resources/
│           └── application.yml                          # Test-specific config (no HTTP server ports)
└── pom.xml
```

---

## Running the Application

```bash
mvn spring-boot:run
```

The application starts on port `8080`. All REST DSL routes are served under `/api/*`.

### Prerequisites

The gateway proxies to downstream services configured in `application.yml`. The defaults point to localhost:

```yaml
gateway:
  services:
    order-service:     http://localhost:8081
    inventory-service: http://localhost:8082
    user-service:      http://localhost:8083
```

You can run stub services, point to WireMock, or swap URLs per profile without touching route code.

---

## Running Tests

```bash
mvn test
```

All tests use the `test` Spring profile (`@ActiveProfiles("test")`), which excludes `RestApiRoute` from the context. This prevents the Camel REST DSL inlining behavior from overwriting direct: consumers — see [Known Camel Behaviors](#known-camel-behaviors) below.

```
Tests run: 7, Failures: 0, Errors: 0, Skipped: 0
```

---

## REST API Endpoints

Defined in `RestApiRoute.java`. Served under `/api/gateway/`.

| Method | Path | Description | Delegates to |
|---|---|---|---|
| GET | `/api/gateway/orders/{orderId}` | Proxy to order-service | `direct:proxyToOrderService` |
| POST | `/api/gateway/route` | CBR by `type` header | `direct:contentBasedRoute` |

### Example Requests

```bash
# Proxy GET to order-service
curl http://localhost:8080/api/gateway/orders/42

# Content-Based Routing — routes to order-service
curl -X POST http://localhost:8080/api/gateway/route \
  -H "type: order" \
  -H "Content-Type: application/json" \
  -d '{"orderId": 42}'

# Content-Based Routing — routes to inventory-service
curl -X POST http://localhost:8080/api/gateway/route \
  -H "type: inventory" \
  -H "Content-Type: application/json" \
  -d '{"sku": "WP-001"}'
```

---

## Actuator Endpoints

Spring Boot Actuator is enabled and exposes:

| Endpoint | URL | Description |
|---|---|---|
| Health | `GET /actuator/health` | Application health with details |
| Info | `GET /actuator/info` | Build info |
| Prometheus | `GET /actuator/prometheus` | Metrics in Prometheus format |
| Camel | `GET /actuator/camel` | Camel context info |

---

## Curriculum — Phases

### Phase 1 — Camel Core (DONE)

**File:** `GatewayRoute.java`, `RestApiRoute.java`, `GatewayConfig.java`

**What you learn:**

#### CamelContext Lifecycle
`configure()` is called **once at startup** to build a `RouteDefinition` tree. It does not execute business logic. Camel compiles the tree into a chain of `Processor` objects, then starts the `Consumer`. `configure()` is never called again.

#### `to()` vs `toD()`

```java
// to() — URI resolved ONCE at route startup. Producer reused forever.
.to("{{gateway.services.order-service}}?bridgeEndpoint=true")

// toD() — URI is a Simple expression, evaluated per exchange.
//         Endpoint cached by URI string. Use when destination varies per request.
.toD("${header.targetService}?bridgeEndpoint=true")
```

#### Property Placeholders `{{...}}`

```java
// WRONG — called at DSL build time, before @ConfigurationProperties binding
.to(gatewayConfig.serviceUrl("order-service") + "?bridgeEndpoint=true")

// RIGHT — resolved at route startup, reads from Spring Environment
.to("{{gateway.services.order-service}}?bridgeEndpoint=true")
```

`configure()` fires during Spring context initialization — before `@ConfigurationProperties` binding completes. Use `{{property.key}}` for any config you need in route URIs.

#### Content-Based Router (CBR)

```java
from("direct:contentBasedRoute")
    .choice()
        .when(header("type").isEqualTo("order"))
            .to("direct:proxyToOrderService")
        .when(header("type").isEqualTo("inventory"))
            .to("{{gateway.services.inventory-service}}?bridgeEndpoint=true")
        .otherwise()
            .setHeader("CamelHttpResponseCode", constant(400))
            .setBody(constant("{\"error\": \"Unknown service type\"}"))
    .end();
```

Compiles into a `ChoiceProcessor`. Each `when()` predicate is evaluated per exchange at runtime. One message in, one route out.

#### `direct:` Component

An in-memory synchronous channel. `to("direct:foo")` is equivalent to a method call — same thread, zero overhead, no queuing.

#### REST DSL

```java
rest("/gateway")
    .get("/orders/{orderId}")
        .routeId("rest-get-orders")
        .to("direct:proxyToOrderService")
    .post("/route")
        .routeId("rest-post-route")
        .to("direct:contentBasedRoute");
```

REST DSL is syntactic sugar. Each verb generates a Camel route with an HTTP servlet consumer. Path parameters like `{orderId}` are automatically placed in headers. Business logic lives in separate `direct:` routes — independently testable without HTTP.

#### Thread Safety

- **Route (compiled chain):** singleton, stateless, shared across threads — safe
- **Exchange:** one per message, never shared — safe
- **`direct:` calls:** same thread, synchronous — safe
- **`toD()` endpoint cache:** `ConcurrentHashMap` — safe
- **Instance variables in RouteBuilder:** shared — **only safe if immutable**

#### AdviceWith Testing

```java
@CamelSpringBootTest
@SpringBootTest
@UseAdviceWith           // prevents Camel from auto-starting — you call start() manually
@ActiveProfiles("test")  // excludes RestApiRoute (REST DSL would overwrite direct: consumers)
class GatewayRouteTest {

    @Test
    void test() throws Exception {
        AdviceWith.adviceWith(camelContext, "route-cbr", advice ->
            advice.interceptSendToEndpoint("direct:proxyToOrderService")
                  .skipSendToOriginalEndpoint()
                  .to("mock:orderService")
        );
        camelContext.start();  // start AFTER advice is applied

        mockOrderService.expectedMessageCount(1);
        producerTemplate.sendBodyAndHeader("direct:contentBasedRoute", "{}", "type", "order");
        mockOrderService.assertIsSatisfied();
    }
}
```

---

### Phase 2 — Advanced Routing EIPs (DONE)

**Files:** `Phase2Route.java`, `JsonMergeAggregationStrategy.java`

Three fan-out patterns. Each solves a different problem:

| Pattern | Who decides routing | Message flow | Response |
|---|---|---|---|
| Content-Based Router | Route logic (hardcoded) | 1 → 1 destination | Single |
| Recipient List | Caller (via header) | 1 → N destinations (broadcast) | Last recipient's response |
| Routing Slip | Message (carries its own pipeline) | 1 → N steps (chained) | Final step's output |
| Scatter-Gather | Route logic (hardcoded N) | 1 → N parallel → aggregated | Merged from all |

#### Pattern 1: Recipient List

```java
from("direct:fanOutToServices")
    .recipientList(header("targetServices"))
        .delimiter(",")
    .end();
```

The caller sets `targetServices` header to a comma-separated list of endpoint URIs at send time. Camel evaluates the header per exchange and sends to each destination in order. Add `.parallelProcessing()` for concurrent fan-out.

**Use when:** You need to broadcast the same message to a variable set of services. The set is decided at send time, not hardcoded in the route.

#### Pattern 2: Routing Slip

```java
from("direct:processWithSlip")
    .routingSlip(header("routingSlip"), ",");
```

The message carries a `routingSlip` header listing the processing chain. Unlike Recipient List (broadcast), Routing Slip **chains** — the output of step N is the input of step N+1.

**Headers vs Properties:**

```java
// Header: travels with the message, visible to external systems
setHeader("X-Enriched", constant("true"))

// Property: travels on the Exchange envelope, never sent externally
//           survives the full exchange lifecycle — use for internal flags
setProperty("validated", constant(true))
```

**Use when:** A message needs to pass through a variable processing pipeline defined at runtime — validation, enrichment, transformation in different orders per message type.

#### Pattern 3: Scatter-Gather (Multicast + AggregationStrategy)

```java
from("direct:scatterGather")
    .multicast(jsonMerge)
        .parallelProcessing()   // all branches run concurrently
        .timeout(5000)          // cancel slow branches after 5s, aggregate what came back
        .to("direct:pricingService",
            "direct:inventoryService",
            "direct:catalogService")
    .end();
```

**Performance:** 3 services at 200ms each → sequential = 600ms, parallel = 200ms.

**AggregationStrategy — `JsonMergeAggregationStrategy.java`:**

```java
public Exchange aggregate(Exchange oldExchange, Exchange newExchange) {
    if (oldExchange == null) return newExchange;  // first branch — seed the accumulator

    // merge JSON objects from both exchanges into one flat document
    ObjectNode merged = objectMapper.createObjectNode();
    merged.setAll((ObjectNode) objectMapper.readTree(oldExchange.getMessage().getBody(String.class)));
    merged.setAll((ObjectNode) objectMapper.readTree(newExchange.getMessage().getBody(String.class)));

    oldExchange.getMessage().setBody(objectMapper.writeValueAsString(merged));
    return oldExchange;  // always return the accumulator
}
```

Camel calls `aggregate()` once per branch result, serially (not concurrently). The contract: first call receives `null` as `oldExchange`, return `newExchange` as the seed. Subsequent calls: merge `newExchange` into `oldExchange`, return `oldExchange`.

**Use when:** You need to compose a response from multiple services and want to pay for the slowest, not the sum.

---

### Phase 3 — Error Handling & Resilience (PLANNED)

- `onException` handlers per exception type
- `errorHandler` — `deadLetterChannel()`, `defaultErrorHandler()`
- Redelivery policy with exponential back-off
- Resilience4j circuit breaker via Camel
- Fallback routes

### Phase 4 — Async & Messaging (PLANNED)

- SEDA (in-process async queuing with thread pool)
- Kafka integration: produce, consume, consumer groups
- Idempotent consumer pattern (deduplication)
- Transacted routes

### Phase 5 — Observability & Production (PLANNED)

- Micrometer metrics (route timings, exchange counts, error rates)
- OpenTelemetry distributed tracing
- Kubernetes liveness/readiness probes via Actuator
- Graceful shutdown, thread pool tuning

### Phase 6 — Advanced Patterns (PLANNED)

- Saga pattern for distributed transactions
- Wire Tap (audit logging without blocking the main flow)
- Dynamic router with service registry
- Throttling, rate limiting, load balancing

---

## Configuration Reference

### `application.yml`

```yaml
server:
  port: 8080

camel:
  springboot:
    name: CamelApiGateway
  servlet:
    mapping:
      context-path: /api/*    # REST DSL routes served under /api/

gateway:
  services:
    order-service:     http://localhost:8081
    inventory-service: http://localhost:8082
    user-service:      http://localhost:8083

management:
  endpoints:
    web:
      exposure:
        include: health,info,prometheus,camel
```

### Swapping Service URLs per Profile

```yaml
# application-staging.yml
gateway:
  services:
    order-service:     https://order-service.staging.internal
    inventory-service: https://inventory-service.staging.internal
```

```bash
mvn spring-boot:run -Dspring.profiles.active=staging
```

No route code changes needed — `{{gateway.services.order-service}}` resolves from the active profile.

---

## Known Camel Behaviors

### REST DSL Route Inlining

When `rest("/path").to("direct:X")` targets a `direct:` route that has an explicit `routeId`, Camel copies the full route body into the REST route and assigns it the same `routeId`. This overwrites the direct route — `direct:X` ends up with no consumer.

**Impact in tests:** `producerTemplate.send("direct:X", ...)` throws `DirectConsumerNotAvailableException`.

**Solution applied:** `RestApiRoute` is annotated `@Profile("!test")`. Tests run with `@ActiveProfiles("test")`, which excludes the REST layer. Routes are tested via `direct:` endpoints directly.

**In production:** not an issue — REST requests flow through the inlined route; no one calls `direct:contentBasedRoute` from outside.

### `@ConfigurationProperties` Binding and Route Build Time

`RouteBuilder.configure()` is called during Spring context initialization, before `@ConfigurationProperties` binding completes. Injecting a `@ConfigurationProperties` bean and calling its methods inside `configure()` will see `null` fields.

**Solution applied:** Use Camel property placeholders `{{property.key}}` in route URIs. These are resolved at route startup time (after full context initialization), not at DSL build time.

### MockEndpoint Accumulation Across Tests

Spring Test caches the application context across tests in the same class. `MockEndpoint` messages from previous tests accumulate and cause assertion failures in subsequent tests.

**Solution applied:** `MockEndpoint.resetMocks(camelContext)` in `@BeforeEach`.

---

## Route ID Reference

| Route ID | Consumer | Phase | Description |
|---|---|---|---|
| `route-proxy-order` | `direct:proxyToOrderService` | 1 | Static proxy to order-service |
| `route-dynamic-proxy` | `direct:dynamicProxy` | 1 | Dynamic proxy via header |
| `route-cbr` | `direct:contentBasedRoute` | 1 | Content-Based Router |
| `rest-get-orders` | `rest://GET /gateway/orders/{orderId}` | 1 | HTTP GET entry point |
| `rest-post-route` | `rest://POST /gateway/route` | 1 | HTTP POST entry point |
| `route-recipient-list` | `direct:fanOutToServices` | 2 | Recipient List |
| `route-routing-slip` | `direct:processWithSlip` | 2 | Routing Slip pipeline |
| `route-scatter-gather` | `direct:scatterGather` | 2 | Multicast + Aggregation |
| `route-stub-order` | `direct:orderService` | 2 | Stub — order service |
| `route-stub-audit` | `direct:auditService` | 2 | Stub — audit service |
| `route-step-validate` | `direct:validate` | 2 | Routing Slip step — validate |
| `route-step-enrich` | `direct:enrich` | 2 | Routing Slip step — enrich |
| `route-step-transform` | `direct:transform` | 2 | Routing Slip step — transform |
| `route-stub-pricing` | `direct:pricingService` | 2 | Stub — pricing service |
| `route-stub-inventory` | `direct:inventoryService` | 2 | Stub — inventory service |
| `route-stub-catalog` | `direct:catalogService` | 2 | Stub — catalog service |

---

## EIP Decision Guide

```
One message → one destination (based on content)?
  → Content-Based Router

One message → multiple destinations (caller decides list at runtime)?
  → Recipient List

One message → variable processing pipeline (message carries its own route)?
  → Routing Slip

One message → multiple destinations in parallel → merged response?
  → Scatter-Gather (Multicast + AggregationStrategy)

Need async processing (offload to thread pool, decouple producer/consumer)?
  → SEDA (Phase 4)

Need guaranteed delivery with external broker?
  → Kafka (Phase 4)
```
