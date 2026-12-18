package com.pharma.medicinestock.service;

import com.pharma.medicinestock.dto.AuditLogResponse;
import com.pharma.medicinestock.entity.*;
import com.pharma.medicinestock.repository.AuditLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AuditLogService")
class AuditLogServiceTest {

    @Mock AuditLogRepository auditLogRepository;

    AuditLogService auditLogService;

    private User user;
    private User admin;
    private Medicine medicine;

    @BeforeEach
    void setUp() {
        auditLogService = new AuditLogService(auditLogRepository);

        medicine = Medicine.builder().id(1L).name("Shield FX Vial 10 ml")
                .type(Medicine.MedicineType.VIAL).specification(10.0)
                .concentrationMgPerMl(20.0).price(4000).active(true).build();

        user = User.builder().id(2L).username("vasu").role(User.Role.USER)
                .active(true).email("v@v.com").fullName("Vasu").password("hashed").build();

        admin = User.builder().id(1L).username("admin").role(User.Role.ADMIN)
                .active(true).email("a@a.com").fullName("Admin").password("hashed").build();
    }

    @Nested
    @DisplayName("record")
    class Record {

        @Test
        @DisplayName("saves an AuditLog row with the given fields")
        void savesAuditLogRow() {
            auditLogService.record(AuditLog.EntityType.MEDICINE_STOCK_ADJUSTMENT, 42L, AuditLog.Action.CREATE,
                    user, medicine, admin, null, "quantity=3.0, type=ADD");

            ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
            verify(auditLogRepository).save(captor.capture());

            AuditLog saved = captor.getValue();
            assertThat(saved.getEntityType()).isEqualTo(AuditLog.EntityType.MEDICINE_STOCK_ADJUSTMENT);
            assertThat(saved.getEntityId()).isEqualTo(42L);
            assertThat(saved.getAction()).isEqualTo(AuditLog.Action.CREATE);
            assertThat(saved.getAffectedUser()).isEqualTo(user);
            assertThat(saved.getMedicine()).isEqualTo(medicine);
            assertThat(saved.getPerformedBy()).isEqualTo(admin);
            assertThat(saved.getOldValue()).isNull();
            assertThat(saved.getNewValue()).isEqualTo("quantity=3.0, type=ADD");
            assertThat(saved.getPerformedAt()).isNotNull();
        }
    }

    @Nested
    @DisplayName("snapshotAdjustment")
    class SnapshotAdjustment {

        @Test
        @DisplayName("includes quantity, type, stock type, note and in-transit flag")
        void formatsAllFields() {
            MedicineStockAdjustment adj = MedicineStockAdjustment.builder()
                    .quantity(BigDecimal.valueOf(3)).adjustmentType("REDUCE")
                    .medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK)
                    .note("Sent to Riona").inTransit(false)
                    .adjustedAt(LocalDateTime.of(2026, 11, 26, 0, 0))
                    .build();

            String snapshot = auditLogService.snapshotAdjustment(adj);

            assertThat(snapshot).contains("quantity=3")
                    .contains("type=REDUCE")
                    .contains("stockType=REGULAR_MEDICINE_STOCK")
                    .contains("note=\"Sent to Riona\"")
                    .contains("adjustedAt=2026-11-26")
                    .contains("inTransit=false");
        }
    }

    @Nested
    @DisplayName("snapshotTransaction")
    class SnapshotTransaction {

        @Test
        @DisplayName("includes user, medicine, quantity, stock type, payment status and price")
        void formatsAllFields() {
            Transaction tx = Transaction.builder()
                    .submittedBy(user).medicine(medicine).quantity(BigDecimal.valueOf(2))
                    .medicineStockType(MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK)
                    .paymentStatus(Transaction.PaymentStatus.PAID).pricePerUnit(4000)
                    .build();
            tx.setSubmittedAt(LocalDateTime.of(2026, 12, 16, 0, 0));

            String snapshot = auditLogService.snapshotTransaction(tx);

            assertThat(snapshot).contains("user=vasu")
                    .contains("medicine=Shield FX Vial 10 ml")
                    .contains("quantity=2")
                    .contains("stockType=REGULAR_MEDICINE_STOCK")
                    .contains("paymentStatus=PAID")
                    .contains("pricePerUnit=4000")
                    .contains("submittedAt=2026-12-16");
        }
    }

    @Nested
    @DisplayName("getAuditLogs")
    class GetAuditLogs {

        @Test
        @DisplayName("maps repository rows to response DTOs within the date range")
        void mapsRowsToResponses() {
            AuditLog row = AuditLog.builder()
                    .id(5L).entityType(AuditLog.EntityType.MEDICINE_STOCK_ADJUSTMENT)
                    .entityId(42L).action(AuditLog.Action.UPDATE)
                    .affectedUser(user).medicine(medicine).performedBy(admin)
                    .performedAt(LocalDateTime.of(2026, 12, 18, 10, 0))
                    .oldValue("quantity=3.0").newValue("quantity=4.0")
                    .build();
            when(auditLogRepository.findWithDetailsBetween(any(), any())).thenReturn(List.of(row));

            List<AuditLogResponse> result = auditLogService.getAuditLogs(
                    LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 18));

            assertThat(result).hasSize(1);
            AuditLogResponse dto = result.get(0);
            assertThat(dto.getId()).isEqualTo(5L);
            assertThat(dto.getEntityType()).isEqualTo("MEDICINE_STOCK_ADJUSTMENT");
            assertThat(dto.getAction()).isEqualTo("UPDATE");
            assertThat(dto.getAffectedUsername()).isEqualTo("vasu");
            assertThat(dto.getMedicineName()).isEqualTo("Shield FX Vial 10 ml");
            assertThat(dto.getPerformedByUsername()).isEqualTo("admin");
            assertThat(dto.getOldValue()).isEqualTo("quantity=3.0");
            assertThat(dto.getNewValue()).isEqualTo("quantity=4.0");
        }

        @Test
        @DisplayName("performedByUsername is null when the record has no attributed admin")
        void handlesNullPerformedBy() {
            AuditLog row = AuditLog.builder()
                    .id(6L).entityType(AuditLog.EntityType.TRANSACTION)
                    .entityId(7L).action(AuditLog.Action.UPDATE)
                    .affectedUser(user).medicine(medicine).performedBy(null)
                    .performedAt(LocalDateTime.of(2026, 12, 18, 10, 0))
                    .oldValue("x").newValue("y")
                    .build();
            when(auditLogRepository.findWithDetailsBetween(any(), any())).thenReturn(List.of(row));

            List<AuditLogResponse> result = auditLogService.getAuditLogs(
                    LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 18));

            assertThat(result.get(0).getPerformedByUsername()).isNull();
        }
    }
}
