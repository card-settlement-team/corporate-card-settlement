package com.cardsettlement.common.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.common.external.ExternalCallException;
import com.cardsettlement.common.external.ExternalSystem;
import com.cardsettlement.common.trace.TraceIdFilter;
import com.jayway.jsonpath.JsonPath;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

@WebMvcTest(
        controllers = GlobalExceptionHandlerTest.SampleController.class,
        excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class},
        excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = "com\\.cardsettlement\\.auth\\..*"))
@Import({GlobalExceptionHandler.class, TraceIdFilter.class, GlobalExceptionHandlerTest.SampleController.class})
class GlobalExceptionHandlerTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    @DisplayName("업무 오류는 {code, message, traceId}로 내려가고 traceId는 응답 헤더 X-Trace-Id와 같다")
    void businessErrorHasTraceId() throws Exception {
        MvcResult result = mockMvc.perform(get("/test/conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REQUEST_IN_PROGRESS"))
                .andExpect(jsonPath("$.message").value(ErrorCode.REQUEST_IN_PROGRESS.getMessage()))
                .andExpect(jsonPath("$.fieldErrors").doesNotExist())
                .andExpect(header().string("X-Trace-Id", matchesPattern("[0-9a-f]{32}")))
                .andReturn();

        String traceId = JsonPath.read(result.getResponse().getContentAsString(), "$.traceId");
        assertThat(traceId).isEqualTo(result.getResponse().getHeader("X-Trace-Id"));
    }

    @Test
    @DisplayName("입력값 오류는 400 INVALID_REQUEST, fieldErrors.field는 요청 JSON 경로")
    void validationErrorHasJsonPathField() throws Exception {
        mockMvc.perform(post("/test/claims")
                        .header("Idempotency-Key", "c7d1e0a2-0000-4000-8000-000000000001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"purpose\":\"\"}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("items[0].purpose"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("Idempotency-Key 헤더가 없으면 400, fieldErrors.field는 헤더 이름")
    void missingIdempotencyKey() throws Exception {
        mockMvc.perform(post("/test/claims")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"purpose\":\"회식\"}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"));
    }

    @Test
    @DisplayName("외부 기관 호출 실패는 502 EXTERNAL_CALL_FAILED")
    void externalCallFailure() throws Exception {
        mockMvc.perform(get("/test/external"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("EXTERNAL_CALL_FAILED"));
    }

    @Test
    @DisplayName("예상하지 못한 오류는 500 INTERNAL_ERROR, 내부 메시지는 내려가지 않는다")
    void unexpectedError() throws Exception {
        mockMvc.perform(get("/test/unexpected"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value(ErrorCode.INTERNAL_ERROR.getMessage()));
    }

    @Test
    @DisplayName("지원하지 않는 메서드는 405 METHOD_NOT_ALLOWED, Allow 헤더에 지원 메서드")
    void methodNotAllowed() throws Exception {
        mockMvc.perform(delete("/test/conflict"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "GET"))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.message").value(ErrorCode.METHOD_NOT_ALLOWED.getMessage()))
                .andExpect(jsonPath("$.fieldErrors").doesNotExist())
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("DEC-37: BusinessException에 커스텀 문구를 넘기면 code는 유지하고 커스텀 문구로 내려간다")
    void customMessageOverridesDefaultErrorCodeMessage() throws Exception {
        mockMvc.perform(get("/test/custom-message"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CLAIM_HAS_CANCELED_TRANSACTION"))
                .andExpect(jsonPath("$.message").value("취소된 카드 내역이 담겨 있습니다. 취소된 내역을 빼고 다시 상신해 주세요."));
    }

    @RestController
    static class SampleController {

        @GetMapping("/test/conflict")
        void conflict() {
            throw new BusinessException(ErrorCode.REQUEST_IN_PROGRESS);
        }

        @PostMapping("/test/claims")
        void create(@RequestHeader("Idempotency-Key") String key, @Valid @RequestBody SampleRequest request) {
        }

        @GetMapping("/test/external")
        void external() {
            throw new ExternalCallException(ExternalSystem.BANK, null, null, new RuntimeException("timeout"));
        }

        @GetMapping("/test/unexpected")
        void unexpected() {
            throw new IllegalStateException("ORA-00942 같은 내부 메시지");
        }

        @GetMapping("/test/custom-message")
        void customMessage() {
            throw new BusinessException(ErrorCode.CLAIM_HAS_CANCELED_TRANSACTION,
                    "취소된 카드 내역이 담겨 있습니다. 취소된 내역을 빼고 다시 상신해 주세요.");
        }
    }

    record SampleRequest(@NotEmpty List<@Valid SampleItem> items) {
    }

    record SampleItem(@NotBlank String purpose) {
    }
}
