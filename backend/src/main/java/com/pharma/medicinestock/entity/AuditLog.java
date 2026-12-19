package com.pharma.medicinestock.entity;
import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

/**
 * Immutable record of a create/update/delete made to a MedicineStockAdjustment or Transaction —
 * the two record types that move medicine stock. Rows here are never edited or deleted by the
 * application itself; each one is a point-in-time snapshot of what changed, by whom, so a past
 * discrepancy (a backdated edit that retroactively altered a historical report) can actually be
 * traced after the fact.
 */
@Entity @Table(name = "audit_logs", indexes = {
    @Index(name = "idx_audit_performed_at", columnList = "performed_at"),
    @Index(name = "idx_audit_entity", columnList = "entity_type, entity_id"),
    @Index(name = "idx_audit_affected_user_id", columnList = "affected_user_id"),
})
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class AuditLog {

    public enum EntityType { MEDICINE_STOCK_ADJUSTMENT, TRANSACTION }
    /**
     * CREATE/UPDATE/DELETE describe a change to the record itself. ALERT marks an exceptional
     * condition that change caused (currently: a stock bucket left negative) — entityType/entityId
     * still point at the record whose change triggered it.
     */
    public enum Action { CREATE, UPDATE, DELETE, ALERT }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;

    @Enumerated(EnumType.STRING) @Column(name = "entity_type", nullable = false, length = 30)
    private EntityType entityType;

    @Column(name = "entity_id", nullable = false) private Long entityId;

    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 10)
    private Action action;

    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "affected_user_id", nullable = false)
    private User affectedUser;

    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "medicine_id", nullable = false)
    private Medicine medicine;

    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "performed_by_id")
    private User performedBy;

    @Column(name = "performed_at", nullable = false) private LocalDateTime performedAt;

    @Column(name = "old_value", length = 1000) private String oldValue;
    @Column(name = "new_value", length = 1000) private String newValue;
}
