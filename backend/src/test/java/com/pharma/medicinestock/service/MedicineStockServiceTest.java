package com.pharma.medicinestock.service;

import com.pharma.medicinestock.dto.AdjustMedicineStockRequest;
import com.pharma.medicinestock.dto.MedicineStockAdjustmentResponse;
import com.pharma.medicinestock.dto.MedicineStockResponse;
import com.pharma.medicinestock.dto.UpdateMedicineStockAdjustmentRequest;
import com.pharma.medicinestock.entity.*;
import com.pharma.medicinestock.exception.InsufficientMedicineStockException;
import com.pharma.medicinestock.exception.ResourceNotFoundException;
import com.pharma.medicinestock.repository.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("MedicineStockService")
class MedicineStockServiceTest {

    @Mock MedicineStockRepository medicineStockRepository;
    @Mock MedicineStockAdjustmentRepository medicineStockAdjustmentRepository;
    @Mock UserRepository userRepository;
    @Mock MedicineRepository medicineRepository;
    @Mock CurrentStockCalculator currentStockCalculator;
    @Mock AuditLogService auditLogService;
    @Mock NegativeStockAuditor negativeStockAuditor;

    @InjectMocks MedicineStockService medicineStockService;

    private User user;
    private User adminUser;
    private Medicine medicine;
    private PharmaCompany pharma;
    private MedicineStock medicineStock;

    @BeforeEach
    void setUp() {
        pharma = PharmaCompany.builder().id(1L).name("Shield FX").build();

        medicine = Medicine.builder()
                .id(1L).name("Shield FX Vial 10 ml")
                .type(Medicine.MedicineType.VIAL)
                .specification(10.0).concentrationMgPerMl(20.0)
                .price(4000).pharmaCompany(pharma).active(true).build();

        user = User.builder().id(2L).username("john.doe").role(User.Role.USER)
                .active(true).email("j@j.com").fullName("John Doe").password("hashed").build();

        adminUser = User.builder().id(1L).username("admin").role(User.Role.ADMIN)
                .active(true).email("a@a.com").fullName("Admin User").password("hashed").build();

        medicineStock = MedicineStock.builder()
                .id(10L).user(user).medicine(medicine).quantity(BigDecimal.valueOf(50))
                .medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK).build();

