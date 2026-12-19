package com.pharma.medicinestock.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pharma.medicinestock.dto.BulkApprovalResult;
import com.pharma.medicinestock.dto.PagedResponse;
import com.pharma.medicinestock.dto.ScreenshotDto;
import com.pharma.medicinestock.dto.TransactionResponse;
import com.pharma.medicinestock.config.AppConfig;
import com.pharma.medicinestock.config.SecurityConfig;
import com.pharma.medicinestock.exception.InvalidScreenshotException;
import com.pharma.medicinestock.repository.UserRepository;
import com.pharma.medicinestock.security.JwtService;
import com.pharma.medicinestock.security.TokenRevocationStore;
import com.pharma.medicinestock.service.ScreenshotProcessor;
import com.pharma.medicinestock.service.TransactionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(TransactionController.class)
@Import({SecurityConfig.class, AppConfig.class})
class TransactionControllerTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @MockBean TransactionService transactionService;
    @MockBean ScreenshotProcessor screenshotProcessor;
    @MockBean JwtService jwtService;
    @MockBean TokenRevocationStore tokenRevocationStore;
    @MockBean UserRepository userRepository;

    private TransactionResponse sampleResponse;

    @BeforeEach
    void setUp() {
        sampleResponse = new TransactionResponse();
        sampleResponse.setId(1L);
        sampleResponse.setStatus("PENDING");
        sampleResponse.setQuantity(BigDecimal.TEN);
        sampleResponse.setMedicineName("FIP Shield Vial");
        sampleResponse.setMedicineType("VIAL");
        sampleResponse.setSpecification(10.0);
        sampleResponse.setPharmaName("FIP Shield");
        sampleResponse.setNotes("Dispatched to clinic B for FIP treatment");
        sampleResponse.setSubmittedByUsername("john.doe");
        sampleResponse.setSubmittedAt(LocalDateTime.now());
    }

    // ── POST /api/transactions (multipart) ─────────────────────────────

    @Nested
    @DisplayName("POST /api/transactions — multipart form data")
    class MultipartSubmit {

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("submit without screenshots returns 400 — screenshot is mandatory")
        void submit_noScreenshot_400() throws Exception {
            when(screenshotProcessor.encodeAll(any())).thenReturn(List.of());

            mockMvc.perform(multipart("/api/transactions")
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "Dispatched to clinic B for FIP treatment")
                    .with(csrf()))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("submit with one PNG screenshot encodes it to Base64 and sets MIME type")
        void submit_withOnePngScreenshot_encodedAndStored() throws Exception {
            byte[] pngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};
            MockMultipartFile screenshot = new MockMultipartFile(
                    "screenshots", "payment.png", "image/png", pngBytes);

            String expectedB64 = Base64.getEncoder().encodeToString(pngBytes);

            when(screenshotProcessor.encodeAll(any()))
                    .thenReturn(List.<String[]>of(new String[]{expectedB64, "image/png"}));

            sampleResponse.setScreenshots(List.of(new ScreenshotDto(expectedB64, "image/png")));
            when(transactionService.submit(any(), eq("john.doe"))).thenReturn(sampleResponse);

            mockMvc.perform(multipart("/api/transactions")
                    .file(screenshot)
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "Dispatched to clinic B for FIP treatment")
                    .with(csrf()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.screenshots[0].data").value(expectedB64))
                    .andExpect(jsonPath("$.screenshots[0].mimeType").value("image/png"));
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("submit with two screenshots stores both in order")
        void submit_withTwoScreenshots_bothStored() throws Exception {
            byte[] png1 = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};
            byte[] png2 = "jpeg-data".getBytes();
            MockMultipartFile ss1 = new MockMultipartFile("screenshots", "p1.png", "image/png", png1);
            MockMultipartFile ss2 = new MockMultipartFile("screenshots", "p2.jpg", "image/jpeg", png2);

            String b64a = Base64.getEncoder().encodeToString(png1);
            String b64b = Base64.getEncoder().encodeToString(png2);

            when(screenshotProcessor.encodeAll(any()))
                    .thenReturn(List.of(new String[]{b64a, "image/png"}, new String[]{b64b, "image/jpeg"}));

            sampleResponse.setScreenshots(List.of(
                    new ScreenshotDto(b64a, "image/png"),
                    new ScreenshotDto(b64b, "image/jpeg")));
            when(transactionService.submit(any(), eq("john.doe"))).thenReturn(sampleResponse);

            mockMvc.perform(multipart("/api/transactions")
                    .file(ss1).file(ss2)
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "Dispatched to clinic B for FIP treatment")
                    .with(csrf()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.screenshots", hasSize(2)))
                    .andExpect(jsonPath("$.screenshots[0].mimeType").value("image/png"))
                    .andExpect(jsonPath("$.screenshots[1].mimeType").value("image/jpeg"));
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("submit with JPEG screenshot is accepted")
        void submit_withJpegScreenshot_200() throws Exception {
            MockMultipartFile screenshot = new MockMultipartFile(
                    "screenshots", "payment.jpg", "image/jpeg", "jpeg-data".getBytes());

            when(screenshotProcessor.encodeAll(any()))
                    .thenReturn(List.<String[]>of(new String[]{"anY=", "image/jpeg"}));

            sampleResponse.setScreenshots(List.of(new ScreenshotDto("anY=", "image/jpeg")));
            when(transactionService.submit(any(), eq("john.doe"))).thenReturn(sampleResponse);

            mockMvc.perform(multipart("/api/transactions")
                    .file(screenshot)
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "Payment confirmed for clinic B dispatch")
                    .with(csrf()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.screenshots[0].mimeType").value("image/jpeg"));
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("submit with non-image file returns 400")
        void submit_nonImageFile_400() throws Exception {
            MockMultipartFile badFile = new MockMultipartFile(
                    "screenshots", "payment.pdf", "application/pdf", "pdf-content".getBytes());

            when(screenshotProcessor.encodeAll(any()))
                    .thenThrow(new InvalidScreenshotException("Must be an image file"));

            mockMvc.perform(multipart("/api/transactions")
                    .file(badFile)
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "Clinic B dispatch confirmed payment")
                    .with(csrf()))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("submit with missing notes returns 400")
        void submit_missingNotes_400() throws Exception {
            mockMvc.perform(multipart("/api/transactions")
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .with(csrf()))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("submit with notes too short returns 400")
        void submit_notesTooShort_400() throws Exception {
            MockMultipartFile screenshot = new MockMultipartFile(
                    "screenshots", "pay.png", "image/png", new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47});

            when(screenshotProcessor.encodeAll(any()))
                    .thenReturn(List.<String[]>of(new String[]{"anY=", "image/png"}));
            when(transactionService.submit(any(), anyString()))
                    .thenThrow(new IllegalArgumentException("Note must be between 5 and 500 characters"));

            mockMvc.perform(multipart("/api/transactions")
                    .file(screenshot)
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "Hi") // < 5 chars
                    .with(csrf()))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("ADMIN role cannot access user submit endpoint")
        void submit_adminRole_403() throws Exception {
            mockMvc.perform(multipart("/api/transactions")
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "Admin trying to submit a transaction")
                    .with(csrf()))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("unauthenticated request returns 401")
        void submit_noAuth_401() throws Exception {
            mockMvc.perform(multipart("/api/transactions")
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "Unauthorized dispatch attempt test")
                    .with(csrf()))
                    .andExpect(status().isUnauthorized());
        }
    }

    // ── POST /api/transactions/admin (multipart) — Admin "Add User Dispatches" ──

    @Nested
    @DisplayName("POST /api/transactions/admin — admin submits on behalf of a selected user")
    class AdminSubmitForUser {

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("submits for the given userId and returns 201")
        void submitForUser_valid_201() throws Exception {
            MockMultipartFile screenshot = new MockMultipartFile(
                    "screenshots", "pay.png", "image/png", new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47});
            when(screenshotProcessor.encodeAll(any()))
                    .thenReturn(List.<String[]>of(new String[]{"anY=", "image/png"}));
            when(transactionService.submitForUser(any(), eq(2L), eq("admin"))).thenReturn(sampleResponse);

            mockMvc.perform(multipart("/api/transactions/admin")
                    .file(screenshot)
                    .param("userId", "2")
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "Dispatched to clinic B for FIP treatment")
                    .with(csrf()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.submittedByUsername").value("john.doe"));
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("missing userId returns 400")
        void submitForUser_missingUserId_400() throws Exception {
            MockMultipartFile screenshot = new MockMultipartFile(
                    "screenshots", "pay.png", "image/png", new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47});
            when(screenshotProcessor.encodeAll(any()))
                    .thenReturn(List.<String[]>of(new String[]{"anY=", "image/png"}));

            mockMvc.perform(multipart("/api/transactions/admin")
                    .file(screenshot)
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "Dispatched to clinic B for FIP treatment")
                    .with(csrf()))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("targeting an admin user returns 400")
        void submitForUser_targetIsAdmin_400() throws Exception {
            MockMultipartFile screenshot = new MockMultipartFile(
                    "screenshots", "pay.png", "image/png", new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47});
            when(screenshotProcessor.encodeAll(any()))
                    .thenReturn(List.<String[]>of(new String[]{"anY=", "image/png"}));
            when(transactionService.submitForUser(any(), eq(1L), eq("admin")))
                    .thenThrow(new IllegalArgumentException("Admin user cannot hold medicine stock"));

            mockMvc.perform(multipart("/api/transactions/admin")
                    .file(screenshot)
                    .param("userId", "1")
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "Dispatched to clinic B for FIP treatment")
                    .with(csrf()))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("USER role cannot access the admin submit endpoint")
        void submitForUser_userRole_403() throws Exception {
            mockMvc.perform(multipart("/api/transactions/admin")
                    .param("userId", "2")
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "A regular user trying to use the admin endpoint")
                    .with(csrf()))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("unauthenticated request returns 401")
        void submitForUser_noAuth_401() throws Exception {
            mockMvc.perform(multipart("/api/transactions/admin")
                    .param("userId", "2")
                    .param("medicineId", "1")
                    .param("quantity", "10")
                    .param("notes", "Unauthorized admin-submit attempt")
                    .with(csrf()))
                    .andExpect(status().isUnauthorized());
        }
    }

    // ── GET /api/transactions (admin) ──────────────────────────────────

    @Nested
    @DisplayName("GET /api/transactions — admin paginated list with screenshots")
    class AdminGetAll {

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("returns paginated content including screenshots array")
        void getAll_includesScreenshots() throws Exception {
            String b64 = Base64.getEncoder().encodeToString("img-bytes".getBytes());
            sampleResponse.setScreenshots(List.of(new ScreenshotDto(b64, "image/png")));

            Page<TransactionResponse> page = new PageImpl<>(List.of(sampleResponse));
            when(transactionService.getAllPaged(anyString(), anyInt(), anyInt())).thenReturn(page);

            mockMvc.perform(get("/api/transactions"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].screenshots[0].data").value(b64))
                    .andExpect(jsonPath("$.content[0].screenshots[0].mimeType").value("image/png"));
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("returns empty content when none uploaded")
        void getAll_noScreenshot_emptyContent() throws Exception {
            sampleResponse.setScreenshots(List.of());

            Page<TransactionResponse> page = new PageImpl<>(List.of(sampleResponse));
            when(transactionService.getAllPaged(anyString(), anyInt(), anyInt())).thenReturn(page);

            mockMvc.perform(get("/api/transactions"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].screenshots").isEmpty());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("accepts page and size query params")
        void getAll_pageParams_passedToService() throws Exception {
            Page<TransactionResponse> page = new PageImpl<>(List.of());
            when(transactionService.getAllPaged(anyString(), anyInt(), anyInt())).thenReturn(page);

            mockMvc.perform(get("/api/transactions").param("page", "1").param("size", "10"))
                    .andExpect(status().isOk());

            verify(transactionService).getAllPaged(anyString(), eq(1), eq(10));
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("accepts status filter query param")
        void getAll_statusFilter_passedToService() throws Exception {
            Page<TransactionResponse> page = new PageImpl<>(List.of());
            when(transactionService.getAllPaged(anyString(), anyInt(), anyInt())).thenReturn(page);

            mockMvc.perform(get("/api/transactions").param("status", "PENDING"))
                    .andExpect(status().isOk());

            verify(transactionService).getAllPaged(eq("PENDING"), anyInt(), anyInt());
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("USER role cannot access admin getAll endpoint")
        void getAll_userRole_403() throws Exception {
            mockMvc.perform(get("/api/transactions"))
                    .andExpect(status().isForbidden());
        }
    }

    // ── GET /api/transactions/my (user) ───────────────────────────────

    @Nested
    @DisplayName("GET /api/transactions/my — user paginated history with screenshots")
    class UserGetMy {

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("returns user's paginated transactions including screenshots array")
        void getMy_includesScreenshots() throws Exception {
            String b64 = Base64.getEncoder().encodeToString("my-img".getBytes());
            sampleResponse.setScreenshots(List.of(new ScreenshotDto(b64, "image/jpeg")));

            Page<TransactionResponse> page = new PageImpl<>(List.of(sampleResponse));
            when(transactionService.getByUserPaged(eq("john.doe"), anyInt(), anyInt(), anyString(), any(), any()))
                    .thenReturn(page);

            mockMvc.perform(get("/api/transactions/my"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].screenshots[0].data").value(b64))
                    .andExpect(jsonPath("$.content[0].screenshots[0].mimeType").value("image/jpeg"));
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("accepts page and size query params")
        void getMy_pageParams_passedToService() throws Exception {
            Page<TransactionResponse> page = new PageImpl<>(List.of());
            when(transactionService.getByUserPaged(anyString(), anyInt(), anyInt(), anyString(), any(), any()))
                    .thenReturn(page);

            mockMvc.perform(get("/api/transactions/my").param("page", "2").param("size", "5"))
                    .andExpect(status().isOk());

            verify(transactionService).getByUserPaged(anyString(), eq(2), eq(5), anyString(), any(), any());
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("response includes medicineStockType so the user can tell regular vs admin stock dispatches apart")
        void getMy_includesMedicineStockType() throws Exception {
            sampleResponse.setMedicineStockType("ADMIN_MEDICINE_STOCK");
            Page<TransactionResponse> page = new PageImpl<>(List.of(sampleResponse));
            when(transactionService.getByUserPaged(eq("john.doe"), anyInt(), anyInt(), anyString(), any(), any()))
                    .thenReturn(page);

            mockMvc.perform(get("/api/transactions/my"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].medicineStockType").value("ADMIN_MEDICINE_STOCK"));
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("passes status, medicineId and notes query params through to the service")
        void getMy_filterParams_passedToService() throws Exception {
            Page<TransactionResponse> page = new PageImpl<>(List.of());
            when(transactionService.getByUserPaged(eq("john.doe"), anyInt(), anyInt(), anyString(), any(), any()))
                    .thenReturn(page);

            mockMvc.perform(get("/api/transactions/my")
                            .param("status", "PENDING")
                            .param("medicineId", "7")
                            .param("notes", "clinic"))
                    .andExpect(status().isOk());

            verify(transactionService).getByUserPaged("john.doe", 0, 20, "PENDING", List.of(7L), "clinic");
        }
    }

    // ── POST /api/transactions/{id}/approve ────────────────────────────

    @Nested
    @DisplayName("POST /api/transactions/{id}/approve — approval preserves screenshots")
    class Approve {

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("approve response includes screenshots from original submission")
        void approve_responseContainsScreenshots() throws Exception {
            String b64 = Base64.getEncoder().encodeToString("screenshot".getBytes());
            sampleResponse.setStatus("APPROVED");
            sampleResponse.setScreenshots(List.of(new ScreenshotDto(b64, "image/png")));

            when(transactionService.approve(eq(1L), any(), eq("admin"))).thenReturn(sampleResponse);

            mockMvc.perform(post("/api/transactions/1/approve")
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"approved\": true}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("APPROVED"))
                    .andExpect(jsonPath("$.screenshots[0].data").value(b64))
                    .andExpect(jsonPath("$.screenshots[0].mimeType").value("image/png"));
        }
    }

    // ── POST /api/transactions/approve-bulk ────────────────────────────

    @Nested
    @DisplayName("POST /api/transactions/approve-bulk")
    class ApproveBulk {

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("approved:true returns 200 with a per-item result list, including a partial failure")
        void approveBulk_mixedResults_returns200WithPerItemOutcomes() throws Exception {
            when(transactionService.approveBulk(any(), eq("admin"))).thenReturn(List.of(
                    BulkApprovalResult.success(1L),
                    BulkApprovalResult.failure(2L, "Cannot approve transaction with status APPROVED")));

            mockMvc.perform(post("/api/transactions/approve-bulk")
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"approved\":true,\"items\":[{\"id\":1},{\"id\":2,\"newPrice\":5000}]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].id").value(1))
                    .andExpect(jsonPath("$[0].success").value(true))
                    .andExpect(jsonPath("$[1].id").value(2))
                    .andExpect(jsonPath("$[1].success").value(false))
                    .andExpect(jsonPath("$[1].error").value("Cannot approve transaction with status APPROVED"));
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("approved:false (bulk reject) is passed through to the service")
        void approveBulk_approvedFalse_passedThroughAsReject() throws Exception {
            when(transactionService.approveBulk(
                    argThat(r -> r.getApproved() == Boolean.FALSE), eq("admin")))
                    .thenReturn(List.of(BulkApprovalResult.success(1L)));

            mockMvc.perform(post("/api/transactions/approve-bulk")
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"approved\":false,\"items\":[{\"id\":1}]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].success").value(true));
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("a missing approved field is rejected with 400")
        void approveBulk_missingApproved_400() throws Exception {
            mockMvc.perform(post("/api/transactions/approve-bulk")
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"items\":[{\"id\":1}]}"))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("an empty items list is rejected with 400")
        void approveBulk_emptyItems_400() throws Exception {
            mockMvc.perform(post("/api/transactions/approve-bulk")
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"approved\":true,\"items\":[]}"))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("USER role cannot call the bulk approve endpoint")
        void approveBulk_nonAdmin_403() throws Exception {
            mockMvc.perform(post("/api/transactions/approve-bulk")
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"approved\":true,\"items\":[{\"id\":1}]}"))
                    .andExpect(status().isForbidden());
        }
    }

    // ── GET /api/transactions/history ─────────────────────────────────

    @Nested
    @DisplayName("GET /api/transactions/history — admin date-range search")
    class History {

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("returns transactions for given date range and ALL status")
        void history_allStatus_200() throws Exception {
            sampleResponse.setStatus("APPROVED");
            Page<TransactionResponse> page = new PageImpl<>(List.of(sampleResponse));
            when(transactionService.getHistory(any(), any(), eq(List.of("ALL")), anyInt(), anyInt(), any(), any(), any(), any(), any()))
                    .thenReturn(page);

            mockMvc.perform(get("/api/transactions/history")
                    .param("from", "2026-05-01")
                    .param("to", "2026-05-04")
                    .param("status", "ALL"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].status").value("APPROVED"));
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("returns only APPROVED transactions when status=APPROVED")
        void history_approvedStatus_200() throws Exception {
            sampleResponse.setStatus("APPROVED");
            Page<TransactionResponse> page = new PageImpl<>(List.of(sampleResponse));
            when(transactionService.getHistory(any(), any(), eq(List.of("APPROVED")), anyInt(), anyInt(), any(), any(), any(), any(), any()))
                    .thenReturn(page);

            mockMvc.perform(get("/api/transactions/history")
                    .param("from", "2026-05-01")
                    .param("to", "2026-05-04")
                    .param("status", "APPROVED"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].status").value("APPROVED"));
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("missing from/to returns 400")
        void history_missingParams_400() throws Exception {
            mockMvc.perform(get("/api/transactions/history")
                    .param("status", "ALL"))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("USER role cannot access history endpoint")
        void history_userRole_403() throws Exception {
            mockMvc.perform(get("/api/transactions/history")
                    .param("from", "2026-05-01")
                    .param("to", "2026-05-04"))
                    .andExpect(status().isForbidden());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("response includes medicineStockType so the admin can tell regular vs admin stock dispatches apart")
        void history_includesMedicineStockType() throws Exception {
            sampleResponse.setMedicineStockType("REGULAR_MEDICINE_STOCK");
            Page<TransactionResponse> page = new PageImpl<>(List.of(sampleResponse));
            when(transactionService.getHistory(any(), any(), eq(List.of("ALL")), anyInt(), anyInt(), any(), any(), any(), any(), any()))
                    .thenReturn(page);

            mockMvc.perform(get("/api/transactions/history")
                    .param("from", "2026-05-01")
                    .param("to", "2026-05-04")
                    .param("status", "ALL"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].medicineStockType").value("REGULAR_MEDICINE_STOCK"));
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("accepts page and size query params")
        void history_pageParams_passedToService() throws Exception {
            Page<TransactionResponse> page = new PageImpl<>(List.of());
            when(transactionService.getHistory(any(), any(), any(), anyInt(), anyInt(), any(), any(), any(), any(), any()))
                    .thenReturn(page);

            mockMvc.perform(get("/api/transactions/history")
                    .param("from", "2026-05-01")
                    .param("to", "2026-05-04")
                    .param("page", "1")
                    .param("size", "10"))
                    .andExpect(status().isOk());

            verify(transactionService).getHistory(any(), any(), any(), eq(1), eq(10), any(), any(), any(), any(), any());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("passes username, medicineId, notes, medicineStockType and paymentStatus query params through to the service")
        void history_optionalFilters_passedToService() throws Exception {
            Page<TransactionResponse> page = new PageImpl<>(List.of());
            when(transactionService.getHistory(any(), any(), any(), anyInt(), anyInt(), any(), any(), any(), any(), any()))
                    .thenReturn(page);

            mockMvc.perform(get("/api/transactions/history")
                    .param("from", "2026-05-01")
                    .param("to", "2026-05-04")
                    .param("username", "john.doe")
                    .param("medicineId", "7")
                    .param("notes", "clinic")
                    .param("medicineStockType", "ADMIN_MEDICINE_STOCK")
                    .param("paymentStatus", "UNPAID"))
                    .andExpect(status().isOk());

            verify(transactionService).getHistory(
                    any(), any(), any(), anyInt(), anyInt(), eq(List.of("john.doe")), eq(List.of(7L)), eq("clinic"), eq(List.of("ADMIN_MEDICINE_STOCK")), eq(List.of("UNPAID")));
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("omitting username, medicineId, notes and medicineStockType passes nulls through to the service")
        void history_optionalFiltersOmitted_passesNulls() throws Exception {
            Page<TransactionResponse> page = new PageImpl<>(List.of());
            when(transactionService.getHistory(any(), any(), any(), anyInt(), anyInt(), any(), any(), any(), any(), any()))
                    .thenReturn(page);

            mockMvc.perform(get("/api/transactions/history")
                    .param("from", "2026-05-01")
                    .param("to", "2026-05-04"))
                    .andExpect(status().isOk());

            verify(transactionService).getHistory(
                    any(), any(), any(), anyInt(), anyInt(), isNull(), isNull(), isNull(), isNull(), isNull());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("includes totalQuantity from the service in the response")
        void history_includesTotalQuantity() throws Exception {
            Page<TransactionResponse> page = new PageImpl<>(List.of(sampleResponse));
            when(transactionService.getHistory(any(), any(), any(), anyInt(), anyInt(), any(), any(), any(), any(), any()))
                    .thenReturn(page);
            when(transactionService.getHistoryTotalQuantity(any(), any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(new BigDecimal("37.5"));

            mockMvc.perform(get("/api/transactions/history")
                    .param("from", "2026-05-01")
                    .param("to", "2026-05-04"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalQuantity").value(37.5));
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("passes the same status/username/medicineId/notes/medicineStockType/paymentStatus filters to getHistoryTotalQuantity as to getHistory")
        void history_totalQuantity_sameFiltersAsGetHistory() throws Exception {
            Page<TransactionResponse> page = new PageImpl<>(List.of());
            when(transactionService.getHistory(any(), any(), any(), anyInt(), anyInt(), any(), any(), any(), any(), any()))
                    .thenReturn(page);
            when(transactionService.getHistoryTotalQuantity(any(), any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(BigDecimal.ZERO);

            mockMvc.perform(get("/api/transactions/history")
                    .param("from", "2026-05-01")
                    .param("to", "2026-05-04")
                    .param("status", "APPROVED")
                    .param("username", "john.doe")
                    .param("medicineId", "7")
                    .param("notes", "clinic")
                    .param("medicineStockType", "ADMIN_MEDICINE_STOCK")
                    .param("paymentStatus", "PARTIAL_PAYMENT"))
                    .andExpect(status().isOk());

            verify(transactionService).getHistoryTotalQuantity(
                    any(), any(), eq(List.of("APPROVED")), eq(List.of("john.doe")), eq(List.of(7L)), eq("clinic"), eq(List.of("ADMIN_MEDICINE_STOCK")), eq(List.of("PARTIAL_PAYMENT")));
        }
    }

    // ── DELETE /api/transactions/{id} ─────────────────────────────────

    @Nested
    @DisplayName("DELETE /api/transactions/{id} — admin delete")
    class Delete {

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("admin deletes a transaction — returns 204")
        void delete_admin_204() throws Exception {
            doNothing().when(transactionService).deleteTransaction(1L, "admin");

            mockMvc.perform(delete("/api/transactions/1").with(csrf()))
                    .andExpect(status().isNoContent());

            verify(transactionService).deleteTransaction(1L, "admin");
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("USER role cannot delete — returns 403")
        void delete_userRole_403() throws Exception {
            mockMvc.perform(delete("/api/transactions/1").with(csrf()))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("unauthenticated delete returns 401")
        void delete_noAuth_401() throws Exception {
            mockMvc.perform(delete("/api/transactions/1").with(csrf()))
                    .andExpect(status().isUnauthorized());
        }
    }

    // ── DELETE /api/transactions/my/{id} ───────────────────────────────

    @Nested
    @DisplayName("DELETE /api/transactions/my/{id} — user deletes own PENDING dispatch")
    class DeleteMine {

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("owner deletes their own pending transaction — returns 204")
        void deleteMine_owner_204() throws Exception {
            doNothing().when(transactionService).deleteOwnPending(1L, "john.doe");

            mockMvc.perform(delete("/api/transactions/my/1").with(csrf()))
                    .andExpect(status().isNoContent());

            verify(transactionService).deleteOwnPending(1L, "john.doe");
        }

        @Test
        @WithMockUser(username = "jane.doe", roles = "USER")
        @DisplayName("service rejects deleting another user's transaction — returns 403")
        void deleteMine_notOwner_403() throws Exception {
            doThrow(new org.springframework.security.access.AccessDeniedException("not yours"))
                    .when(transactionService).deleteOwnPending(1L, "jane.doe");

            mockMvc.perform(delete("/api/transactions/my/1").with(csrf()))
                    .andExpect(status().isForbidden());
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("service rejects deleting a non-PENDING transaction — returns 409")
        void deleteMine_notPending_409() throws Exception {
            doThrow(new com.pharma.medicinestock.exception.InvalidStateTransitionException("APPROVED", "delete"))
                    .when(transactionService).deleteOwnPending(1L, "john.doe");

            mockMvc.perform(delete("/api/transactions/my/1").with(csrf()))
                    .andExpect(status().isConflict());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("ADMIN role cannot access self-delete endpoint — returns 403")
        void deleteMine_adminRole_403() throws Exception {
            mockMvc.perform(delete("/api/transactions/my/1").with(csrf()))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("unauthenticated request returns 401")
        void deleteMine_noAuth_401() throws Exception {
            mockMvc.perform(delete("/api/transactions/my/1").with(csrf()))
                    .andExpect(status().isUnauthorized());
        }
    }

    // ── PATCH /api/transactions/{id} ──────────────────────────────────

    @Nested
    @DisplayName("PATCH /api/transactions/{id} — admin edit dispatch record")
    class UpdateTransaction {

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("admin updates notes only — returns 200 with updated response")
        void updateTransaction_notesOnly_200() throws Exception {
            sampleResponse.setNotes("Updated dispatch note for this record");
            when(transactionService.updateTransaction(eq(1L), eq("Updated dispatch note for this record"),
                    isNull(), isNull(), isNull(), isNull(), anyList(), any(), any(), any(), any())).thenReturn(sampleResponse);

            mockMvc.perform(multipart(org.springframework.http.HttpMethod.PATCH, "/api/transactions/1")
                    .param("notes", "Updated dispatch note for this record")
                    .with(csrf()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.notes").value("Updated dispatch note for this record"));
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("admin updates quantity and stock type — passes both through to the service")
        void updateTransaction_quantityAndStockType_200() throws Exception {
            when(transactionService.updateTransaction(eq(1L), eq("Correcting quantity and stock type"),
                    eq(BigDecimal.valueOf(8)), eq("ADMIN_MEDICINE_STOCK"), isNull(), isNull(), anyList(), any(), any(), any(), any())).thenReturn(sampleResponse);

            mockMvc.perform(multipart(org.springframework.http.HttpMethod.PATCH, "/api/transactions/1")
                    .param("notes", "Correcting quantity and stock type")
                    .param("quantity", "8")
                    .param("medicineStockType", "ADMIN_MEDICINE_STOCK")
                    .with(csrf()))
                    .andExpect(status().isOk());

            verify(transactionService).updateTransaction(eq(1L), eq("Correcting quantity and stock type"),
                    eq(BigDecimal.valueOf(8)), eq("ADMIN_MEDICINE_STOCK"), isNull(), isNull(), anyList(), any(), any(), any(), any());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("admin updates user and medicine — passes both through to the service")
        void updateTransaction_userAndMedicine_200() throws Exception {
            when(transactionService.updateTransaction(eq(1L), eq("Correcting the submitter and medicine"),
                    isNull(), isNull(), isNull(), isNull(), anyList(), any(), eq(7L), eq(3L), any())).thenReturn(sampleResponse);

            mockMvc.perform(multipart(org.springframework.http.HttpMethod.PATCH, "/api/transactions/1")
                    .param("notes", "Correcting the submitter and medicine")
                    .param("userId", "7")
                    .param("medicineId", "3")
                    .with(csrf()))
                    .andExpect(status().isOk());

            verify(transactionService).updateTransaction(eq(1L), eq("Correcting the submitter and medicine"),
                    isNull(), isNull(), isNull(), isNull(), anyList(), any(), eq(7L), eq(3L), any());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("omitting userId and medicineId passes nulls through to the service")
        void updateTransaction_userAndMedicineOmitted_passesNulls() throws Exception {
            when(transactionService.updateTransaction(eq(1L), eq("Notes-only edit"),
                    isNull(), isNull(), isNull(), isNull(), anyList(), any(), isNull(), isNull(), any())).thenReturn(sampleResponse);

            mockMvc.perform(multipart(org.springframework.http.HttpMethod.PATCH, "/api/transactions/1")
                    .param("notes", "Notes-only edit")
                    .with(csrf()))
                    .andExpect(status().isOk());

            verify(transactionService).updateTransaction(eq(1L), eq("Notes-only edit"),
                    isNull(), isNull(), isNull(), isNull(), anyList(), any(), isNull(), isNull(), any());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("re-pointing to an admin user returns 400 from service validation")
        void updateTransaction_userIdIsAdmin_400() throws Exception {
            when(transactionService.updateTransaction(eq(1L), eq("Trying to re-point at an admin account"),
                    isNull(), isNull(), isNull(), isNull(), anyList(), any(), eq(2L), any(), any()))
                    .thenThrow(new IllegalArgumentException("Admin user cannot hold medicine stock"));

            mockMvc.perform(multipart(org.springframework.http.HttpMethod.PATCH, "/api/transactions/1")
                    .param("notes", "Trying to re-point at an admin account")
                    .param("userId", "2")
                    .with(csrf()))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("admin updates price per unit — passes it through to the service")
        void updateTransaction_pricePerUnit_200() throws Exception {
            when(transactionService.updateTransaction(eq(1L), eq("Correcting the recorded price"),
                    isNull(), isNull(), eq(4500), isNull(), anyList(), any(), any(), any(), any())).thenReturn(sampleResponse);

            mockMvc.perform(multipart(org.springframework.http.HttpMethod.PATCH, "/api/transactions/1")
                    .param("notes", "Correcting the recorded price")
                    .param("pricePerUnit", "4500")
                    .with(csrf()))
                    .andExpect(status().isOk());

            verify(transactionService).updateTransaction(eq(1L), eq("Correcting the recorded price"),
                    isNull(), isNull(), eq(4500), isNull(), anyList(), any(), any(), any(), any());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("admin updates the dispatch date — passes it through to the service")
        void updateTransaction_submittedDate_200() throws Exception {
            when(transactionService.updateTransaction(eq(1L), eq("Correcting the dispatch date"),
                    isNull(), isNull(), isNull(), eq(LocalDate.of(2026, 1, 15)), anyList(), any(), any(), any(), any())).thenReturn(sampleResponse);

            mockMvc.perform(multipart(org.springframework.http.HttpMethod.PATCH, "/api/transactions/1")
                    .param("notes", "Correcting the dispatch date")
                    .param("submittedDate", "2026-01-15")
                    .with(csrf()))
                    .andExpect(status().isOk());

            verify(transactionService).updateTransaction(eq(1L), eq("Correcting the dispatch date"),
                    isNull(), isNull(), isNull(), eq(LocalDate.of(2026, 1, 15)), anyList(), any(), any(), any(), any());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("admin replaces the screenshot — encoded and passed through to the service")
        void updateTransaction_replaceScreenshot_200() throws Exception {
            byte[] pngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};
            MockMultipartFile screenshot = new MockMultipartFile(
                    "screenshots", "payment.png", "image/png", pngBytes);
            String expectedB64 = Base64.getEncoder().encodeToString(pngBytes);

            when(screenshotProcessor.encodeAll(any()))
                    .thenReturn(List.<String[]>of(new String[]{expectedB64, "image/png"}));
            when(transactionService.updateTransaction(eq(1L), eq("Replacing the wrong screenshot"),
                    isNull(), isNull(), isNull(), isNull(), eq(List.<String[]>of(new String[]{expectedB64, "image/png"})), any(), any(), any(), any()))
                    .thenReturn(sampleResponse);

            mockMvc.perform(multipart(org.springframework.http.HttpMethod.PATCH, "/api/transactions/1")
                    .file(screenshot)
                    .param("notes", "Replacing the wrong screenshot")
                    .with(csrf()))
                    .andExpect(status().isOk());
        }

        @Test
        @WithMockUser(username = "john.doe", roles = "USER")
        @DisplayName("USER role cannot update a dispatch record — returns 403")
        void updateTransaction_userRole_403() throws Exception {
            mockMvc.perform(multipart(org.springframework.http.HttpMethod.PATCH, "/api/transactions/1")
                    .param("notes", "some note here")
                    .with(csrf()))
                    .andExpect(status().isForbidden());
        }

        @Test
        @WithMockUser(username = "admin", roles = "ADMIN")
        @DisplayName("invalid notes returns 400 from service validation")
        void updateTransaction_invalidNotes_400() throws Exception {
            when(transactionService.updateTransaction(eq(1L), eq("Hi"), isNull(), isNull(), isNull(), isNull(), anyList(), any(), any(), any(), any()))
                    .thenThrow(new IllegalArgumentException("Note must be between 5 and 500 characters"));

            mockMvc.perform(multipart(org.springframework.http.HttpMethod.PATCH, "/api/transactions/1")
                    .param("notes", "Hi")
                    .with(csrf()))
                    .andExpect(status().isBadRequest());
        }
    }
}
