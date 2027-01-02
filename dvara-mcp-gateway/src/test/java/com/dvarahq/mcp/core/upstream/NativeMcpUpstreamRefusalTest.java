/*
 * Copyright 2026 DVARA Labs, Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.dvarahq.mcp.core.upstream;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.dvarahq.core.audit.AuditEvent;
import com.dvarahq.core.audit.AuditWriter;
import com.dvarahq.core.exception.GatewayException;
import com.dvarahq.core.secret.SecretProvider;
import com.dvarahq.gateway.core.mcp.McpAuthMode;
import com.dvarahq.gateway.core.mcp.McpRequest;
import com.dvarahq.gateway.core.mcp.McpResponse;
import com.dvarahq.gateway.core.mcp.McpServer;
import com.dvarahq.gateway.core.mcp.McpTransport;
import com.dvarahq.gateway.core.net.RegisteredUpstreamEgress;
import com.dvarahq.mcp.core.filter.McpAuditPreFilter;
import com.dvarahq.mcp.core.sync.DefaultMcpToolSyncService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapperSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * A server that answers 401 or 403 refuses the caller. The caller gets a refusal with the server's status and a
 * cleaned reason, never {@code mcp_server_unavailable} and nothing about a protocol revision, and the refused request
 * reaches the server once: the stub counts every request it gets.
 */
class NativeMcpUpstreamRefusalTest {

    private static final RegisteredUpstreamEgress LOOPBACK = RegisteredUpstreamEgress.loopbackAllowedForTests();
    private static final McpJsonMapper JSON = new JacksonMcpJsonMapperSupplier().get();
    private static final String MODERN = "2026-07-28";
    private static final String CREDENTIAL = "sk-live-4f9a8b7c6d5e4f3a2b1c";
    private static final String NOT_LISTED =
            "{\"error\":\"not-granted\",\"message\":\"this server is not on the server's callers list\"}";

    /** One request as the stub received it; {@code rpc} is the JSON-RPC method, or the HTTP method without one. */
    private record Received(String rpc, String sessionId, String body) {
    }

    /** An answer that replaces the stub's own. */
    private record Reply(int status, String contentType, String body, Map<String, String> headers) {
        static Reply json(int status, String body) {
            return new Reply(status, "application/json", body, Map.of());
        }
    }

    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger sessions = new AtomicInteger();
    /** The stub speaks 2026-07-28; otherwise it is a handshake server. */
    private volatile boolean modern;
    /** Decides an answer before the stub does; null leaves it to the stub. */
    private volatile Function<Received, Reply> intercept = r -> null;
    private HttpServer stub;
    private NativeMcpUpstreamConnector connector = new NativeMcpUpstreamConnector(null, LOOPBACK);
    private final Logger logger = (Logger) LoggerFactory.getLogger("com.dvarahq");
    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

    @BeforeEach
    void start() throws IOException {
        logged.start();
        logger.addAppender(logged);
        stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        stub.createContext("/", this::handle);
        stub.start();
    }

    @AfterEach
    void stop() {
        logger.detachAppender(logged);
        connector.evictAll();
        stub.stop(0);
    }

    // --- the issue's tests --------------------------------------------------------------------------------------------

    @Test
    void a403OnFirstContactIsARefusal_andTheServerIsAskedOnce() {
        refuseAll(Reply.json(403, NOT_LISTED));

        McpResponse response = connector.forward(toolCall(server()));

        assertRefused(response, 403);
        assertThat(response.getErrorMessage()).contains("HTTP 403").contains("not-granted")
                .contains("this server is not on the server's callers list");
        assertThat(received).as("asked once").hasSize(1);
        assertThat(logs()).contains("status=403").contains("not-granted");
    }

    @Test
    void a401WithNoChallengeIsARefusal_andTheServerIsAskedOnce() {
        refuseAll(Reply.json(401, NOT_LISTED));

        McpResponse response = connector.forward(toolCall(server()));

        assertRefused(response, 401);
        assertThat(response.getErrorMessage()).contains("HTTP 401").contains("not-granted");
        assertThat(received).as("asked once").hasSize(1);
    }

