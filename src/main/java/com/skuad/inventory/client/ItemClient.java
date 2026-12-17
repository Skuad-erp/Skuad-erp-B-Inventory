package com.skuad.inventory.client;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.skuad.inventory.domain.ItemUnit;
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

/**
 * Inventory → Item 내부 API 호출 (07 게시본). 서비스 토큰은 등록 이름 "item"(client-id inventory, scope item).
 * - IT-API-08 부품 일괄 조회: 재고 변경 때 사본에 없는 SKU를 원본에서 채운다(FR-IF-07, DEC-113)
 * - IT-API-09 전체 목록: 기동 때 사본을 맞춘다(FR-IT-11)
 * 호출 실패·응답 이상은 모두 ItemUnavailableException(→ 재고 변경은 503 ITEM_SERVICE_UNAVAILABLE)
 */
@Component
public class ItemClient {

    private static final String REGISTRATION_ID = "item";
    private static final ParameterizedTypeReference<ApiResponse<LookupBody>> LOOKUP_TYPE = new ParameterizedTypeReference<>() {
    };
    private static final ParameterizedTypeReference<ApiResponse<PageBody>> PAGE_TYPE = new ParameterizedTypeReference<>() {
    };

    private final AuthorizedClientServiceOAuth2AuthorizedClientManager tokenManager;
    private final RestClient restClient;
    private final String clientId;

    public ItemClient(ClientRegistrationRepository registrations, OAuth2AuthorizedClientService authorizedClients,
                      @Value("${spring.security.oauth2.client.registration.item.client-id}") String clientId,
                      @Value("${inventory.item.base-url}") String baseUrl) {
        JdkClientHttpRequestFactory requestFactory = ServiceCallSupport.requestFactory();
        this.tokenManager = ServiceCallSupport.tokenManager(registrations, authorizedClients, requestFactory);
        this.clientId = clientId;
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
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

    /** 사본에 넣을 값이 빠진 부품이 하나라도 있으면 응답 전체를 믿지 않는다(빈 값이 사본에 들어가 500이 나는 것을 막음) */
    private static List<ItemData> requireComplete(List<ItemData> items) {
        for (ItemData item : items) {
            if (item == null || item.sku() == null || item.name() == null || item.category() == null
                    || item.unit() == null || item.updatedAt() == null || item.defaultSafetyStock() < 0) {
                throw new ItemUnavailableException("Item 응답에 값이 빠진 부품이 있습니다.", null);
            }
        }
        return items;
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
