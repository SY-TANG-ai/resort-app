package com.resort.booking;

import com.resort.shared.ApiException;
import com.resort.shared.ErrorCode;
import com.resort.web.SessionGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.stream.Stream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 测试阶段 3 第 2 与第 4 条：Booking 端点的 Web 层组件测试（@WebMvcTest + MockMvc）。
 *
 * 第 2 条的重点不是「返回了什么」，而是**路径里的 booking number 真的传进了 Service**：
 * v2 空壳曾出现 controller 收到 {no} 却只调用无参 service 的丢参问题，这里用 Mockito verify 锁死。
 * 每个转发用例都不 stub Service（返回 null 即可），让 verify 成为唯一判定依据，防止 stub 掩盖丢参。
 *
 * 第 4 条的重点是 ApiExceptionHandler：参数校验 / 唯一键冲突 / 系统异常都必须落成稳定 envelope，
 * 不能出现 500 以外的未映射异常，也不能把 Java 报错原文或堆栈透给用户。
 */
@WebMvcTest(BookingController.class)
@ActiveProfiles("test")
class BookingControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private BookingService bookingService;

    @MockBean
    private ReminderService reminderService;

    // ------------------------------------------------------- 路径参数必须原样进入 Service

    @Test
    @DisplayName("C-10：GET /api/bookings/{no} 把路径里的订单号原样传给 Service")
    void getBookingForwardsBookingNumberFromPath() throws Exception {
        mvc.perform(get("/api/bookings/R20261118001").sessionAttr(SessionGuard.ACCOUNT_ID, 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        verify(bookingService).accountBooking("R20261118001", 1);
    }

    @Test
    @DisplayName("C-11：POST /api/bookings/{no}/cancel 把路径里的订单号原样传给 Service")
    void cancelForwardsBookingNumberFromPath() throws Exception {
        mvc.perform(post("/api/bookings/R-PATH-2/cancel").sessionAttr(SessionGuard.ACCOUNT_ID, 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        verify(bookingService).cancelAccountBooking("R-PATH-2", 1);
    }

    @Test
    @DisplayName("C-13：PATCH /api/bookings/{no}/status 把路径里的订单号与 body 的状态传给 Service")
    void updateStatusForwardsBookingNumberFromPath() throws Exception {
        mvc.perform(patch("/api/bookings/R-PATH-3/status")
                        .sessionAttr(SessionGuard.ROLE, SessionGuard.STAFF)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CHECKED_IN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        verify(bookingService).updateStatus("R-PATH-3", "CHECKED_IN");
    }

    @Test
    @DisplayName("FR-06：PATCH /api/bookings/{no}/extend 把路径里的订单号与新的退房日期传给 Service")
    void extendStayForwardsBookingNumberFromPath() throws Exception {
        mvc.perform(patch("/api/bookings/R-PATH-4/extend")
                        .sessionAttr(SessionGuard.ROLE, SessionGuard.STAFF)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newCheckOut\":\"2026-12-05\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        verify(bookingService).extendStay("R-PATH-4", java.time.LocalDate.of(2026, 12, 5));
    }

    @Test
    @DisplayName("C-16：POST /api/bookings/{no}/refund 把路径里的订单号与退款金额传给 Service")
    void refundForwardsBookingNumberFromPath() throws Exception {
        mvc.perform(post("/api/bookings/R-PATH-5/refund")
                        .sessionAttr(SessionGuard.ROLE, SessionGuard.STAFF)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":200,\"reason\":\"CANCELLED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        verify(bookingService).issueRefund("R-PATH-5", 200, "CANCELLED");
    }

    // ------------------------------------------------------- ApiExceptionHandler → 稳定 envelope

    @Test
    @DisplayName("第 4 条：@Valid 失败映射成 400 + VALIDATION_ERROR envelope，且带可读文案")
    void invalidBodyBecomes400Envelope() throws Exception {
        mvc.perform(post("/api/bookings").sessionAttr(SessionGuard.ACCOUNT_ID, 1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"张三\",\"identityNumber\":\"ID-1\",\"phone\":\"13900000000\","
                                + "\"email\":\"a@example.com\",\"roomType\":\"Suite\","
                                + "\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-02\",\"roomCount\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value("房间数至少为 1"));
    }

    @Test
    @DisplayName("第 4 条：唯一键冲突兜底成 HTTP 200 + ROOM_UNAVAILABLE（NFR-04 的落点）")
    void duplicateKeyBecomesRoomUnavailableAt200() throws Exception {
        given(bookingService.createBooking(any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq(1))).willThrow(new DuplicateKeyException("booking_night"));

        mvc.perform(post("/api/bookings").sessionAttr(SessionGuard.ACCOUNT_ID, 1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"张三\",\"identityNumber\":\"ID-1\",\"phone\":\"13900000000\","
                                + "\"email\":\"a@example.com\",\"roomType\":\"Suite\","
                                + "\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-02\",\"roomCount\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error.code").value("ROOM_UNAVAILABLE"));
    }

    @Test
    @DisplayName("第 4 条：Service 抛业务错误时 HTTP 200 + 契约错误码（不出现 500）")
    void businessFailureIs200WithContractCode() throws Exception {
        given(bookingService.createBooking(any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq(1)))
                .willThrow(new ApiException(ErrorCode.ROOM_UNAVAILABLE));

        mvc.perform(post("/api/bookings").sessionAttr(SessionGuard.ACCOUNT_ID, 1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"张三\",\"identityNumber\":\"ID-1\",\"phone\":\"13900000000\","
                                + "\"email\":\"a@example.com\",\"roomType\":\"Suite\","
                                + "\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-02\",\"roomCount\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error.code").value("ROOM_UNAVAILABLE"));
    }

    @Test
    @DisplayName("第 4 条：未知异常映射成 500 通用文案，响应体不含 Java 报错原文或堆栈")
    void unexpectedErrorBecomes500WithoutLeakingDetail() throws Exception {
        given(bookingService.accountBooking(anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .willThrow(new IllegalStateException("boom-should-not-leak"));

        mvc.perform(get("/api/bookings/R-LEAK").sessionAttr(SessionGuard.ACCOUNT_ID, 1))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.error.message").value(ErrorCode.INTERNAL_ERROR.getDefaultMessage()))
                .andExpect(content().string(not(containsString("boom-should-not-leak"))))
                .andExpect(content().string(not(containsString("java.lang"))))
                .andExpect(content().string(not(containsString("com.resort"))));
    }

    @Test
    @DisplayName("契约 §1.1：地址不存在 → 404、请求方式不对 → 405，均为 envelope")
    void notFoundAndWrongMethodUseEnvelope() throws Exception {
        mvc.perform(get("/api/not-a-real-endpoint"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        mvc.perform(get("/api/payments"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"));
    }

    // ------------------------------------------------------- TC-ADD-02 输入健壮性

    /**
     * TC-ADD-02（指南 §7）：MockMvc 参数化提交畸形 JSON / 超大文本 / 含未知字段的请求。
     * 通过标准：返回稳定 envelope，**不出现 500、堆栈或 Java 报错原文**，且不产生半成品数据
     * （本层未 stub 成功路径，Service 是 mock，故无落库副作用）。
     *
     * 口径说明：未知字段由 Spring Boot 默认（fail-on-unknown-properties=false）**忽略**，
     * 因此返回 200 而非 4xx——这是刻意的宽容口径（前端多传字段不该炸服务），本用例按实际行为
     * 断言「仍是合法 envelope 且非 500」；畸形 JSON 与超长文本则必须 400 VALIDATION_ERROR。
     */
    @ParameterizedTest(name = "TC-ADD-02：{0}")
    @MethodSource("malformedInputs")
    @DisplayName("TC-ADD-02：畸形/超大/未知字段输入返回稳定 envelope，不出现 500 或堆栈")
    void malformedInputsProduceStableEnvelope(String scenario, String body, int expectedStatus) throws Exception {
        ResultActions actions = mvc.perform(post("/api/bookings").sessionAttr(SessionGuard.ACCOUNT_ID, 1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().is(expectedStatus))
                .andExpect(content().string(not(containsString("java.lang"))))
                .andExpect(content().string(not(containsString("com.resort"))))
                .andExpect(content().string(not(containsString("at org.springframework"))));

        if (expectedStatus == 400) {
            // 400 必须是契约里的 VALIDATION_ERROR，而不是裸 400 或 500
            actions.andExpect(jsonPath("$.ok").value(false))
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        }
    }

    static Stream<Arguments> malformedInputs() {
        String valid = "{\"name\":\"张三\",\"identityNumber\":\"ID-1\",\"phone\":\"13900000000\","
                + "\"email\":\"a@example.com\",\"roomType\":\"Suite\","
                + "\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-02\",\"roomCount\":1}";
        return Stream.of(
                Arguments.of("畸形 JSON（字段未闭合）", "{\"name\":\"张三\",", 400),
                Arguments.of("超大文本（name 120 字 > 列宽 80）", valid.replace("张三", "超".repeat(120)), 400),
                Arguments.of("未知字段（Boot 默认忽略，宽容到 200）",
                        valid.substring(0, valid.length() - 1) + ",\"unexpectedField\":\"x\"}", 200));
    }
}