    /** A1. A DELEGATED server opens a session per call, and its revision is kept, so only initialize is refused. */
    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void aRefusedHandshakeOnAServerKnownToNeedItIsARefusal(int status) {
        McpServer server = server().toBuilder().authMode(McpAuthMode.DELEGATED).build();
        assertThat(connector.forward(toolCall(server)).getHttpStatus()).isEqualTo(200);
        received.clear();
        refuse("initialize", Reply.json(status, NOT_LISTED));

        McpResponse response = connector.forward(toolCall(server));

        assertRefused(response, status);
        assertThat(response.getErrorMessage()).contains("not-granted");
        assertThat(received).extracting(Received::rpc).as("initialize once, and nothing else")
                .containsExactly("initialize");
    }

    @Test
    void aTimeoutIsReportedAsBefore() {
        connector = new NativeMcpUpstreamConnector(null, LOOPBACK, Duration.ofSeconds(1));
        intercept = r -> {
            sleep(3000);
            return null;
        };

        McpResponse response = connector.forward(toolCall(server()));

        assertThat(response.getHttpStatus()).isEqualTo(502);
        assertThat(response.getErrorCode()).isEqualTo("mcp_server_unavailable");
        assertThat(response.getErrorMessage()).isEqualTo("MCP call failed: the MCP server did not answer in time");
    }

    @Test
    void aRefusedConnectionIsReportedAsBefore() throws Exception {
        int closed;
        try (ServerSocket socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }

        McpResponse response = connector.forward(
                toolCall(server().toBuilder().url("http://127.0.0.1:" + closed).build()));

        assertThat(response.getHttpStatus()).isEqualTo(502);
        assertThat(response.getErrorCode()).isEqualTo("mcp_server_unavailable");
        assertThat(response.getErrorMessage()).isEqualTo("MCP call failed: the connection to the MCP server was refused");
    }

    // --- other statuses are as before -----------------------------------------------------------------------------------

    /** Any other status from the probe still falls back to the handshake, and is reported as before. */
    @ParameterizedTest
    @CsvSource({"400", "404", "429", "500", "503"})
    void anyOtherStatusStillFallsBackToTheHandshake(int status) {
        refuseAll(Reply.json(status, NOT_LISTED));

        McpResponse response = connector.forward(toolCall(server()));

        assertThat(response.getHttpStatus()).isEqualTo(502);
        assertThat(response.getErrorCode()).isEqualTo("mcp_server_unavailable");
        assertThat(response.getErrorMessage()).doesNotContain("not-granted");
        assertThat(requests()).containsExactly("server/discover", "initialize");
    }

    /** Legacy SSE is not changed: a refused message POST there is reported as it was. */
    @Test
    void aRefusedPostOnLegacySseIsReportedAsBefore() throws Exception {
        HttpServer sse = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        sse.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        sse.createContext("/", exchange -> {
            if ("GET".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write("event: endpoint\ndata: /message\n\n".getBytes(StandardCharsets.UTF_8));
                exchange.getResponseBody().flush();
                sleep(2000);
                exchange.close();
                return;
            }
            exchange.getRequestBody().readAllBytes();
            write(exchange, Reply.json(403, NOT_LISTED));
        });
        sse.start();
        try {
            McpResponse response = connector.forward(toolCall(server().toBuilder().transport(McpTransport.SSE)
                    .url("http://127.0.0.1:" + sse.getAddress().getPort()).build()));

            assertThat(response.getHttpStatus()).isEqualTo(502);
            assertThat(response.getErrorCode()).isEqualTo("mcp_server_unavailable");
        } finally {
            sse.stop(0);
        }
    }

    // --- every path a request could be sent again on --------------------------------------------------------------------

