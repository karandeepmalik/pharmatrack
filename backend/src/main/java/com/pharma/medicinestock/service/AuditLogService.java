package com.pharma.medicinestock.service;

import com.pharma.medicinestock.dto.AuditLogResponse;
import com.pharma.medicinestock.entity.*;
import com.pharma.medicinestock.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Records who changed what, when, for the two record types that move medicine stock
 * (MedicineStockAdjustment, Transaction) — every create, edit (including a dispatch's
 * approve/reject status change) and delete of either — created to make the kind of backdated-edit drift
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
                .oldValue(fit(oldValue))
                .newValue(fit(newValue))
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
        return snapshotTransaction(t, t.getScreenshots() != null ? t.getScreenshots().size() : 0);
    }

    /**
     * Same as {@link #snapshotTransaction(Transaction)}, with the screenshot count given
     * explicitly — for a just-submitted Transaction whose screenshots were saved through their
     * own repository and so aren't in the entity's (still empty) in-memory collection.
     */
    public String snapshotTransaction(Transaction t, int screenshotCount) {
        return String.format(
                "user=%s, medicine=%s, quantity=%s, stockType=%s, status=%s, paymentStatus=%s, pricePerUnit=%s, submittedAt=%s, screenshots=%d, notes=\"%s\"",
                t.getSubmittedBy().getUsername(), medicineLabel(t.getMedicine()), t.getQuantity(),
                t.getMedicineStockType(), t.getStatus(), t.getPaymentStatus(), t.getPricePerUnit(),
                t.getSubmittedAt() != null ? t.getSubmittedAt().toLocalDate() : null,
                screenshotCount, t.getNotes());
    }

    /**
     * Medicine name plus its spec (e.g. "Shield FX 50 mg (10 Tablets)", "Shield FX 2 ml") —
     * several medicines share a name and differ only by spec, so the name alone made a dispatch
     * re-pointed to another spec of the same medicine look unchanged in the trail.
     */
    static String medicineLabel(Medicine m) {
        if (m == null) return null;
        if (m.getSpecification() == null) return m.getName();
        String spec = BigDecimal.valueOf(m.getSpecification()).stripTrailingZeros().toPlainString();
        return m.getType() == Medicine.MedicineType.VIAL
                ? m.getName() + " " + spec + " ml"
                : m.getName() + " " + spec + " mg (10 Tablets)";
    }

    /** old_value/new_value are VARCHAR(1000); a long note must never fail the audited write. */
    private static String fit(String value) {
        return value != null && value.length() > MAX_VALUE_LENGTH
                ? value.substring(0, MAX_VALUE_LENGTH - 1) + "…" : value;
    }

    private static final int MAX_VALUE_LENGTH = 1000;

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
                .medicineType(a.getMedicine().getType() != null ? a.getMedicine().getType().name() : null)
                .performedByUsername(a.getPerformedBy() != null ? a.getPerformedBy().getUsername() : null)
                .performedAt(a.getPerformedAt().format(DISPLAY_FMT))
                .oldValue(a.getOldValue())
                .newValue(a.getNewValue())
                .build();
    }
}
