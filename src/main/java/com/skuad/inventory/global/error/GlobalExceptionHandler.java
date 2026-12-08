package com.skuad.inventory.global.error;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.skuad.inventory.global.response.ApiResponse;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.util.StringUtils;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 모든 실패를 공통 응답 규격으로 바꾼다. 처리 기준은 User/Auth 서비스와 같다(12/2 결정).
 * - 입력값 검증 실패: 400 VALIDATION_ERROR, details = {필드명: 대표 메시지 1개}
 * - 요청 형식 오류(깨진 JSON, 타입 불일치, 필수 파라미터·헤더 누락): 400 REQUEST_INVALID_FORMAT, details = null
 * Security 필터에서 난 401·403은 여기로 오지 않는다(인증 이슈에서 Security 처리기로 만든다).
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** Controller 안에서 난 인증·권한 예외는 500으로 바꾸지 않고 Security가 401·403으로 처리하게 다시 던진다. */
    @ExceptionHandler({AuthenticationException.class, AccessDeniedException.class})
    public void handleSecurity(RuntimeException e) {
        throw e;
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException e) {
        return respond(e.getErrorCode(), e.getDetails());
    }

    /**
     * @RequestBody·@ModelAttribute @Valid 실패.
     * 쿼리 파라미터를 객체로 받을 때 타입 변환 실패(page=abc)도 이 예외로 온다 → 다른 타입 불일치와 같이 형식 오류로 처리
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleBodyValidation(MethodArgumentNotValidException e) {
        if (e.getBindingResult().getFieldErrors().stream().anyMatch(FieldError::isBindingFailure)) {
            return respond(CommonErrorCode.REQUEST_INVALID_FORMAT, null);
        }
        Map<String, String> details = new LinkedHashMap<>();
        addFieldErrors(details, e.getBindingResult().getFieldErrors());
        e.getBindingResult().getGlobalErrors()
                .forEach(error -> details.putIfAbsent(error.getObjectName(), error.getDefaultMessage()));
        return validationError(details);
    }

    /** @RequestParam·@PathVariable 제약(@Min 등) 실패. 반환값 검증 실패는 서버 잘못이라 500 */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodValidation(HandlerMethodValidationException e) {
        if (e.isForReturnValue()) {
            return handleUnexpected(e);
        }
        Map<String, String> details = new LinkedHashMap<>();
        e.getParameterValidationResults().forEach(result -> {
            if (result instanceof ParameterErrors errors) {
                addFieldErrors(details, errors.getFieldErrors());
            } else {
                String name = requestParameterName(result.getMethodParameter());
                result.getResolvableErrors().stream().findFirst()
                        .ifPresent(error -> details.putIfAbsent(name, error.getDefaultMessage()));
            }
        });
        return validationError(details);
    }

    /** Controller 밖(@Validated 서비스 등)의 Bean Validation 실패 */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraintViolation(ConstraintViolationException e) {
        Map<String, String> details = new LinkedHashMap<>();
        e.getConstraintViolations().forEach(violation -> {
            String path = violation.getPropertyPath().toString();
            String field = path.contains(".") ? path.substring(path.lastIndexOf('.') + 1) : path;
            details.putIfAbsent(field, violation.getMessage());
        });
        return validationError(details);
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,          // 깨진 JSON, 본문 값 타입이 다름
            MethodArgumentTypeMismatchException.class,      // ?page=abc
            MissingServletRequestParameterException.class,  // 필수 @RequestParam 누락
            MissingRequestHeaderException.class             // 필수 @RequestHeader 누락
    })
    public ResponseEntity<ApiResponse<Void>> handleRequestFormat(Exception e) {
        return respond(CommonErrorCode.REQUEST_INVALID_FORMAT, null);
    }

    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    public ResponseEntity<ApiResponse<Void>> handleNotFound(Exception e) {
        return respond(CommonErrorCode.ENDPOINT_NOT_FOUND, null);
    }

    /** 허용 메서드를 Allow 헤더로 알려 준다 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        return respond(CommonErrorCode.REQUEST_METHOD_NOT_ALLOWED, e.getHeaders(), null);
    }

    /** 지원하는 형식을 Accept 헤더로 알려 준다 */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException e) {
        return respond(CommonErrorCode.REQUEST_MEDIA_TYPE_NOT_SUPPORTED, e.getHeaders(), null);
    }

    /** 클라이언트가 받을 수 있는 형식으로 본문을 만들 수 없으니 406 상태만 보낸다 */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<Void> handleNotAcceptable(HttpMediaTypeNotAcceptableException e) {
        return ResponseEntity.status(e.getStatusCode()).headers(e.getHeaders()).build();
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception e) {
        log.error("처리하지 못한 예외", e);
        return respond(CommonErrorCode.INTERNAL_SERVER_ERROR, null);
    }

    /** @RequestParam("page_size")처럼 요청에 쓰인 이름이 따로 있으면 그 이름을 쓴다 */
    private String requestParameterName(MethodParameter parameter) {
        RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
        if (requestParam != null) {
            String name = firstText(requestParam.name(), requestParam.value());
            if (name != null) {
                return name;
            }
        }
        PathVariable pathVariable = parameter.getParameterAnnotation(PathVariable.class);
        if (pathVariable != null) {
            String name = firstText(pathVariable.name(), pathVariable.value());
            if (name != null) {
                return name;
            }
        }
        return parameter.getParameterName();
    }

    private static String firstText(String first, String second) {
        if (StringUtils.hasText(first)) {
            return first;
        }
        return StringUtils.hasText(second) ? second : null;
    }

    private void addFieldErrors(Map<String, String> details, List<FieldError> errors) {
        for (FieldError error : errors) {
            details.putIfAbsent(error.getField(), error.getDefaultMessage());
        }
    }

    private ResponseEntity<ApiResponse<Void>> validationError(Map<String, String> details) {
        return respond(CommonErrorCode.VALIDATION_ERROR, details.isEmpty() ? null : details);
    }

    private ResponseEntity<ApiResponse<Void>> respond(ErrorCode errorCode, Object details) {
        return respond(errorCode, HttpHeaders.EMPTY, details);
    }

    private ResponseEntity<ApiResponse<Void>> respond(ErrorCode errorCode, HttpHeaders headers, Object details) {
        return ResponseEntity.status(errorCode.status())
                .headers(headers)
                .body(ApiResponse.fail(ErrorBody.of(errorCode, details)));
    }
}
