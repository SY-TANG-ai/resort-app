package com.resort.member;

import com.resort.shared.ApiResponse;
import com.resort.web.StubGate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * 端点路径与方法名由 api-contract.md §4 表派生，一条注解 = 表里一行。
 * 类上故意不写 @RequestMapping，方便对照契约肉眼核对。
 */
@RestController
public class MemberController {

    @Autowired
    private MemberService memberService;

    /** C-01 · POST /api/members/register */
    @PostMapping("/api/members/register")
    public ApiResponse<Object> register(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = memberService.register(request);
        return ApiResponse.ok(data);
    }

    /** C-02 · POST /api/members/login */
    @PostMapping("/api/members/login")
    public ApiResponse<Object> login(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = memberService.login(request);
        return ApiResponse.ok(data);
    }

    /** C-03 · POST /api/members/password-reset */
    @PostMapping("/api/members/password-reset")
    public ApiResponse<Object> resetPassword(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = memberService.resetPassword(request);
        return ApiResponse.ok(data);
    }

    /** C-04 · POST /api/members/{id}/membership */
    @PostMapping("/api/members/{id}/membership")
    public ApiResponse<Object> buyMembership(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("id") int id,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = memberService.buyMembership(request);
        return ApiResponse.ok(data);
    }

    /** C-05 · POST /api/members/{id}/renew */
    @PostMapping("/api/members/{id}/renew")
    public ApiResponse<Object> renew(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("id") int id,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = memberService.renew(request);
        return ApiResponse.ok(data);
    }

    /** C-06 · GET /api/members/{id}/quote */
    @GetMapping("/api/members/{id}/quote")
    public ApiResponse<Object> quote(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("id") int id) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = new HashMap<String, Object>();
        Object data = memberService.quote(request);
        return ApiResponse.ok(data);
    }

}
