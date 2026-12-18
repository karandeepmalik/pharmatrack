package com.pharma.medicinestock.service;

import com.pharma.medicinestock.dto.ApprovalRequest;
import com.pharma.medicinestock.dto.BulkApprovalRequest;
import com.pharma.medicinestock.dto.BulkApprovalResult;
import com.pharma.medicinestock.dto.ScreenshotDto;
import com.pharma.medicinestock.dto.TransactionRequest;
import com.pharma.medicinestock.dto.TransactionResponse;
import com.pharma.medicinestock.entity.*;
import com.pharma.medicinestock.entity.Transaction.TransactionStatus;
import com.pharma.medicinestock.exception.InsufficientMedicineStockException;
import com.pharma.medicinestock.exception.InvalidStateTransitionException;
import com.pharma.medicinestock.exception.ResourceNotFoundException;
import com.pharma.medicinestock.mapper.TransactionMapper;
import com.pharma.medicinestock.repository.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("TransactionService")
class TransactionServiceTest {

    @Mock TransactionRepository transactionRepository;
    @Mock TransactionScreenshotRepository screenshotRepository;
    @Mock UserRepository        userRepository;
    @Mock MedicineRepository    medicineRepository;
    @Mock MedicineStockRepository   medicineStockRepository;
    @Mock CurrentStockCalculator currentStockCalculator;
    @Mock TransactionMapper     transactionMapper;
    @Mock AuditLogService       auditLogService;
    @Mock NegativeStockAuditor  negativeStockAuditor;

    @InjectMocks TransactionService transactionService;

    private User         regularUser;
    private User         adminUser;
    private PharmaCompany pharma;
    private Medicine     medicine;
    private MedicineStock    medicineStock;

    @BeforeEach
    void setUp() {
        pharma = new PharmaCompany();
        pharma.setId(1L); pharma.setName("FIP Shield");

        medicine = new Medicine();
        medicine.setId(1L); medicine.setName("FIP Shield Vial");
        medicine.setType(Medicine.MedicineType.VIAL);
        medicine.setSpecification(10.0); medicine.setPharmaCompany(pharma);

        regularUser = new User();
        regularUser.setId(1L); regularUser.setUsername("john.doe");
        regularUser.setFullName("John Doe");

        adminUser = new User();
        adminUser.setId(2L); adminUser.setUsername("admin");
        adminUser.setFullName("Admin User");

        medicineStock = new MedicineStock();
        medicineStock.setId(1L); medicineStock.setUser(regularUser);
        medicineStock.setMedicine(medicine); medicineStock.setQuantity(BigDecimal.valueOf(50));

        // Default: settled quantity mirrors whatever the test set medicineStock.quantity to —
        // i.e. no drift between the raw ledger and the reconstructed total. Individual tests
        // override this to exercise cases where they genuinely differ.
        lenient().when(currentStockCalculator.settledQuantity(any(), any(), any()))
                .thenAnswer(inv -> medicineStock.getQuantity());
    }

    // ── Helpers ────────────────────────────────────────────────────────

    private TransactionRequest buildReq(String notes) {
        TransactionRequest r = new TransactionRequest();
        r.setMedicineId(1L); r.setQuantity(BigDecimal.TEN); r.setNotes(notes);
        return r;
    }

    private Transaction savedTx(TransactionRequest req) {
        Transaction t = Transaction.builder()
                .id(1L).submittedBy(regularUser).medicine(medicine)
                .quantity(req.getQuantity()).status(TransactionStatus.PENDING)
                .notes(req.getNotes()).build();
        t.setSubmittedAt(LocalDateTime.now());
        return t;
    }

    private TransactionResponse stubResponse(Transaction t) {
        TransactionResponse r = new TransactionResponse();
        r.setId(t.getId()); r.setStatus(t.getStatus().name());
        r.setQuantity(t.getQuantity()); r.setNotes(t.getNotes());
        return r;
    }

    // ── submit() ──────────────────────────────────────────────────────

    @Nested @DisplayName("submit()")
    class Submit {

        @Test @DisplayName("creates PENDING transaction and deducts medicineStock")
        void submit_valid_createsPendingAndDeducts() {
            TransactionRequest req = buildReq("Dispatched to clinic B for FIP treatment");
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            TransactionResponse res = transactionService.submit(req, "john.doe");

            assertThat(res.getStatus()).isEqualTo("PENDING");
            verify(medicineStockRepository).save(argThat(i -> i.getQuantity().compareTo(BigDecimal.valueOf(40)) == 0));
        }

        @Test @DisplayName("records a CREATE audit log entry performed by the submitting user")
        void submit_recordsCreateAuditLog() {
            TransactionRequest req = buildReq("Dispatched to clinic B for FIP treatment");
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(auditLogService.snapshotTransaction(tx, 0)).thenReturn("snapshot");

            transactionService.submit(req, "john.doe");

            verify(auditLogService).record(eq(AuditLog.EntityType.TRANSACTION), eq(1L), eq(AuditLog.Action.CREATE),
                    eq(regularUser), eq(medicine), eq(regularUser), isNull(), eq("snapshot"));
        }

        @Test @DisplayName("an idempotent replay does not record a second CREATE audit entry")
        void submit_idempotentReplay_noAuditLog() {
            TransactionRequest req = buildReq("Dispatched to clinic B for FIP treatment");
            req.setIdempotencyKey("key-replay");
            when(transactionRepository.findByIdempotencyKey("key-replay")).thenReturn(Optional.of(savedTx(req)));

            transactionService.submit(req, "john.doe");

            verifyNoInteractions(auditLogService);
        }

        @Test @DisplayName("stores the idempotency key on the created transaction")
        void submit_withIdempotencyKey_storesItOnTransaction() {
            TransactionRequest req = buildReq("Dispatched to clinic B for FIP treatment");
            req.setIdempotencyKey("key-123");
            Transaction tx = savedTx(req);

            when(transactionRepository.findByIdempotencyKey("key-123")).thenReturn(Optional.empty());
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            transactionService.submit(req, "john.doe");

            verify(transactionRepository).save(argThat(t -> "key-123".equals(t.getIdempotencyKey())));
        }

        @Test @DisplayName("a retried submission with an already-used idempotency key replays the original response instead of creating a second transaction")
        void submit_withReusedIdempotencyKey_replaysWithoutDoubleDeducting() {
            TransactionRequest req = buildReq("Dispatched to clinic B for FIP treatment");
            req.setIdempotencyKey("key-123");
            Transaction existingTx = savedTx(req);

            when(transactionRepository.findByIdempotencyKey("key-123")).thenReturn(Optional.of(existingTx));
            when(transactionMapper.toResponse(existingTx)).thenReturn(stubResponse(existingTx));

            TransactionResponse res = transactionService.submit(req, "john.doe");

            assertThat(res.getId()).isEqualTo(existingTx.getId());
            verify(medicineStockRepository, never()).save(any());
            verify(transactionRepository, never()).save(any());
            verifyNoInteractions(userRepository, medicineRepository);
        }

        @Test @DisplayName("a blank idempotency key is treated as absent — submits normally")
        void submit_withBlankIdempotencyKey_submitsNormally() {
            TransactionRequest req = buildReq("Dispatched to clinic B for FIP treatment");
            req.setIdempotencyKey("   ");
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            transactionService.submit(req, "john.doe");

            verify(transactionRepository, never()).findByIdempotencyKey(any());
            verify(transactionRepository).save(any());
        }

        @Test @DisplayName("defaults paymentStatus to PAID when not provided")
        void submit_withoutPaymentStatus_defaultsToPaid() {
            TransactionRequest req = buildReq("Dispatched to clinic B for FIP treatment");
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            transactionService.submit(req, "john.doe");

            verify(transactionRepository).save(argThat(t -> t.getPaymentStatus() == Transaction.PaymentStatus.PAID));
        }

        @Test @DisplayName("stores an explicitly submitted paymentStatus")
        void submit_withExplicitPaymentStatus_stored() {
            TransactionRequest req = buildReq("Dispatched to clinic B for FIP treatment");
            req.setPaymentStatus("UNPAID");
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            transactionService.submit(req, "john.doe");

            verify(transactionRepository).save(argThat(t -> t.getPaymentStatus() == Transaction.PaymentStatus.UNPAID));
        }

        @Test @DisplayName("stores PARTIAL_PAYMENT when submitted")
        void submit_withPartialPaymentStatus_stored() {
            TransactionRequest req = buildReq("Dispatched to clinic B for FIP treatment");
            req.setPaymentStatus("PARTIAL_PAYMENT");
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            transactionService.submit(req, "john.doe");

            verify(transactionRepository).save(argThat(t -> t.getPaymentStatus() == Transaction.PaymentStatus.PARTIAL_PAYMENT));
        }

        @Test @DisplayName("an unrecognized paymentStatus value falls back to PAID rather than rejecting the submission")
        void submit_withInvalidPaymentStatus_fallsBackToPaid() {
            TransactionRequest req = buildReq("Dispatched to clinic B for FIP treatment");
            req.setPaymentStatus("GARBAGE");
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            transactionService.submit(req, "john.doe");

            verify(transactionRepository).save(argThat(t -> t.getPaymentStatus() == Transaction.PaymentStatus.PAID));
        }

        @Test @DisplayName("saves TransactionScreenshot entries when screenshots provided")
        void submit_withScreenshots_savesScreenshotEntities() {
            String b64 = Base64.getEncoder().encodeToString("png".getBytes());
            TransactionRequest req = buildReq("Payment confirmed, dispatching now");
            req.setPaymentScreenshots(List.of(b64));
            req.setPaymentScreenshotTypes(List.of("image/png"));
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            transactionService.submit(req, "john.doe");

            verify(screenshotRepository).save(argThat(s ->
                    b64.equals(s.getData()) && "image/png".equals(s.getMimeType()) && s.getDisplayOrder() == 0));
        }

