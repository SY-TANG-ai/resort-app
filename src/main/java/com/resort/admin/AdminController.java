package com.resort.admin;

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
public class AdminController {

    @Autowired
    private RoomService roomService;

    /** C-07 · GET /api/rooms/search */
    @GetMapping("/api/rooms/search")
    public ApiResponse<Object> searchRooms(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestParam(name = "empty", required = false, defaultValue = "false") boolean empty) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = new HashMap<String, Object>();
        Object data = roomService.searchRooms(request);
        if (empty) {
            data = Collections.emptyList();   // S2：查不到房是正常结果，不是错误
        }
        return ApiResponse.ok(data);
    }

    /** C-08 · PATCH /api/rooms/{id}/availability */
    @PatchMapping("/api/rooms/{id}/availability")
    public ApiResponse<Object> updateRoom(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("id") int id,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = roomService.updateRoom(request);
        return ApiResponse.ok(data);
    }

}
