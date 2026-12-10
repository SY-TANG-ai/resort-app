package com.resort.admin;

import com.resort.shared.ApiResponse;
import com.resort.shared.PaymentRepository;
import com.resort.web.SessionGuard;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PaymentLedgerController {
    private final PaymentRepository payments;

    public PaymentLedgerController(PaymentRepository payments) {
        this.payments = payments;
    }

    @GetMapping("/api/admin/payments")
    public ApiResponse<?> list(HttpSession session) {
        SessionGuard.requireStaff(session);
        return ApiResponse.ok(payments.listTransactions());
    }
}
