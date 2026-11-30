package com.resort.adapter;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * NFR-06 的 PMS interface set（Owner：成员 3）。两个方向、两类记录：
 *  - 本系统 → PMS：{@link #record} / {@link #pushBooking} / {@link #pushRoomChange}（下单后、房态变更后推送）；
 *  - PMS → 本系统：{@link #receiveRecord}（PMS 通过 POST /api/pms/records 发来的记录）。
 * 记录类型只有 BOOKING 和 ROOM_CHANGE，其他类型一律拒绝（IllegalArgumentException → 400）。
 *
 * 真实 PMS 是可选的（DS §5.2），目前只有 {@link StubPmsInterface}。换成真实实现时，
 * BookingService / RoomService 不需要改代码。PMS 失败不能影响下单和改房态，调用方都按 best-effort 处理。
 */
public interface PmsInterface {

    String BOOKING = "BOOKING";
    String ROOM_CHANGE = "ROOM_CHANGE";
    List<String> RECORD_TYPES = List.of(BOOKING, ROOM_CHANGE);

    /** 推送一条记录给 PMS，返回 { recordType, synced, direction, recordId }。 */
    Object record(String recordType, Map<String, Object> payload);

    /** 接收 PMS 发来的一条记录，返回格式同 {@link #record}。 */
    Object receiveRecord(String recordType, Map<String, Object> payload);

    /** 下单 / 改单后通知 PMS。 */
    default Object pushBooking(String bookingNo, String action) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("bookingNo", bookingNo);
        payload.put("action", action);
        return record(BOOKING, payload);
    }

    /** 某房某天的房态 / 价格改了之后通知 PMS。 */
    default Object pushRoomChange(int roomId, LocalDate date, String status, int price) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("roomId", roomId);
        payload.put("date", date.toString());
        payload.put("status", status);
        payload.put("price", price);
        return record(ROOM_CHANGE, payload);
    }

    /** 记录类型校验，两个方向共用。 */
    static String checkType(String recordType) {
        if (recordType == null || !RECORD_TYPES.contains(recordType)) {
            throw new IllegalArgumentException("recordType 只能是 BOOKING 或 ROOM_CHANGE");
        }
        return recordType;
    }
}
