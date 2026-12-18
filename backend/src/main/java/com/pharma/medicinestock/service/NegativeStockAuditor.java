package com.pharma.medicinestock.service;

import com.pharma.medicinestock.entity.AuditLog;
import com.pharma.medicinestock.entity.Medicine;
import com.pharma.medicinestock.entity.MedicineStock;
import com.pharma.medicinestock.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * Records an ALERT audit entry when a change leaves a user's (medicine, stock type) bucket with a
 * negative net ledger quantity — more dispatched/reduced than was ever added. Submission already
 * refuses to over-dispatch, but admin edits (quantity/user/medicine re-points), REDUCE
 * adjustments and adjustment edits/deletes don't, so this is how that state becomes traceable.
 *
 * Call it AFTER the change is saved, inside the same transaction: the ledger query auto-flushes
 * pending writes first, so it sees the change.
 */
@Component
@RequiredArgsConstructor
public class NegativeStockAuditor {

    private final CurrentStockCalculator currentStockCalculator;
    private final AuditLogService auditLogService;

    /** @return the bucket's net quantity, whether or not it was negative */
    public BigDecimal check(User user, Medicine medicine, MedicineStock.MedicineStockType type,
                            AuditLog.EntityType causeType, Long causeId, User performedBy, String cause) {
        MedicineStock.MedicineStockType bucket = type != null ? type : MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK;
        BigDecimal net = currentStockCalculator.netQuantity(user.getId(), medicine.getId(), bucket);
        if (net != null && net.signum() < 0) {
            auditLogService.record(causeType, causeId, AuditLog.Action.ALERT, user, medicine, performedBy, null,
                    String.format("NEGATIVE STOCK: %s's %s (%s) is now %s after %s",
                            user.getUsername(), AuditLogService.medicineLabel(medicine), bucket,
                            net.stripTrailingZeros().toPlainString(), cause));
        }
        return net;
    }
}
