package com.samueltan.backtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * End-to-end tests of the authenticated submit -> poll -> grid flow for parameter
 * sweeps, against the real C++ engine binary and the bundled AAPL data (H2).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SweepFlowIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    private String token;

    private static Map<String, Object> sweepRequest(Object sweepParams) {
        return Map.of(
                "strategyId", "sma_crossover",
                "params", Map.of("fast_period", 10, "slow_period", 50),
                "symbols", List.of("AAPL"),
                "startDate", "2015-01-01",
                "endDate", "2024-12-31",
                "initialCapital", 100000,
                "commissionBps", 5,
                "slippageBps", 2,
                "positionFraction", 0.95,
                "sweepParams", sweepParams);
    }

    @BeforeEach
    void registerUser() {
        token = registerAndGetToken("sweep-" + UUID.randomUUID() + "@test.com");
    }

    @Test
    void submitPollAndFetchTwoParameterGrid() {
        ResponseEntity<JsonNode> submitted =
                post("/api/sweeps", sweepRequest(List.of("fast_period", "slow_period")), token);
        assertThat(submitted.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(submitted.getBody().get("status").asText()).isIn("QUEUED", "RUNNING");
        assertThat(submitted.getBody().get("sweepParams")).hasSize(2);

        JsonNode sweep = awaitCompletion(submitted.getBody().get("id").asText(), token);
        assertThat(sweep.get("status").asText()).isEqualTo("COMPLETED");

        JsonNode grid = sweep.get("grid");
        assertThat(grid.get("axes")).hasSize(2);
        int a0 = grid.get("axes").get(0).get("values").size();
        int a1 = grid.get("axes").get(1).get("values").size();
        assertThat(a0).isEqualTo(9);   // default points, base 10/50 don't clamp
        assertThat(a1).isEqualTo(9);
        assertThat(grid.get("cells")).hasSize(a0 * a1);

        // Every cell here is a valid fast<slow combination, so all carry metrics.
        for (JsonNode cell : grid.get("cells")) {
            assertThat(cell.has("metrics")).isTrue();
        }
        JsonNode center = cellAt(grid, 10, 50);
        assertThat(center).isNotNull();
        assertThat(center.get("metrics").get("num_trades").asInt()).isGreaterThan(0);
    }

    @Test
    void oneParameterSweepProducesALine() {
        JsonNode sweep = runToCompletion(sweepRequest(List.of("fast_period")));
        JsonNode grid = sweep.get("grid");
        assertThat(grid.get("axes")).hasSize(1);
        assertThat(grid.get("cells")).hasSize(grid.get("axes").get(0).get("values").size());
        for (JsonNode cell : grid.get("cells")) {
            assertThat(cell.has("metrics")).isTrue();
        }
    }

    @Test
    void gridCellMatchesAStandaloneBacktest() {
        JsonNode grid = runToCompletion(sweepRequest(List.of("fast_period", "slow_period"))).get("grid");
        JsonNode cell = cellAt(grid, 10, 50).get("metrics");

        // Drilling into the center cell must reproduce a single backtest of those
        // exact params (same capital, costs, dates) — the sweep is just many runs.
        JsonNode single = awaitCompletion(post("/api/backtests",
                Map.of("strategyId", "sma_crossover",
                        "params", Map.of("fast_period", 10, "slow_period", 50),
                        "symbols", List.of("AAPL"),
                        "startDate", "2015-01-01",
                        "endDate", "2024-12-31",
                        "initialCapital", 100000,
                        "commissionBps", 5,
                        "slippageBps", 2,
                        "positionFraction", 0.95),
                token).getBody().get("id").asText(), token, "/api/backtests/")
                .get("results").get("metrics");

        assertThat(cell.get("num_trades").asInt()).isEqualTo(single.get("num_trades").asInt());
        assertThat(cell.get("total_return").asDouble())
                .isCloseTo(single.get("total_return").asDouble(), within(1e-9));
        assertThat(cell.get("final_equity").asDouble())
                .isCloseTo(single.get("final_equity").asDouble(), within(1e-6));
    }

    @Test
    void sweepWithoutPositionFractionCompletes() {
        // Omitting positionFraction runs every cell on the engine's auto
        // equal-weight sizing; the detail echoes null.
        Map<String, Object> body = Map.of(
                "strategyId", "sma_crossover",
                "params", Map.of("fast_period", 10, "slow_period", 50),
                "symbols", List.of("AAPL"),
                "startDate", "2015-01-01",
                "endDate", "2024-12-31",
                "initialCapital", 100000,
                "sweepParams", List.of("fast_period"));
        JsonNode sweep = runToCompletion(body);
        assertThat(sweep.get("positionFraction").isNull()).isTrue();
        for (JsonNode cell : sweep.get("grid").get("cells")) {
            assertThat(cell.has("metrics")).isTrue();
        }
    }

    @Test
    void oversizedGridIsRejected() {
        // 2 params at 20 points each expands well past the 225-cell cap.
        Map<String, Object> body = Map.of(
                "strategyId", "sma_crossover",
                "params", Map.of("fast_period", 10, "slow_period", 50),
                "symbols", List.of("AAPL"),
                "startDate", "2015-01-01",
                "endDate", "2024-12-31",
                "initialCapital", 100000,
                "sweepParams", List.of("fast_period", "slow_period"),
                "points", 20);
        ResponseEntity<JsonNode> response = post("/api/sweeps", body, token);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().get("error").asText()).contains("too large");
    }

    @Test
    void unknownSweepParameterIsRejected() {
        ResponseEntity<JsonNode> response = post("/api/sweeps", sweepRequest(List.of("bogus")), token);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().get("error").asText()).contains("bogus");
    }

    @Test
    void sweepRequiresAuthentication() {
        ResponseEntity<JsonNode> response =
                post("/api/sweeps", sweepRequest(List.of("fast_period")), null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void usersCannotSeeEachOthersSweeps() {
        String id = runToCompletion(sweepRequest(List.of("fast_period"))).get("id").asText();
        String otherToken = registerAndGetToken("other-" + UUID.randomUUID() + "@test.com");
        assertThat(get("/api/sweeps/" + id, otherToken).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/api/sweeps/" + id, token).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    // --- helpers -------------------------------------------------------------

    private static JsonNode cellAt(JsonNode grid, int fast, int slow) {
        for (JsonNode cell : grid.get("cells")) {
            JsonNode p = cell.get("params");
            if (p.get("fast_period").asInt() == fast && p.get("slow_period").asInt() == slow) {
                return cell;
            }
        }
        return null;
    }

    private JsonNode runToCompletion(Map<String, Object> request) {
        JsonNode submitted = post("/api/sweeps", request, token).getBody();
        return awaitCompletion(submitted.get("id").asText(), token);
    }

    private String registerAndGetToken(String email) {
        ResponseEntity<JsonNode> response = post("/api/auth/register",
                Map.of("email", email, "password", "password123"), null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody().get("token").asText();
    }

    private JsonNode awaitCompletion(String id, String authToken) {
        return awaitCompletion(id, authToken, "/api/sweeps/");
    }

    private JsonNode awaitCompletion(String id, String authToken, String basePath) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline)) {
            JsonNode job = get(basePath + id, authToken).getBody();
            String status = job.get("status").asText();
            if (status.equals("COMPLETED") || status.equals("FAILED")) {
                assertThat(status).isEqualTo("COMPLETED");
                return job;
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError(basePath + id + " did not finish within 30s");
    }

    private ResponseEntity<JsonNode> post(String path, Object body, String authToken) {
        return exchange(path, HttpMethod.POST, body, authToken);
    }

    private ResponseEntity<JsonNode> get(String path, String authToken) {
        return exchange(path, HttpMethod.GET, null, authToken);
    }

    private ResponseEntity<JsonNode> exchange(String path, HttpMethod method, Object body,
                                              String authToken) {
        HttpHeaders headers = new HttpHeaders();
        if (authToken != null) {
            headers.setBearerAuth(authToken);
        }
        return rest.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }
}