        // Default passthrough so adjustMedicineStock()'s use of the saved adjustment's id for the
        // audit-log entry doesn't NPE in tests that don't otherwise care about the saved value.
        lenient().when(medicineStockAdjustmentRepository.save(any()))
                .thenAnswer(i -> i.getArgument(0));
    }

    private AdjustMedicineStockRequest addReq(int qty) {
        AdjustMedicineStockRequest r = new AdjustMedicineStockRequest();
        r.setUserId(2L); r.setMedicineId(1L); r.setQuantity(BigDecimal.valueOf(qty));
        r.setAdjustmentType("ADD"); r.setNote("Adding stock for test");
        return r;
    }

    private AdjustMedicineStockRequest reduceReq(int qty) {
        AdjustMedicineStockRequest r = new AdjustMedicineStockRequest();
        r.setUserId(2L); r.setMedicineId(1L); r.setQuantity(BigDecimal.valueOf(qty));
        r.setAdjustmentType("REDUCE"); r.setNote("Reducing stock for test");
        return r;
    }

    // ── adjustMedicineStock ────────────────────────────────────────────────────

    @Nested
    @DisplayName("adjustMedicineStock")
    class AdjustMedicineStock {

        @Test
        @DisplayName("ADD increases quantity and returns updated response")
        void addIncreasesQuantity() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));

            MedicineStockResponse result = medicineStockService.adjustMedicineStock(addReq(10), "admin");

            assertThat(result.getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(60));
        }

        @Test
        @DisplayName("REDUCE decreases quantity and returns updated response")
        void reduceDecreasesQuantity() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));

            MedicineStockResponse result = medicineStockService.adjustMedicineStock(reduceReq(20), "admin");

            assertThat(result.getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(30));
        }

        @Test
        @DisplayName("a REDUCE is checked for leaving the bucket negative; an ADD is not")
        void reduceIsCheckedForNegativeStock() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));

            medicineStockService.adjustMedicineStock(addReq(10), "admin");
            verifyNoInteractions(negativeStockAuditor);

            medicineStockService.adjustMedicineStock(reduceReq(20), "admin");
            verify(negativeStockAuditor).check(eq(user), eq(medicine),
                    eq(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK),
                    eq(AuditLog.EntityType.MEDICINE_STOCK_ADJUSTMENT), any(), eq(adminUser), any());
        }

        @Test
        @DisplayName("creates new MedicineStock record when none exists for user+medicine+type")
        void createsNewMedicineStockWhenNotFound() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.empty());
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.empty());

            MedicineStockResponse result = medicineStockService.adjustMedicineStock(addReq(5), "admin");

            assertThat(result.getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(5));
        }

        @Test
        @DisplayName("throws ResourceNotFoundException when user not found")
        void throwsWhenUserNotFound() {
            when(userRepository.findById(999L)).thenReturn(Optional.empty());
            AdjustMedicineStockRequest req = addReq(5);
            req.setUserId(999L);

            assertThatThrownBy(() -> medicineStockService.adjustMedicineStock(req, "admin"))
                    .isInstanceOf(ResourceNotFoundException.class);

            verifyNoInteractions(medicineStockRepository, medicineRepository);
        }

        @Test
        @DisplayName("throws IllegalArgumentException when target user is ADMIN")
        void throwsWhenTargetUserIsAdmin() {
            when(userRepository.findById(1L)).thenReturn(Optional.of(adminUser));
            AdjustMedicineStockRequest req = addReq(5);
            req.setUserId(1L);

            assertThatThrownBy(() -> medicineStockService.adjustMedicineStock(req, "admin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Admin user cannot hold medicine stock");
        }

        @Test
        @DisplayName("throws ResourceNotFoundException when medicine not found")
        void throwsWhenMedicineNotFound() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(999L)).thenReturn(Optional.empty());
            AdjustMedicineStockRequest req = addReq(5);
            req.setMedicineId(999L);

            assertThatThrownBy(() -> medicineStockService.adjustMedicineStock(req, "admin"))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        @Test
        @DisplayName("throws InsufficientMedicineStockException when reducing below available quantity")
        void throwsInsufficientMedicineStock() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock)); // quantity = 50

            assertThatThrownBy(() -> medicineStockService.adjustMedicineStock(reduceReq(100), "admin"))
                    .isInstanceOf(InsufficientMedicineStockException.class);
        }

        @Test
        @DisplayName("does not throw when reducing exactly the available quantity")
        void doesNotThrowWhenReducingExactAmount() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock)); // quantity = 50
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.empty());

            MedicineStockResponse result = medicineStockService.adjustMedicineStock(reduceReq(50), "admin");

            assertThat(result.getQuantity()).isEqualByComparingTo(BigDecimal.ZERO);
        }

        @Test
        @DisplayName("saves MedicineStockAdjustment audit record with correct values")
        void savesAuditRecord() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));

            medicineStockService.adjustMedicineStock(addReq(7), "admin");

            verify(medicineStockAdjustmentRepository).save(argThat(adj ->
                    adj.getQuantity().compareTo(BigDecimal.valueOf(7)) == 0 &&
                    "ADD".equals(adj.getAdjustmentType()) &&
                    adj.getUser().getId().equals(2L) &&
                    adj.getMedicine().getId().equals(1L)
            ));
        }

        @Test
        @DisplayName("records a CREATE audit log entry for the new adjustment")
        void recordsCreateAuditLog() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));

            medicineStockService.adjustMedicineStock(addReq(7), "admin");

            verify(auditLogService).record(
                    eq(AuditLog.EntityType.MEDICINE_STOCK_ADJUSTMENT), any(), eq(AuditLog.Action.CREATE),
                    eq(user), eq(medicine), eq(adminUser), isNull(), any());
        }

        @Test
        @DisplayName("uses custom adjustmentDate when provided instead of now")
        void usesCustomAdjustmentDate() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.empty());

            AdjustMedicineStockRequest req = addReq(5);
            req.setAdjustmentDate(LocalDate.of(2026, 1, 15));

            medicineStockService.adjustMedicineStock(req, "admin");

            verify(medicineStockAdjustmentRepository).save(argThat(adj ->
                    adj.getAdjustedAt().toLocalDate().equals(LocalDate.of(2026, 1, 15))
            ));
        }

        @Test
        @DisplayName("records inTransit=true in audit record")
        void recordsInTransitTrue() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.empty());

            AdjustMedicineStockRequest req = addReq(5);
            req.setInTransit(true);

            medicineStockService.adjustMedicineStock(req, "admin");

            verify(medicineStockAdjustmentRepository).save(argThat(MedicineStockAdjustment::isInTransit));
        }

        @Test
        @DisplayName("records internalMovement=true in audit record")
        void recordsInternalMovementTrue() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.empty());

            AdjustMedicineStockRequest req = addReq(5);
            req.setInternalMovement(true);

            medicineStockService.adjustMedicineStock(req, "admin");

            verify(medicineStockAdjustmentRepository).save(argThat(MedicineStockAdjustment::isInternalMovement));
        }

        @Test
        @DisplayName("stores ADMIN_MEDICINE_STOCK type when specified in request")
        void storesAdminStockType() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    eq(2L), eq(1L), eq(MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK)))
                    .thenReturn(Optional.empty());
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.empty());

            AdjustMedicineStockRequest req = addReq(5);
            req.setMedicineStockType("ADMIN_MEDICINE_STOCK");

            MedicineStockResponse result = medicineStockService.adjustMedicineStock(req, "admin");

            assertThat(result.getMedicineStockType()).isEqualTo("ADMIN_MEDICINE_STOCK");
        }

        @Test
        @DisplayName("defaults to REGULAR_MEDICINE_STOCK when invalid medicineStockType is given")
        void defaultsToRegularWhenInvalidType() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    eq(2L), eq(1L), eq(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK)))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.empty());

            AdjustMedicineStockRequest req = addReq(5);
            req.setMedicineStockType("NOT_A_REAL_TYPE");

            medicineStockService.adjustMedicineStock(req, "admin");

            verify(medicineStockRepository).findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK);
        }

        @Test
        @DisplayName("sets lastNote on medicineStock record from request note")
        void setsLastNoteOnMedicineStock() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.empty());

            AdjustMedicineStockRequest req = addReq(5);
            req.setNote("Custom note for this adjustment");

            medicineStockService.adjustMedicineStock(req, "admin");

            verify(medicineStockRepository).save(argThat(inv ->
                    "Custom note for this adjustment".equals(inv.getLastNote())
            ));
        }

        @Test
        @DisplayName("maps adjustedBy to the admin performing the operation")
        void mapsAdjustedByUser() {
            when(userRepository.findById(2L)).thenReturn(Optional.of(user));
            when(medicineRepository.findById(1L)).thenReturn(Optional.of(medicine));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));

            medicineStockService.adjustMedicineStock(addReq(3), "admin");

            verify(medicineStockAdjustmentRepository).save(argThat(adj ->
                    adj.getAdjustedBy() != null && adj.getAdjustedBy().getId().equals(1L)
            ));
        }
    }

    // ── getAvailableForUser ────────────────────────────────────────────────

    @Nested
    @DisplayName("getAvailableForUser")
    class GetAvailableForUser {

        @BeforeEach
        void noReconstructedDataByDefault() {
            // Default: CurrentStockCalculator has no data for this user, so every bucket
            // defaults to 0. Individual tests override this to exercise specific quantities.
            lenient().when(currentStockCalculator.settledQuantitiesForUser(any()))
                    .thenReturn(Map.of());
        }

        @Test
        @DisplayName("returns combined regular and admin stock")
        void returnsBothStockTypes() {
            MedicineStock regular = MedicineStock.builder().id(1L).user(user).medicine(medicine)
                    .quantity(BigDecimal.valueOf(10)).medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK).build();
            MedicineStock admin = MedicineStock.builder().id(2L).user(user).medicine(medicine)
                    .quantity(BigDecimal.valueOf(5)).medicineStockType(MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK).build();

            when(medicineStockRepository.findAvailableByUserIdAndType(2L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(List.of(regular));
            when(medicineStockRepository.findAvailableByUserIdAndType(2L, MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK))
                    .thenReturn(List.of(admin));

            List<MedicineStockResponse> result = medicineStockService.getAvailableForUser(2L);

            assertThat(result).hasSize(2);
        }

        @Test
        @DisplayName("regular stock appears before admin stock in result list")
        void regularBeforeAdminStock() {
            MedicineStock regular = MedicineStock.builder().id(1L).user(user).medicine(medicine)
                    .quantity(BigDecimal.valueOf(10)).medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK).build();
            MedicineStock admin = MedicineStock.builder().id(2L).user(user).medicine(medicine)
                    .quantity(BigDecimal.valueOf(5)).medicineStockType(MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK).build();

            when(medicineStockRepository.findAvailableByUserIdAndType(2L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(List.of(regular));
            when(medicineStockRepository.findAvailableByUserIdAndType(2L, MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK))
                    .thenReturn(List.of(admin));

            List<MedicineStockResponse> result = medicineStockService.getAvailableForUser(2L);

            assertThat(result.get(0).getMedicineStockType()).isEqualTo("REGULAR_MEDICINE_STOCK");
            assertThat(result.get(1).getMedicineStockType()).isEqualTo("ADMIN_MEDICINE_STOCK");
        }

        @Test
        @DisplayName("returns empty list when user has no medicineStock")
        void returnsEmptyWhenNoMedicineStock() {
            when(medicineStockRepository.findAvailableByUserIdAndType(any(), any())).thenReturn(List.of());

            List<MedicineStockResponse> result = medicineStockService.getAvailableForUser(2L);

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("maps username correctly in response")
        void mapsUsernameInResponse() {
            MedicineStock inv = MedicineStock.builder().id(1L).user(user).medicine(medicine)
                    .quantity(BigDecimal.valueOf(10)).medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK).build();

            when(medicineStockRepository.findAvailableByUserIdAndType(2L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(List.of(inv));
            when(medicineStockRepository.findAvailableByUserIdAndType(2L, MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK))
                    .thenReturn(List.of());

            List<MedicineStockResponse> result = medicineStockService.getAvailableForUser(2L);

            assertThat(result.get(0).getUsername()).isEqualTo("john.doe");
            assertThat(result.get(0).getMedicineName()).isEqualTo("Shield FX Vial 10 ml");
        }

        @Test
        @DisplayName("shows the CurrentStockCalculator's reconstructed quantity, not the raw MedicineStock.quantity field")
        void usesReconstructedQuantityNotRawField() {
            // Raw ledger says 11 (e.g. drifted from true history, or includes in-transit stock
            // not yet arrived) — the reconstructed/settled figure is 8. The dispatch form's
            // "max" must show 8, matching what the daily report would show for the same bucket.
            MedicineStock regular = MedicineStock.builder().id(1L).user(user).medicine(medicine)
                    .quantity(BigDecimal.valueOf(11)).medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK).build();

            when(medicineStockRepository.findAvailableByUserIdAndType(2L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(List.of(regular));
            when(medicineStockRepository.findAvailableByUserIdAndType(2L, MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK))
                    .thenReturn(List.of());
            when(currentStockCalculator.settledQuantitiesForUser(2L))
                    .thenReturn(Map.of("1|REGULAR_MEDICINE_STOCK", BigDecimal.valueOf(8)));

            List<MedicineStockResponse> result = medicineStockService.getAvailableForUser(2L);

            assertThat(result.get(0).getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(8));
        }

        @Test
        @DisplayName("shows 0 when the calculator has no reconstructed data for the bucket, even if raw quantity is positive")
        void showsZeroWhenNoReconstructedData() {
            MedicineStock regular = MedicineStock.builder().id(1L).user(user).medicine(medicine)
                    .quantity(BigDecimal.valueOf(10)).medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK).build();

            when(medicineStockRepository.findAvailableByUserIdAndType(2L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(List.of(regular));
            when(medicineStockRepository.findAvailableByUserIdAndType(2L, MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK))
                    .thenReturn(List.of());

            List<MedicineStockResponse> result = medicineStockService.getAvailableForUser(2L);

            assertThat(result.get(0).getQuantity()).isEqualByComparingTo(BigDecimal.ZERO);
        }
    }

    // ── getAdjustments ────────────────────────────────────────────────────

    @Nested
    @DisplayName("getAdjustments")
    class GetAdjustments {

        private MedicineStockAdjustment makeAdj(String type, int qty) {
            return MedicineStockAdjustment.builder()
                    .id(10L).user(user).medicine(medicine).quantity(BigDecimal.valueOf(qty))
                    .adjustmentType(type).note("Test note for adjustment")
                    .inTransit(false).wasInTransit(false).transitDays(2)
                    .internalMovement(false)
                    .medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK)
                    .adjustedAt(LocalDateTime.of(2026, 6, 1, 10, 0))
                    .adjustedBy(adminUser)
                    .build();
        }

        @Test
        @DisplayName("returns list of adjustment responses for date range")
        void returnsAdjustmentsForDateRange() {
            when(medicineStockAdjustmentRepository.findWithDetailsBetween(any(), any()))
                    .thenReturn(List.of(makeAdj("ADD", 10)));

            List<MedicineStockAdjustmentResponse> result =
                    medicineStockService.getAdjustments(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 6));

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getUsername()).isEqualTo("john.doe");
            assertThat(result.get(0).getAdjustmentType()).isEqualTo("ADD");
            assertThat(result.get(0).getQuantity()).isEqualByComparingTo(BigDecimal.TEN);
        }

        @Test
        @DisplayName("maps adjustedByUsername from adjustedBy entity")
        void mapsAdjustedByUsername() {
            when(medicineStockAdjustmentRepository.findWithDetailsBetween(any(), any()))
                    .thenReturn(List.of(makeAdj("ADD", 5)));

            List<MedicineStockAdjustmentResponse> result =
                    medicineStockService.getAdjustments(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 1));

            assertThat(result.get(0).getAdjustedByUsername()).isEqualTo("admin");
        }

        @Test
        @DisplayName("returns empty list when no adjustments in range")
        void returnsEmptyList() {
            when(medicineStockAdjustmentRepository.findWithDetailsBetween(any(), any()))
                    .thenReturn(List.of());

            List<MedicineStockAdjustmentResponse> result =
                    medicineStockService.getAdjustments(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 1));

            assertThat(result).isEmpty();
        }
    }

    // ── deleteAdjustment ──────────────────────────────────────────────────

    @Nested
    @DisplayName("deleteAdjustment")
    class DeleteAdjustment {

        private MedicineStockAdjustment addAdj(int qty) {
            return MedicineStockAdjustment.builder()
                    .id(20L).user(user).medicine(medicine).quantity(BigDecimal.valueOf(qty))
                    .adjustmentType("ADD").note("Test ADD")
                    .inTransit(false).wasInTransit(false).transitDays(2)
                    .internalMovement(false)
                    .medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK)
                    .adjustedAt(LocalDateTime.now())
                    .build();
        }

        private MedicineStockAdjustment reduceAdj(int qty) {
            return MedicineStockAdjustment.builder()
                    .id(21L).user(user).medicine(medicine).quantity(BigDecimal.valueOf(qty))
                    .adjustmentType("REDUCE").note("Test REDUCE")
                    .inTransit(false).wasInTransit(false).transitDays(2)
                    .internalMovement(false)
                    .medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK)
                    .adjustedAt(LocalDateTime.now())
                    .build();
        }

        @Test
        @DisplayName("deleting ADD adjustment reduces medicineStock quantity")
        void deletingAddReducesMedicineStock() {
            when(medicineStockAdjustmentRepository.findById(20L)).thenReturn(Optional.of(addAdj(10)));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock)); // qty = 50

            medicineStockService.deleteAdjustment(20L, "admin");

            verify(medicineStockRepository).save(argThat(inv -> inv.getQuantity().compareTo(BigDecimal.valueOf(40)) == 0));
            verify(medicineStockAdjustmentRepository).deleteById(20L);
        }

        @Test
        @DisplayName("records a DELETE audit log entry with the pre-delete snapshot")
        void recordsDeleteAuditLog() {
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
            when(medicineStockAdjustmentRepository.findById(20L)).thenReturn(Optional.of(addAdj(10)));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));

            medicineStockService.deleteAdjustment(20L, "admin");

            verify(auditLogService).record(
                    eq(AuditLog.EntityType.MEDICINE_STOCK_ADJUSTMENT), eq(20L), eq(AuditLog.Action.DELETE),
                    eq(user), eq(medicine), eq(adminUser), any(), isNull());
        }

        @Test
        @DisplayName("deleting an ADD is checked for negative stock; deleting a REDUCE is not")
        void deletingAddIsCheckedForNegativeStock() {
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
            when(medicineStockAdjustmentRepository.findById(20L)).thenReturn(Optional.of(addAdj(10)));
            when(medicineStockAdjustmentRepository.findById(21L)).thenReturn(Optional.of(reduceAdj(10)));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));

            medicineStockService.deleteAdjustment(21L, "admin");
            verifyNoInteractions(negativeStockAuditor);

            medicineStockService.deleteAdjustment(20L, "admin");
            verify(negativeStockAuditor).check(eq(user), eq(medicine),
                    eq(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK),
                    eq(AuditLog.EntityType.MEDICINE_STOCK_ADJUSTMENT), eq(20L), eq(adminUser), any());
        }

        @Test
        @DisplayName("deleting REDUCE adjustment restores medicineStock quantity")
        void deletingReduceRestoresMedicineStock() {
            when(medicineStockAdjustmentRepository.findById(21L)).thenReturn(Optional.of(reduceAdj(10)));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock)); // qty = 50

            medicineStockService.deleteAdjustment(21L, "admin");

            verify(medicineStockRepository).save(argThat(inv -> inv.getQuantity().compareTo(BigDecimal.valueOf(60)) == 0));
            verify(medicineStockAdjustmentRepository).deleteById(21L);
        }

        @Test
        @DisplayName("deleting ADD clamps medicineStock to 0 if reversal would go negative")
        void deletingAddClampsToZero() {
            medicineStock.setQuantity(BigDecimal.valueOf(5)); // only 5 remains, but adjustment was for 10
            when(medicineStockAdjustmentRepository.findById(20L)).thenReturn(Optional.of(addAdj(10)));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));

            medicineStockService.deleteAdjustment(20L, "admin");

            verify(medicineStockRepository).save(argThat(inv -> inv.getQuantity().compareTo(BigDecimal.ZERO) == 0));
        }

        @Test
        @DisplayName("skips medicineStock update when medicineStock record not found")
        void skipsMedicineStockUpdateWhenNotFound() {
            when(medicineStockAdjustmentRepository.findById(20L)).thenReturn(Optional.of(addAdj(10)));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.empty());

            medicineStockService.deleteAdjustment(20L, "admin");

            verify(medicineStockRepository, never()).save(any());
            verify(medicineStockAdjustmentRepository).deleteById(20L);
        }

        @Test
        @DisplayName("throws ResourceNotFoundException when adjustment does not exist")
        void throwsWhenAdjustmentNotFound() {
            when(medicineStockAdjustmentRepository.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> medicineStockService.deleteAdjustment(999L, "admin"))
                    .isInstanceOf(ResourceNotFoundException.class);

            verify(medicineStockAdjustmentRepository, never()).deleteById(any());
        }
    }

    // ── updateAdjustment ─────────────────────────────────────────────────

    @Nested
    @DisplayName("updateAdjustment")
    class UpdateAdjustment {

        private MedicineStockAdjustment existingAdj;

        private UpdateMedicineStockAdjustmentRequest req(String note, Integer qty, String adjType, String stockType) {
            UpdateMedicineStockAdjustmentRequest r = new UpdateMedicineStockAdjustmentRequest();
            r.setNote(note);
            if (qty != null) r.setQuantity(BigDecimal.valueOf(qty));
            r.setAdjustmentType(adjType);
            r.setMedicineStockType(stockType);
            return r;
        }

        @BeforeEach
        void setup() {
            existingAdj = MedicineStockAdjustment.builder()
                    .id(30L).user(user).medicine(medicine).quantity(BigDecimal.valueOf(10))
                    .adjustmentType("ADD").note("Original note here")
                    .inTransit(false).wasInTransit(false).transitDays(2).internalMovement(false)
                    .medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK)
                    .adjustedAt(LocalDateTime.of(2026, 1, 10, 9, 0))
                    .build();

            lenient().when(medicineStockAdjustmentRepository.findById(30L)).thenReturn(Optional.of(existingAdj));
            lenient().when(medicineStockAdjustmentRepository.save(any()))
                    .thenAnswer(inv -> inv.getArgument(0));
            lenient().when(medicineStockRepository.save(any()))
                    .thenAnswer(inv -> inv.getArgument(0));
        }

        @Test
        @DisplayName("throws ResourceNotFoundException when adjustment does not exist")
        void notFound_throwsResourceNotFound() {
            when(medicineStockAdjustmentRepository.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> medicineStockService.updateAdjustment(999L, req("Valid note here", null, null, null), "admin"))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        @Test
        @DisplayName("note-only edit updates the note and leaves the net medicineStock quantity unchanged")
        void noteOnly_updatesNoteLeavesStockUntouched() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock)); // qty = 50, original ADD was 10

            medicineStockService.updateAdjustment(30L, req("Corrected note wording", null, null, null), "admin");

            assertThat(existingAdj.getNote()).isEqualTo("Corrected note wording");
            // Revert ADD 10 (50-10=40), then re-apply the unchanged ADD 10 (40+10=50) — net no-op.
            verify(medicineStockRepository).save(argThat(s -> s.getQuantity().compareTo(BigDecimal.valueOf(50)) == 0));
        }

        @Test
        @DisplayName("records an UPDATE audit log entry with old and new snapshots")
        void recordsUpdateAuditLog() {
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));

            medicineStockService.updateAdjustment(30L, req("Corrected note wording", 15, null, null), "admin");

            // snapshotAdjustment() is called once BEFORE mutating the entity (the "old" snapshot)
            // and once AFTER (the "new" snapshot) — content formatting itself is covered by
            // AuditLogServiceTest; here we only confirm the service calls record() with the right
            // entity/action/actor metadata and takes a before-mutation + after-mutation snapshot.
            verify(auditLogService).record(
                    eq(AuditLog.EntityType.MEDICINE_STOCK_ADJUSTMENT), eq(30L), eq(AuditLog.Action.UPDATE),
                    eq(user), eq(medicine), eq(adminUser), any(), any());
            verify(auditLogService, times(2)).snapshotAdjustment(any());
        }

        @Test
        @DisplayName("increasing quantity on an ADD adjustment credits the extra amount to the same bucket")
        void addQuantityIncrease_creditsDifference() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock)); // qty = 50, original ADD was 10

            medicineStockService.updateAdjustment(30L, req("Recount found more stock", 15, null, null), "admin");

            // Revert ADD 10 (50-10=40), then apply new ADD 15 (40+15=55)
            verify(medicineStockRepository).save(argThat(s -> s.getQuantity().compareTo(BigDecimal.valueOf(55)) == 0));
            assertThat(existingAdj.getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(15));
        }

        @Test
        @DisplayName("decreasing quantity on an ADD adjustment debits the difference from the same bucket")
        void addQuantityDecrease_debitsDifference() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock)); // qty = 50, original ADD was 10

            medicineStockService.updateAdjustment(30L, req("Recount found less stock", 4, null, null), "admin");

            // Revert ADD 10 (50-10=40), then apply new ADD 4 (40+4=44)
            verify(medicineStockRepository).save(argThat(s -> s.getQuantity().compareTo(BigDecimal.valueOf(44)) == 0));
        }

        @Test
        @DisplayName("an edit checks its bucket for negative stock; a stock-type move checks both buckets")
        void editChecksBucketsForNegativeStock() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(any(), any(), any()))
                    .thenReturn(Optional.of(medicineStock));

            medicineStockService.updateAdjustment(30L, req("Recount found less stock", 4, null, null), "admin");
            verify(negativeStockAuditor).check(eq(user), eq(medicine),
                    eq(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK),
                    eq(AuditLog.EntityType.MEDICINE_STOCK_ADJUSTMENT), eq(30L), any(), any());
            clearInvocations(negativeStockAuditor);

            medicineStockService.updateAdjustment(30L, req("Belongs in the admin bucket", null, null, "ADMIN_MEDICINE_STOCK"), "admin");
            verify(negativeStockAuditor).check(eq(user), eq(medicine),
                    eq(MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK), any(), eq(30L), any(), any());
            verify(negativeStockAuditor).check(eq(user), eq(medicine),
                    eq(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK), any(), eq(30L), any(), any());
        }

        @Test
        @DisplayName("switching adjustmentType from ADD to REDUCE reverses direction on the same bucket")
        void addToReduce_reversesDirection() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock)); // qty = 50, original ADD was 10

            medicineStockService.updateAdjustment(30L, req("This was actually a reduction", 10, "REDUCE", null), "admin");

            // Revert ADD 10 (50-10=40), then apply REDUCE 10 (40-10=30)
            verify(medicineStockRepository).save(argThat(s -> s.getQuantity().compareTo(BigDecimal.valueOf(30)) == 0));
            assertThat(existingAdj.getAdjustmentType()).isEqualTo("REDUCE");
        }

        @Test
        @DisplayName("reverting an ADD clamps at zero rather than going negative, mirroring deleteAdjustment")
        void revertingAdd_clampsAtZero() {
            medicineStock.setQuantity(BigDecimal.valueOf(5)); // only 5 left, but original ADD was 10
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));

            medicineStockService.updateAdjustment(30L, req("Fixing the note only", null, null, null), "admin");

            // Revert ADD 10 clamps (5-10 -> 0) before re-applying the unchanged ADD 10 -> 10
            verify(medicineStockRepository).save(argThat(s -> s.getQuantity().compareTo(BigDecimal.valueOf(10)) == 0));
        }

        @Test
        @DisplayName("changing medicineStockType moves the effect from the old bucket to the new one")
        void changingStockType_movesBetweenBuckets() {
            MedicineStock adminBucket = MedicineStock.builder()
                    .id(11L).user(user).medicine(medicine).quantity(BigDecimal.valueOf(3))
                    .medicineStockType(MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK).build();

            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock)); // qty = 50
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK))
                    .thenReturn(Optional.of(adminBucket));

            medicineStockService.updateAdjustment(30L, req("This was actually admin stock", null, null, "ADMIN_MEDICINE_STOCK"), "admin");

            verify(medicineStockRepository).save(argThat(s ->
                    s.getMedicineStockType() == MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK
                            && s.getQuantity().compareTo(BigDecimal.valueOf(40)) == 0)); // 50 - 10 reverted
            verify(medicineStockRepository).save(argThat(s ->
                    s.getMedicineStockType() == MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK
                            && s.getQuantity().compareTo(BigDecimal.valueOf(13)) == 0)); // 3 + 10 applied
            assertThat(existingAdj.getMedicineStockType()).isEqualTo(MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK);
        }

        @Test
        @DisplayName("changing medicineStockType creates the target bucket if it doesn't exist yet")
        void changingStockType_createsTargetBucketIfMissing() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK))
                    .thenReturn(Optional.empty());

            medicineStockService.updateAdjustment(30L, req("Reassigning to a fresh admin bucket", null, null, "ADMIN_MEDICINE_STOCK"), "admin");

            verify(medicineStockRepository).save(argThat(s ->
                    s.getMedicineStockType() == MedicineStock.MedicineStockType.ADMIN_MEDICINE_STOCK
                            && s.getQuantity().compareTo(BigDecimal.valueOf(10)) == 0)); // 0 + 10, newly created
        }

        @Test
        @DisplayName("an unrecognized medicineStockType falls back to the adjustment's existing type")
        void invalidStockType_fallsBackToExisting() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));

            medicineStockService.updateAdjustment(30L, req("Note update only", null, null, "GARBAGE"), "admin");

            assertThat(existingAdj.getMedicineStockType()).isEqualTo(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK);
        }

        @Test
        @DisplayName("updates the adjustment date when a new one is provided")
        void updatesAdjustmentDate() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            UpdateMedicineStockAdjustmentRequest r = req("Backdating this correction", null, null, null);
            r.setAdjustmentDate(LocalDate.of(2026, 1, 5));

            medicineStockService.updateAdjustment(30L, r, "admin");

            assertThat(existingAdj.getAdjustedAt()).isEqualTo(LocalDate.of(2026, 1, 5).atStartOfDay());
        }

        @Test
        @DisplayName("omitting the adjustment date leaves it unchanged")
        void omittedAdjustmentDate_leavesUnchanged() {
            when(medicineStockRepository.findByUserIdAndMedicineIdAndMedicineStockType(
                    2L, 1L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                    .thenReturn(Optional.of(medicineStock));
            LocalDateTime original = existingAdj.getAdjustedAt();

            medicineStockService.updateAdjustment(30L, req("Just the note changed", null, null, null), "admin");

            assertThat(existingAdj.getAdjustedAt()).isEqualTo(original);
        }
    }

    // ── getAll ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("getAll")
    class GetAll {

        @BeforeEach
        void noReconstructedDataByDefault() {
            // Default: CurrentStockCalculator has no data for this user, so every bucket
            // defaults to 0. Individual tests override this to exercise specific quantities.
            lenient().when(currentStockCalculator.settledQuantitiesForUser(any()))
                    .thenReturn(Map.of());
        }

        @Test
        @DisplayName("returns all medicineStock items mapped to MedicineStockResponse")
        void returnsAllMapped() {
            when(medicineStockRepository.findAll()).thenReturn(List.of(medicineStock));
            when(currentStockCalculator.settledQuantitiesForUser(2L))
                    .thenReturn(Map.of("1|REGULAR_MEDICINE_STOCK", BigDecimal.valueOf(50)));

            List<MedicineStockResponse> result = medicineStockService.getAll();

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getUsername()).isEqualTo("john.doe");
            assertThat(result.get(0).getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(50));
        }

        @Test
        @DisplayName("returns empty list when no medicineStock exists")
        void returnsEmptyList() {
            when(medicineStockRepository.findAll()).thenReturn(List.of());

            List<MedicineStockResponse> result = medicineStockService.getAll();

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("maps medicine name and pharma company into response")
        void mapsMedicineAndPharma() {
            when(medicineStockRepository.findAll()).thenReturn(List.of(medicineStock));

            List<MedicineStockResponse> result = medicineStockService.getAll();

            assertThat(result.get(0).getMedicineName()).isEqualTo("Shield FX Vial 10 ml");
            assertThat(result.get(0).getPharmaName()).isEqualTo("Shield FX");
            assertThat(result.get(0).getPrice()).isEqualTo(4000);
        }

        @Test
        @DisplayName("sets specUnit to 'ml' for VIAL medicine type")
        void setsVialSpecUnit() {
            when(medicineStockRepository.findAll()).thenReturn(List.of(medicineStock));

            List<MedicineStockResponse> result = medicineStockService.getAll();

            assertThat(result.get(0).getSpecUnit()).isEqualTo("ml");
        }

        @Test
        @DisplayName("sets specUnit to 'mg (10 Tablets)' for TABLET medicine type")
        void setsTabletSpecUnit() {
            Medicine tablet = Medicine.builder().id(2L).name("Shield FX Tablet 25 mg")
                    .type(Medicine.MedicineType.TABLET).specification(25.0)
                    .price(4000).pharmaCompany(pharma).active(true).build();
            MedicineStock tabletInv = MedicineStock.builder().id(11L).user(user).medicine(tablet)
                    .quantity(BigDecimal.valueOf(30)).medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK).build();

            when(medicineStockRepository.findAll()).thenReturn(List.of(tabletInv));

            List<MedicineStockResponse> result = medicineStockService.getAll();

            assertThat(result.get(0).getSpecUnit()).isEqualTo("mg (10 Tablets)");
        }

        @Test
        @DisplayName("shows the CurrentStockCalculator's reconstructed quantity, not the raw MedicineStock.quantity field")
        void usesReconstructedQuantityNotRawField() {
            // Raw ledger says 50 but the reconstructed/settled figure (ledger of adjustments +
            // non-rejected transactions) is 42 — admin's "Modify Medicine Stock" view must match
            // the same settled figure getAvailableForUser()/reports show, not the drifted cache.
            when(medicineStockRepository.findAll()).thenReturn(List.of(medicineStock));
            when(currentStockCalculator.settledQuantitiesForUser(2L))
                    .thenReturn(Map.of("1|REGULAR_MEDICINE_STOCK", BigDecimal.valueOf(42)));

            List<MedicineStockResponse> result = medicineStockService.getAll();

            assertThat(result.get(0).getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(42));
        }

        @Test
        @DisplayName("reconstructs quantities independently per user across multiple rows")
        void reconstructsPerUserAcrossMultipleRows() {
            MedicineStock otherUserStock = MedicineStock.builder().id(20L).user(adminUser).medicine(medicine)
                    .quantity(BigDecimal.valueOf(99)).medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK).build();

            when(medicineStockRepository.findAll()).thenReturn(List.of(medicineStock, otherUserStock));
            when(currentStockCalculator.settledQuantitiesForUser(2L))
                    .thenReturn(Map.of("1|REGULAR_MEDICINE_STOCK", BigDecimal.valueOf(42)));
            when(currentStockCalculator.settledQuantitiesForUser(1L))
                    .thenReturn(Map.of("1|REGULAR_MEDICINE_STOCK", BigDecimal.valueOf(7)));

            List<MedicineStockResponse> result = medicineStockService.getAll();

            assertThat(result.get(0).getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(42));
            assertThat(result.get(1).getQuantity()).isEqualByComparingTo(BigDecimal.valueOf(7));
            verify(currentStockCalculator, times(1)).settledQuantitiesForUser(2L);
        }
    }
}
