package com.yunchi.rc.employee;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;

class EmployeeControllerTest {
    private final EmployeeService employees = mock(EmployeeService.class);
    private final EmployeeController controller = new EmployeeController(employees,
            mock(IdempotencyService.class), Clock.fixed(Instant.parse("2026-12-09T00:00:00Z"), ZoneOffset.UTC));
    private final MockMvc mvc = standaloneSetup(controller).build();

    @Test
    void listsUsingAllFiltersAndSerializesOnlyEmployeeViewFields() throws Exception {
        var employee = new EmployeeService.EmployeeView(7, "alice.staff", "张三", "138****8000",
                "STORE", 3L, null, List.of("STORE_STAFF"), "ENABLED", true,
                null, "2026-12-09 10:00:00", "2026-12-09 10:00:00", 0);
        when(employees.list(2, 10, "alice", "ENABLED", 3L, "STORE_STAFF"))
                .thenReturn(new EmployeeService.EmployeePage(List.of(employee), 21, 2, 10));

        mvc.perform(get("/api/admin/employees")
                        .param("page", "2")
                        .param("pageSize", "10")
                        .param("keyword", "alice")
                        .param("status", "ENABLED")
                        .param("storeId", "3")
                        .param("roleCode", "STORE_STAFF"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(21))
                .andExpect(jsonPath("$.data.list[0].phone").value("138****8000"))
                .andExpect(jsonPath("$.data.list[0].passwordHash").doesNotExist())
                .andExpect(content().string(not(containsString("passwordHash"))));

        verify(employees).list(2, 10, "alice", "ENABLED", 3L, "STORE_STAFF");
    }

    @Test
    void bindsEmployeeIdForDetailRoute() throws Exception {
        var employee = new EmployeeService.EmployeeView(7, "alice.staff", "张三", null,
                "STORE", 3L, null, List.of("STORE_STAFF"), "ENABLED", true,
                null, null, null, 0);
        when(employees.get(7)).thenReturn(employee);

        mvc.perform(get("/api/admin/employees/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(7))
                .andExpect(jsonPath("$.data.username").value("alice.staff"));
    }
}
