package com.resort.web;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全部占位 JSON，由 api-contract.md §5 的 18 份 S1 样例逐字派生。
 * 空壳阶段所有 Service / Stub 都从这里取数据；P1 换成真实查询结果后删掉本类。
 * tools/verify_contract.py 会独立比对契约 JSON 的 key 与这里的 row(...) key。
 */
public final class StubFixtures {

    private StubFixtures() {
    }

    public static Object payload(String id) {
        switch (id) {
            case "C-01":
                return row("memberId", 1, "email", "rose@example.com");
            case "C-02":
                return row("sessionId", "s-8f21", "isMember", true);
            case "C-03":
                return row("email", "rose@example.com", "sent", true);
            case "C-04":
                return row("memberId", 1, "expiryDate", "2027-11-18", "active", true, "amount", 99);
            case "C-05":
                return row("memberId", 1, "expiryDate", "2027-12-18", "active", true, "amount", 99);
            case "C-06":
                return row("roomType", "Deluxe", "standardPrice", 800, "memberPrice", 720, "discountRate", 0.9);
            case "C-07":
                return Collections.singletonList(row("roomType", "Deluxe", "price", 800, "memberPrice", 720, "available", 3));
            case "C-08":
                return row("affectedBookings", Arrays.asList("R20261118001"), "applied", false);
            case "C-09":
                return row("bookingNo", "R20261118001", "status", "RESERVED", "total", 1440);
            case "C-10":
                return row("bookingNo", "R20261118001", "roomType", "Deluxe", "status", "RESERVED", "total", 1440, "checkIn", "2026-12-01", "checkOut", "2026-12-03");
            case "C-11":
                return row("bookingNo", "R20261118001", "status", "CANCELLED");
            case "C-12":
                return Collections.singletonList(row("bookingNo", "R20261118001", "guest", "王舒仪", "status", "RESERVED", "total", 1440));
            case "C-13":
                return row("bookingNo", "R20261118001", "status", "CHECKED_IN");
            case "C-14":
                return row("paymentId", 1, "processed", true, "amount", 1440);
            case "C-15":
                return row("paymentId", 1, "processed", true, "amount", 1440);
            case "C-16":
                return row("refundId", 1, "amount", 1440, "reason", "CANCELLED");
            case "C-17":
                return row("sent", 1, "date", "2026-11-30");
            case "C-18":
                return row("recordType", "ROOM_CHANGE", "synced", true);
            default:
                throw new IllegalArgumentException("unknown contract id: " + id);
        }
    }

    /** 用 key/value 交替的可变参数拼一个有序 Map，保证 JSON key 顺序与契约一致。 */
    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
