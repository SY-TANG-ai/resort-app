package com.resort.admin;

import com.resort.web.StubFixtures;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 空壳：方法签名按 DS v3.0 §4.2 齐备，方法体只取 StubFixtures 占位数据。
 * P1 把 Map 入参换成强类型 DTO，按 api-contract.md §1.5 / §6 的口径填实现。
 */
@Service
public class RoomService {

    /** C-07 · GET /api/rooms/search → RoomService.searchRooms */
    public Object searchRooms(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-07");
    }

    /** C-08 · PATCH /api/rooms/{id}/availability → RoomService.updateRoom(..., confirmed) */
    public Object updateRoom(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-08");
    }

}
