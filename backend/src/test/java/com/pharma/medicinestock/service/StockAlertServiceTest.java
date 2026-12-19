package com.pharma.medicinestock.service;

import com.pharma.medicinestock.dto.StockAlertResponse;
import com.pharma.medicinestock.entity.Medicine;
import com.pharma.medicinestock.entity.User;
import com.pharma.medicinestock.repository.MedicineRepository;
import com.pharma.medicinestock.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("StockAlertService")
class StockAlertServiceTest {

    @Mock UserRepository userRepository;
    @Mock MedicineRepository medicineRepository;
    @Mock CurrentStockCalculator currentStockCalculator;
    @InjectMocks StockAlertService service;

    private User vasu, riona, atif, dhairya, other;
    private Medicine tablet50, vial2, retired;

    private static User user(long id, String name) {
        User u = new User(); u.setId(id); u.setUsername(name); return u;
    }

    private static Medicine medicine(long id, Medicine.MedicineType type, double spec, boolean active) {
        Medicine m = Medicine.builder().id(id).name("Shield FX").type(type).specification(spec).build();
        m.setActive(active);
        return m;
    }

    private static Map<String, BigDecimal> stock(Object... kv) {
        java.util.HashMap<String, BigDecimal> m = new java.util.HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], new BigDecimal(kv[i + 1].toString()));
        return m;
    }

    @BeforeEach
    void setUp() {
        // Production usernames are capitalised; matching is case-insensitive.
        vasu = user(1, "Vasu"); riona = user(2, "riona"); atif = user(3, "Atif"); dhairya = user(4, "Dhairya");
        other = user(5, "Karan");
        tablet50 = medicine(10, Medicine.MedicineType.TABLET, 50, true);
        vial2 = medicine(11, Medicine.MedicineType.VIAL, 2, true);
        retired = medicine(12, Medicine.MedicineType.TABLET, 25, false);
        lenient().when(userRepository.findAll()).thenReturn(List.of(vasu, riona, atif, dhairya, other));
        lenient().when(medicineRepository.findAllById(any())).thenReturn(List.of(tablet50, vial2, retired));
        lenient().when(currentStockCalculator.settledQuantitiesForUser(any())).thenReturn(Map.of());
    }

    @Test
    @DisplayName("Vasu + Riona combined at 3 or below alerts, with each member's share")
    void vasuRionaCombinedAtThreshold() {
        when(currentStockCalculator.settledQuantitiesForUser(1L)).thenReturn(stock("10|REGULAR_MEDICINE_STOCK", "2.5"));
        when(currentStockCalculator.settledQuantitiesForUser(2L)).thenReturn(stock("10|REGULAR_MEDICINE_STOCK", "0.5"));

        List<StockAlertResponse> alerts = service.getLowStockAlerts();

        assertThat(alerts).hasSize(1);
        StockAlertResponse a = alerts.get(0);
        assertThat(a.getGroupLabel()).isEqualTo("Vasu + Riona");
        assertThat(a.getMedicineId()).isEqualTo(10L);
        assertThat(a.getMedicineType()).isEqualTo("TABLET");
        assertThat(a.getCombinedQuantity()).isEqualByComparingTo("3");
        assertThat(a.getThreshold()).isEqualByComparingTo("3");
        assertThat(a.getMembers()).extracting(StockAlertResponse.MemberQuantity::getUsername)
                .containsExactly("Vasu", "riona");
    }

    @Test
    @DisplayName("Vasu + Riona combined above 3 does not alert, even if one of them alone is low")
    void vasuRionaAboveThreshold() {
        when(currentStockCalculator.settledQuantitiesForUser(1L)).thenReturn(stock("10|REGULAR_MEDICINE_STOCK", "0"));
        when(currentStockCalculator.settledQuantitiesForUser(2L)).thenReturn(stock("10|REGULAR_MEDICINE_STOCK", "3.1"));

        assertThat(service.getLowStockAlerts()).isEmpty();
    }

    @Test
    @DisplayName("Atif + Dhairya use a threshold of 5, for vials as well as tablets")
    void atifDhairyaThresholdFive() {
        when(currentStockCalculator.settledQuantitiesForUser(3L))
                .thenReturn(stock("11|REGULAR_MEDICINE_STOCK", "5", "10|REGULAR_MEDICINE_STOCK", "5"));
        when(currentStockCalculator.settledQuantitiesForUser(4L))
                .thenReturn(stock("10|REGULAR_MEDICINE_STOCK", "1"));

        List<StockAlertResponse> alerts = service.getLowStockAlerts();

        assertThat(alerts).hasSize(1);
        assertThat(alerts.get(0).getGroupLabel()).isEqualTo("Atif + Dhairya");
        assertThat(alerts.get(0).getMedicineType()).isEqualTo("VIAL");
        assertThat(alerts.get(0).getCombinedQuantity()).isEqualByComparingTo("5");
        // A member with no history of that spec still shows, at 0.
        assertThat(alerts.get(0).getMembers().get(1).getQuantity()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("admin-type stock, retired medicines and users outside the groups are ignored")
    void ignoresAdminStockRetiredAndOthers() {
        when(currentStockCalculator.settledQuantitiesForUser(1L)).thenReturn(stock(
                "10|ADMIN_MEDICINE_STOCK", "0", "12|REGULAR_MEDICINE_STOCK", "0"));

        assertThat(service.getLowStockAlerts()).isEmpty();
        verify(currentStockCalculator, never()).settledQuantitiesForUser(5L);
    }

    @Test
    @DisplayName("a group whose users don't exist (e.g. local dev) is skipped without error")
    void missingUsersSkipped() {
        when(userRepository.findAll()).thenReturn(List.of(other));

        assertThat(service.getLowStockAlerts()).isEmpty();
        verifyNoInteractions(currentStockCalculator);
    }

    @Test
    @DisplayName("alerts are sorted lowest combined stock first")
    void sortedByQuantity() {
        when(currentStockCalculator.settledQuantitiesForUser(1L)).thenReturn(stock("10|REGULAR_MEDICINE_STOCK", "2"));
        when(currentStockCalculator.settledQuantitiesForUser(3L)).thenReturn(stock("11|REGULAR_MEDICINE_STOCK", "0"));

        assertThat(service.getLowStockAlerts()).extracting(StockAlertResponse::getGroupLabel)
                .containsExactly("Atif + Dhairya", "Vasu + Riona");
    }
}
