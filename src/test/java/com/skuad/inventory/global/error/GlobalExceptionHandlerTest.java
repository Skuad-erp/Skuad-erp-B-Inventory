package com.skuad.inventory.global.error;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.global.response.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 공통 응답 규격: 성공·실패 envelope, null 필드 유지, 400 VALIDATION_ERROR details 형식. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import({TestcontainersConfiguration.class, GlobalExceptionHandlerTest.ProbeController.class})
class GlobalExceptionHandlerTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void 성공_응답은_error를_null로_포함한다() throws Exception {
        mockMvc.perform(get("/test/ok"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0]").value("A"))
                .andExpect(jsonPath("$.data.totalCount").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(3))
                .andExpect(jsonPath("$.error").hasJsonPath())
                .andExpect(jsonPath("$.error").isEmpty());
    }

    @Test
    void 본문_검증_실패는_400_VALIDATION_ERROR와_필드별_메시지() throws Exception {
        mockMvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").hasJsonPath())
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.name").value("이름은 필수입니다."));
    }

    @Test
    void 쿼리_파라미터_제약_실패도_VALIDATION_ERROR() throws Exception {
        mockMvc.perform(get("/test/param").param("page", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.page").value("page는 1 이상입니다."));
    }

    @Test
    void 파라미터_이름이_따로_있으면_그_이름으로_알려_준다() throws Exception {
        mockMvc.perform(get("/test/alias").param("page_size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.page_size").value("page_size는 1 이상입니다."));
    }

    @Test
    void 형식이_틀린_파라미터_빠진_파라미터_깨진_JSON은_REQUEST_INVALID_FORMAT() throws Exception {
        mockMvc.perform(get("/test/param").param("page", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"))
                .andExpect(jsonPath("$.error.details").hasJsonPath())
                .andExpect(jsonPath("$.error.details").isEmpty());
        mockMvc.perform(get("/test/param"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
        mockMvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON).content("{broken"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
    }

    @Test
    void 지원하지_않는_메서드는_405와_Allow_헤더() throws Exception {
        mockMvc.perform(post("/test/ok"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists(HttpHeaders.ALLOW))
                .andExpect(jsonPath("$.error.code").value("REQUEST_METHOD_NOT_ALLOWED"));
    }

    @Test
    void 지원하지_않는_Content_Type은_415() throws Exception {
        mockMvc.perform(post("/test/body").contentType(MediaType.TEXT_PLAIN).content("hello"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error.code").value("REQUEST_MEDIA_TYPE_NOT_SUPPORTED"));
    }

    @Test
    void 업무_예외는_코드와_상태를_그대로_내보내고_details는_null로_유지() throws Exception {
        mockMvc.perform(get("/test/business"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("IMMUTABLE_FIELD"))
                .andExpect(jsonPath("$.error.message").value("수정할 수 없는 항목입니다."))
                .andExpect(jsonPath("$.error.details").hasJsonPath())
                .andExpect(jsonPath("$.error.details").isEmpty());
    }

    @Test
    void 없는_경로와_예상하지_못한_예외도_공통_형식() throws Exception {
        mockMvc.perform(get("/test/nothing-here"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ENDPOINT_NOT_FOUND"));
        mockMvc.perform(get("/test/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_SERVER_ERROR"));
    }

    record ProbeRequest(@NotBlank(message = "이름은 필수입니다.") String name) {
    }

    @RestController
    static class ProbeController {

        @GetMapping("/test/ok")
        ApiResponse<PageResponse<String>> ok() {
            return ApiResponse.ok(PageResponse.from(new PageImpl<>(List.of("A"), PageRequest.of(0, 1), 3)));
        }

        @PostMapping("/test/body")
        ApiResponse<Void> body(@Valid @RequestBody ProbeRequest request) {
            return ApiResponse.ok();
        }

        @GetMapping("/test/param")
        ApiResponse<Integer> param(@RequestParam @Min(value = 1, message = "page는 1 이상입니다.") int page) {
            return ApiResponse.ok(page);
        }

        @GetMapping("/test/alias")
        ApiResponse<Integer> alias(
                @RequestParam(name = "page_size") @Min(value = 1, message = "page_size는 1 이상입니다.") int pageSize) {
            return ApiResponse.ok(pageSize);
        }

        @GetMapping("/test/business")
        ApiResponse<Void> business() {
            throw new BusinessException(CommonErrorCode.IMMUTABLE_FIELD);
        }

        @GetMapping("/test/boom")
        ApiResponse<Void> boom() {
            throw new IllegalStateException("boom");
        }
    }
}
