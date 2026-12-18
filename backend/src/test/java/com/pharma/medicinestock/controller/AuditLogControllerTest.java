package com.pharma.medicinestock.controller;

import com.pharma.medicinestock.config.AppConfig;
import com.pharma.medicinestock.config.SecurityConfig;
import com.pharma.medicinestock.dto.AuditLogResponse;
import com.pharma.medicinestock.repository.UserRepository;
import com.pharma.medicinestock.security.JwtService;
import com.pharma.medicinestock.security.TokenRevocationStore;
import com.pharma.medicinestock.service.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AuditLogController.class)
@Import({SecurityConfig.class, AppConfig.class})
class AuditLogControllerTest {

    @Autowired MockMvc mockMvc;
    @MockBean AuditLogService auditLogService;
    @MockBean JwtService jwtService;
    @MockBean TokenRevocationStore tokenRevocationStore;
    @MockBean UserRepository userRepository;

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("admin can fetch audit logs for a date range")
    void adminCanFetchAuditLogs() throws Exception {
        AuditLogResponse row = AuditLogResponse.builder()
                .id(1L).entityType("MEDICINE_STOCK_ADJUSTMENT").entityId(42L).action("UPDATE")
                .affectedUsername("vasu").medicineName("Shield FX Vial 10 ml")
                .performedByUsername("admin").performedAt("18 Dec 2026, 10:00 AM")
                .oldValue("quantity=3.0").newValue("quantity=4.0")
                .build();
        when(auditLogService.getAuditLogs(any(), any())).thenReturn(List.of(row));

        mockMvc.perform(get("/api/audit-logs").param("from", "2026-12-01").param("to", "2026-12-18"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].affectedUsername").value("vasu"))
                .andExpect(jsonPath("$[0].action").value("UPDATE"));
    }

    @Test
    @WithMockUser(roles = "USER")
    @DisplayName("non-admin is forbidden")
    void nonAdminForbidden() throws Exception {
        mockMvc.perform(get("/api/audit-logs").param("from", "2026-12-01").param("to", "2026-12-18"))
                .andExpect(status().isForbidden());
    }
}
