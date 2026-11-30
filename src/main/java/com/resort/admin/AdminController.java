package com.resort.admin;

import com.resort.admin.RoomDtos.StaffLoginRequest;
import com.resort.admin.RoomDtos.UpdateRoomRequest;
import com.resort.shared.ApiException;
import com.resort.shared.ApiResponse;
import com.resort.shared.ErrorCode;
import com.resort.web.SessionGuard;
import com.resort.web.StubGate;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 搜房和管理端接口（Owner：成员 3）。一条注解 = 契约 §4 表里一行；请求字段见契约 §4.1。
 * Controller 只做参数接收、登录检查和返回 envelope，规则都在 RoomService。
 *
 * ?fail= / ?empty= 是空壳阶段的调试参数，和其他 Controller 一样暂时保留，阶段 E 由成员 2 统一删除。
 */
@RestController
public class AdminController {

    private final RoomService roomService;
    private final String staffUsername;
    private final String staffPassword;

    public AdminController(RoomService roomService,
                           @Value("${resort.staff.username}") String staffUsername,
                           @Value("${resort.staff.password}") String staffPassword) {
        this.roomService = roomService;
        this.staffUsername = staffUsername;
        this.staffPassword = staffPassword;
    }

    /** C-07 · GET /api/rooms/search?checkIn=&checkOut=&roomCount= — 允许匿名；登录的有效会员 appliedPrice 为会员价 */
    @GetMapping("/api/rooms/search")
    public ApiResponse<Object> searchRooms(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestParam(name = "empty", required = false, defaultValue = "false") boolean empty,
            @RequestParam("checkIn") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam("checkOut") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut,
            @RequestParam("roomCount") int roomCount,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        Object data = roomService.searchRooms(checkIn, checkOut, roomCount, SessionGuard.optionalMemberId(session));
        if (empty) {
            data = Collections.emptyList();   // S2：查不到房是正常结果，不是错误
        }
        return ApiResponse.ok(data);
    }

    /** C-08 · PATCH /api/rooms/{id}/availability — 仅管理员；路径里的房间号必须传给 Service */
    @PatchMapping("/api/rooms/{id}/availability")
    public ApiResponse<Object> updateRoom(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("id") int id,
            @Valid @RequestBody UpdateRoomRequest body,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        SessionGuard.requireStaff(session);
        return ApiResponse.ok(roomService.updateRoom(id, body.date(), body.status(), body.price(), body.isConfirmed()));
    }

    /** C-22 · GET /api/admin/rooms?from=&to= — 仅管理员；管理页房态表（每间房每天一格） */
    @GetMapping("/api/admin/rooms")
    public ApiResponse<Object> listRoomDays(
            @RequestParam("from") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam("to") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            HttpSession session) {
        SessionGuard.requireStaff(session);
        return ApiResponse.ok(roomService.listRoomDays(from, to));
    }

    /** C-19 · POST /api/staff/login — 账号在 application.yml 的 resort.staff 下，成功后 session 里 role=STAFF */
    @PostMapping("/api/staff/login")
    public ApiResponse<Object> staffLogin(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @Valid @RequestBody StaffLoginRequest body,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        if (!sameText(staffUsername, body.username()) || !sameText(staffPassword, body.password())) {
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }
        session.setAttribute(SessionGuard.ROLE, SessionGuard.STAFF);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("staffName", staffUsername);
        data.put("role", SessionGuard.STAFF);
        return ApiResponse.ok(data);
    }

    /** C-23 · POST /api/staff/logout — 退出管理员身份（会员登录状态不受影响） */
    @PostMapping("/api/staff/logout")
    public ApiResponse<Object> staffLogout(HttpSession session) {
        session.removeAttribute(SessionGuard.ROLE);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("role", null);
        return ApiResponse.ok(data);
    }

    /** 比较账号密码时不因为前几个字符对了就提前返回。 */
    private static boolean sameText(String expected, String actual) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }
}
