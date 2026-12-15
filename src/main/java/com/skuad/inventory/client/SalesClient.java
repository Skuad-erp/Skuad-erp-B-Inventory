package com.skuad.inventory.client;

import java.net.http.HttpClient;
import java.time.Duration;

import com.skuad.inventory.global.response.ApiResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Inventory → Sales 내부 API 호출 (User/Auth 「백엔드 서비스 간 인증 가이드」 기준).
 * 서비스 토큰은 OAuth2 Client Credentials(등록 이름 "sales": client-id inventory, scope sales)로 받고, 만료 전까지 재사용한다.
 * 타임아웃은 연결 3초·읽기 5초(COM-06). 토큰·비밀값은 로그에 남기지 않는다.
 */
@Component
public class SalesClient {

    private static final String REGISTRATION_ID = "sales";
    private static final ParameterizedTypeReference<ApiResponse<OutboundStatus>> OUTBOUND_STATUS_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final AuthorizedClientServiceOAuth2AuthorizedClientManager tokenManager;
    private final RestClient restClient;
    private final String clientId;

    public SalesClient(ClientRegistrationRepository registrations, OAuth2AuthorizedClientService authorizedClients,
                       @Value("${spring.security.oauth2.client.registration.sales.client-id}") String clientId,
                       @Value("${inventory.sales.base-url}") String baseUrl) {
        this.tokenManager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        this.tokenManager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder().clientCredentials().build());
        this.clientId = clientId;
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    /** SO-API-11 응답: hasShippedOrders = 도착 대기(SHIPPED) 주문 있음, hasUnresolvedShipment = 출고 처리 중·결과 미확정 */
    public record OutboundStatus(boolean hasShippedOrders, boolean hasUnresolvedShipment) {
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
            ApiResponse<OutboundStatus> response = restClient.get()
                    .uri("/internal/sales/warehouses/{warehouseCode}/outbound-status", warehouseCode)
                    .headers(headers -> headers.setBearerAuth(serviceToken()))
                    .retrieve()
                    .body(OUTBOUND_STATUS_TYPE);
            if (response == null || !response.success() || response.data() == null) {
                throw new SalesUnavailableException("Sales 출고 상태 응답이 올바르지 않습니다.", null);
            }
            return response.data();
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
