package com.pharma.medicinestock.controller;

import com.pharma.medicinestock.config.AppConfig;
import com.pharma.medicinestock.config.SecurityConfig;
import com.pharma.medicinestock.dto.StockAlertResponse;
import com.pharma.medicinestock.repository.UserRepository;
import com.pharma.medicinestock.security.JwtService;
import com.pharma.medicinestock.security.TokenRevocationStore;
import com.pharma.medicinestock.service.StockAlertService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(StockAlertController.class)
@Import({SecurityConfig.class, AppConfig.class})
class StockAlertControllerTest {

    @Autowired MockMvc mockMvc;
    @MockBean StockAlertService stockAlertService;
    @MockBean JwtService jwtService;
    @MockBean TokenRevocationStore tokenRevocationStore;
    @MockBean UserRepository userRepository;

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("admin gets the current low-stock alerts")
    void adminGetsAlerts() throws Exception {
        when(stockAlertService.getLowStockAlerts()).thenReturn(List.of(StockAlertResponse.builder()
                .groupLabel("Vasu + Riona").medicineId(10L).medicineName("Shield FX").medicineType("TABLET")
                .specification(50.0).combinedQuantity(new BigDecimal("2")).threshold(new BigDecimal("3"))
                .members(List.of()).build()));

        mockMvc.perform(get("/api/stock-alerts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].groupLabel").value("Vasu + Riona"))
                .andExpect(jsonPath("$[0].combinedQuantity").value(2));
    }

    @Test
    @WithMockUser(roles = "USER")
    @DisplayName("non-admin is forbidden")
    void nonAdminForbidden() throws Exception {
        mockMvc.perform(get("/api/stock-alerts")).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("unauthenticated is 401")
    void unauthenticated() throws Exception {
        mockMvc.perform(get("/api/stock-alerts")).andExpect(status().isUnauthorized());
    }
}
