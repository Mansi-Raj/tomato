package com.mansi.tomato_backend;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ApiIntegrationTest {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @SuppressWarnings("resource") // Closed by the Testcontainers JUnit extension
    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("app.jwt.secret", () -> "test-secret-key-at-least-32-characters-long");
        registry.add("app.webhook.secret", () -> "whsec_aiopen_r2_test");
        registry.add("app.eval.enabled", () -> "true");
        registry.add("app.gemini.api-key", () -> ""); // Uses deterministic tool fallback in CI
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    private String customerToken;
    private String riderToken;
    private String restaurantId;

    @BeforeEach
    void seedActors() throws Exception {
        String body = """
                {"riders": 1, "restaurants": 1, "customers": 1, "near": {"lat": 12.9716, "lng": 77.5946}, "rider_capacity": 2}
                """;
        MvcResult res = mockMvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        customerToken = json.path("customers").get(0).path("token").asString();
        riderToken = json.path("riders").get(0).path("token").asString();
        restaurantId = json.path("restaurants").get(0).path("id").asString();
    }

    @Test
    void m1_authAndRoles_enforcedProperly() throws Exception {
        String orderBody = createOrderJson();

        // No JWT -> 403/401
        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().is4xxClientError());

        // RIDER trying to create a CUSTOMER order -> 403 Forbidden with standard ApiError
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + riderToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void m2_idempotency_returnsSameOrderOnRetry() throws Exception {
        String key = "idem-" + UUID.randomUUID();
        String orderBody = createOrderJson();

        MvcResult first = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + customerToken)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andReturn();

        MvcResult second = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + customerToken)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isCreated())
                .andReturn();

        String id1 = objectMapper.readTree(first.getResponse().getContentAsString()).path("id").asString();
        String id2 = objectMapper.readTree(second.getResponse().getContentAsString()).path("id").asString();
        assertThat(id1).isEqualTo(id2);
    }

    @Test
    void m5_sseTracking_returnsEventStream() throws Exception {
        String orderId = createOrder();

        mockMvc.perform(get("/api/orders/" + orderId + "/track")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted());
    }

    @Test
    void m7_aiSupport_returnsGroundedOrderStatusAndToolCall() throws Exception {
        String orderId = createOrder();
        String askBody = """
                {"order_id": "%s", "question": "Where is my order?"}
                """.formatted(orderId);

        mockMvc.perform(post("/api/support/ask")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(askBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order_id").value(orderId))
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.delay_reason").value("ON_TRACK"))
                .andExpect(jsonPath("$.tools_called[0]").value("getOrderSnapshot"));
    }

    private String createOrder() throws Exception {
        MvcResult res = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + customerToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createOrderJson()))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).path("id").asString();
    }

    private String createOrderJson() {
        return """
                {
                  "restaurantId": "%s",
                  "total": 350.00,
                  "restaurantLat": 12.9716,
                  "restaurantLng": 77.5946,
                  "customerLat": 12.9750,
                  "customerLng": 77.5990
                }
                """.formatted(restaurantId);
    }
}