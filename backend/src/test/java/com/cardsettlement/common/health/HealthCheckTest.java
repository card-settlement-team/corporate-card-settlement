package com.cardsettlement.common.health;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.SQLTransientConnectionException;

import javax.sql.DataSource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.cardsettlement.support.OracleTestSupport;
import com.jayway.jsonpath.JsonPath;

/**
 * 배포 스크립트가 쓰는 /actuator/health가 DB 연결까지 확인하고, 상태 말고는 드러내지 않는지 검증 (Docker Oracle 필요).
 */
@AutoConfigureMockMvc
class HealthCheckTest extends OracleTestSupport {

    @Autowired
    MockMvc mockMvc;

    @MockitoSpyBean
    DataSource dataSource;

    @Test
    @DisplayName("토큰 없이 /actuator/health를 부르면 200과 status UP만 응답한다")
    void healthIsUpWithoutToken() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist());
    }

    @Test
    @DisplayName("DB 커넥션을 얻지 못하면 503과 status DOWN을 응답하고 오류 내용은 숨긴다")
    void healthIsDownWhenDatabaseUnavailable() throws Exception {
        // Hikari가 커넥션을 못 줄 때 던지는 예외. DB 중지, 네트워크 단절, 계정 잠금이 앱에는 이렇게 보임
        doThrow(new SQLTransientConnectionException("HikariPool-1 - Connection is not available"))
                .when(dataSource).getConnection();

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(content().string(not(containsString("HikariPool"))));
    }

    @Test
    @DisplayName("DB 장애 중에도 /api/transfers는 401이라, 기존 배포 확인 방식으로는 장애를 알 수 없다")
    void authErrorDoesNotRevealDatabaseFailure() throws Exception {
        doThrow(new SQLTransientConnectionException("HikariPool-1 - Connection is not available"))
                .when(dataSource).getConnection();

        // 토큰이 없으면 인증 필터가 DB를 보지 않고 401을 냄
        mockMvc.perform(get("/api/transfers"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("health 말고 다른 Actuator 엔드포인트는 토큰 없이 401, 로그인해도 404로 노출되지 않는다")
    void otherActuatorEndpointsAreNotExposed() throws Exception {
        mockMvc.perform(get("/actuator/env"))
                .andExpect(status().isUnauthorized());

        String token = loginAndGetToken("finance.lee", "password1234");
        mockMvc.perform(get("/actuator/env").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/actuator/beans").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    private String loginAndGetToken(String loginId, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"" + loginId + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }
}
