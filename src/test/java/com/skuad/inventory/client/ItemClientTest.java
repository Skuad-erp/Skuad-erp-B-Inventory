package com.skuad.inventory.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import com.skuad.inventory.client.ItemClient.ItemData;
import com.skuad.inventory.client.ItemClient.ItemPage;
import com.skuad.inventory.client.ItemClient.ItemUnavailableException;
import com.skuad.inventory.domain.ItemUnit;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

/**
 * ItemClient 단위 테스트(Spring 없이). 가짜 User/Auth 토큰 주소와 가짜 Item을 로컬 포트에 띄운다.
 * - 토큰은 scope item으로 받고, IT-API-08(POST /internal/items/lookup)·IT-API-09(GET /internal/items)에 붙인다
 * - 응답이 실패·형식 오류·값 빠짐·사본 제약 위반(소수, 빈 값, 길이, SKU 형식)이면 ItemUnavailableException(→ 재고 변경 503, 기동 맞춤은 경고만)
 * 제한 시간(연결 3초·읽기 5초)은 SalesClient와 같은 ServiceCallSupport라 SalesClientTest에서 본다
 */
class ItemClientTest {

    private static final String ITEM_JSON = """
            {"sku":"ENG-OIL-5W30-1L","name":"엔진오일 5W-30 1L","category":"엔진/오일","unit":"EA","unitPrice":8500,
             "defaultSafetyStock":50,"active":true,"updatedAt":"2026-12-17T10:00:00+09:00"}""";

    private final List<AutoCloseable> servers = new ArrayList<>();

    @AfterEach
    void stopServers() throws Exception {
        for (AutoCloseable server : servers) {
            server.close();
        }
    }