    /** A2. Nothing answers a server's challenge, so the call is refused, once, and the challenge is not passed on. */
    @ParameterizedTest
    @ValueSource(strings = {"Basic realm=\"internal-realm\"",
            "Bearer resource_metadata=\"https://auth.internal-realm.example/.well-known/oauth-protected-resource\""})
    void a401WithAChallengeIsARefusal_andTheServerIsAskedOnce(String challenge) {
        refuseAll(new Reply(401, "application/json", NOT_LISTED, Map.of("WWW-Authenticate", challenge)));

        McpResponse response = connector.forward(toolCall(server()));

        assertRefused(response, 401);
        assertThat(String.valueOf(response)).doesNotContain("internal-realm");
        assertThat(received).as("asked once").hasSize(1);
    }

    /** The session did nothing wrong, so it stays: no DELETE, and the next call needs no new handshake. */
    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void aCallRefusedOnALiveSessionIsSentOnce_andTheSessionIsKept(int status) {
        assertThat(connector.forward(toolCall(server())).getHttpStatus()).isEqualTo(200);
        received.clear();
        refuse("tools/call", Reply.json(status, NOT_LISTED));

        assertRefused(connector.forward(toolCall(server())), status);

        assertThat(requests()).containsExactly("tools/call");
        intercept = r -> null;
        received.clear();
        assertThat(connector.forward(toolCall(server())).getHttpStatus()).isEqualTo(200);
        assertThat(requests()).containsExactly("tools/call");
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void aCallRefusedByAStatelessServerIsSentOnce(int status) {
        modern = true;
        assertThat(connector.forward(toolCall(server())).getHttpStatus()).isEqualTo(200);
        received.clear();
        refuse("tools/call", Reply.json(status,
                "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32001,\"message\":\"caller not allowed\"}}"));

        McpResponse response = connector.forward(toolCall(server()));

        assertRefused(response, status);
        assertThat(response.getErrorMessage()).contains("caller not allowed");
        assertThat(requests()).containsExactly("tools/call");
    }

    /** The kept revision is refused, and the server refuses the caller when it is asked again: no handshake. */
    @Test
    void aRefusalWhileTheRevisionIsAskedAgainStopsThere() {
        modern = true;
        assertThat(connector.forward(toolCall(server())).getHttpStatus()).isEqualTo(200);
        received.clear();
        intercept = r -> "tools/call".equals(r.rpc()) ? Reply.json(400, "{}") : Reply.json(403, NOT_LISTED);

        assertRefused(connector.forward(toolCall(server())), 403);

        assertThat(requests()).containsExactly("tools/call", "server/discover");
        received.clear();
        refuseAll(Reply.json(403, NOT_LISTED));
        assertRefused(connector.forward(toolCall(server())), 403);
        assertThat(requests()).as("the revision that no longer held is forgotten").containsExactly("server/discover");
    }

    /**
     * Callers share one pooled session. A 404 to the session's event stream marks the session as unknown to the
     * server for all of them, and a refusal read after that was sent a second time.
     */
    @Test
    void callersRefusedTogetherOnASharedSessionAreEachSentOnce() throws Exception {
        AtomicInteger streams = new AtomicInteger();
        CountDownLatch firstCallDone = new CountDownLatch(1);
        intercept = r -> {
            if (!"GET".equals(r.rpc()) || streams.getAndIncrement() > 0) {
                return null;
            }
            await(firstCallDone);   // the session is in use before the server forgets it
            return Reply.json(404, "{}");
        };
        assertThat(connector.forward(toolCall(server())).getHttpStatus()).isEqualTo(200);
        firstCallDone.countDown();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (count("notifications/initialized") < 2 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(count("notifications/initialized")).as("the SDK opened a new session after the 404").isEqualTo(2);
        received.clear();
        refuse("tools/call", Reply.json(403, NOT_LISTED));

        int callers = 8;
        CyclicBarrier together = new CyclicBarrier(callers);
        List<Future<McpResponse>> answers = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(callers)) {
            for (int i = 0; i < callers; i++) {
                String tag = "caller-" + i + "-end";
                answers.add(pool.submit(() -> {
                    together.await(5, TimeUnit.SECONDS);
                    return connector.forward(toolCall(server(), Map.of("tag", tag)));
                }));
            }
            for (Future<McpResponse> answer : answers) {
                assertRefused(answer.get(20, TimeUnit.SECONDS), 403);
            }
        }
        for (int i = 0; i < callers; i++) {
            String tag = "caller-" + i + "-end";
            assertThat(received.stream().filter(r -> r.body().contains(tag)).count()).as(tag).isEqualTo(1);
        }
        assertThat(count("tools/call")).isEqualTo(callers);
    }

    // --- every caller of the connector ----------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"tools/list", "resources/list", "resources/templates/list", "resources/read",
            "prompts/list", "prompts/get", "completion/complete", "tasks/get"})
    void everyOtherMethodIsRefusedTheSameWay(String operation) {
        refuseAll(Reply.json(403, NOT_LISTED));
        Map<String, Object> body = switch (operation) {
            case "resources/read" -> Map.of("uri", "file:///a");
            case "prompts/get" -> Map.of("name", "p");
            case "completion/complete" -> Map.of("ref", Map.of("type", "ref/prompt", "name", "p"),
                    "argument", Map.of("name", "a", "value", "b"));
            case "tasks/get" -> Map.of("taskId", "t-1");
            default -> Map.of();
        };

        McpResponse response = connector.forward(McpRequest.builder().workspaceId("ws-1").serverId("stub")
                .operation(operation).body(new LinkedHashMap<>(body)).resolvedServer(server())
                .resolvedCredential(CREDENTIAL).build());

        assertRefused(response, 403);
        assertThat(received).as("asked once").hasSize(1);
    }

    /** The sync's message is shown to a workspace user: the status, in our words, and nothing the server wrote. */
    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void aToolSyncStopsAtTheRefusal(int status) {
        refuseAll(Reply.json(status, NOT_LISTED));
        DefaultMcpToolSyncService sync = new DefaultMcpToolSyncService(RestClient.create(),
                new OpenApiToolSynthesizer(), connector, mock(SecretProvider.class));

        assertThatThrownBy(() -> sync.syncTools(server())).isInstanceOf(GatewayException.class)
                .hasMessageContaining("HTTP " + status)
                .hasMessageNotContaining("revision")
                .hasMessageNotContaining("not-granted")
                .satisfies(e -> assertThat(((GatewayException) e).getCode()).isEqualTo("MCP_TOOL_SYNC_FAILED"));
        assertThat(received).as("asked once").hasSize(1);
    }

    /** A server that refuses the gateway's probe answered it, so it is up. */
    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void aHealthProbeThatIsRefusedFindsTheServerUp(int status) {
        refuseAll(Reply.json(status, NOT_LISTED));

        assertThat(connector.ping(server(), CREDENTIAL)).isTrue();

        assertThat(received).as("asked once").hasSize(1);
    }

    // --- what is recorded -----------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void theAuditRecordNamesTheRefusalAndItsStatus_andNotTheServersText(int status) {
        refuseAll(Reply.json(status, NOT_LISTED));

        Map<String, Object> payload = auditedResult();

        assertThat(payload).containsEntry("error_code", "mcp_server_refused").containsEntry("http_status", 403)
                .containsEntry("upstream_status", status).containsEntry("error_message_withheld", true)
                .doesNotContainKey("error_message");
        assertThat(payload.toString()).doesNotContain("not-granted").doesNotContain("callers list");
        assertThat(received).as("asked once").hasSize(1);
    }

    /** With no reason to quote, the sentence is all ours and is recorded. */
    @Test
    void aRefusalWithNoReasonIsRecordedInFull() {
        refuseAll(new Reply(403, null, null, Map.of()));

        Map<String, Object> payload = auditedResult();

        assertThat(payload).containsEntry("upstream_status", 403)
                .containsEntry("error_message", "The MCP server refused the call (HTTP 403).");
        assertThat(received).as("asked once").hasSize(1);
    }

    // --- the server's text is not trusted -------------------------------------------------------------------------------

    /** Each body carries LEAK in something that must not be passed on, or is not a reason at all. */
    static Stream<String> unsafeBodies() {
        return Stream.of(
                "<html><body>LEAK</body></html>",
                "LEAK plain text",
                "[\"LEAK\"]",
                "\"LEAK\"",
                "{\"error\":\"LEAK",
                "{\"detail\":\"LEAK\"}",
                "{\"error\":{\"code\":1,\"data\":\"LEAK\"}}",
                "{\"error\":[\"LEAK\"],\"message\":{\"text\":\"LEAK\"}}",
                "{\"error\":\"LEAK token " + CREDENTIAL + "\"}",
                "{\"error\":\"LEAK see https://internal/x\"}",
                "{\"message\":\"LEAK token " + CREDENTIAL + "\"}",
                "{\"message\":\"LEAK token " + CREDENTIAL.toUpperCase() + "\"}",
                "{\"message\":\"LEAK token sk-live-4f9a8b\"}",
                "{\"message\":\"LEAK token sk-live-\\u200b4f9a8b7c6d5e4f3a2b1c\"}",
                "{\"message\":\"LEAK token sk-live -4f9a 8b7c6d5e\"}",
                "{\"error\":\"" + CREDENTIAL + "\",\"message\":\"LEAK " + CREDENTIAL + "\"}",
                "{\"message\":\"LEAK key AKIAIOSFODNN7EXAMPLE99\"}",
                "{\"message\":\"LEAK see https://internal/x\"}",
                "{\"message\":\"LEAK from 10.1.2.3\"}",
                "{\"message\":\"LEAK from \\uff11\\uff10.1.2.3\"}",
                "{\"message\":\"LEAK from fe80::1ff:fe23:4567:890a\"}",
                "{\"message\":\"LEAK at authz:8443\"}",
                "{\"message\":\"LEAK at db.corp.local\"}",
                "{\"message\":\"LEAK in /etc/mcp/callers\"}",
                "{\"message\":\"LEAK in C:\\\\mcp\\\\callers\"}",
                "{\"message\":\"LEAK <img src=x>\"}",
                "{\"error\":\"10.1.2.3\",\"message\":\"LEAK 127.0.0.1\"}",
                "{\"message\":\"LEAK\",\"pad\":\"" + "x".repeat(9000) + "\"}");
    }

    @ParameterizedTest
    @MethodSource("unsafeBodies")
    void textThatCannotBeCleanedLeavesOnlyTheStatus(String body) {
        refuseAll(Reply.json(403, body));

        AuditWriter audit = mock(AuditWriter.class);
        McpResponse response = audited(audit);

        assertRefused(response, 403);
        assertThat(response.getErrorMessage()).isEqualTo("The MCP server refused the call (HTTP 403).");
        for (String written : List.of(String.valueOf(response), recorded(audit).toString(), logs())) {
            assertThat(written).doesNotContain("LEAK").doesNotContainIgnoringCase(CREDENTIAL);
        }
        assertThat(received).as("asked once").hasSize(1);
    }

    @Test
    void hiddenAndControlCharactersAreRemoved_andALongReasonIsCut() {
        refuseAll(Reply.json(403, "{\"error\":\"denied\",\"message\":\"one\\r\\nFAKE LOG \\u001b[31m\\u202etwo\\u200b "
                + "and so on ".repeat(60) + "\"}"));

        McpResponse response = connector.forward(toolCall(server()));

        assertRefused(response, 403);
        assertThat(response.getErrorMessage()).contains("denied: one FAKE LOG [31mtwo and so on")
                .hasSizeLessThan(330);
        assertThat(response.getErrorMessage().chars().allMatch(c -> c >= 0x20 && c != 0x7f
                && Character.getType(c) != Character.FORMAT)).isTrue();
        assertThat(received).as("asked once").hasSize(1);
    }

    /** {@code error} and {@code message} are each passed on, as any text and not only a code, and nothing beside them. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "{\"error\":\"Access denied\"}|Access denied",
            "{\"error\":\"Access\\r\\n\\u0007denied\",\"message\":\"ask\\tan admin\"}|Access denied: ask an admin",
            "{\"message\":\"ask an admin\",\"detail\":\"LEAK\",\"status\":9}|ask an admin",
            "{\"error\":{\"code\":-32001,\"message\":\"not allowed\",\"data\":\"LEAK\"}}|not allowed"})
    void onlyTheErrorAndMessageStringsArePassedOn(String body, String reason) {
        refuseAll(Reply.json(403, body));

        McpResponse response = connector.forward(toolCall(server()));

        assertRefused(response, 403);
        assertThat(response.getErrorMessage()).isEqualTo("The MCP server refused the call (HTTP 403): " + reason);
        assertThat(String.valueOf(response)).doesNotContain("LEAK");
        assertThat(received).as("asked once").hasSize(1);
    }

    @Test
    void theErrorAndTheMessageAreEachCutTo200Characters() {
        refuseAll(Reply.json(403, "{\"error\":\"" + "e".repeat(201) + "\",\"message\":\"" + "m".repeat(500) + "\"}"));

        McpResponse response = connector.forward(toolCall(server()));

        assertRefused(response, 403);
        assertThat(response.getErrorMessage()).isEqualTo("The MCP server refused the call (HTTP 403): "
                + "e".repeat(200) + ": " + "m".repeat(200));
        assertThat(received).as("asked once").hasSize(1);
    }

    /** The status is the answer. A body that never ends does not turn it into a timeout. */
    @Test
    void aRefusalWhoseBodyNeverEndsIsStillARefusal() {
        refuseAll(new Reply(403, "application/json", "HANG", Map.of()));
        long started = System.nanoTime();

        McpResponse response = connector.forward(toolCall(server()));

        assertRefused(response, 403);
        assertThat(response.getErrorMessage()).isEqualTo("The MCP server refused the call (HTTP 403).");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(8));
        assertThat(received).as("asked once").hasSize(1);
    }

    // --- helpers --------------------------------------------------------------------------------------------------------

    private static void assertRefused(McpResponse response, int upstreamStatus) {
        assertThat(response.getErrorCode()).as(String.valueOf(response)).isEqualTo("mcp_server_refused");
        assertThat(response.getHttpStatus()).isEqualTo(403);
        assertThat(response.getErrorMessage()).startsWith("The MCP server refused the call (HTTP " + upstreamStatus + ")")
                .doesNotContain("revision");
        assertThat((Map<?, ?>) response.getBody().get("error")).satisfies(error -> {
            assertThat(error.get("code")).isEqualTo("mcp_server_refused");
            assertThat(error.get("type")).isEqualTo("mcp_error");
            assertThat(error.get("upstream_status")).isEqualTo(upstreamStatus);
            assertThat(error.get("message")).isEqualTo(response.getErrorMessage());
        });
    }

    private McpResponse audited(AuditWriter writer) {
        McpAuditPreFilter audit = new McpAuditPreFilter(writer);
        return McpAuditPreFilter.recordingFinalOutcome(toolCall(server()),
                request -> audit.filter(request, connector::forward));
    }

    private Map<String, Object> auditedResult() {
        AuditWriter writer = mock(AuditWriter.class);
        audited(writer);
        return recorded(writer);
    }

    private static Map<String, Object> recorded(AuditWriter writer) {
        ArgumentCaptor<AuditEvent> events = ArgumentCaptor.forClass(AuditEvent.class);
        verify(writer, atLeastOnce()).write(events.capture());
        return events.getAllValues().stream().filter(e -> "MCP_TOOL_RESULT".equals(e.eventType()))
                .findFirst().orElseThrow().payload();
    }

    private String logs() {
        return List.copyOf(logged.list).stream().map(ILoggingEvent::getFormattedMessage).toList().toString();
    }

    private McpServer server() {
        return McpServer.builder().id("row-1").serverId("stub").workspaceId("ws-1")
                .transport(McpTransport.STREAMABLE_HTTP).endpointPath("/mcp")
                .url("http://127.0.0.1:" + stub.getAddress().getPort()).build();
    }

    private static McpRequest toolCall(McpServer server) {
        return toolCall(server, Map.of());
    }

    private static McpRequest toolCall(McpServer server, Map<String, Object> arguments) {
        return McpRequest.builder().workspaceId("ws-1").serverId("stub").operation("tools/call").toolName("echo")
                .body(new LinkedHashMap<>(Map.of("name", "echo", "arguments", arguments)))
                .resolvedServer(server).resolvedCredential(CREDENTIAL).build();
    }

    private void refuseAll(Reply reply) {
        intercept = r -> reply;
    }

    private void refuse(String rpc, Reply reply) {
        intercept = r -> rpc.equals(r.rpc()) ? reply : null;
    }

    private long count(String rpc) {
        return received.stream().filter(r -> rpc.equals(r.rpc())).count();
    }

    /** What arrived, without the session's own event stream, which the SDK opens on its own time. */
    private List<String> requests() {
        return received.stream().map(Received::rpc).filter(rpc -> !"GET".equals(rpc)).toList();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // --- the stub -------------------------------------------------------------------------------------------------------

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<?, ?> message = body.isBlank() ? Map.of() : JSON.readValue(body, Map.class);
        String rpc = message.get("method") instanceof String m ? m : exchange.getRequestMethod();
        Received request = new Received(rpc, exchange.getRequestHeaders().getFirst("Mcp-Session-Id"), body);
        received.add(request);
        Reply reply = intercept.apply(request);
        write(exchange, reply != null ? reply : answer(exchange, request, message));
    }

    private Reply answer(HttpExchange exchange, Received request, Map<?, ?> message) throws IOException {
        if (message.isEmpty()) {
            return new Reply("DELETE".equals(request.rpc()) ? 200 : 405, null, null, Map.of());
        }
        if (message.get("id") == null) {
            return new Reply(202, null, null, Map.of());
        }
        Object result = switch (request.rpc()) {
            case "server/discover" -> modern ? Map.of("supportedVersions", List.of(MODERN),
                    "capabilities", Map.of("tools", Map.of())) : null;
            case "initialize" -> {
                exchange.getResponseHeaders().add("Mcp-Session-Id", "session-" + sessions.incrementAndGet());
                yield Map.of("protocolVersion", "2025-11-25", "capabilities", Map.of("tools", Map.of()),
                        "serverInfo", Map.of("name", "stub", "version", "1"));
            }
            case "tools/call" -> Map.of("content", List.of(Map.of("type", "text", "text", "ran")));
            default -> Map.of();
        };
        return result == null ? Reply.json(400, "{}") : Reply.json(200, JSON.writeValueAsString(
                Map.of("jsonrpc", "2.0", "id", message.get("id"), "result", result)));
    }

    private static void write(HttpExchange exchange, Reply reply) throws IOException {
        reply.headers().forEach(exchange.getResponseHeaders()::add);
        if (reply.contentType() != null) {
            exchange.getResponseHeaders().add("Content-Type", reply.contentType());
        }
        try (exchange) {
            if (reply.body() == null) {
                exchange.sendResponseHeaders(reply.status(), -1);
            } else if ("HANG".equals(reply.body())) {
                exchange.sendResponseHeaders(reply.status(), 0);
                exchange.getResponseBody().write("{\"message\":\"".getBytes(StandardCharsets.UTF_8));
                exchange.getResponseBody().flush();
                sleep(10_000);
            } else {
                byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(reply.status(), bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        }
    }
}
