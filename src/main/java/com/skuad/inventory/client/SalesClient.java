package com.skuad.inventory.client;

import com.skuad.inventory.global.response.ApiResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import tools.jackson.databind.JsonNode;

/**
 * Inventory → Sales 내부 API 호출 (User/Auth 「백엔드 서비스 간 인증 가이드」 기준).
 * 서비스 토큰은 OAuth2 Client Credentials(등록 이름 "sales": client-id inventory, scope sales)로 받고, 만료 전까지 재사용한다.
 * 타임아웃은 토큰 발급·Sales 호출 모두 연결 3초·읽기 5초(COM-06). 토큰·비밀값은 로그에 남기지 않는다.
 * - SO-API-11 지점 출고 상태(창고 비활성화 전) · SO-API-12 자동 발주(현장 사용 출고 뒤, DEC-92)
 */
@Component
public class SalesClient {

    private static final String REGISTRATION_ID = "sales";
    private static final ParameterizedTypeReference<ApiResponse<OutboundStatusBody>> OUTBOUND_STATUS_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final AuthorizedClientServiceOAuth2AuthorizedClientManager tokenManager;
    private final OAuth2AuthorizedClientService authorizedClients;
    private final RestClient restClient;
    private final String clientId;

    public SalesClient(ClientRegistrationRepository registrations, OAuth2AuthorizedClientService authorizedClients,
                       @Value("${spring.security.oauth2.client.registration.sales.client-id}") String clientId,
                       @Value("${inventory.sales.base-url}") String baseUrl) {
        JdkClientHttpRequestFactory requestFactory = ServiceCallSupport.requestFactory();
        this.tokenManager = ServiceCallSupport.tokenManager(registrations, authorizedClients, requestFactory);
        this.authorizedClients = authorizedClients;
        this.clientId = clientId;
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    /** SO-API-11 응답: hasShippedOrders = 도착 대기(SHIPPED) 주문 있음, hasUnresolvedShipment = 출고 처리 중·결과 미확정 */
    public record OutboundStatus(boolean hasShippedOrders, boolean hasUnresolvedShipment) {
    }

    /**
     * SO-API-11 응답의 data 그대로. 칸을 JSON 값 그대로 받아 JSON true·false만 통과시킨다.
     * boolean·Boolean으로 받으면 빠진 칸이나 0·"false"가 false로 바뀌어 "주문 없음"으로 읽히고, 그대로 비활성화될 수 있다
     */
    private record OutboundStatusBody(JsonNode hasShippedOrders, JsonNode hasUnresolvedShipment) {

        boolean valid() {
            return isBoolean(hasShippedOrders) && isBoolean(hasUnresolvedShipment);
        }

        private static boolean isBoolean(JsonNode value) {
            return value != null && value.isBoolean();
        }
    }

    /** Sales 호출이 실패했거나 응답을 믿을 수 없음(토큰 발급 실패, 4xx·5xx, 타임아웃, 형식 오류) */
    public static class SalesUnavailableException extends RuntimeException {
        public SalesUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** SO-API-11 지점 출고 상태 확인 `GET /internal/sales/warehouses/{warehouseCode}/outbound-status` */
    public OutboundStatus getOutboundStatus(String warehouseCode) {
        try {
            ApiResponse<OutboundStatusBody> response = restClient.get()
                    .uri("/internal/sales/warehouses/{warehouseCode}/outbound-status", warehouseCode)
                    .headers(headers -> headers.setBearerAuth(serviceToken()))
                    .retrieve()
                    .body(OUTBOUND_STATUS_TYPE);
            // 성공 표시·data가 있고 error가 없으며 두 칸이 모두 JSON true·false일 때만 믿는다. 하나라도 어긋나면 보류(비활성화하지 않음)
            OutboundStatusBody data = (response == null) ? null : response.data();
            if (response == null || !response.success() || response.error() != null || data == null || !data.valid()) {
                throw new SalesUnavailableException("Sales 출고 상태 응답이 올바르지 않습니다.", null);
            }
            return new OutboundStatus(data.hasShippedOrders().booleanValue(), data.hasUnresolvedShipment().booleanValue());
        } catch (SalesUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SalesUnavailableException("Sales 출고 상태 확인에 실패했습니다.", e);
        }
    }

    /** SO-API-12 요청 본문 (Sales SalesOrderAutoReplenishRequest). 재시도도 늘 같은 값(DEC-92·114) */
    public record ReplenishRequest(String usageNo, String warehouseCode, String sku, int quantity, RequestedBy requestedBy) {

        public record RequestedBy(String employeeNumber, String name) {
        }
    }

    /** SO-API-12 결과. Ordered = 200(soNumber·created), Rejected = Sales가 답한 4xx 오류 코드, Unknown = 결과를 모름(타임아웃·연결 실패·5xx·형식 오류) */
    public sealed interface ReplenishOutcome {
        record Ordered(String soNumber, boolean created) implements ReplenishOutcome {
        }

        record Rejected(int httpStatus, String errorCode) implements ReplenishOutcome {
        }

        record Unknown(String reason) implements ReplenishOutcome {
        }
    }

    /**
     * SO-API-12 자동 발주 `POST /internal/sales/sales-orders/auto-replenish`. 예외를 던지지 않고 결과를 세 가지로 돌려준다.
     * 401(토큰 거절)이면 저장된 토큰을 버리고 새로 받아 한 번만 다시 보낸다(DEC-92 B-4). 또 401이면 Rejected(401)
     */
    public ReplenishOutcome autoReplenish(ReplenishRequest request) {
        ReplenishOutcome outcome = postAutoReplenish(request);
        if (outcome instanceof ReplenishOutcome.Rejected rejected && rejected.httpStatus() == 401) {
            authorizedClients.removeAuthorizedClient(REGISTRATION_ID, clientId);
            outcome = postAutoReplenish(request);
        }
        return outcome;
    }

    private ReplenishOutcome postAutoReplenish(ReplenishRequest request) {
        try {
            return restClient.post().uri("/internal/sales/sales-orders/auto-replenish")
                    .headers(headers -> headers.setBearerAuth(serviceToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .exchange((httpRequest, response) -> {
                        int status = response.getStatusCode().value();
                        JsonNode body = readBody(response);
                        if (status == 200) {
                            return ordered(body);
                        }
                        if (status >= 400 && status < 500) {
                            String code = textAt(body, "error", "code");
                            return new ReplenishOutcome.Rejected(status, (code == null) ? "HTTP_" + status : code);
                        }
                        return new ReplenishOutcome.Unknown("HTTP " + status);
                    });
        } catch (RuntimeException e) {
            return new ReplenishOutcome.Unknown(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** 200은 success·data.soNumber(문자열)·data.created(JSON boolean)가 다 맞을 때만 믿는다. 아니면 결과 모름 */
    private static ReplenishOutcome ordered(JsonNode body) {
        JsonNode data = (body == null) ? null : body.get("data");
        JsonNode success = (body == null) ? null : body.get("success");
        if (success == null || !success.isBoolean() || !success.booleanValue() || data == null
                || data.get("soNumber") == null || !data.get("soNumber").isString() || data.get("soNumber").asString().isBlank()
                || data.get("created") == null || !data.get("created").isBoolean()) {
            return new ReplenishOutcome.Unknown("Sales 자동 발주 응답이 올바르지 않습니다.");
        }
        return new ReplenishOutcome.Ordered(data.get("soNumber").asString(), data.get("created").booleanValue());
    }

    private static JsonNode readBody(ConvertibleClientHttpResponse response) {
        try {
            return response.bodyTo(JsonNode.class);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String textAt(JsonNode body, String parent, String field) {
        JsonNode node = (body == null) ? null : body.get(parent);
        JsonNode value = (node == null) ? null : node.get(field);
        return (value != null && value.isString()) ? value.asString() : null;
    }

    private String serviceToken() {
        return ServiceCallSupport.serviceToken(tokenManager, REGISTRATION_ID, clientId);
    }
}
