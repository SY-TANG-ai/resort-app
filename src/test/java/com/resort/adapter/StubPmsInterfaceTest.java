package com.resort.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** TC-NFR-06 / DS-EXT-05：PMS interface set 支持 BOOKING 与 ROOM_CHANGE，两个方向。 */
class StubPmsInterfaceTest {

    private final StubPmsInterface pms = new StubPmsInterface();

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"BOOKING", "ROOM_CHANGE"})
    @DisplayName("两类记录都能推送（OUTBOUND）和接收（INBOUND），记录内容完整保存")
    void bothTypesBothDirections(String type) {
        Map<?, ?> out = (Map<?, ?>) pms.record(type, Map.of("k", "v"));
        Map<?, ?> in = (Map<?, ?>) pms.receiveRecord(type, Map.of("k", "w"));

        assertEquals(type, out.get("recordType"));
        assertEquals("OUTBOUND", out.get("direction"));
        assertEquals("INBOUND", in.get("direction"));
        assertEquals(2, pms.records().size());
        assertEquals("w", pms.records().get(1).payload().get("k"));
    }

    @Test
    @DisplayName("pushBooking / pushRoomChange 生成字段完整的记录")
    void helperMethodsFillFields() {
        pms.pushBooking("R20261201001", "CREATED");
        pms.pushRoomChange(3, LocalDate.of(2026, 12, 1), "BLOCKED", 1200);

        assertEquals(Map.of("bookingNo", "R20261201001", "action", "CREATED"), pms.records().get(0).payload());
        assertEquals(Map.of("roomId", 3, "date", "2026-12-01", "status", "BLOCKED", "price", 1200),
                pms.records().get(1).payload());
        assertEquals("ROOM_CHANGE", pms.records().get(1).recordType());
    }

    @Test
    @DisplayName("未知类型、空 payload → IllegalArgumentException（Controller 里变成 400）")
    void rejectsUnknownTypeAndNullPayload() {
        assertThrows(IllegalArgumentException.class, () -> pms.record("INVOICE", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> pms.record(null, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> pms.receiveRecord("BOOKING", null));
        assertEquals(0, pms.records().size());
    }
}
