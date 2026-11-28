package com.resort.admin;

import com.resort.shared.ApiException;
import com.resort.shared.ApiResponse;
import com.resort.shared.ErrorCode;
import com.resort.web.SessionGuard;
import com.resort.web.StubFixtures;
import com.resort.web.StubGate;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * 端点路径与方法名由 api-contract.md §4 表派生，一条注解 = 表里一行；请求字段见契约 §4.1。
 * 类上故意不写 @RequestMapping，方便对照契约肉眼核对。
 */
@RestController
public class AdminController {

    @Autowired
    private RoomService roomService;

    @Value("${resort.staff.username}")
    private String staffUsername;

    @Value("${resort.staff.password}")
    private String staffPassword;

    /** C-07 · GET /api/rooms/search?checkIn=&checkOut=&roomCount= — 三个参数都必填 */
    @GetMapping("/api/rooms/search")
    public ApiResponse<Object> searchRooms(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestParam(name = "empty", required = false, defaultValue = "false") boolean empty,
            @RequestParam("checkIn") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam("checkOut") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut,
            @RequestParam("roomCount") int roomCount) {
        StubGate.failIfRequested(fail);
        if (!checkOut.isAfter(checkIn)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "退房日期必须晚于入住日期");
        }
        if (roomCount < 1) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "房间数至少为 1");
        }
        Map<String, Object> request = new HashMap<String, Object>();
        request.put("checkIn", checkIn);
        request.put("checkOut", checkOut);
        request.put("roomCount", roomCount);
        Object data = roomService.searchRooms(request);
        if (empty) {
            data = Collections.emptyList();   // S2：查不到房是正常结果，不是错误
        }
        return ApiResponse.ok(data);
    }

    /** C-08 · PATCH /api/rooms/{id}/availability — 仅管理员 */
    @PatchMapping("/api/rooms/{id}/availability")
    public ApiResponse<Object> updateRoom(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("id") int id,
            @RequestBody(required = false) Map<String, Object> body,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        SessionGuard.requireStaff(session);
        return ApiResponse.ok(roomService.updateRoom(body));
    }

    /** C-19 · POST /api/staff/login — 账号在 application.yml 的 resort.staff 下，成功后 session 里 role=STAFF */
    @PostMapping("/api/staff/login")
    public ApiResponse<Object> staffLogin(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        Object username = body == null ? null : body.get("username");
        Object password = body == null ? null : body.get("password");
        if (!staffUsername.equals(username) || !staffPassword.equals(password)) {
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }
        session.setAttribute(SessionGuard.ROLE, SessionGuard.STAFF);
        return ApiResponse.ok(StubFixtures.payload("C-19"));
    }
}