        @Test @DisplayName("saves multiple screenshots in display order")
        void submit_withMultipleScreenshots_savesAllInOrder() {
            String b64a = Base64.getEncoder().encodeToString("png1".getBytes());
            String b64b = Base64.getEncoder().encodeToString("jpg2".getBytes());
            TransactionRequest req = buildReq("Two screenshots dispatched here");
            req.setPaymentScreenshots(List.of(b64a, b64b));
            req.setPaymentScreenshotTypes(List.of("image/png", "image/jpeg"));
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            transactionService.submit(req, "john.doe");

            verify(screenshotRepository, times(2)).save(any());
            verify(screenshotRepository).save(argThat(s -> s.getDisplayOrder() == 0 && b64a.equals(s.getData())));
            verify(screenshotRepository).save(argThat(s -> s.getDisplayOrder() == 1 && b64b.equals(s.getData())));
        }

        @Test @DisplayName("throws ResourceNotFoundException when user not found")
        void submit_userNotFound_throwsResourceNotFound() {
            when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());
            assertThatThrownBy(() -> transactionService.submit(buildReq("Valid note here"), "ghost"))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("User")
                    .hasMessageContaining("ghost");
        }

        @Test @DisplayName("throws ResourceNotFoundException when medicine not found")
        void submit_medicineNotFound_throwsResourceNotFound() {
            TransactionRequest req = buildReq("Valid adjustment note");
            req.setMedicineId(99L);
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> transactionService.submit(req, "john.doe"))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("Medicine").hasMessageContaining("99");
        }

        @Test @DisplayName("throws ResourceNotFoundException when no medicineStock for medicine")
        void submit_medicineStockNotFound_throwsResourceNotFound() {
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() ->
                    transactionService.submit(buildReq("Valid clinic note"), "john.doe"))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("MedicineStock");
        }

        @Test @DisplayName("throws InsufficientMedicineStockException when qty exceeds stock")
        void submit_insufficientStock_throwsInsufficientMedicineStock() {
            medicineStock.setQuantity(BigDecimal.valueOf(5));
            TransactionRequest req = buildReq("Clinic dispatch today");
            req.setQuantity(BigDecimal.TEN);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));

            assertThatThrownBy(() -> transactionService.submit(req, "john.doe"))
                    .isInstanceOf(InsufficientMedicineStockException.class)
                    .hasMessageContaining("5").hasMessageContaining("10");
        }

        @Test @DisplayName("throws IllegalArgumentException for a negative quantity instead of crediting the user's own stock")
        void submit_negativeQuantity_throwsIllegalArgument() {
            TransactionRequest req = buildReq("Trying to game the system here");
            req.setQuantity(BigDecimal.valueOf(-100000));

            assertThatThrownBy(() -> transactionService.submit(req, "john.doe"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("at least 0.1");
        }

        @Test @DisplayName("throws IllegalArgumentException for a zero quantity")
        void submit_zeroQuantity_throwsIllegalArgument() {
            TransactionRequest req = buildReq("Zero quantity attempt");
            req.setQuantity(BigDecimal.ZERO);

            assertThatThrownBy(() -> transactionService.submit(req, "john.doe"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("at least 0.1");
        }

        @Test @DisplayName("throws IllegalArgumentException for a negative pricePerUnit instead of persisting it onto the ledger")
        void submit_negativePricePerUnit_throwsIllegalArgument() {
            TransactionRequest req = buildReq("Trying to game the reports here");
            req.setPricePerUnit(-500);

            assertThatThrownBy(() -> transactionService.submit(req, "john.doe"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Price per unit must be positive");
            verify(transactionRepository, never()).save(any());
        }

        @Test @DisplayName("throws IllegalArgumentException for a zero pricePerUnit")
        void submit_zeroPricePerUnit_throwsIllegalArgument() {
            TransactionRequest req = buildReq("Zero price per unit attempt");
            req.setPricePerUnit(0);

            assertThatThrownBy(() -> transactionService.submit(req, "john.doe"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Price per unit must be positive");
        }

        @Test @DisplayName("a null pricePerUnit is left unvalidated and defaults to the medicine's catalogue price")
        void submit_nullPricePerUnit_succeeds() {
            TransactionRequest req = buildReq("No price override provided");
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            assertThatNoException().isThrownBy(() -> transactionService.submit(req, "john.doe"));
        }

        @Test @DisplayName("throws IllegalArgumentException when notes are blank")
        void submit_blankNotes_throwsIllegalArgument() {
            TransactionRequest req = buildReq("  ");

            assertThatThrownBy(() -> transactionService.submit(req, "john.doe"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("adjustment note is required");
        }

        @Test @DisplayName("throws IllegalArgumentException when notes are too short")
        void submit_notesTooShort_throwsIllegalArgument() {
            TransactionRequest req = buildReq("Hi");

            assertThatThrownBy(() -> transactionService.submit(req, "john.doe"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("5 and 500");
        }

        @Test @DisplayName("throws IllegalArgumentException when notes exceed 500 chars")
        void submit_notesTooLong_throwsIllegalArgument() {
            TransactionRequest req = buildReq("x".repeat(501));

            assertThatThrownBy(() -> transactionService.submit(req, "john.doe"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("5 and 500");
        }

        @Test @DisplayName("accepts notes at exact minimum length (5 chars)")
        void submit_notesExactMin_succeeds() {
            TransactionRequest req = buildReq("Hello");
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            assertThatNoException().isThrownBy(() -> transactionService.submit(req, "john.doe"));
        }

        @Test @DisplayName("accepts notes at exact maximum length (500 chars)")
        void submit_notesExactMax_succeeds() {
            TransactionRequest req = buildReq("x".repeat(500));
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            assertThatNoException().isThrownBy(() -> transactionService.submit(req, "john.doe"));
        }

        @Test @DisplayName("throws InsufficientMedicineStockException when requested exceeds the reconstructed settled quantity, even though raw medicineStock.quantity is enough")
        void submit_exceedsSettledStock_throwsInsufficientMedicineStockDespiteRawQuantity() {
            // raw ledger says 11 (e.g. drifted from the true adjustment/transaction history, or
            // includes in-transit stock) — CurrentStockCalculator says only 8 are really settled.
            medicineStock.setQuantity(BigDecimal.valueOf(11));
            TransactionRequest req = buildReq("Clinic dispatch today please");
            req.setQuantity(BigDecimal.valueOf(11));

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(currentStockCalculator.settledQuantity(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(BigDecimal.valueOf(8));

            assertThatThrownBy(() -> transactionService.submit(req, "john.doe"))
                    .isInstanceOf(InsufficientMedicineStockException.class)
                    .hasMessageContaining("8").hasMessageContaining("11");
            verify(medicineStockRepository, never()).save(any());
        }

        @Test @DisplayName("succeeds when requested equals the reconstructed settled quantity")
        void submit_exactlySettledStock_succeeds() {
            medicineStock.setQuantity(BigDecimal.valueOf(11)); // raw 11, reconstructed settled 8
            TransactionRequest req = buildReq("Clinic dispatch of settled stock");
            req.setQuantity(BigDecimal.valueOf(8));
            Transaction tx = savedTx(req);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(currentStockCalculator.settledQuantity(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(BigDecimal.valueOf(8));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            assertThatNoException().isThrownBy(() -> transactionService.submit(req, "john.doe"));
            verify(medicineStockRepository).save(argThat(i -> i.getQuantity().compareTo(BigDecimal.valueOf(3)) == 0)); // raw 11 - 8
        }
    }

    // ── submitForUser() — Admin "Add User Dispatches" ──────────────────

    @Nested @DisplayName("submitForUser()")
    class SubmitForUser {

        @Test @DisplayName("resolves the target user by id and delegates to submit() with their username")
        void submitForUser_valid_delegatesToSubmitWithTargetUsername() {
            TransactionRequest req = buildReq("Dispatched to clinic B for FIP treatment");
            Transaction tx = savedTx(req);

            when(userRepository.findById(1L)).thenReturn(Optional.of(regularUser));
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenReturn(tx);
            when(transactionMapper.toResponse(tx)).thenReturn(stubResponse(tx));

            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));

            TransactionResponse res = transactionService.submitForUser(req, 1L, "admin");

            assertThat(res.getStatus()).isEqualTo("PENDING");
            // Recorded against the target user's stock, but as performed by the admin who initiated it.
            verify(auditLogService).record(eq(AuditLog.EntityType.TRANSACTION), eq(1L), eq(AuditLog.Action.CREATE),
                    eq(regularUser), eq(medicine), eq(adminUser), isNull(), any());
            verify(medicineStockRepository).save(argThat(i -> i.getQuantity().compareTo(BigDecimal.valueOf(40)) == 0));
        }

        @Test @DisplayName("targeting a non-existent userId throws ResourceNotFoundException")
        void submitForUser_userNotFound_throwsResourceNotFound() {
            TransactionRequest req = buildReq("Dispatched to clinic B for FIP treatment");
            when(userRepository.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> transactionService.submitForUser(req, 999L, "admin"))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("User").hasMessageContaining("999");
            verifyNoInteractions(medicineStockRepository);
        }

        @Test @DisplayName("targeting an ADMIN-role user is rejected before any stock is touched")
        void submitForUser_targetIsAdmin_throwsIllegalArgument() {
            TransactionRequest req = buildReq("Trying to dispatch to the admin account");
            User admin = new User();
            admin.setId(2L); admin.setUsername("admin"); admin.setRole(User.Role.ADMIN);
            when(userRepository.findById(2L)).thenReturn(Optional.of(admin));

            assertThatThrownBy(() -> transactionService.submitForUser(req, 2L, "admin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Admin user cannot hold medicine stock");
            verifyNoInteractions(medicineStockRepository, medicineRepository, transactionRepository);
        }
    }

    // ── getAllPaged() ─────────────────────────────────────────────────

    @Nested @DisplayName("getAllPaged()")
    class GetAllPaged {

        @Test @DisplayName("returns empty page when no transactions exist")
        void getAllPaged_noTransactions_returnsEmpty() {
            when(transactionRepository.findAllIds(any(Pageable.class)))
                    .thenReturn(Page.empty());
            Page<TransactionResponse> result = transactionService.getAllPaged("ALL", 0, 20);
            assertThat(result.getContent()).isEmpty();
            assertThat(result.getTotalElements()).isZero();
        }

        @Test @DisplayName("routes to findIdsByStatus when status is not ALL")
        void getAllPaged_withStatus_routesToFilteredQuery() {
            when(transactionRepository.findIdsByStatus(
                    eq(Transaction.TransactionStatus.PENDING), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getAllPaged("PENDING", 0, 20);
            verify(transactionRepository).findIdsByStatus(
                    eq(Transaction.TransactionStatus.PENDING), any(Pageable.class));
            verify(transactionRepository, never()).findAllIds(any());
        }

        @Test @DisplayName("maps all transactions via mapper")
        void getAllPaged_multipleTransactions_mapsAll() {
            Transaction t1 = savedTx(buildReq("Note one here for dispatch"));
            Transaction t2 = savedTx(buildReq("Note two for the clinic today"));
            t2.setId(2L);
            TransactionResponse r1 = stubResponse(t1);
            TransactionResponse r2 = stubResponse(t2);

            when(transactionRepository.findAllIds(any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(1L, 2L), PageRequest.of(0, 20), 2));
            when(transactionRepository.findByIdsWithDetails(List.of(1L, 2L)))
                    .thenReturn(List.of(t1, t2));
            when(transactionMapper.toResponse(t1)).thenReturn(r1);
            when(transactionMapper.toResponse(t2)).thenReturn(r2);

            Page<TransactionResponse> result = transactionService.getAllPaged("ALL", 0, 20);
            assertThat(result.getContent()).hasSize(2).containsExactly(r1, r2);
            assertThat(result.getTotalElements()).isEqualTo(2);
        }

        @Test @DisplayName("returns screenshots in response when present")
        void getAllPaged_txWithScreenshots_includesScreenshotsInResponse() {
            String b64 = Base64.getEncoder().encodeToString("img".getBytes());
            Transaction tx = savedTx(buildReq("Dispatch with payment proof"));
            TransactionResponse resp = stubResponse(tx);
            resp.setScreenshots(List.of(new ScreenshotDto(b64, "image/png")));

            when(transactionRepository.findAllIds(any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(1L), PageRequest.of(0, 20), 1));
            when(transactionRepository.findByIdsWithDetails(List.of(1L)))
                    .thenReturn(List.of(tx));
            when(transactionMapper.toResponse(tx)).thenReturn(resp);

            Page<TransactionResponse> result = transactionService.getAllPaged("ALL", 0, 20);
            assertThat(result.getContent().get(0).getScreenshots()).hasSize(1);
            assertThat(result.getContent().get(0).getScreenshots().get(0).getData()).isEqualTo(b64);
            assertThat(result.getContent().get(0).getScreenshots().get(0).getMimeType()).isEqualTo("image/png");
        }

        @Test @DisplayName("totalElements reflects full count across all pages")
        void getAllPaged_secondPage_totalElementsMatchesFullCount() {
            Transaction tx = savedTx(buildReq("Dispatch page two here"));
            tx.setId(21L);
            TransactionResponse resp = stubResponse(tx);

            when(transactionRepository.findAllIds(any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(21L), PageRequest.of(1, 20), 21));
            when(transactionRepository.findByIdsWithDetails(List.of(21L)))
                    .thenReturn(List.of(tx));
            when(transactionMapper.toResponse(tx)).thenReturn(resp);

            Page<TransactionResponse> result = transactionService.getAllPaged("ALL", 1, 20);
            assertThat(result.getTotalElements()).isEqualTo(21);
            assertThat(result.getNumber()).isEqualTo(1);
        }

        @Test @DisplayName("preserves submission-order id sequence even when findByIdsWithDetails returns a different order")
        void getAllPaged_reordersEntitiesToMatchIdPageOrder() {
            // findAllIds returns ids in most-recently-submitted-first (DESC) order.
            // findByIdsWithDetails has its own unrelated ORDER BY and here returns the entities
            // in the opposite order, simulating that mismatch.
            Transaction t1 = savedTx(buildReq("First submitted, sent for approval earliest"));
            Transaction t2 = savedTx(buildReq("Second submitted, sent for approval later"));
            t2.setId(2L);
            TransactionResponse r1 = stubResponse(t1);
            TransactionResponse r2 = stubResponse(t2);

            when(transactionRepository.findAllIds(any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(1L, 2L), PageRequest.of(0, 20), 2));
            when(transactionRepository.findByIdsWithDetails(List.of(1L, 2L)))
                    .thenReturn(List.of(t2, t1)); // deliberately reversed vs. the id-page order
            when(transactionMapper.toResponse(t1)).thenReturn(r1);
            when(transactionMapper.toResponse(t2)).thenReturn(r2);

            Page<TransactionResponse> result = transactionService.getAllPaged("ALL", 0, 20);
            assertThat(result.getContent()).containsExactly(r1, r2);
        }
    }

    // ── getByUserPaged() ──────────────────────────────────────────────

    @Nested @DisplayName("getByUserPaged()")
    class GetByUserPaged {

        @Test @DisplayName("returns empty page when user has no transactions")
        void getByUserPaged_noTransactions_returnsEmpty() {
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(transactionRepository.searchMyHistory(eq(regularUser), any(), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            Page<TransactionResponse> result = transactionService.getByUserPaged("john.doe", 0, 20, "ALL", null, null);
            assertThat(result.getContent()).isEmpty();
        }

        @Test @DisplayName("throws ResourceNotFoundException when user not found")
        void getByUserPaged_unknownUser_throwsResourceNotFound() {
            when(userRepository.findByUsername("nobody")).thenReturn(Optional.empty());
            assertThatThrownBy(() -> transactionService.getByUserPaged("nobody", 0, 20, "ALL", null, null))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("User").hasMessageContaining("nobody");
        }

        @Test @DisplayName("returns empty screenshots list when no screenshot uploaded")
        void getByUserPaged_noScreenshot_emptyScreenshotsInResponse() {
            Transaction tx = savedTx(buildReq("Standard dispatch order five"));
            tx.setId(1L);
            TransactionResponse resp = stubResponse(tx);

            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(transactionRepository.searchMyHistory(eq(regularUser), any(), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(tx), PageRequest.of(0, 20), 1));
            when(transactionMapper.toResponse(tx)).thenReturn(resp);

            Page<TransactionResponse> result = transactionService.getByUserPaged("john.doe", 0, 20, "ALL", null, null);
            assertThat(result.getContent().get(0).getScreenshots()).isEmpty();
        }

        @Test @DisplayName("passes a null status to the repository when status is ALL")
        void getByUserPaged_allStatus_passesNullStatus() {
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(transactionRepository.searchMyHistory(eq(regularUser), isNull(), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getByUserPaged("john.doe", 0, 20, "ALL", null, null);
            verify(transactionRepository).searchMyHistory(eq(regularUser), isNull(), anyBoolean(), any(), any(), any(Pageable.class));
        }

        @Test @DisplayName("passes the parsed status enum to the repository when status is not ALL")
        void getByUserPaged_withStatus_passesParsedStatus() {
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(transactionRepository.searchMyHistory(
                    eq(regularUser), eq(TransactionStatus.PENDING), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getByUserPaged("john.doe", 0, 20, "PENDING", null, null);
            verify(transactionRepository).searchMyHistory(
                    eq(regularUser), eq(TransactionStatus.PENDING), anyBoolean(), any(), any(), any(Pageable.class));
        }

        @Test @DisplayName("passes medicineId through as given")
        void getByUserPaged_medicineId_passedThrough() {
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(transactionRepository.searchMyHistory(eq(regularUser), any(), eq(false), eq(List.of(5L)), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getByUserPaged("john.doe", 0, 20, "ALL", List.of(5L), null);
            verify(transactionRepository).searchMyHistory(eq(regularUser), any(), eq(false), eq(List.of(5L)), any(), any(Pageable.class));
        }

        @Test @DisplayName("builds a trimmed, lowercased LIKE pattern from the notes filter")
        void getByUserPaged_notes_buildsLikePattern() {
            // Built as a complete pattern here (not passed raw to the repository) — see
            // TransactionRepository.searchMyHistory's Javadoc for why binding a raw substring
            // through LOWER(CONCAT(...)) at the SQL level breaks on Postgres when null.
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(transactionRepository.searchMyHistory(eq(regularUser), any(), anyBoolean(), any(), eq("%clinic%"), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getByUserPaged("john.doe", 0, 20, "ALL", null, "  Clinic  ");
            verify(transactionRepository).searchMyHistory(eq(regularUser), any(), anyBoolean(), any(), eq("%clinic%"), any(Pageable.class));
        }

        @Test @DisplayName("normalizes a blank notes filter to null (no filter)")
        void getByUserPaged_blankNotes_normalizedToNull() {
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(transactionRepository.searchMyHistory(eq(regularUser), any(), anyBoolean(), any(), isNull(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getByUserPaged("john.doe", 0, 20, "ALL", null, "   ");
            verify(transactionRepository).searchMyHistory(eq(regularUser), any(), anyBoolean(), any(), isNull(), any(Pageable.class));
        }
    }

    // ── getHistory() ──────────────────────────────────────────────────

    @Nested @DisplayName("getHistory()")
    class GetHistory {

        private final LocalDate from = LocalDate.of(2026, 5, 1);
        private final LocalDate to   = LocalDate.of(2026, 5, 4);

        @Test @DisplayName("returns empty page when no transactions in range")
        void getHistory_noTransactions_returnsEmpty() {
            when(transactionRepository.searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            Page<TransactionResponse> result = transactionService.getHistory(from, to, List.of("ALL"), 0, 10, null, null, null, null, null);
            assertThat(result.getContent()).isEmpty();
        }

        @Test @DisplayName("passes an empty statuses filter to the repository when status is ALL")
        void getHistory_allStatus_passesNullStatus() {
            when(transactionRepository.searchHistory(any(), any(), eq(true), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, null, null, null, null, null);
            verify(transactionRepository).searchHistory(any(), any(), eq(true), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any(), any(Pageable.class));
        }

        @Test @DisplayName("passes the parsed status enum to the repository when status is not ALL")
        void getHistory_withStatus_passesParsedStatus() {
            when(transactionRepository.searchHistory(
                    any(), any(), eq(false), eq(List.of(TransactionStatus.APPROVED)), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getHistory(from, to, List.of("APPROVED"), 0, 10, null, null, null, null, null);
            verify(transactionRepository).searchHistory(
                    any(), any(), eq(false), eq(List.of(TransactionStatus.APPROVED)), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any(), any(Pageable.class));
        }

        @Test @DisplayName("passes the requested page and size through as a Pageable")
        void getHistory_pageAndSize_passedAsPageable() {
            when(transactionRepository.searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any(), eq(PageRequest.of(1, 10))))
                    .thenReturn(Page.empty());
            transactionService.getHistory(from, to, List.of("ALL"), 1, 10, null, null, null, null, null);
            verify(transactionRepository).searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any(), eq(PageRequest.of(1, 10)));
        }

        @Test @DisplayName("maps transactions via mapper and preserves total count")
        void getHistory_multipleTransactions_mapsAllAndPreservesCount() {
            Transaction t1 = savedTx(buildReq("First dispatch note in range"));
            Transaction t2 = savedTx(buildReq("Second dispatch note in range"));
            t2.setId(2L);
            TransactionResponse r1 = stubResponse(t1);
            TransactionResponse r2 = stubResponse(t2);

            when(transactionRepository.searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(t1, t2), PageRequest.of(0, 10), 2));
            when(transactionMapper.toResponse(t1)).thenReturn(r1);
            when(transactionMapper.toResponse(t2)).thenReturn(r2);

            Page<TransactionResponse> result = transactionService.getHistory(from, to, List.of("ALL"), 0, 10, null, null, null, null, null);
            assertThat(result.getContent()).containsExactly(r1, r2);
            assertThat(result.getTotalElements()).isEqualTo(2);
        }

        @Test @DisplayName("passes username through as given")
        void getHistory_username_passedThrough() {
            when(transactionRepository.searchHistory(any(), any(), anyBoolean(), any(), eq(false), eq(List.of("john.doe")), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, List.of("john.doe"), null, null, null, null);
            verify(transactionRepository).searchHistory(any(), any(), anyBoolean(), any(), eq(false), eq(List.of("john.doe")), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any(), any(Pageable.class));
        }

        @Test @DisplayName("normalizes a blank or ALL username to an empty filter")
        void getHistory_blankOrAllUsername_normalizedToNull() {
            when(transactionRepository.searchHistory(any(), any(), anyBoolean(), any(), eq(true), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, List.of("  "), null, null, null, null);
            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, List.of("ALL"), null, null, null, null);
            verify(transactionRepository, times(2))
                    .searchHistory(any(), any(), anyBoolean(), any(), eq(true), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any(), any(Pageable.class));
        }

        @Test @DisplayName("passes medicineId through as given")
        void getHistory_medicineId_passedThrough() {
            when(transactionRepository.searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(false), eq(List.of(5L)), anyBoolean(), any(), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, null, List.of(5L), null, null, null);
            verify(transactionRepository).searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(false), eq(List.of(5L)), anyBoolean(), any(), anyBoolean(), any(), any(), any(Pageable.class));
        }

        @Test @DisplayName("passes the parsed medicineStockType enum through as given")
        void getHistory_medicineStockType_passedThrough() {
            when(transactionRepository.searchHistory(
                    any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(false), eq(List.of(MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK)), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, null, null, null, List.of("ADMIN_MEDICINE_STOCK"), null);
            verify(transactionRepository).searchHistory(
                    any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(false), eq(List.of(MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK)), anyBoolean(), any(), any(), any(Pageable.class));
        }

        @Test @DisplayName("normalizes a blank or ALL medicineStockType to an empty filter")
        void getHistory_blankOrAllMedicineStockType_normalizedToNull() {
            when(transactionRepository.searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(true), any(), anyBoolean(), any(), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, null, null, null, List.of("  "), null);
            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, null, null, null, List.of("ALL"), null);
            verify(transactionRepository, times(2))
                    .searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(true), any(), anyBoolean(), any(), any(), any(Pageable.class));
        }

        @Test @DisplayName("passes the parsed paymentStatus enum through as given")
        void getHistory_paymentStatus_passedThrough() {
            when(transactionRepository.searchHistory(
                    any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(false), eq(List.of(Transaction.PaymentStatus.UNPAID)), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, null, null, null, null, List.of("UNPAID"));
            verify(transactionRepository).searchHistory(
                    any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(false), eq(List.of(Transaction.PaymentStatus.UNPAID)), any(), any(Pageable.class));
        }

        @Test @DisplayName("normalizes a blank or ALL paymentStatus to an empty filter")
        void getHistory_blankOrAllPaymentStatus_normalizedToNull() {
            when(transactionRepository.searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(true), any(), any(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, null, null, null, null, List.of("  "));            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, null, null, null, null, List.of("ALL"));
            verify(transactionRepository, times(2))
                    .searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(true), any(), any(), any(Pageable.class));
        }

        @Test @DisplayName("builds a trimmed, lowercased LIKE pattern from the notes filter")
        void getHistory_notes_buildsLikePattern() {
            // Built as a complete pattern here (not passed raw to the repository) — binding a raw
            // substring through LOWER(CONCAT(...)) at the SQL level breaks on Postgres when the
            // parameter is null. See TransactionRepository.searchHistory's Javadoc.
            when(transactionRepository.searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq("%clinic%"), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, null, null, "  Clinic  ", null, null);
            verify(transactionRepository).searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq("%clinic%"), any(Pageable.class));
        }

        @Test @DisplayName("normalizes a blank notes filter to null (no LIKE pattern built)")
        void getHistory_blankNotes_normalizedToNull() {
            when(transactionRepository.searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), isNull(), any(Pageable.class)))
                    .thenReturn(Page.empty());
            transactionService.getHistory(from, to, List.of("ALL"), 0, 10, null, null, "   ", null, null);
            verify(transactionRepository).searchHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), isNull(), any(Pageable.class));
        }
    }

    // ── getHistoryTotalQuantity() ────────────────────────────────────────

    @Nested @DisplayName("getHistoryTotalQuantity()")
    class GetHistoryTotalQuantity {

        private final LocalDate from = LocalDate.of(2026, 5, 1);
        private final LocalDate to   = LocalDate.of(2026, 5, 4);

        @Test @DisplayName("returns the repository's sum unchanged")
        void returnsSum() {
            when(transactionRepository.sumQuantityForHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any()))
                    .thenReturn(new BigDecimal("42.5"));
            BigDecimal result = transactionService.getHistoryTotalQuantity(from, to, List.of("ALL"), null, null, null, null, null);
            assertThat(result).isEqualByComparingTo("42.5");
        }

        @Test @DisplayName("normalizes filters identically to getHistory — same status/username/stockType/paymentStatus/notes handling")
        void normalizesFiltersLikeGetHistory() {
            when(transactionRepository.sumQuantityForHistory(
                    any(), any(),
                    eq(false), eq(List.of(TransactionStatus.PENDING)),
                    eq(false), eq(List.of("john.doe")),
                    eq(false), eq(List.of(5L)),
                    eq(false), eq(List.of(MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK)),
                    eq(false), eq(List.of(Transaction.PaymentStatus.UNPAID)),
                    eq("%clinic%")))
                    .thenReturn(BigDecimal.TEN);

            BigDecimal result = transactionService.getHistoryTotalQuantity(
                    from, to, List.of("PENDING"), List.of("john.doe"), List.of(5L), "  Clinic  ", List.of("ADMIN_MEDICINE_STOCK"), List.of("UNPAID"));

            assertThat(result).isEqualByComparingTo("10");
            verify(transactionRepository).sumQuantityForHistory(
                    any(), any(),
                    eq(false), eq(List.of(TransactionStatus.PENDING)),
                    eq(false), eq(List.of("john.doe")),
                    eq(false), eq(List.of(5L)),
                    eq(false), eq(List.of(MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK)),
                    eq(false), eq(List.of(Transaction.PaymentStatus.UNPAID)),
                    eq("%clinic%"));
        }

        @Test @DisplayName("normalizes a blank or ALL paymentStatus to an empty filter, same as getHistory")
        void normalizesBlankOrAllPaymentStatusToNull() {
            when(transactionRepository.sumQuantityForHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(true), any(), any()))
                    .thenReturn(BigDecimal.ZERO);
            transactionService.getHistoryTotalQuantity(from, to, List.of("ALL"), null, null, null, null, List.of("  "));
            transactionService.getHistoryTotalQuantity(from, to, List.of("ALL"), null, null, null, null, List.of("ALL"));
            verify(transactionRepository, times(2))
                    .sumQuantityForHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(true), any(), any());
        }

        @Test @DisplayName("normalizes a blank or ALL username to an empty filter, same as getHistory")
        void normalizesBlankOrAllUsernameToNull() {
            when(transactionRepository.sumQuantityForHistory(any(), any(), anyBoolean(), any(), eq(true), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any()))
                    .thenReturn(BigDecimal.ZERO);
            transactionService.getHistoryTotalQuantity(from, to, List.of("ALL"), List.of("  "), null, null, null, null);
            transactionService.getHistoryTotalQuantity(from, to, List.of("ALL"), List.of("ALL"), null, null, null, null);
            verify(transactionRepository, times(2))
                    .sumQuantityForHistory(any(), any(), anyBoolean(), any(), eq(true), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), any());
        }

        @Test @DisplayName("normalizes a blank or ALL medicineStockType to an empty filter, same as getHistory")
        void normalizesBlankOrAllMedicineStockTypeToNull() {
            when(transactionRepository.sumQuantityForHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(true), any(), anyBoolean(), any(), any()))
                    .thenReturn(BigDecimal.ZERO);
            transactionService.getHistoryTotalQuantity(from, to, List.of("ALL"), null, null, null, List.of("  "), null);
            transactionService.getHistoryTotalQuantity(from, to, List.of("ALL"), null, null, null, List.of("ALL"), null);
            verify(transactionRepository, times(2))
                    .sumQuantityForHistory(any(), any(), anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any(), eq(true), any(), anyBoolean(), any(), any());
        }
    }

    // ── approve() ─────────────────────────────────────────────────────

    @Nested @DisplayName("approve()")
    class Approve {

        private Transaction pendingTx;

        @BeforeEach
        void setup() {
            pendingTx = Transaction.builder()
                    .id(1L).submittedBy(regularUser).medicine(medicine)
                    .quantity(BigDecimal.TEN).status(TransactionStatus.PENDING)
                    .notes("Clinic dispatch confirmed").build();
            pendingTx.setSubmittedAt(LocalDateTime.now());
        }

        @Test @DisplayName("sets status APPROVED and records approver")
        void approve_valid_setsApproved() {
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
            when(transactionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(transactionMapper.toResponse(any())).thenAnswer(inv -> {
                Transaction t = inv.getArgument(0);
                TransactionResponse r = new TransactionResponse();
                r.setStatus(t.getStatus().name()); return r;
            });

            ApprovalRequest req = new ApprovalRequest(); req.setApproved(true);
            TransactionResponse res = transactionService.approve(1L, req, "admin");

            assertThat(res.getStatus()).isEqualTo("APPROVED");
        }

        @Test @DisplayName("approving records an UPDATE audit entry with the PENDING-time snapshot as old value")
        void approve_recordsUpdateAuditLog() {
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
            when(transactionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            // Snapshot reflects the entity's status at the moment it's taken.
            when(auditLogService.snapshotTransaction(pendingTx))
                    .thenAnswer(inv -> "status=" + ((Transaction) inv.getArgument(0)).getStatus());

            ApprovalRequest req = new ApprovalRequest(); req.setApproved(true);
            transactionService.approve(1L, req, "admin");

            verify(auditLogService).record(eq(AuditLog.EntityType.TRANSACTION), eq(1L), eq(AuditLog.Action.UPDATE),
                    eq(regularUser), eq(medicine), eq(adminUser), eq("status=PENDING"), eq("status=APPROVED"));
        }

        @Test @DisplayName("rejecting records an UPDATE audit entry PENDING -> REJECTED")
        void reject_recordsUpdateAuditLog() {
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(transactionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(auditLogService.snapshotTransaction(pendingTx))
                    .thenAnswer(inv -> "status=" + ((Transaction) inv.getArgument(0)).getStatus());

            ApprovalRequest req = new ApprovalRequest(); req.setApproved(false);
            transactionService.approve(1L, req, "admin");

            verify(auditLogService).record(eq(AuditLog.EntityType.TRANSACTION), eq(1L), eq(AuditLog.Action.UPDATE),
                    eq(regularUser), eq(medicine), eq(adminUser), eq("status=PENDING"), eq("status=REJECTED"));
        }

        @Test @DisplayName("sets status REJECTED and restores medicineStock")
        void reject_valid_setsRejectedAndRestoresMedicineStock() {
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);
            when(transactionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(transactionMapper.toResponse(any())).thenAnswer(inv -> {
                Transaction t = inv.getArgument(0);
                TransactionResponse r = new TransactionResponse();
                r.setStatus(t.getStatus().name()); return r;
            });

            ApprovalRequest req = new ApprovalRequest(); req.setApproved(false);
            TransactionResponse res = transactionService.approve(1L, req, "admin");

            assertThat(res.getStatus()).isEqualTo("REJECTED");
            verify(medicineStockRepository).save(argThat(i -> i.getQuantity().compareTo(BigDecimal.valueOf(60)) == 0)); // 50+10
        }

        @Test @DisplayName("throws ResourceNotFoundException when transaction not found")
        void approve_txNotFound_throwsResourceNotFound() {
            when(transactionRepository.findById(99L)).thenReturn(Optional.empty());
            ApprovalRequest req = new ApprovalRequest(); req.setApproved(true);

            assertThatThrownBy(() -> transactionService.approve(99L, req, "admin"))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("Transaction").hasMessageContaining("99");
        }

        @Test @DisplayName("throws InvalidStateTransitionException when already APPROVED")
        void approve_alreadyApproved_throwsInvalidStateTransition() {
            pendingTx.setStatus(TransactionStatus.APPROVED);
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            ApprovalRequest req = new ApprovalRequest(); req.setApproved(true);

            assertThatThrownBy(() -> transactionService.approve(1L, req, "admin"))
                    .isInstanceOf(InvalidStateTransitionException.class)
                    .hasMessageContaining("APPROVED");
        }

        @Test @DisplayName("throws InvalidStateTransitionException when already REJECTED")
        void approve_alreadyRejected_throwsInvalidStateTransition() {
            pendingTx.setStatus(TransactionStatus.REJECTED);
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            ApprovalRequest req = new ApprovalRequest(); req.setApproved(false);

            assertThatThrownBy(() -> transactionService.approve(1L, req, "admin"))
                    .isInstanceOf(InvalidStateTransitionException.class)
                    .hasMessageContaining("REJECTED");
        }

        @Test @DisplayName("throws ResourceNotFoundException when admin user not found")
        void approve_adminNotFound_throwsResourceNotFound() {
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(userRepository.findByUsername("ghost-admin")).thenReturn(Optional.empty());
            ApprovalRequest req = new ApprovalRequest(); req.setApproved(true);

            assertThatThrownBy(() -> transactionService.approve(1L, req, "ghost-admin"))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("User").hasMessageContaining("ghost-admin");
        }

        @Test @DisplayName("preserves screenshots after approval")
        void approve_preservesScreenshots() {
            String b64 = Base64.getEncoder().encodeToString("img".getBytes());

            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
            when(transactionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(transactionMapper.toResponse(any())).thenAnswer(inv -> {
                TransactionResponse r = new TransactionResponse();
                r.setScreenshots(List.of(new ScreenshotDto(b64, "image/png")));
                return r;
            });

            ApprovalRequest req = new ApprovalRequest(); req.setApproved(true);
            TransactionResponse res = transactionService.approve(1L, req, "admin");

            assertThat(res.getScreenshots()).hasSize(1);
            assertThat(res.getScreenshots().get(0).getData()).isEqualTo(b64);
        }
    }

    // ── approveBulk() ──────────────────────────────────────────────────

    @Nested @DisplayName("approveBulk()")
    class ApproveBulk {

        private Transaction pendingTx1;
        private Transaction pendingTx2;

        @BeforeEach
        void setup() {
            pendingTx1 = Transaction.builder()
                    .id(1L).submittedBy(regularUser).medicine(medicine)
                    .quantity(BigDecimal.TEN).status(TransactionStatus.PENDING)
                    .notes("First dispatch").build();
            pendingTx1.setSubmittedAt(LocalDateTime.now());

            pendingTx2 = Transaction.builder()
                    .id(2L).submittedBy(regularUser).medicine(medicine)
                    .quantity(BigDecimal.valueOf(5)).status(TransactionStatus.PENDING)
                    .notes("Second dispatch").build();
            pendingTx2.setSubmittedAt(LocalDateTime.now());

            lenient().when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
            lenient().when(transactionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            lenient().when(transactionMapper.toResponse(any())).thenAnswer(inv -> {
                Transaction t = inv.getArgument(0);
                TransactionResponse r = new TransactionResponse();
                r.setId(t.getId()); r.setStatus(t.getStatus().name());
                return r;
            });
        }

        private BulkApprovalRequest.Item item(Long id) {
            BulkApprovalRequest.Item i = new BulkApprovalRequest.Item();
            i.setId(id);
            return i;
        }

        private BulkApprovalRequest.Item item(Long id, Integer newPrice) {
            BulkApprovalRequest.Item i = item(id);
            i.setNewPrice(newPrice);
            return i;
        }

        private BulkApprovalRequest request(boolean approved, BulkApprovalRequest.Item... items) {
            BulkApprovalRequest req = new BulkApprovalRequest();
            req.setApproved(approved);
            req.setItems(List.of(items));
            return req;
        }

        @Test @DisplayName("approves every item and returns a success result for each")
        void approvesEveryPendingItem() {
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx1));
            when(transactionRepository.findById(2L)).thenReturn(Optional.of(pendingTx2));

            List<BulkApprovalResult> results =
                    transactionService.approveBulk(request(true, item(1L), item(2L)), "admin");

            assertThat(results).hasSize(2);
            assertThat(results).allMatch(BulkApprovalResult::isSuccess);
            assertThat(pendingTx1.getStatus()).isEqualTo(TransactionStatus.APPROVED);
            assertThat(pendingTx2.getStatus()).isEqualTo(TransactionStatus.APPROVED);
        }

        @Test @DisplayName("an already-APPROVED item fails without blocking the other items in the batch")
        void oneInvalidTransitionDoesNotBlockOthers() {
            pendingTx2.setStatus(TransactionStatus.APPROVED);
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx1));
            when(transactionRepository.findById(2L)).thenReturn(Optional.of(pendingTx2));

            List<BulkApprovalResult> results =
                    transactionService.approveBulk(request(true, item(1L), item(2L)), "admin");

            BulkApprovalResult result1 = results.stream().filter(r -> r.getId().equals(1L)).findFirst().orElseThrow();
            BulkApprovalResult result2 = results.stream().filter(r -> r.getId().equals(2L)).findFirst().orElseThrow();
            assertThat(result1.isSuccess()).isTrue();
            assertThat(result2.isSuccess()).isFalse();
            assertThat(result2.getError()).contains("APPROVED");
            // The valid item's own state change must still have gone through.
            assertThat(pendingTx1.getStatus()).isEqualTo(TransactionStatus.APPROVED);
        }

        @Test @DisplayName("a non-existent transaction id fails only that item")
        void missingTransactionFailsOnlyThatItem() {
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx1));
            when(transactionRepository.findById(99L)).thenReturn(Optional.empty());

            List<BulkApprovalResult> results =
                    transactionService.approveBulk(request(true, item(1L), item(99L)), "admin");

            BulkApprovalResult result1 = results.stream().filter(r -> r.getId().equals(1L)).findFirst().orElseThrow();
            BulkApprovalResult result99 = results.stream().filter(r -> r.getId().equals(99L)).findFirst().orElseThrow();
            assertThat(result1.isSuccess()).isTrue();
            assertThat(result99.isSuccess()).isFalse();
            assertThat(result99.getError()).contains("99");
        }

        @Test @DisplayName("applies each item's own newPrice override independently")
        void appliesPerItemPriceOverride() {
            Medicine medicine2 = new Medicine();
            medicine2.setId(2L); medicine2.setName("Other Medicine");
            medicine2.setType(Medicine.MedicineType.TABLET); medicine2.setSpecification(500.0);
            medicine2.setPharmaCompany(pharma);
            pendingTx2.setMedicine(medicine2);

            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx1));
            when(transactionRepository.findById(2L)).thenReturn(Optional.of(pendingTx2));
            when(medicineRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            transactionService.approveBulk(request(true, item(1L, 9999), item(2L)), "admin");

            assertThat(medicine.getPrice()).isEqualTo(9999);
            verify(medicineRepository, times(1)).save(any());
        }

        @Test @DisplayName("rejects every item and returns a success result for each, restoring medicineStock")
        void rejectsEveryPendingItem() {
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx1));
            when(transactionRepository.findById(2L)).thenReturn(Optional.of(pendingTx2));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);

            List<BulkApprovalResult> results =
                    transactionService.approveBulk(request(false, item(1L), item(2L)), "admin");

            assertThat(results).hasSize(2);
            assertThat(results).allMatch(BulkApprovalResult::isSuccess);
            assertThat(pendingTx1.getStatus()).isEqualTo(TransactionStatus.REJECTED);
            assertThat(pendingTx2.getStatus()).isEqualTo(TransactionStatus.REJECTED);
            // Both rejections credit medicineStock back: 50 + 10 (tx1) + 5 (tx2) = 65. Both calls
            // mutate and save the SAME mock-returned instance, so assert its final state directly
            // rather than via argThat (which re-evaluates against the live, now-mutated object for
            // every recorded invocation, making "exactly one call matched quantity==65" a false
            // failure — both recorded calls appear to match once the object reaches its final state).
            assertThat(medicineStock.getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(65));
            verify(medicineStockRepository, times(2)).save(medicineStock);
        }

        @Test @DisplayName("a reject batch ignores any newPrice override on its items")
        void rejectBatchIgnoresNewPrice() {
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx1));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);

            transactionService.approveBulk(request(false, item(1L, 9999)), "admin");

            // Rejecting never touches the medicine catalogue price at all — newPrice only
            // applies on the approve branch.
            verify(medicineRepository, never()).save(any());
        }

        @Test @DisplayName("an already-REJECTED item fails without blocking a valid reject in the same batch")
        void oneAlreadyRejectedDoesNotBlockOthers() {
            pendingTx2.setStatus(TransactionStatus.REJECTED);
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx1));
            when(transactionRepository.findById(2L)).thenReturn(Optional.of(pendingTx2));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);

            List<BulkApprovalResult> results =
                    transactionService.approveBulk(request(false, item(1L), item(2L)), "admin");

            BulkApprovalResult result1 = results.stream().filter(r -> r.getId().equals(1L)).findFirst().orElseThrow();
            BulkApprovalResult result2 = results.stream().filter(r -> r.getId().equals(2L)).findFirst().orElseThrow();
            assertThat(result1.isSuccess()).isTrue();
            assertThat(result2.isSuccess()).isFalse();
            assertThat(result2.getError()).contains("REJECTED");
            assertThat(pendingTx1.getStatus()).isEqualTo(TransactionStatus.REJECTED);
        }
    }

    // ── deleteTransaction() ───────────────────────────────────────────

    @Nested @DisplayName("deleteTransaction()")
    class DeleteTransaction {

        private Transaction pendingTx;

        @BeforeEach
        void setup() {
            pendingTx = Transaction.builder()
                    .id(1L).submittedBy(regularUser).medicine(medicine)
                    .quantity(BigDecimal.TEN).status(TransactionStatus.PENDING)
                    .notes("Clinic dispatch confirmed")
                    .medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK)
                    .build();
            pendingTx.setSubmittedAt(LocalDateTime.now());
        }

        @Test @DisplayName("deletes PENDING transaction and restores medicineStock")
        void delete_pendingTx_restoresMedicineStockAndDeletes() {
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);

            transactionService.deleteTransaction(1L, "admin");

            verify(medicineStockRepository).save(argThat(i -> i.getQuantity().compareTo(BigDecimal.valueOf(60)) == 0)); // 50+10
            verify(transactionRepository).delete(pendingTx);
        }

        @Test @DisplayName("deletes APPROVED transaction and restores medicineStock")
        void delete_approvedTx_restoresMedicineStockAndDeletes() {
            pendingTx.setStatus(TransactionStatus.APPROVED);
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);

            transactionService.deleteTransaction(1L, "admin");

            verify(medicineStockRepository).save(argThat(i -> i.getQuantity().compareTo(BigDecimal.valueOf(60)) == 0));
            verify(transactionRepository).delete(pendingTx);
        }

        @Test @DisplayName("records a DELETE audit entry performed by the admin, snapshotted before deletion")
        void delete_recordsDeleteAuditLog() {
            pendingTx.setStatus(TransactionStatus.REJECTED);
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
            when(auditLogService.snapshotTransaction(pendingTx)).thenReturn("before-delete");

            transactionService.deleteTransaction(1L, "admin");

            var order = inOrder(auditLogService, transactionRepository);
            order.verify(auditLogService).record(eq(AuditLog.EntityType.TRANSACTION), eq(1L), eq(AuditLog.Action.DELETE),
                    eq(regularUser), eq(medicine), eq(adminUser), eq("before-delete"), isNull());
            order.verify(transactionRepository).delete(pendingTx);
        }

        @Test @DisplayName("deletes REJECTED transaction without restoring medicineStock")
        void delete_rejectedTx_doesNotRestoreMedicineStock() {
            pendingTx.setStatus(TransactionStatus.REJECTED);
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));

            transactionService.deleteTransaction(1L, "admin");

            verify(medicineStockRepository, never()).save(any());
            verify(transactionRepository).delete(pendingTx);
        }

        @Test @DisplayName("throws ResourceNotFoundException when transaction not found")
        void delete_notFound_throwsResourceNotFound() {
            when(transactionRepository.findById(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> transactionService.deleteTransaction(99L, "admin"))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("Transaction").hasMessageContaining("99");
        }
    }

    // ── deleteOwnPending() ────────────────────────────────────────────

    @Nested @DisplayName("deleteOwnPending()")
    class DeleteOwnPending {

        private Transaction pendingTx;

        @BeforeEach
        void setup() {
            pendingTx = Transaction.builder()
                    .id(1L).submittedBy(regularUser).medicine(medicine)
                    .quantity(BigDecimal.TEN).status(TransactionStatus.PENDING)
                    .notes("Clinic dispatch confirmed")
                    .medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK)
                    .build();
            pendingTx.setSubmittedAt(LocalDateTime.now());
        }

        @Test @DisplayName("owner deletes their own PENDING transaction and medicineStock is restored")
        void delete_ownPendingTx_restoresMedicineStockAndDeletes() {
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenReturn(medicineStock);

            transactionService.deleteOwnPending(1L, "john.doe");

            verify(medicineStockRepository).save(argThat(i -> i.getQuantity().compareTo(BigDecimal.valueOf(60)) == 0)); // 50+10
            verify(transactionRepository).delete(pendingTx);
            verify(auditLogService).record(eq(AuditLog.EntityType.TRANSACTION), eq(1L), eq(AuditLog.Action.DELETE),
                    eq(regularUser), eq(medicine), eq(regularUser), any(), isNull());
        }

        @Test @DisplayName("throws AccessDeniedException when the transaction belongs to another user")
        void delete_notOwner_throwsAccessDenied() {
            User otherUser = new User();
            otherUser.setId(99L); otherUser.setUsername("jane.doe");

            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(userRepository.findByUsername("jane.doe")).thenReturn(Optional.of(otherUser));

            assertThatThrownBy(() -> transactionService.deleteOwnPending(1L, "jane.doe"))
                    .isInstanceOf(AccessDeniedException.class);
            verify(transactionRepository, never()).delete(any());
            verify(medicineStockRepository, never()).save(any());
        }

        @Test @DisplayName("throws InvalidStateTransitionException when transaction is APPROVED")
        void delete_approvedTx_throwsInvalidStateTransition() {
            pendingTx.setStatus(TransactionStatus.APPROVED);
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));

            assertThatThrownBy(() -> transactionService.deleteOwnPending(1L, "john.doe"))
                    .isInstanceOf(InvalidStateTransitionException.class)
                    .hasMessageContaining("APPROVED");
            verify(transactionRepository, never()).delete(any());
        }

        @Test @DisplayName("throws InvalidStateTransitionException when transaction is REJECTED")
        void delete_rejectedTx_throwsInvalidStateTransition() {
            pendingTx.setStatus(TransactionStatus.REJECTED);
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(userRepository.findByUsername("john.doe")).thenReturn(Optional.of(regularUser));

            assertThatThrownBy(() -> transactionService.deleteOwnPending(1L, "john.doe"))
                    .isInstanceOf(InvalidStateTransitionException.class)
                    .hasMessageContaining("REJECTED");
            verify(transactionRepository, never()).delete(any());
        }

        @Test @DisplayName("throws ResourceNotFoundException when transaction not found")
        void delete_notFound_throwsResourceNotFound() {
            when(transactionRepository.findById(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> transactionService.deleteOwnPending(99L, "john.doe"))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("Transaction").hasMessageContaining("99");
        }

        @Test @DisplayName("throws ResourceNotFoundException when acting user not found")
        void delete_userNotFound_throwsResourceNotFound() {
            when(transactionRepository.findById(1L)).thenReturn(Optional.of(pendingTx));
            when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());

            assertThatThrownBy(() -> transactionService.deleteOwnPending(1L, "ghost"))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("User").hasMessageContaining("ghost");
        }
    }

    // ── updateTransaction() ───────────────────────────────────────────

    @Nested @DisplayName("updateTransaction()")
    class UpdateTransaction {

        private Transaction existingTx;
        private MedicineStock regularStock;
        private MedicineStock adminStock;

        @BeforeEach
        void setup() {
            existingTx = Transaction.builder()
                    .id(1L).submittedBy(regularUser).medicine(medicine)
                    .quantity(BigDecimal.valueOf(5)).status(TransactionStatus.PENDING)
                    .medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK)
                    .notes("Original notes here at dispatch").build();
            existingTx.setSubmittedAt(LocalDateTime.now());

            regularStock = MedicineStock.builder()
                    .id(1L).user(regularUser).medicine(medicine)
                    .quantity(BigDecimal.valueOf(20))
                    .medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK).build();
            adminStock = MedicineStock.builder()
                    .id(2L).user(regularUser).medicine(medicine)
                    .quantity(BigDecimal.valueOf(10))
                    .medicineStockType(MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK).build();

            lenient().when(transactionRepository.findById(1L)).thenReturn(Optional.of(existingTx));
            lenient().when(transactionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            lenient().when(transactionMapper.toResponse(any())).thenAnswer(inv -> {
                Transaction t = inv.getArgument(0);
                TransactionResponse r = new TransactionResponse();
                r.setNotes(t.getNotes());
                r.setQuantity(t.getQuantity());
                r.setMedicineStockType(t.getMedicineStockType().name());
                return r;
            });
        }

        @Test @DisplayName("updates notes and returns updated response")
        void notesOnly_savesAndReturns() {
            TransactionResponse res = transactionService.updateTransaction(
                    1L, "Updated notes for this record", null, null, null, null, List.of(), null, null, null, "admin");

            assertThat(res.getNotes()).isEqualTo("Updated notes for this record");
            verify(transactionRepository).save(argThat(t -> "Updated notes for this record".equals(t.getNotes())));
        }

        @Test @DisplayName("a quantity edit on an active dispatch is checked for negative stock; a notes-only edit is not")
        void quantityEditCheckedForNegativeStock() {
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(regularStock));

            transactionService.updateTransaction(
                    1L, "Notes only correction", null, null, null, null, List.of(), null, null, null, "admin");
            verifyNoInteractions(negativeStockAuditor);

            transactionService.updateTransaction(
                    1L, "Correcting quantity up", BigDecimal.valueOf(80), null, null, null, List.of(), null, null, null, "admin");
            verify(negativeStockAuditor).check(eq(regularUser), eq(medicine),
                    eq(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK),
                    eq(AuditLog.EntityType.TRANSACTION), eq(1L), eq(adminUser), any());
        }

        @Test @DisplayName("records an UPDATE audit log entry with old and new snapshots")
        void recordsUpdateAuditLog() {
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(regularStock));

            transactionService.updateTransaction(
                    1L, "Correcting quantity", BigDecimal.valueOf(8), null, null, null, List.of(), null, null, null, "admin");

            ArgumentCaptor<AuditLog.EntityType> entityType = ArgumentCaptor.forClass(AuditLog.EntityType.class);
            verify(auditLogService).record(
                    entityType.capture(), eq(1L), eq(AuditLog.Action.UPDATE),
                    eq(regularUser), eq(medicine), eq(adminUser), any(), any());
            assertThat(entityType.getValue()).isEqualTo(AuditLog.EntityType.TRANSACTION);
        }

        @Test @DisplayName("throws ResourceNotFoundException when transaction not found")
        void notFound_throwsResourceNotFound() {
            when(transactionRepository.findById(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> transactionService.updateTransaction(
                    99L, "Valid note here", null, null, null, null, List.of(), null, null, null, "admin"))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("Transaction").hasMessageContaining("99");
        }

        @Test @DisplayName("throws IllegalArgumentException when notes are blank")
        void blankNotes_throwsIllegalArgument() {
            assertThatThrownBy(() -> transactionService.updateTransaction(
                    1L, "   ", null, null, null, null, List.of(), null, null, null, "admin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("adjustment note is required");
        }

        @Test @DisplayName("throws IllegalArgumentException when notes are too short")
        void tooShortNotes_throwsIllegalArgument() {
            assertThatThrownBy(() -> transactionService.updateTransaction(
                    1L, "Hi", null, null, null, null, List.of(), null, null, null, "admin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("5 and 500");
        }

        @Test @DisplayName("notes is still required even when only quantity/stock type change")
        void notesRequired_evenForQuantityOnlyEdit() {
            assertThatThrownBy(() -> transactionService.updateTransaction(
                    1L, "", BigDecimal.valueOf(8), null, null, null, List.of(), null, null, null, "admin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("adjustment note is required");
        }

        @Test @DisplayName("throws IllegalArgumentException for a quantity below 0.1")
        void quantityTooLow_throwsIllegalArgument() {
            assertThatThrownBy(() -> transactionService.updateTransaction(
                    1L, "Correcting a data entry mistake", BigDecimal.valueOf(0.05), null, null, null, List.of(), null, null, null, "admin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("at least 0.1");
        }

        @Test @DisplayName("PENDING: quantity change reconciles the same stock bucket")
        void pendingQuantityChange_reconcilesSameBucket() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(regularStock));

            transactionService.updateTransaction(
                    1L, "Corrected quantity after recount", BigDecimal.valueOf(8), null, null, null, List.of(), null, null, null, "admin");

            // Original submit reserved 5; now reserving 8 -> credit back 5, debit 8 -> net -3 from 20.
            verify(medicineStockRepository).save(argThat(s -> s.getQuantity().compareTo(BigDecimal.valueOf(17)) == 0));
            assertThat(existingTx.getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(8));
        }

        @Test @DisplayName("APPROVED: quantity change still reconciles stock (not just PENDING)")
        void approvedQuantityChange_reconcilesSameBucket() {
            existingTx.setStatus(TransactionStatus.APPROVED);
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(regularStock));

            transactionService.updateTransaction(
                    1L, "Admin approved the wrong quantity, correcting", BigDecimal.valueOf(3), null, null, null, List.of(), null, null, null, "admin");

            // Original reserved 5; now reserving 3 -> credit back 5, debit 3 -> net +2 on 20 -> 22.
            verify(medicineStockRepository).save(argThat(s -> s.getQuantity().compareTo(BigDecimal.valueOf(22)) == 0));
        }

        @Test @DisplayName("REJECTED: quantity change does NOT touch medicineStock (already reversed)")
        void rejectedQuantityChange_doesNotReconcile() {
            existingTx.setStatus(TransactionStatus.REJECTED);

            transactionService.updateTransaction(
                    1L, "Correcting the record after rejection", BigDecimal.valueOf(8), null, null, null, List.of(), null, null, null, "admin");

            verify(medicineStockRepository, never()).findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any());
            verify(medicineStockRepository, never()).save(any());
            assertThat(existingTx.getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(8));
        }

        @Test @DisplayName("stock type change moves the reservation between buckets, creating the target if needed")
        void stockTypeChange_movesReservationBetweenBuckets() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(regularStock));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK))
                    .thenReturn(Optional.empty());

            transactionService.updateTransaction(
                    1L, "This was actually an admin-stock dispatch", null, "ADMIN_MEDICINE_STOCK", null, null, List.of(), null, null, null, "admin");

            verify(medicineStockRepository).save(argThat(s ->
                    s.getMedicineStockType() == MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK
                            && s.getQuantity().compareTo(BigDecimal.valueOf(25)) == 0)); // 20 + 5 credited back
            verify(medicineStockRepository).save(argThat(s ->
                    s.getMedicineStockType() == MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK
                            && s.getQuantity().compareTo(BigDecimal.valueOf(-5)) == 0)); // 0 - 5, newly created
            assertThat(existingTx.getMedicineStockType()).isEqualTo(MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK);
        }

        // ── userId / medicineId ────────────────────────────────────────────

        @Test @DisplayName("changing userId moves the reservation to the new user's bucket, creating it if needed")
        void userIdChange_movesReservationToNewUsersBucket() {
            User otherUser = new User();
            otherUser.setId(99L); otherUser.setUsername("jane.doe"); otherUser.setRole(User.Role.USER);
            when(userRepository.findById(99L)).thenReturn(Optional.of(otherUser));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(regularStock));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    99L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.empty());

            transactionService.updateTransaction(
                    1L, "This was actually dispatched to jane, not john", null, null, null, null, List.of(), null, 99L, null, "admin");

            verify(medicineStockRepository).save(argThat(s ->
                    s.getUser() == regularUser && s.getQuantity().compareTo(BigDecimal.valueOf(25)) == 0)); // 20 + 5 credited back
            verify(medicineStockRepository).save(argThat(s ->
                    s.getUser() == otherUser && s.getQuantity().compareTo(BigDecimal.valueOf(-5)) == 0)); // 0 - 5, newly created
            assertThat(existingTx.getSubmittedBy()).isEqualTo(otherUser);
        }

        @Test @DisplayName("changing userId to an ADMIN-role user is rejected")
        void userIdChange_toAdminUser_throwsIllegalArgument() {
            User admin = new User();
            admin.setId(50L); admin.setUsername("admin"); admin.setRole(User.Role.ADMIN);
            when(userRepository.findById(50L)).thenReturn(Optional.of(admin));

            assertThatThrownBy(() -> transactionService.updateTransaction(
                    1L, "Trying to re-point this at the admin account", null, null, null, null, List.of(), null, 50L, null, "admin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Admin user cannot hold medicine stock");
            verify(medicineStockRepository, never()).save(any());
        }

        @Test @DisplayName("changing userId to a non-existent user throws ResourceNotFoundException")
        void userIdChange_userNotFound_throwsResourceNotFound() {
            when(userRepository.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> transactionService.updateTransaction(
                    1L, "Trying to re-point this at a ghost user", null, null, null, null, List.of(), null, 999L, null, "admin"))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("User").hasMessageContaining("999");
        }

        @Test @DisplayName("passing the current userId again is a no-op — no stock reconciliation, no lookup")
        void userIdChange_sameAsCurrentValue_isNoOp() {
            transactionService.updateTransaction(
                    1L, "Re-confirming this is the right user", null, null, null, null, List.of(), null, 1L, null, "admin");

            // userId equals the current value, so the re-point lookup short-circuits — but
            // userRepository.findByUsername() is still called separately to attribute the audit log.
            verify(userRepository, never()).findById(any());
            verify(medicineStockRepository, never()).save(any());
            assertThat(existingTx.getSubmittedBy()).isEqualTo(regularUser);
        }

        @Test @DisplayName("changing medicineId moves the reservation to the new medicine's bucket, creating it if needed")
        void medicineIdChange_movesReservationToNewMedicinesBucket() {
            Medicine otherMedicine = new Medicine();
            otherMedicine.setId(2L); otherMedicine.setName("FIP Shield Tablet");
            otherMedicine.setType(Medicine.MedicineType.TABLET); otherMedicine.setSpecification(25.0);
            when(medicineRepository.findById(2L)).thenReturn(Optional.of(otherMedicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(regularStock));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 2L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.empty());

            transactionService.updateTransaction(
                    1L, "This was actually the tablet form, not the vial", null, null, null, null, List.of(), null, null, 2L, "admin");

            verify(medicineStockRepository).save(argThat(s ->
                    s.getMedicine() == medicine && s.getQuantity().compareTo(BigDecimal.valueOf(25)) == 0)); // 20 + 5 credited back
            verify(medicineStockRepository).save(argThat(s ->
                    s.getMedicine() == otherMedicine && s.getQuantity().compareTo(BigDecimal.valueOf(-5)) == 0)); // 0 - 5, newly created
            assertThat(existingTx.getMedicine()).isEqualTo(otherMedicine);
        }

        @Test @DisplayName("changing medicineId to a non-existent medicine throws ResourceNotFoundException")
        void medicineIdChange_medicineNotFound_throwsResourceNotFound() {
            when(medicineRepository.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> transactionService.updateTransaction(
                    1L, "Trying to re-point this at a ghost medicine", null, null, null, null, List.of(), null, null, 999L, "admin"))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("Medicine").hasMessageContaining("999");
        }

        @Test @DisplayName("passing the current medicineId again is a no-op — no stock reconciliation, no lookup")
        void medicineIdChange_sameAsCurrentValue_isNoOp() {
            transactionService.updateTransaction(
                    1L, "Re-confirming this is the right medicine", null, null, null, null, List.of(), null, null, 1L, "admin");

            verifyNoInteractions(medicineRepository);
            verify(medicineStockRepository, never()).save(any());
            assertThat(existingTx.getMedicine()).isEqualTo(medicine);
        }

        @Test @DisplayName("REJECTED: changing userId does NOT touch medicineStock (already reversed)")
        void userIdChange_rejectedTx_doesNotReconcile() {
            existingTx.setStatus(TransactionStatus.REJECTED);
            User otherUser = new User();
            otherUser.setId(99L); otherUser.setUsername("jane.doe"); otherUser.setRole(User.Role.USER);
            when(userRepository.findById(99L)).thenReturn(Optional.of(otherUser));

            transactionService.updateTransaction(
                    1L, "Correcting the submitter after rejection", null, null, null, null, List.of(), null, 99L, null, "admin");

            verify(medicineStockRepository, never()).save(any());
            assertThat(existingTx.getSubmittedBy()).isEqualTo(otherUser);
        }

        @Test @DisplayName("stock type change into an existing bucket debits from it, not a fresh zero")
        void stockTypeChange_intoExistingBucket() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(regularStock));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK))
                    .thenReturn(Optional.of(adminStock));

            transactionService.updateTransaction(
                    1L, "Reassigning to the existing admin-stock bucket", null, "ADMIN_MEDICINE_STOCK", null, null, List.of(), null, null, null, "admin");

            verify(medicineStockRepository).save(argThat(s ->
                    s.getMedicineStockType() == MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK
                            && s.getQuantity().compareTo(BigDecimal.valueOf(5)) == 0)); // 10 - 5
        }

        @Test @DisplayName("no reconciliation when neither quantity nor stock type actually changed")
        void unchangedQuantityAndType_noReconciliation() {
            transactionService.updateTransaction(
                    1L, "Just fixing a typo in the notes", BigDecimal.valueOf(5),
                    "REGULAR_MEDICINE_STOCK", null, null, List.of(), null, null, null, "admin");

            verify(medicineStockRepository, never()).findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any());
        }

        @Test @DisplayName("provided pricePerUnit updates the transaction's recorded price")
        void providedPricePerUnit_updatesRecordedPrice() {
            existingTx.setPricePerUnit(4000);

            transactionService.updateTransaction(
                    1L, "Correcting the recorded price", null, null, 4500, null, List.of(), null, null, null, "admin");

            assertThat(existingTx.getPricePerUnit()).isEqualTo(4500);
        }

        @Test @DisplayName("omitting pricePerUnit leaves the existing price unchanged")
        void omittedPricePerUnit_leavesExistingUnchanged() {
            existingTx.setPricePerUnit(4000);

            transactionService.updateTransaction(
                    1L, "No price change here", null, null, null, null, List.of(), null, null, null, "admin");

            assertThat(existingTx.getPricePerUnit()).isEqualTo(4000);
        }

        @Test @DisplayName("throws IllegalArgumentException for a zero or negative pricePerUnit")
        void nonPositivePricePerUnit_throwsIllegalArgument() {
            assertThatThrownBy(() -> transactionService.updateTransaction(
                    1L, "Trying to set a bad price", null, null, 0, null, List.of(), null, null, null, "admin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("must be positive");

            assertThatThrownBy(() -> transactionService.updateTransaction(
                    1L, "Trying to set a bad price", null, null, -100, null, List.of(), null, null, null, "admin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("must be positive");
        }

        @Test @DisplayName("omitting screenshots leaves the existing ones unchanged")
        void omittedScreenshots_leavesExistingUnchanged() {
            existingTx.getScreenshots().add(TransactionScreenshot.builder()
                    .transaction(existingTx).data("original").mimeType("image/png").displayOrder(0).build());

            transactionService.updateTransaction(1L, "No screenshot change here", null, null, null, null, List.of(), null, null, null, "admin");

            assertThat(existingTx.getScreenshots()).hasSize(1);
            assertThat(existingTx.getScreenshots().get(0).getData()).isEqualTo("original");
        }

        @Test @DisplayName("providing screenshots replaces the existing set entirely")
        void providedScreenshots_replaceExistingSet() {
            existingTx.getScreenshots().add(TransactionScreenshot.builder()
                    .transaction(existingTx).data("old-one").mimeType("image/png").displayOrder(0).build());
            existingTx.getScreenshots().add(TransactionScreenshot.builder()
                    .transaction(existingTx).data("old-two").mimeType("image/png").displayOrder(1).build());

            transactionService.updateTransaction(1L, "Replacing with the correct screenshot", null, null, null, null,
                    List.<String[]>of(new String[]{"new-data", "image/jpeg"}), null, null, null, "admin");

            assertThat(existingTx.getScreenshots()).hasSize(1);
            assertThat(existingTx.getScreenshots().get(0).getData()).isEqualTo("new-data");
            assertThat(existingTx.getScreenshots().get(0).getMimeType()).isEqualTo("image/jpeg");
        }

        @Test @DisplayName("providing multiple screenshots replaces the set in order")
        void providedMultipleScreenshots_replaceInOrder() {
            transactionService.updateTransaction(1L, "Adding two corrected screenshots", null, null, null, null,
                    List.of(new String[]{"first", "image/png"}, new String[]{"second", "image/jpeg"}), null, null, null, "admin");

            assertThat(existingTx.getScreenshots()).hasSize(2);
            assertThat(existingTx.getScreenshots().get(0).getData()).isEqualTo("first");
            assertThat(existingTx.getScreenshots().get(0).getDisplayOrder()).isEqualTo(0);
            assertThat(existingTx.getScreenshots().get(1).getData()).isEqualTo("second");
            assertThat(existingTx.getScreenshots().get(1).getDisplayOrder()).isEqualTo(1);
        }

        // ── paymentStatus ────────────────────────────────────────────────

        @Test @DisplayName("updates paymentStatus on a PENDING transaction")
        void paymentStatus_pending_updates() {
            transactionService.updateTransaction(
                    1L, "Marking as unpaid pending follow-up", null, null, null, null, List.of(), "UNPAID", null, null, "admin");

            assertThat(existingTx.getPaymentStatus()).isEqualTo(Transaction.PaymentStatus.UNPAID);
        }

        @Test @DisplayName("updates paymentStatus on an already-APPROVED transaction — not gated by status like quantity/stock-type")
        void paymentStatus_approved_stillUpdates() {
            existingTx.setStatus(TransactionStatus.APPROVED);

            transactionService.updateTransaction(
                    1L, "Payment settled after approval", null, null, null, null, List.of(), "PAID", null, null, "admin");

            assertThat(existingTx.getPaymentStatus()).isEqualTo(Transaction.PaymentStatus.PAID);
            // Must not have touched medicineStock — a pure payment-status correction, no quantity/type change.
            verify(medicineStockRepository, never()).save(any());
        }

        @Test @DisplayName("updates paymentStatus on a REJECTED transaction too")
        void paymentStatus_rejected_stillUpdates() {
            existingTx.setStatus(TransactionStatus.REJECTED);

            transactionService.updateTransaction(
                    1L, "Correcting payment status after rejection", null, null, null, null, List.of(), "PARTIAL_PAYMENT", null, null, "admin");

            assertThat(existingTx.getPaymentStatus()).isEqualTo(Transaction.PaymentStatus.PARTIAL_PAYMENT);
        }

        @Test @DisplayName("omitting paymentStatus leaves the existing value unchanged")
        void paymentStatus_omitted_leavesUnchanged() {
            existingTx.setPaymentStatus(Transaction.PaymentStatus.UNPAID);

            transactionService.updateTransaction(
                    1L, "Only fixing the notes here", null, null, null, null, List.of(), null, null, null, "admin");

            assertThat(existingTx.getPaymentStatus()).isEqualTo(Transaction.PaymentStatus.UNPAID);
        }

        @Test @DisplayName("an unrecognized paymentStatus value falls back to PAID rather than rejecting the edit")
        void paymentStatus_invalidValue_fallsBackToPaid() {
            existingTx.setPaymentStatus(Transaction.PaymentStatus.UNPAID);

            transactionService.updateTransaction(
                    1L, "Trying to set a bogus payment status", null, null, null, null, List.of(), "GARBAGE", null, null, "admin");

            assertThat(existingTx.getPaymentStatus()).isEqualTo(Transaction.PaymentStatus.PAID);
        }

        @Test @DisplayName("paymentStatus change alongside a quantity change still reconciles stock for the quantity change")
        void paymentStatus_withQuantityChange_bothApplied() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    1L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(regularStock));

            transactionService.updateTransaction(
                    1L, "Correcting quantity and marking unpaid", BigDecimal.valueOf(8), null, null, null, List.of(), "UNPAID", null, null, "admin");

            assertThat(existingTx.getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(8));
            assertThat(existingTx.getPaymentStatus()).isEqualTo(Transaction.PaymentStatus.UNPAID);
            verify(medicineStockRepository).save(argThat(s -> s.getQuantity().compareTo(BigDecimal.valueOf(17)) == 0));
        }
    }
}
