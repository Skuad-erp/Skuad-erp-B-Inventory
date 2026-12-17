package com.skuad.inventory.client;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.skuad.inventory.domain.ItemUnit;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.global.util.CodeNormalizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Inventory → Item 내부 API 호출 (07 게시본). 서비스 토큰은 등록 이름 "item"(client-id inventory, scope item).
 * - IT-API-08 부품 일괄 조회: 재고 변경 때 사본에 없는 SKU를 원본에서 채운다(FR-IF-07, DEC-113)
 * - IT-API-09 전체 목록: 기동 때 사본을 맞춘다(FR-IT-11)
 * 호출 실패·응답 이상은 모두 ItemUnavailableException(→ 재고 변경은 503 ITEM_SERVICE_UNAVAILABLE)
 * 응답 값은 사본(DB) 제약에 맞는지 저장 전에 확인한다: 틀린 값이 DB 오류(500)로 번지지 않고 503으로 끝나게(PR #31 리뷰)
 */
@Component
public class ItemClient {

    private static final String REGISTRATION_ID = "item";
    private static final ParameterizedTypeReference<ApiResponse<LookupBody>> LOOKUP_TYPE = new ParameterizedTypeReference<>() {
    };
    private static final ParameterizedTypeReference<ApiResponse<PageBody>> PAGE_TYPE = new ParameterizedTypeReference<>() {
    };
    private static final int NAME_MAX = 100;
    private static final int CATEGORY_MAX = 50;

    private final AuthorizedClientServiceOAuth2AuthorizedClientManager tokenManager;
    private final RestClient restClient;
    private final String clientId;

    public ItemClient(ClientRegistrationRepository registrations, OAuth2AuthorizedClientService authorizedClients,
                      @Value("${spring.security.oauth2.client.registration.item.client-id}") String clientId,
                      @Value("${inventory.item.base-url}") String baseUrl) {
        JdkClientHttpRequestFactory requestFactory = ServiceCallSupport.requestFactory();
        this.tokenManager = ServiceCallSupport.tokenManager(registrations, authorizedClients, requestFactory);
        this.clientId = clientId;
        // 이 RestClient는 Boot의 Jackson 설정(accept-float-as-int: false)을 쓰지 않으므로 여기서도 소수→정수 자동 변환을 끈다
        JacksonJsonHttpMessageConverter json = new JacksonJsonHttpMessageConverter(
                JsonMapper.builder().disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT));
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory)
                .configureMessageConverters(converters -> converters.withJsonConverter(json))
                .build();
    }

    /** IT-API-08·09 응답의 부품 한 건(단가는 Inventory가 쓰지 않아 받지 않음) */
    public record ItemData(String sku, String name, String category, ItemUnit unit, int defaultSafetyStock, boolean active,
                           OffsetDateTime updatedAt) {
    }

    /** IT-API-09 한 페이지 */
    public record ItemPage(List<ItemData> items, long totalCount, int totalPages) {
    }

    /** Item 호출이 실패했거나 응답을 믿을 수 없음(토큰 발급 실패, 4xx·5xx, 타임아웃, 형식 오류) */
    public static class ItemUnavailableException extends RuntimeException {
        public ItemUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private record LookupBody(List<ItemData> items, List<String> missingSkus) {
    }

    private record PageBody(List<ItemData> items, Long totalCount, Integer totalPages) {
    }

    /** IT-API-08: 있는 부품만 돌려준다(없는 SKU는 결과에 없음) */
    public List<ItemData> lookup(Collection<String> skus) {
        LookupBody body = call(() -> restClient.post().uri("/internal/items/lookup")
                .headers(headers -> headers.setBearerAuth(serviceToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("skus", List.copyOf(skus)))
                .retrieve()
                .body(LOOKUP_TYPE));
        if (body.items() == null) {
            throw new ItemUnavailableException("Item 부품 일괄 조회 응답이 올바르지 않습니다.", null);
        }
        return requireComplete(body.items());
    }

    /** IT-API-09: page는 1부터, size는 100~500 */
    public ItemPage listAll(int page, int size) {
        PageBody body = call(() -> restClient.get()
                .uri(uri -> uri.path("/internal/items").queryParam("page", page).queryParam("size", size).build())
                .headers(headers -> headers.setBearerAuth(serviceToken()))
                .retrieve()
                .body(PAGE_TYPE));
        if (body.items() == null || body.totalCount() == null || body.totalPages() == null) {
            throw new ItemUnavailableException("Item 부품 전체 목록 응답이 올바르지 않습니다.", null);
        }
        return new ItemPage(requireComplete(body.items()), body.totalCount(), body.totalPages());
    }

    /** 사본 제약(SKU 형식, 이름 100자·분류 50자, 빈 값 금지, 안전재고 0 이상)에 맞지 않는 부품이 하나라도 있으면 응답 전체를 믿지 않는다 */
    private static List<ItemData> requireComplete(List<ItemData> items) {
        for (ItemData item : items) {
            if (item == null || item.sku() == null || !CodeNormalizer.isValidSku(item.sku())
                    || !fits(item.name(), NAME_MAX) || !fits(item.category(), CATEGORY_MAX)
                    || item.unit() == null || item.updatedAt() == null || item.defaultSafetyStock() < 0) {
                throw new ItemUnavailableException("Item 응답에 사본 제약에 맞지 않는 부품이 있습니다.", null);
            }
        }
        return items;
    }

    /** 비어 있지 않고 max 글자 이하(DB VARCHAR 길이는 글자 수 = 코드 포인트 수) */
    private static boolean fits(String value, int max) {
        return value != null && !value.isBlank() && value.codePointCount(0, value.length()) <= max;
    }

    private <T> T call(Supplier<ApiResponse<T>> request) {
        try {
            ApiResponse<T> response = request.get();
            if (response == null || !response.success() || response.error() != null || response.data() == null) {
                throw new ItemUnavailableException("Item 응답이 올바르지 않습니다.", null);
            }
            return response.data();
        } catch (ItemUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ItemUnavailableException("Item 호출에 실패했습니다.", e);
        }
    }

    private String serviceToken() {
        return ServiceCallSupport.serviceToken(tokenManager, REGISTRATION_ID, clientId);
    }
}
