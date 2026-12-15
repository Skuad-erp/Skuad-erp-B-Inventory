package com.skuad.inventory.client;

import java.net.http.HttpClient;
import java.time.Duration;

import com.skuad.inventory.global.response.ApiResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Inventory → Sales 내부 API 호출 (User/Auth 「백엔드 서비스 간 인증 가이드」 기준).
 * 서비스 토큰은 OAuth2 Client Credentials(등록 이름 "sales": client-id inventory, scope sales)로 받고, 만료 전까지 재사용한다.
 * 타임아웃은 토큰 발급·Sales 호출 모두 연결 3초·읽기 5초(COM-06). 토큰·비밀값은 로그에 남기지 않는다.
 */
@Component
public class SalesClient {

    private static final String REGISTRATION_ID = "sales";
    private static final ParameterizedTypeReference<ApiResponse<OutboundStatusBody>> OUTBOUND_STATUS_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final AuthorizedClientServiceOAuth2AuthorizedClientManager tokenManager;
    private final RestClient restClient;
    private final String clientId;

    public SalesClient(ClientRegistrationRepository registrations, OAuth2AuthorizedClientService authorizedClients,
                       @Value("${spring.security.oauth2.client.registration.sales.client-id}") String clientId,
                       @Value("${inventory.sales.base-url}") String baseUrl) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(5));

        // 토큰 발급 요청에도 같은 제한 시간을 건다(기본 토큰 client에는 제한이 없어, User/Auth가 응답하지 않으면 잠금을 쥔 채 계속 기다림).
        // 토큰 응답을 읽는 변환기·오류 처리기는 Spring Security 기본 토큰 client와 같은 구성
        OAuth2ErrorResponseErrorHandler tokenErrorHandler = new OAuth2ErrorResponseErrorHandler();
        RestClientClientCredentialsTokenResponseClient tokenClient = new RestClientClientCredentialsTokenResponseClient();
        tokenClient.setRestClient(RestClient.builder()
                .requestFactory(requestFactory)
                .configureMessageConverters(converters -> converters
                        .addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
                .defaultStatusHandler(HttpStatusCode::isError,
                        (request, response) -> tokenErrorHandler.handleError(request.getURI(), request.getMethod(), response))
                .build());
        this.tokenManager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        this.tokenManager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
                .clientCredentials(credentials -> credentials.accessTokenResponseClient(tokenClient))
                .build());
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

    private String serviceToken() {
        OAuth2AuthorizedClient client = tokenManager.authorize(
                OAuth2AuthorizeRequest.withClientRegistrationId(REGISTRATION_ID).principal(clientId).build());
        if (client == null) {
            throw new IllegalStateException("Sales 호출용 서비스 토큰을 발급할 수 없습니다.");
        }
        return client.getAccessToken().getTokenValue();
    }
}
