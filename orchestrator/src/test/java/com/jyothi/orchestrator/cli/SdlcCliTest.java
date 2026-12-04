package com.jyothi.orchestrator.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.jyothi.orchestrator.common.Json;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@code scripts/sdlc} (bash + curl) against a local stub HTTP server: one API call per command, X-Actor from $USER. */
class SdlcCliTest {

    record Call(String method, String path, String actor, String body) {}

    private HttpServer server;
    private final List<Call> calls = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String path = exchange.getRequestURI().toString();
            calls.add(new Call(exchange.getRequestMethod(), path, exchange.getRequestHeaders().getFirst("X-Actor"), body));
            boolean conflict = path.contains("/stages/stale/");
            byte[] out = (conflict ? "{\"title\":\"Conflict\",\"status\":409}" : "{\"ok\":true}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", conflict ? "application/problem+json" : "application/json");
            exchange.sendResponseHeaders(conflict ? 409 : 200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private record Result(int exit, String output) {}

    private Result sdlc(String... args) throws Exception {
        List<String> cmd = new java.util.ArrayList<>(List.of("bash", Path.of("scripts/sdlc").toAbsolutePath().toString()));
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        pb.environment().put("SDLC_URL", "http://127.0.0.1:" + server.getAddress().getPort());
        pb.environment().put("USER", "alice");
        pb.environment().remove("SDLC_ACTOR");
        pb.environment().put("PATH", "/usr/bin:/bin:/usr/local/bin:/opt/homebrew/bin"); // no jq needed
        Process p = pb.start();
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
        return new Result(p.exitValue(), new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    }

    private Call last() {
        return calls.get(calls.size() - 1);
    }

    private static JsonNode json(Call c) {
        return Json.parse(c.body());
    }

    @Test
    void everyCommandMapsToOneApiCallWithTheActor() throws Exception {
        assertThat(Files.isExecutable(Path.of("scripts/sdlc"))).isTrue();

        assertThat(sdlc("start", "Links should \"expire\"\nafter\t30 days \\ maybe").exit()).isZero();
        assertThat(last()).extracting(Call::method, Call::path, Call::actor).containsExactly("POST", "/api/v1/runs", "alice");
        assertThat(json(last()).path("requirement").asText()).isEqualTo("Links should \"expire\"\nafter\t30 days \\ maybe");

        sdlc("status");
        assertThat(last()).extracting(Call::method, Call::path).containsExactly("GET", "/api/v1/runs");
        sdlc("status", "r1");
        assertThat(last().path()).isEqualTo("/api/v1/runs/r1");

        sdlc("approve", "r1", "final-approval", "--comment", "ship it");
        assertThat(last().path()).isEqualTo("/api/v1/runs/r1/stages/final-approval/approve");
        assertThat(json(last()).path("comment").asText()).isEqualTo("ship it");

        sdlc("reject", "r1", "design-approval", "--feedback", "use a nullable column");
        assertThat(json(last())).isEqualTo(Json.parse("{\"feedback\":\"use a nullable column\",\"mode\":\"replan\"}"));
        sdlc("reject", "r1", "final-approval", "--feedback", "not needed", "--abort");
        assertThat(json(last()).path("mode").asText()).isEqualTo("abort");

        sdlc("answer", "r1", "q1=410 Gone", "q2=a=b");
        assertThat(last().path()).isEqualTo("/api/v1/runs/r1/clarifications");
        assertThat(json(last())).isEqualTo(Json.parse("{\"answers\":{\"q1\":\"410 Gone\",\"q2\":\"a=b\"}}"));

        sdlc("stop", "r1");
        assertThat(last()).extracting(Call::method, Call::path, Call::actor).containsExactly("POST", "/api/v1/runs/r1/stop", "alice");

        sdlc("audit", "r1");
        assertThat(last().path()).isEqualTo("/api/v1/runs/r1/audit");
        sdlc("audit", "r1", "--verify");
        assertThat(last().path()).isEqualTo("/api/v1/runs/r1/audit/verify");

        sdlc("metrics", "--since", "7d");
        assertThat(last().path()).isEqualTo("/api/v1/metrics/summary?since=7d");

        assertThat(calls).filteredOn(c -> c.method().equals("GET")).allMatch(c -> c.body().isEmpty());
    }

    @Test
    void errorsShowTheProblemDetailAndExitNonZero() throws Exception {
        Result r = sdlc("approve", "r1", "stale");
        assertThat(r.exit()).isEqualTo(1);
        assertThat(r.output()).contains("HTTP 409", "Conflict");

        Result missing = sdlc("reject", "r1", "design-approval");
        assertThat(missing.exit()).isEqualTo(2);
        assertThat(missing.output()).contains("--feedback");
        assertThat(sdlc("bogus").exit()).isEqualTo(2);
    }
}
