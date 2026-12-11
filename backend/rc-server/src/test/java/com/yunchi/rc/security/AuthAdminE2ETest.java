package com.yunchi.rc.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.auth.AdminBootstrapRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@MockBean(AdminBootstrapRunner.class)
@Testcontainers
@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class AuthAdminE2ETest {
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"));

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private BCryptPasswordEncoder passwords;

    @Test
    void loginIssuesTokenAuthorizesAdminApiAndLogoutRevokesIt() throws Exception {
        long employeeId = adminEmployee();
        String loginBody = json.writeValueAsString(Map.of(
                "username", "e2e-admin",
                "password", "admin-pass-123"));

        var login = mockMvc.perform(post("/api/admin/auth/login")
                        .header("X-Request-Id", "e2e-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = json.readTree(login.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        String accessToken = data.path("accessToken").asText();
        assertThat(accessToken).isNotBlank();
        assertThat(data.path("mustChangePassword").asBoolean()).isFalse();

        mockMvc.perform(get("/api/admin/employees")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list").isArray());

        mockMvc.perform(post("/api/admin/auth/logout")
                        .header("Authorization", "Bearer " + accessToken)
                        .header("X-Request-Id", "e2e-logout"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/admin/employees")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40100));

        assertThat(jdbc.queryForObject(
                "SELECT token_version FROM sys_employee WHERE id=?", Integer.class, employeeId))
                .isEqualTo(1);
    }

    private long adminEmployee() {
        jdbc.update("""
                INSERT INTO sys_employee (username, password_hash, real_name, data_scope,
                                          status, must_change_password)
                VALUES (?, ?, 'E2E 管理员', 'ALL', 'ENABLED', 0)
                """, "e2e-admin", passwords.encode("admin-pass-123"));
        long id = jdbc.queryForObject(
                "SELECT id FROM sys_employee WHERE username='e2e-admin'", Long.class);
        jdbc.update("""
                INSERT INTO sys_employee_role (employee_id, role_id)
                SELECT ?, id FROM sys_role WHERE role_code='ADMIN'
                """, id);
        return id;
    }
}
