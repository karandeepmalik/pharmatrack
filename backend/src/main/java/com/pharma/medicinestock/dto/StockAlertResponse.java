package com.pharma.medicinestock.dto;
import lombok.*;
import java.math.BigDecimal;
import java.util.List;

/** One low-stock alert: a watched group's combined settled stock of one medicine spec. */
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class StockAlertResponse {
    private String groupLabel;
    private Long medicineId;
    private String medicineName;
    private String medicineType;
    private Double specification;
    private BigDecimal combinedQuantity;
    private BigDecimal threshold;
    private List<MemberQuantity> members;

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class MemberQuantity {
        private String username;
        private BigDecimal quantity;
    }
}
