package com.skuad.inventory.client;

import java.net.http.HttpClient;
import java.time.Duration;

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
import org.springframework.web.client.RestClient;

/**
 * Inventory가 다른 서비스를 부를 때 쓰는 공통 부품(SalesClient·ItemClient).
 * - 제한 시간: 토큰 발급·호출 모두 연결 3초·읽기 5초(COM-06, PR #23 리뷰)
 * - 서비스 토큰: OAuth2 Client Credentials. 등록 이름마다 scope(= 호출 대상)가 다르고, 만료 전까지 재사용한다
 */
final class ServiceCallSupport {

    private ServiceCallSupport() {
    }

    static JdkClientHttpRequestFactory requestFactory() {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        return requestFactory;
    }

    /** 토큰 발급 요청에도 같은 제한 시간을 건다. 토큰 응답을 읽는 변환기·오류 처리기는 Spring Security 기본 토큰 client와 같은 구성 */
    static AuthorizedClientServiceOAuth2AuthorizedClientManager tokenManager(ClientRegistrationRepository registrations,
                                                                             OAuth2AuthorizedClientService authorizedClients,
                                                                             JdkClientHttpRequestFactory requestFactory) {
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
        AuthorizedClientServiceOAuth2AuthorizedClientManager tokenManager =
                new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        tokenManager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
                .clientCredentials(credentials -> credentials.accessTokenResponseClient(tokenClient))
                .build());
        return tokenManager;
    }

    /** 등록 이름(registrationId)의 서비스 토큰. 받지 못하면 예외(호출하는 쪽이 "상대 서비스 장애"로 처리) */
    static String serviceToken(AuthorizedClientServiceOAuth2AuthorizedClientManager tokenManager, String registrationId,
                               String clientId) {
        OAuth2AuthorizedClient client = tokenManager.authorize(
                OAuth2AuthorizeRequest.withClientRegistrationId(registrationId).principal(clientId).build());
        if (client == null) {
            throw new IllegalStateException(registrationId + " 호출용 서비스 토큰을 발급할 수 없습니다.");
        }
        return client.getAccessToken().getTokenValue();
    }
}
