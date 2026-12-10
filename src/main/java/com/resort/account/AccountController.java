package com.resort.account;

import com.resort.member.MemberDtos;
import com.resort.member.MemberService;
import com.resort.shared.ApiResponse;
import com.resort.web.SessionGuard;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/account")
public class AccountController {
    private final AccountService accounts;
    private final MemberService memberships;

    public AccountController(AccountService accounts, MemberService memberships) {
        this.accounts = accounts;
        this.memberships = memberships;
    }

    public record Credentials(@NotBlank @Email @Size(max = 120) String email,
                              @NotBlank @Size(min = 8, max = 72) String password) {}
    public record EmailAddress(@NotBlank @Email @Size(max = 120) String email) {}
    public record Verification(@NotBlank @Email @Size(max = 120) String email,
                               @NotBlank @Size(max = 80) String code) {}
    public record PasswordReset(@NotBlank @Email @Size(max = 120) String email,
                                @NotBlank @Size(max = 80) String code,
                                @NotBlank @Size(min = 8, max = 72) String password) {}

    @PostMapping("/register")
    public ApiResponse<?> register(@Valid @RequestBody Credentials body) {
        accounts.register(body.email(), body.password());
        return ApiResponse.ok(Map.of("verificationRequired", true));
    }

    @PostMapping("/verify")
    public ApiResponse<?> verify(@Valid @RequestBody Verification body) {
        accounts.verify(body.email(), body.code());
        return ApiResponse.ok(Map.of("verified", true));
    }

    @PostMapping("/login")
    public ApiResponse<?> login(@Valid @RequestBody MemberDtos.LoginRequest body, HttpServletRequest request) {
        var profile = accounts.login(body.email(), body.password());
        HttpSession session = request.getSession();
        request.changeSessionId();
        session.setAttribute(SessionGuard.ACCOUNT_ID, profile.accountId());
        session.setAttribute(SessionGuard.MEMBER_ID, profile.memberId());
        return ApiResponse.ok(profile);
    }

    @GetMapping
    public ApiResponse<?> current(HttpSession session) {
        return ApiResponse.ok(accounts.profile(SessionGuard.requireAccount(session)));
    }

    @PostMapping("/logout")
    public ApiResponse<?> logout(HttpSession session) {
        session.removeAttribute(SessionGuard.ACCOUNT_ID);
        session.removeAttribute(SessionGuard.MEMBER_ID);
        session.removeAttribute(SessionGuard.MEMBER_STATUS);
        session.removeAttribute(SessionGuard.MEMBER_EXPIRY);
        return ApiResponse.ok(Map.of("signedIn", false));
    }

    @PostMapping("/reset-request")
    public ApiResponse<?> resetRequest(@Valid @RequestBody EmailAddress body) {
        accounts.requestReset(body.email());
        return ApiResponse.ok(Map.of("requested", true));
    }

    @PostMapping("/reset")
    public ApiResponse<?> reset(@Valid @RequestBody PasswordReset body) {
        accounts.reset(body.email(), body.code(), body.password());
        return ApiResponse.ok(Map.of("reset", true));
    }

    @Transactional
    @PostMapping("/membership")
    public ApiResponse<?> membership(@Valid @RequestBody MemberDtos.MembershipRequest body, HttpSession session) {
        int accountId = SessionGuard.requireAccount(session);
        int memberId = accounts.membershipId(accountId);
        memberships.buyMembership(memberId, body);
        session.setAttribute(SessionGuard.MEMBER_ID, memberId);
        return ApiResponse.ok(accounts.profile(accountId));
    }

    @PostMapping("/renew")
    public ApiResponse<?> renew(@Valid @RequestBody MemberDtos.MembershipRequest body, HttpSession session) {
        int accountId = SessionGuard.requireAccount(session);
        var profile = accounts.profile(accountId);
        if (profile.memberId() == null) throw new com.resort.shared.ApiException(com.resort.shared.ErrorCode.NOT_MEMBER);
        memberships.renew(profile.memberId(), body);
        return ApiResponse.ok(accounts.profile(accountId));
    }
}
