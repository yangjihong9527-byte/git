package com.yunchi.rc.employee;

import com.yunchi.rc.audit.AuditAction;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class RoleControllerTest {
    private final RoleService roles = mock(RoleService.class);
    private final IdempotencyService idempotency = mock(IdempotencyService.class);
    private final RoleController controller = new RoleController(roles, idempotency,
            Clock.fixed(Instant.parse("2026-12-11T00:00:00Z"), ZoneOffset.UTC));
    private final MockMvc mvc = standaloneSetup(controller).build();

    @Test
    void listsRolesWithBoundFilters() throws Exception {
        var role = role();
        when(roles.list(2, 10, "audit", "ENABLED"))
                .thenReturn(new RoleService.RolePage(List.of(role), 1, 2, 10));

        mvc.perform(get("/api/admin/roles")
                        .param("page", "2")
                        .param("pageSize", "10")
                        .param("keyword", "audit")
                        .param("status", "ENABLED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].roleCode").value("CUSTOM_AUDITOR"))
                .andExpect(jsonPath("$.data.list[0].permissionCodes[0]").value("ORDER_VIEW"))
                .andExpect(jsonPath("$.data.list[0].passwordHash").doesNotExist());

        verify(roles).list(2, 10, "audit", "ENABLED");
    }

    @Test
    void bindsRoleIdForDetailRoute() throws Exception {
        when(roles.get(6L)).thenReturn(role());

        mvc.perform(get("/api/admin/roles/6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(6))
                .andExpect(jsonPath("$.data.roleCode").value("CUSTOM_AUDITOR"));

        verify(roles).get(6L);
    }

    @Test
    void delegatesCreateToIdempotencyWithCanonicalPathAndBody() throws Exception {
        when(idempotency.execute(eq(AuditAction.ROLE_MANAGE_EXECUTE), isNull(), eq("POST"),
                eq("/api/admin/roles"), eq("req-create"), any(), any()))
                .thenReturn(ResponseEntity.ok("{\"code\":200}"));

        mvc.perform(post("/api/admin/roles")
                        .header("X-Request-Id", "req-create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"roleCode":"CUSTOM_A","roleName":"自定义","permissionCodes":["ORDER_VIEW"]}
                                """))
                .andExpect(status().isOk());

        var bodyCaptor = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(idempotency).execute(eq(AuditAction.ROLE_MANAGE_EXECUTE), isNull(), eq("POST"),
                eq("/api/admin/roles"), eq("req-create"), bodyCaptor.capture(), any());
        assertThat(bodyCaptor.getValue()).isInstanceOf(RoleController.CreateRoleRequest.class);
        var request = (RoleController.CreateRoleRequest) bodyCaptor.getValue();
        assertThat(request.roleCode()).isEqualTo("CUSTOM_A");
        assertThat(request.permissionCodes()).containsExactly("ORDER_VIEW");
    }

    @Test
    void delegatesUpdateAndDeleteWithIdPath() throws Exception {
        when(idempotency.execute(any(), eq(6L), eq("PUT"), eq("/api/admin/roles/6"),
                eq("req-update"), any(), any()))
                .thenReturn(ResponseEntity.ok("{\"code\":200}"));
        when(idempotency.execute(any(), eq(6L), eq("DELETE"), eq("/api/admin/roles/6"),
                eq("req-delete"), isNull(), any()))
                .thenReturn(ResponseEntity.ok("{\"code\":200}"));

        mvc.perform(put("/api/admin/roles/6")
                        .header("X-Request-Id", "req-update")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"roleName":"自定义","permissionCodes":["ORDER_VIEW"],"version":0}
                                """))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/admin/roles/6")
                        .header("X-Request-Id", "req-delete"))
                .andExpect(status().isOk());

        verify(idempotency).execute(any(), eq(6L), eq("PUT"), eq("/api/admin/roles/6"),
                eq("req-update"), any(), any());
        verify(idempotency).execute(any(), eq(6L), eq("DELETE"), eq("/api/admin/roles/6"),
                eq("req-delete"), isNull(), any());
    }

    private static RoleService.RoleView role() {
        return new RoleService.RoleView(6, "CUSTOM_AUDITOR", "自定义审核员", "只读",
                false, List.of("ORDER_VIEW"), "ENABLED",
                "2026-12-11 10:00:00", "2026-12-11 10:00:00", 0);
    }
}
