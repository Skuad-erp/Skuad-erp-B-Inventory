package com.skuad.inventory.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.skuad.inventory.client.SalesClient.OutboundStatus;
import com.skuad.inventory.client.SalesClient.SalesUnavailableException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

/**
 * SalesClient 단위 테스트(Spring 없이). 가짜 User/Auth 토큰 주소와 가짜 Sales를 로컬 포트에 띄운다.
 * - 정상: 토큰을 Client Credentials(Basic 인증, scope sales)로 받고, 그 토큰을 붙여 SO-API-11을 부른다
 * - 토큰 주소가 응답하지 않거나 거절하면 SalesUnavailableException(→ 서비스에서 409 보류). 읽기 제한 5초가 토큰 요청에도 걸린다
 */
class SalesClientTest {

    private final List<AutoCloseable> servers = new ArrayList<>();

    @AfterEach
    void stopServers() throws Exception {
        for (AutoCloseable server : servers) {
            server.close();
        }
    }

    @Test
    void 토큰을_받아_Bearer로_붙여_출고_상태를_가져온다() throws Exception {
        AtomicReference<String> tokenAuth = new AtomicReference<>();
        AtomicReference<String> tokenBody = new AtomicReference<>();
        AtomicReference<String> salesAuth = new AtomicReference<>();
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange -> {
            tokenAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            tokenBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"access_token\":\"service-token\",\"token_type\":\"Bearer\",\"expires_in\":300}");
        });
        server.createContext("/internal/sales/warehouses/WH-BR-001/outbound-status", exchange -> {
            salesAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 200, "{\"success\":true,\"data\":{\"hasShippedOrders\":true,\"hasUnresolvedShipment\":false},\"error\":null}");
        });
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        OutboundStatus status = client(base + "/internal/oauth2/token", base).getOutboundStatus("WH-BR-001");

        assertThat(status).isEqualTo(new OutboundStatus(true, false));
        assertThat(tokenAuth.get()).startsWith("Basic ");   // client_secret_basic
        assertThat(tokenBody.get()).contains("grant_type=client_credentials").contains("scope=sales");
        assertThat(salesAuth.get()).isEqualTo("Bearer service-token");
    }

    @Test
    void 성공_표시와_어긋나거나_칸이_빠진_응답은_SalesUnavailableException() throws Exception {
        // 하나라도 믿을 수 없으면 보류(409). 특히 칸이 빠졌거나 0·"false"일 때 false("주문 없음")로 읽어 비활성화하면 안 된다
        List<String> bodies = List.of(
                "{\"success\":true,\"data\":{\"hasShippedOrders\":false,\"hasUnresolvedShipment\":false},\"error\":{\"code\":\"X\"}}",
                "{\"success\":true,\"data\":{\"hasShippedOrders\":false},\"error\":null}",
                "{\"success\":true,\"data\":{\"hasUnresolvedShipment\":false},\"error\":null}",
                "{\"success\":true,\"data\":null,\"error\":null}",
                "{\"success\":true,\"data\":{\"hasShippedOrders\":0,\"hasUnresolvedShipment\":0},\"error\":null}",
                "{\"success\":true,\"data\":{\"hasShippedOrders\":\"false\",\"hasUnresolvedShipment\":\"false\"},\"error\":null}",
                "{\"success\":true,\"data\":{\"hasShippedOrders\":null,\"hasUnresolvedShipment\":false},\"error\":null}",
                "{\"success\":false,\"data\":{\"hasShippedOrders\":false,\"hasUnresolvedShipment\":false},\"error\":null}");
        AtomicReference<String> salesBody = new AtomicReference<>();
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange ->
                respond(exchange, 200, "{\"access_token\":\"service-token\",\"token_type\":\"Bearer\",\"expires_in\":300}"));
        server.createContext("/internal/sales/warehouses/WH-BR-001/outbound-status", exchange ->
                respond(exchange, 200, salesBody.get()));
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        SalesClient client = client(base + "/internal/oauth2/token", base);

        for (String body : bodies) {
            salesBody.set(body);
            assertThatThrownBy(() -> client.getOutboundStatus("WH-BR-001"))
                    .as(body)
                    .isInstanceOf(SalesUnavailableException.class);
        }
    }

    @Test
    void 토큰_주소가_응답하지_않으면_읽기_제한_시간_안에_SalesUnavailableException() throws Exception {
        // 연결은 받고 아무 응답도 하지 않는 서버: 제한 시간이 없으면 영원히 기다린다
        ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        servers.add(silent);
        List<Socket> accepted = new ArrayList<>();
        Thread acceptor = new Thread(() -> {
            try {
                while (!silent.isClosed()) {
                    accepted.add(silent.accept());
                }
            } catch (IOException ignored) {
                // 테스트 종료 시 소켓을 닫으면 여기로 온다
            }
        });
        acceptor.setDaemon(true);
        acceptor.start();
        String base = "http://127.0.0.1:" + silent.getLocalPort();

        long started = System.nanoTime();
        assertThatThrownBy(() -> client(base + "/internal/oauth2/token", base).getOutboundStatus("WH-BR-001"))
                .isInstanceOf(SalesUnavailableException.class);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
        assertThat(elapsed).isBetween(Duration.ofSeconds(4), Duration.ofSeconds(8));   // 읽기 제한 5초
        for (Socket socket : accepted) {
            socket.close();
        }
    }

    @Test
    void 토큰_발급이_거절되면_SalesUnavailableException() throws Exception {
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange ->
                respond(exchange, 401, "{\"error\":\"invalid_client\"}"));
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        assertThatThrownBy(() -> client(base + "/internal/oauth2/token", base).getOutboundStatus("WH-BR-001"))
                .isInstanceOf(SalesUnavailableException.class);
    }

    // ===== SO-API-12 자동 발주 =====

    private static final SalesClient.ReplenishRequest REPLENISH = new SalesClient.ReplenishRequest("USE-2026-0001",
            "WH-BR-001", "OIL-FLT-001", 5, new SalesClient.ReplenishRequest.RequestedBy("BR002", "정민수"));

    @Test
    void 자동_발주는_본문을_그대로_보내고_SO_번호와_created를_돌려받는다() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange ->
                respond(exchange, 200, "{\"access_token\":\"service-token\",\"token_type\":\"Bearer\",\"expires_in\":300}"));
        server.createContext("/internal/sales/sales-orders/auto-replenish", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"success\":true,\"data\":{\"soNumber\":\"SO-2026-0007\",\"created\":false},\"error\":null}");
        });
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        SalesClient.ReplenishOutcome outcome = client(base + "/internal/oauth2/token", base).autoReplenish(REPLENISH);

        assertThat(outcome).isEqualTo(new SalesClient.ReplenishOutcome.Ordered("SO-2026-0007", false));
        assertThat(body.get()).isEqualTo("{\"usageNo\":\"USE-2026-0001\",\"warehouseCode\":\"WH-BR-001\",\"sku\":\"OIL-FLT-001\","
                + "\"quantity\":5,\"requestedBy\":{\"employeeNumber\":\"BR002\",\"name\":\"정민수\"}}");
    }

    @Test
    void 자동_발주_4xx는_오류_코드로_5xx와_형식_오류는_결과_모름() throws Exception {
        AtomicReference<Integer> status = new AtomicReference<>();
        AtomicReference<String> response = new AtomicReference<>();
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange ->
                respond(exchange, 200, "{\"access_token\":\"service-token\",\"token_type\":\"Bearer\",\"expires_in\":300}"));
        server.createContext("/internal/sales/sales-orders/auto-replenish", exchange -> respond(exchange, status.get(), response.get()));
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        SalesClient client = client(base + "/internal/oauth2/token", base);

        status.set(404);
        response.set("{\"success\":false,\"data\":null,\"error\":{\"code\":\"ITEM_NOT_FOUND\"}}");
        assertThat(client.autoReplenish(REPLENISH)).isEqualTo(new SalesClient.ReplenishOutcome.Rejected(404, "ITEM_NOT_FOUND"));
        status.set(422);
        response.set("not json");
        assertThat(client.autoReplenish(REPLENISH)).isEqualTo(new SalesClient.ReplenishOutcome.Rejected(422, "HTTP_422"));
        for (String[] c : new String[][]{
                {"503", "{\"success\":false,\"data\":null,\"error\":{\"code\":\"SO_DEPENDENCY_UNAVAILABLE\"}}"},
                {"200", "{\"success\":true,\"data\":{\"soNumber\":\"SO-2026-0007\"},\"error\":null}"},
                {"200", "{\"success\":true,\"data\":{\"soNumber\":\"SO-2026-0007\",\"created\":\"true\"},\"error\":null}"},
                {"200", "{\"success\":true,\"data\":{\"soNumber\":\"\",\"created\":true},\"error\":null}"},
                {"200", "{\"success\":false,\"data\":{\"soNumber\":\"SO-2026-0007\",\"created\":true},\"error\":null}"}}) {
            status.set(Integer.parseInt(c[0]));
            response.set(c[1]);
            assertThat(client.autoReplenish(REPLENISH)).as(c[1]).isInstanceOf(SalesClient.ReplenishOutcome.Unknown.class);
        }
    }

    @Test
    void 자동_발주가_401이면_토큰을_새로_받아_한_번만_다시_보낸다() throws Exception {
        AtomicInteger tokens = new AtomicInteger();
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange -> {
            int n = tokens.incrementAndGet();
            respond(exchange, 200, "{\"access_token\":\"token-" + n + "\",\"token_type\":\"Bearer\",\"expires_in\":300}");
        });
        server.createContext("/internal/sales/sales-orders/auto-replenish", exchange -> {
            calls.incrementAndGet();
            boolean fresh = "Bearer token-2".equals(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, fresh ? 200 : 401, fresh
                    ? "{\"success\":true,\"data\":{\"soNumber\":\"SO-2026-0008\",\"created\":true},\"error\":null}"
                    : "{\"success\":false,\"data\":null,\"error\":{\"code\":\"AUTH_SERVICE_TOKEN_INVALID\"}}");
        });
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        SalesClient.ReplenishOutcome outcome = client(base + "/internal/oauth2/token", base).autoReplenish(REPLENISH);

        assertThat(outcome).isEqualTo(new SalesClient.ReplenishOutcome.Ordered("SO-2026-0008", true));
        assertThat(tokens.get()).isEqualTo(2);
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void 자동_발주_토큰을_못_받으면_결과_모름() throws Exception {
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange -> respond(exchange, 401, "{\"error\":\"invalid_client\"}"));
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        assertThat(client(base + "/internal/oauth2/token", base).autoReplenish(REPLENISH))
                .isInstanceOf(SalesClient.ReplenishOutcome.Unknown.class);
    }

    private HttpServer httpServer() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        servers.add(() -> server.stop(0));
        return server;
    }

    private static SalesClient client(String tokenUri, String salesBaseUrl) {
        ClientRegistration registration = ClientRegistration.withRegistrationId("sales")
                .clientId("inventory").clientSecret("test-secret")
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .scope("sales").tokenUri(tokenUri)
                .build();
        InMemoryClientRegistrationRepository registrations = new InMemoryClientRegistrationRepository(registration);
        return new SalesClient(registrations, new InMemoryOAuth2AuthorizedClientService(registrations), "inventory", salesBaseUrl);
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        try (InputStream ignored = exchange.getRequestBody()) {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        } finally {
            exchange.close();
        }
    }
}