    @Test
    void 일괄_조회는_scope_item_토큰을_붙여_SKU_목록을_보내고_있는_부품만_돌려받는다() throws Exception {
        AtomicReference<String> tokenBody = new AtomicReference<>();
        AtomicReference<String> itemAuth = new AtomicReference<>();
        AtomicReference<String> lookupBody = new AtomicReference<>();
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange -> {
            tokenBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"access_token\":\"service-token\",\"token_type\":\"Bearer\",\"expires_in\":300}");
        });
        server.createContext("/internal/items/lookup", exchange -> {
            itemAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lookupBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"success\":true,\"data\":{\"items\":[" + ITEM_JSON
                    + "],\"missingSkus\":[\"NO-SUCH-SKU\"]},\"error\":null}");
        });
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        List<ItemData> items = client(base).lookup(List.of("ENG-OIL-5W30-1L", "NO-SUCH-SKU"));

        assertThat(items).hasSize(1);
        ItemData item = items.get(0);
        assertThat(item).usingRecursiveComparison().ignoringFields("updatedAt")
                .isEqualTo(new ItemData("ENG-OIL-5W30-1L", "엔진오일 5W-30 1L", "엔진/오일", ItemUnit.EA, 50, true, null));
        assertThat(item.updatedAt()).isAtSameInstantAs(OffsetDateTime.parse("2026-12-17T10:00:00+09:00"));
        assertThat(tokenBody.get()).contains("grant_type=client_credentials").contains("scope=item");
        assertThat(itemAuth.get()).isEqualTo("Bearer service-token");
        assertThat(lookupBody.get()).isEqualTo("{\"skus\":[\"ENG-OIL-5W30-1L\",\"NO-SUCH-SKU\"]}");
    }

    @Test
    void 전체_목록은_page와_size를_붙여_부르고_페이지_정보를_돌려받는다() throws Exception {
        AtomicReference<String> query = new AtomicReference<>();
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange ->
                respond(exchange, 200, "{\"access_token\":\"service-token\",\"token_type\":\"Bearer\",\"expires_in\":300}"));
        server.createContext("/internal/items", exchange -> {
            query.set(exchange.getRequestURI().getQuery());
            respond(exchange, 200, "{\"success\":true,\"data\":{\"items\":[" + ITEM_JSON
                    + "],\"totalCount\":501,\"totalPages\":2},\"error\":null}");
        });
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        ItemPage page = client(base).listAll(2, 500);

        assertThat(query.get()).isEqualTo("page=2&size=500");
        assertThat(page.totalCount()).isEqualTo(501);
        assertThat(page.totalPages()).isEqualTo(2);
        assertThat(page.items()).extracting(ItemData::sku).containsExactly("ENG-OIL-5W30-1L");
    }

    @Test
    void 실패_응답이나_값이_빠진_응답은_ItemUnavailableException() throws Exception {
        // 하나라도 믿을 수 없으면 사본에 넣지 않는다(빈 값이 사본에 들어가거나 "없는 부품"으로 잘못 읽지 않게)
        List<String> bodies = List.of(
                "{\"success\":false,\"data\":null,\"error\":{\"code\":\"X\"}}",
                "{\"success\":true,\"data\":null,\"error\":null}",
                "{\"success\":true,\"data\":{\"missingSkus\":[]},\"error\":null}",
                "{\"success\":true,\"data\":{\"items\":[{\"sku\":\"ENG-OIL-5W30-1L\"}],\"missingSkus\":[]},\"error\":null}",
                "{\"success\":true,\"data\":{\"items\":[" + ITEM_JSON.replace("\"unit\":\"EA\"", "\"unit\":\"PCS\"")
                        + "],\"missingSkus\":[]},\"error\":null}",
                "{\"success\":true,\"data\":{\"items\":[" + ITEM_JSON.replace("50", "-1")
                        + "],\"missingSkus\":[]},\"error\":null}",
                // 사본 제약에 맞지 않는 값: 소수 안전재고(1로 잘라 받지 않음), 빈 이름, 이름 101자·분류 51자, SKU 형식
                lookupBody(ITEM_JSON.replace("\"defaultSafetyStock\":50", "\"defaultSafetyStock\":1.5")),
                lookupBody(ITEM_JSON.replace("\"name\":\"엔진오일 5W-30 1L\"", "\"name\":\"  \"")),
                lookupBody(ITEM_JSON.replace("\"name\":\"엔진오일 5W-30 1L\"", "\"name\":\"" + "가".repeat(101) + "\"")),
                lookupBody(ITEM_JSON.replace("\"category\":\"엔진/오일\"", "\"category\":\"" + "나".repeat(51) + "\"")),
                lookupBody(ITEM_JSON.replace("\"sku\":\"ENG-OIL-5W30-1L\"", "\"sku\":\"eng oil\"")));
        AtomicReference<String> itemBody = new AtomicReference<>();
        AtomicReference<Integer> itemStatus = new AtomicReference<>(200);
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange ->
                respond(exchange, 200, "{\"access_token\":\"service-token\",\"token_type\":\"Bearer\",\"expires_in\":300}"));
        server.createContext("/internal/items/lookup", exchange -> respond(exchange, itemStatus.get(), itemBody.get()));
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        ItemClient client = client(base);

        for (String body : bodies) {
            itemBody.set(body);
            assertThatThrownBy(() -> client.lookup(List.of("ENG-OIL-5W30-1L")))
                    .as(body)
                    .isInstanceOf(ItemUnavailableException.class);
        }
        // 5xx
        itemStatus.set(500);
        itemBody.set("{\"success\":false,\"data\":null,\"error\":{\"code\":\"INTERNAL_ERROR\"}}");
        assertThatThrownBy(() -> client.lookup(List.of("ENG-OIL-5W30-1L"))).isInstanceOf(ItemUnavailableException.class);
    }

    @Test
    void 이름_100자_분류_50자_정수_안전재고는_그대로_받는다() throws Exception {
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange ->
                respond(exchange, 200, "{\"access_token\":\"service-token\",\"token_type\":\"Bearer\",\"expires_in\":300}"));
        server.createContext("/internal/items/lookup", exchange -> respond(exchange, 200, lookupBody(ITEM_JSON
                .replace("\"name\":\"엔진오일 5W-30 1L\"", "\"name\":\"" + "가".repeat(100) + "\"")
                .replace("\"category\":\"엔진/오일\"", "\"category\":\"" + "나".repeat(50) + "\""))));
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        List<ItemData> items = client(base).lookup(List.of("ENG-OIL-5W30-1L"));

        assertThat(items.get(0).name()).hasSize(100);
        assertThat(items.get(0).category()).hasSize(50);
        assertThat(items.get(0).defaultSafetyStock()).isEqualTo(50);
    }

    @Test
    void 전체_목록에_페이지_정보가_빠지면_ItemUnavailableException() throws Exception {
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange ->
                respond(exchange, 200, "{\"access_token\":\"service-token\",\"token_type\":\"Bearer\",\"expires_in\":300}"));
        server.createContext("/internal/items", exchange ->
                respond(exchange, 200, "{\"success\":true,\"data\":{\"items\":[]},\"error\":null}"));
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        assertThatThrownBy(() -> client(base).listAll(1, 500)).isInstanceOf(ItemUnavailableException.class);
    }

    @Test
    void 토큰_발급이_거절되면_ItemUnavailableException() throws Exception {
        HttpServer server = httpServer();
        server.createContext("/internal/oauth2/token", exchange -> respond(exchange, 401, "{\"error\":\"invalid_client\"}"));
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        assertThatThrownBy(() -> client(base).lookup(List.of("ENG-OIL-5W30-1L")))
                .isInstanceOf(ItemUnavailableException.class);
    }

    private static String lookupBody(String itemJson) {
        return "{\"success\":true,\"data\":{\"items\":[" + itemJson + "],\"missingSkus\":[]},\"error\":null}";
    }

    private HttpServer httpServer() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        servers.add(() -> server.stop(0));
        return server;
    }

    private static ItemClient client(String base) {
        ClientRegistration registration = ClientRegistration.withRegistrationId("item")
                .clientId("inventory").clientSecret("test-secret")
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .scope("item").tokenUri(base + "/internal/oauth2/token")
                .build();
        InMemoryClientRegistrationRepository registrations = new InMemoryClientRegistrationRepository(registration);
        return new ItemClient(registrations, new InMemoryOAuth2AuthorizedClientService(registrations), "inventory", base);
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
