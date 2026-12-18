package com.pharma.medicinestock.service;

import com.pharma.medicinestock.dto.StockAlertResponse;
import com.pharma.medicinestock.entity.Medicine;
import com.pharma.medicinestock.entity.MedicineStock;
import com.pharma.medicinestock.entity.User;
import com.pharma.medicinestock.repository.MedicineRepository;
import com.pharma.medicinestock.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Low-stock alerts for the admin dashboard. Each watched group is a set of field users whose
 * stock is pooled (they cover the same area), with a threshold: when the group's COMBINED
 * settled (dispatchable now, in-transit excluded) REGULAR stock of any one medicine spec drops
 * to the threshold or below, that spec is alerted. Vials and tablets alike, each spec on its own,
 * since one spec can't stand in for another.
 *
 * Only specs the group has a ledger history for are checked, so a spec they never carry doesn't
 * alert forever at 0; inactive (retired) medicines are skipped for the same reason.
 * Computed live on each call from the same reconstruction everything else uses — no stored state.
 */
@Service
@RequiredArgsConstructor
public class StockAlertService {

    public record WatchGroup(String label, List<String> usernames, BigDecimal threshold) {}

    /** Usernames as they exist in production (matched case-insensitively). */
    static final List<WatchGroup> WATCH_GROUPS = List.of(
            new WatchGroup("Vasu + Riona", List.of("Vasu", "Riona"), new BigDecimal("3")),
            new WatchGroup("Atif + Dhairya", List.of("Atif", "Dhairya"), new BigDecimal("5")));

    private static final String REGULAR = MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK.name();

    private final UserRepository userRepository;
    private final MedicineRepository medicineRepository;
    private final CurrentStockCalculator currentStockCalculator;

    @Transactional(readOnly = true)
    public List<StockAlertResponse> getLowStockAlerts() {
        Map<String, User> usersByLowerName = userRepository.findAll().stream()
                .collect(Collectors.toMap(u -> u.getUsername().toLowerCase(Locale.ROOT), Function.identity(), (a, b) -> a));

        List<StockAlertResponse> alerts = new ArrayList<>();
        for (WatchGroup group : WATCH_GROUPS) {
            List<User> members = group.usernames().stream()
                    .map(n -> usersByLowerName.get(n.toLowerCase(Locale.ROOT)))
                    .filter(Objects::nonNull).toList();
            if (members.isEmpty()) continue;

            // medicineId -> (username -> settled qty), insertion-ordered so member order is stable
            Map<Long, Map<String, BigDecimal>> perMedicine = new HashMap<>();
            for (User member : members) {
                for (Map.Entry<String, BigDecimal> e : currentStockCalculator.settledQuantitiesForUser(member.getId()).entrySet()) {
                    String[] key = e.getKey().split("\\|");
                    if (!REGULAR.equals(key[1])) continue;
                    perMedicine.computeIfAbsent(Long.valueOf(key[0]), k -> new LinkedHashMap<>())
                            .merge(member.getUsername(), e.getValue(), BigDecimal::add);
                }
            }
            if (perMedicine.isEmpty()) continue;

            Map<Long, Medicine> medicines = medicineRepository.findAllById(perMedicine.keySet()).stream()
                    .collect(Collectors.toMap(Medicine::getId, Function.identity()));

            for (Map.Entry<Long, Map<String, BigDecimal>> e : perMedicine.entrySet()) {
                Medicine m = medicines.get(e.getKey());
                if (m == null || !m.isActive()) continue;
                BigDecimal combined = e.getValue().values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
                if (combined.compareTo(group.threshold()) > 0) continue;

                List<StockAlertResponse.MemberQuantity> memberQtys = members.stream()
                        .map(u -> StockAlertResponse.MemberQuantity.builder()
                                .username(u.getUsername())
                                .quantity(e.getValue().getOrDefault(u.getUsername(), BigDecimal.ZERO))
                                .build())
                        .toList();
                alerts.add(StockAlertResponse.builder()
                        .groupLabel(group.label())
                        .medicineId(m.getId())
                        .medicineName(m.getName())
                        .medicineType(m.getType() != null ? m.getType().name() : null)
                        .specification(m.getSpecification())
                        .combinedQuantity(combined)
                        .threshold(group.threshold())
                        .members(memberQtys)
                        .build());
            }
        }
        alerts.sort(Comparator.comparing(StockAlertResponse::getCombinedQuantity)
                .thenComparing(StockAlertResponse::getGroupLabel)
                .thenComparing(StockAlertResponse::getMedicineName));
        return alerts;
    }
}
