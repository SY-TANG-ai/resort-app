package com.resort.adapter;

import com.resort.shared.ApiResponse;
import com.resort.web.StubGate;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * C-18 · PMS 发给本系统的记录入口（Owner：成员 3）。记录类型由请求里的 recordType 决定，
 * 不再写死 ROOM_CHANGE；BOOKING 和 ROOM_CHANGE 以外的类型返回 400 VALIDATION_ERROR。
 */
@RestController
public class PmsStubController {

    /** C-18 请求体（契约 §4.1）。 */
    public record PmsRecordRequest(@NotBlank String recordType, @NotNull Map<String, Object> payload) {
    }

    private final PmsInterface pmsInterface;

    public PmsStubController(PmsInterface pmsInterface) {
        this.pmsInterface = pmsInterface;
    }

    /** C-18 · POST /api/pms/records */
    @PostMapping("/api/pms/records")
    public ApiResponse<Object> record(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @Valid @RequestBody PmsRecordRequest body) {
        StubGate.failIfRequested(fail);
        return ApiResponse.ok(pmsInterface.receiveRecord(body.recordType(), body.payload()));
    }
}
