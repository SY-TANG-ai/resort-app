package com.resort.adapter;

import com.resort.shared.ApiResponse;
import com.resort.web.StubGate;
import com.resort.adapter.PmsInterface;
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
public class PmsStubController {

    @Autowired
    private PmsInterface pmsInterface;

    /** C-18 · POST /api/pms/records */
    @PostMapping("/api/pms/records")
    public ApiResponse<Object> record(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = pmsInterface.record("ROOM_CHANGE", request);
        return ApiResponse.ok(data);
    }

}
