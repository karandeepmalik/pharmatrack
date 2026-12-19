package com.pharma.medicinestock.controller;
import com.pharma.medicinestock.dto.StockAlertResponse;
import com.pharma.medicinestock.service.StockAlertService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController @RequestMapping("/api/stock-alerts") @RequiredArgsConstructor
public class StockAlertController {
    private final StockAlertService stockAlertService;

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<StockAlertResponse>> getStockAlerts() {
        return ResponseEntity.ok(stockAlertService.getLowStockAlerts());
    }
}
