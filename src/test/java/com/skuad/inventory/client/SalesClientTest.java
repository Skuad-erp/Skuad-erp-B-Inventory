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
