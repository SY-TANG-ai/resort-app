package com.resort.admin;

import com.resort.shared.RoomAvailabilityStatus;
import com.resort.web.SessionGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AdminController 的 Web 层组件测试（测试阶段 3）：@WebMvcTest + MockMvc，RoomService 用 MockBean。
 * 重点：路径里的房间号原样进入 Service；管理端接口要求 staff session；请求体按契约 §4.1 校验。
 */
@WebMvcTest(AdminController.class)
@ActiveProfiles("test")
class AdminControllerTest {

    private static final String VALID_UPDATE = "{\"date\":\"2026-12-01\",\"status\":\"BLOCKED\",\"price\":800}";

    @Autowired
    private MockMvc mvc;

    @MockBean
    private RoomService roomService;

    private static MockHttpSession staffSession() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionGuard.ROLE, SessionGuard.STAFF);
        return session;
    }

    @Test
    @DisplayName("C-08：路径里的房间号、日期、状态、价格、confirmed 原样传给 Service")
    void updateRoomForwardsPathRoomId() throws Exception {
        mvc.perform(patch("/api/rooms/42/availability").session(staffSession())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-12-01\",\"status\":\"BLOCKED\",\"price\":900,\"confirmed\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        verify(roomService).updateRoom(42, LocalDate.of(2026, 12, 1), RoomAvailabilityStatus.BLOCKED, 900, true);
    }

    @Test
    @DisplayName("C-08：不传 confirmed 等于 false（第一次只检查冲突）")
    void confirmedDefaultsToFalse() throws Exception {
        mvc.perform(patch("/api/rooms/1/availability").session(staffSession())
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_UPDATE))
                .andExpect(status().isOk());

        verify(roomService).updateRoom(1, LocalDate.of(2026, 12, 1), RoomAvailabilityStatus.BLOCKED, 800, false);
    }

    @Test
    @DisplayName("C-08：没有管理员登录 → NOT_STAFF，Service 不会被调用")
    void updateRoomRequiresStaff() throws Exception {
        mvc.perform(patch("/api/rooms/1/availability")
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_UPDATE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error.code").value("NOT_STAFF"));

        verify(roomService, never()).updateRoom(anyInt(), any(), any(), anyInt(), anyBoolean());
    }

    @Test
    @DisplayName("C-08：缺字段、状态写错、价格为 0 → 400 VALIDATION_ERROR，不暴露 Java 报错原文")
    void updateRoomValidatesBody() throws Exception {
        for (String body : List.of("{}",
                "{\"date\":\"2026-12-01\",\"status\":\"OCCUPIED\",\"price\":800}",
                "{\"date\":\"2026-12-01\",\"status\":\"BLOCKED\",\"price\":0}",
                "{\"date\":\"12/01/2026\",\"status\":\"BLOCKED\",\"price\":800}")) {
            mvc.perform(patch("/api/rooms/1/availability").session(staffSession())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                    .andExpect(content().string(not(containsString("Exception"))));
        }
        verify(roomService, never()).updateRoom(anyInt(), any(), any(), anyInt(), anyBoolean());
    }

    @Test
    @DisplayName("C-07：搜房允许匿名；session 里有会员时把会员 ID 传给 Service")
    void searchPassesOptionalMemberId() throws Exception {
        mvc.perform(get("/api/rooms/search").param("checkIn", "2026-12-01").param("checkOut", "2026-12-03")
                        .param("roomCount", "2"))
                .andExpect(status().isOk());
        verify(roomService).searchRooms(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3), 2, null);

        MockHttpSession member = new MockHttpSession();
        member.setAttribute(SessionGuard.MEMBER_ID, 7);
        mvc.perform(get("/api/rooms/search").session(member).param("checkIn", "2026-12-01")
                        .param("checkOut", "2026-12-02").param("roomCount", "1"))
                .andExpect(status().isOk());
        verify(roomService).searchRooms(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2), 1, 7);
    }

    @Test
    @DisplayName("C-19：账号密码正确 → session 里 role=STAFF；错误 → INVALID_CREDENTIALS，session 不变")
    void staffLogin() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/api/staff/login").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"Admin@123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("STAFF"));
        org.junit.jupiter.api.Assertions.assertEquals(SessionGuard.STAFF, session.getAttribute(SessionGuard.ROLE));

        MockHttpSession other = new MockHttpSession();
        mvc.perform(post("/api/staff/login").session(other).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin@123\"}"))
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
        org.junit.jupiter.api.Assertions.assertNull(other.getAttribute(SessionGuard.ROLE));
    }

    @Test
    @DisplayName("C-23：退出后再调管理端接口 → NOT_STAFF")
    void logoutRemovesStaffRole() throws Exception {
        MockHttpSession session = staffSession();
        mvc.perform(post("/api/staff/logout").session(session)).andExpect(jsonPath("$.ok").value(true));
        mvc.perform(get("/api/admin/rooms").session(session).param("from", "2026-12-01").param("to", "2026-12-03"))
                .andExpect(jsonPath("$.error.code").value("NOT_STAFF"));
    }

    @Test
    @DisplayName("C-22：房态表要管理员登录，日期原样传给 Service")
    void roomGrid() throws Exception {
        when(roomService.listRoomDays(any(), any())).thenReturn(List.of());
        mvc.perform(get("/api/admin/rooms").session(staffSession()).param("from", "2026-12-01").param("to", "2026-12-07"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());
        verify(roomService).listRoomDays(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7));

        mvc.perform(get("/api/admin/rooms").param("from", "2026-12-01").param("to", "2026-12-07"))
                .andExpect(jsonPath("$.error.code").value("NOT_STAFF"));
        verify(roomService, never()).searchRooms(any(), any(), anyInt(), isNull());
    }
}
