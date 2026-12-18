package com.pharma.medicinestock.dto;
import lombok.*;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class AuditLogResponse {
    private Long id;
    private String entityType;
    private Long entityId;
    private String action;
    private String affectedUsername;
    private String medicineName;
    private String specification;
    private String medicineType;
    private String performedByUsername;
    private String performedAt;
    private String oldValue;
    private String newValue;
}
