package com.pharma.medicinestock.service;

import com.pharma.medicinestock.entity.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("NegativeStockAuditor")
class NegativeStockAuditorTest {

    @Mock CurrentStockCalculator currentStockCalculator;
    @Mock AuditLogService auditLogService;
    @InjectMocks NegativeStockAuditor auditor;

    private User vasu;
    private User admin;
    private Medicine medicine;

    @BeforeEach
    void setUp() {
        vasu = new User(); vasu.setId(5L); vasu.setUsername("Vasu");
        admin = new User(); admin.setId(1L); admin.setUsername("admin");
        medicine = Medicine.builder().id(3L).name("Shield FX")
                .type(Medicine.MedicineType.TABLET).specification(50.0).build();
    }

    @Test
    @DisplayName("a negative bucket records an ALERT against the record that caused it")
    void negativeRecordsAlert() {
        when(currentStockCalculator.netQuantity(5L, 3L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                .thenReturn(new BigDecimal("-2.0"));

        BigDecimal net = auditor.check(vasu, medicine, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK,
                AuditLog.EntityType.MEDICINE_STOCK_ADJUSTMENT, 77L, admin, "a REDUCE adjustment (#77)");

        assertThat(net).isEqualByComparingTo("-2");
        verify(auditLogService).record(eq(AuditLog.EntityType.MEDICINE_STOCK_ADJUSTMENT), eq(77L), eq(AuditLog.Action.ALERT),
                eq(vasu), eq(medicine), eq(admin), isNull(),
                eq("NEGATIVE STOCK: Vasu's Shield FX 50 mg (10 Tablets) (REGULAR_MEDICINE_STOCK) is now -2 after a REDUCE adjustment (#77)"));
    }

    @Test
    @DisplayName("zero or positive stock records nothing")
    void zeroRecordsNothing() {
        when(currentStockCalculator.netQuantity(anyLong(), anyLong(), any())).thenReturn(BigDecimal.ZERO);

        auditor.check(vasu, medicine, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK,
                AuditLog.EntityType.TRANSACTION, 9L, admin, "x");

        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("a null stock type is treated as the REGULAR bucket")
    void nullTypeMeansRegular() {
        when(currentStockCalculator.netQuantity(5L, 3L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK))
                .thenReturn(BigDecimal.ONE);

        auditor.check(vasu, medicine, null, AuditLog.EntityType.TRANSACTION, 9L, admin, "x");

        verify(currentStockCalculator).netQuantity(5L, 3L, MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK);
    }
}
