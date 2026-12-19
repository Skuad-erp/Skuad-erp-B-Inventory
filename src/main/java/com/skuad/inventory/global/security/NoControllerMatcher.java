package com.skuad.inventory.global.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

/**
 * /api/** 중 처리할 컨트롤러가 없는 요청(없는 경로, 지원하지 않는 메서드)을 고른다.
 * 보안 규칙에서 이 요청만 통과시키면 컨트롤러 단계에서 404·405(Allow 헤더 포함)로 응답한다(API 명세 Gateway 라우팅).
 * 컨트롤러가 있는데 권한 규칙을 빠뜨린 API는 여기에 걸리지 않아 그대로 막힌다(403).
 */
@Component
public class NoControllerMatcher implements RequestMatcher {

    private final ObjectProvider<RequestMappingHandlerMapping> handlerMapping;

    /** 보안 설정이 먼저 만들어지므로 ObjectProvider로 받아 요청이 올 때 꺼낸다. Actuator용 매핑과 구분하려고 이름을 지정한다 */
    public NoControllerMatcher(
            @Qualifier("requestMappingHandlerMapping") ObjectProvider<RequestMappingHandlerMapping> handlerMapping) {
        this.handlerMapping = handlerMapping;
    }

    @Override
    public boolean matches(HttpServletRequest request) {
        if (!ServletRequestPathUtils.hasParsedRequestPath(request)) {
            ServletRequestPathUtils.parseAndCache(request);   // 컨트롤러를 찾으려면 해석된 경로가 필요하다
        }
        if (!ServletRequestPathUtils.getParsedRequestPath(request).pathWithinApplication().value().startsWith("/api/")) {
            return false;
        }
        try {
            return handlerMapping.getObject().getHandler(request) == null;   // 없는 경로 → 404
        } catch (HttpRequestMethodNotSupportedException e) {
            return true;                                                     // 경로는 있는데 메서드가 다름 → 405
        } catch (Exception e) {
            return false;                                                    // 판단할 수 없으면 막는 쪽으로
        }
    }
}
