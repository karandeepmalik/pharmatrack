package com.pharma.medicinestock.service;

import com.pharma.medicinestock.dto.AuditLogResponse;
import com.pharma.medicinestock.entity.*;
import com.pharma.medicinestock.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Records who changed what, when, for the two record types that move medicine stock
 * (MedicineStockAdjustment, Transaction) — created to make the kind of backdated-edit drift
 * documented on CurrentStockCalculator/ReportService actually traceable after the fact, since
 * neither of those tables carries its own created/updated timestamp. Rows here are write-once;
 * nothing in the application ever updates or deletes an AuditLog row.
 */
@Service
@RequiredArgsConstructor
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DISPLAY_FMT = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a");

    @Transactional
    public void record(AuditLog.EntityType entityType, Long entityId, AuditLog.Action action,
                        User affectedUser, Medicine medicine, User performedBy,
                        String oldValue, String newValue) {
        auditLogRepository.save(AuditLog.builder()
                .entityType(entityType)
                .entityId(entityId)
                .action(action)
                .affectedUser(affectedUser)
                .medicine(medicine)
                .performedBy(performedBy)
                .performedAt(LocalDateTime.now(IST))
                .oldValue(oldValue)
                .newValue(newValue)
                .build());
    }

    /** Snapshot a MedicineStockAdjustment's current field values — call BEFORE mutating the
     *  entity to capture an "old" snapshot, since JPA entities are mutated in place. */
    public String snapshotAdjustment(MedicineStockAdjustment a) {
        return String.format(
                "quantity=%s, type=%s, stockType=%s, note=\"%s\", adjustedAt=%s, inTransit=%s",
                a.getQuantity(), a.getAdjustmentType(), a.getMedicineStockType(),
                a.getNote(), a.getAdjustedAt() != null ? a.getAdjustedAt().toLocalDate() : null,
                a.isInTransit());
    }

    /** Snapshot a Transaction's current field values — same before-mutation caveat as above. */
    public String snapshotTransaction(Transaction t) {
        return String.format(
                "user=%s, medicine=%s, quantity=%s, stockType=%s, paymentStatus=%s, pricePerUnit=%s, submittedAt=%s",
                t.getSubmittedBy().getUsername(), t.getMedicine().getName(), t.getQuantity(),
                t.getMedicineStockType(), t.getPaymentStatus(), t.getPricePerUnit(),
                t.getSubmittedAt() != null ? t.getSubmittedAt().toLocalDate() : null);
    }

    @Transactional(readOnly = true)
    public List<AuditLogResponse> getAuditLogs(LocalDate from, LocalDate to) {
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();
        return auditLogRepository.findWithDetailsBetween(start, end).stream()
                .map(this::toResponse).toList();
    }

    private AuditLogResponse toResponse(AuditLog a) {
        return AuditLogResponse.builder()
                .id(a.getId())
                .entityType(a.getEntityType().name())
                .entityId(a.getEntityId())
                .action(a.getAction().name())
                .affectedUsername(a.getAffectedUser().getUsername())
                .medicineName(a.getMedicine().getName())
                .specification(a.getMedicine().getSpecification() != null
                        ? a.getMedicine().getSpecification().toString() : null)
                .performedByUsername(a.getPerformedBy() != null ? a.getPerformedBy().getUsername() : null)
                .performedAt(a.getPerformedAt().format(DISPLAY_FMT))
                .oldValue(a.getOldValue())
                .newValue(a.getNewValue())
                .build();
    }
}
