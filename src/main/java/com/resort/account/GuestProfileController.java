package com.resort.account;

import com.resort.shared.ApiResponse;
import com.resort.web.SessionGuard;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/account/guest-profiles")
public class GuestProfileController {
    private final GuestProfileRepository profiles;

    public GuestProfileController(GuestProfileRepository profiles) {
        this.profiles = profiles;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<?>> list(HttpSession session) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(profiles.list(SessionGuard.requireAccount(session))));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<?>> create(@Valid @RequestBody GuestProfileRepository.Details details,
                                                  HttpSession session) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(profiles.create(SessionGuard.requireAccount(session), details)));
    }
}
