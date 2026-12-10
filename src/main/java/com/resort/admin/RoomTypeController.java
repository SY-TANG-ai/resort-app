package com.resort.admin;

import com.resort.admin.RoomTypeRepository.Details;
import com.resort.shared.ApiResponse;
import com.resort.shared.ErrorCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class RoomTypeController {
    private final RoomTypeRepository roomTypes;

    public RoomTypeController(RoomTypeRepository roomTypes) {
        this.roomTypes = roomTypes;
    }

    @GetMapping("/api/room-types/{roomType}")
    public ResponseEntity<ApiResponse<Details>> getRoomType(@PathVariable("roomType") String roomType) {
        return roomTypes.findDetails(roomType)
                .map(details -> ResponseEntity.ok(ApiResponse.ok(details)))
                .orElseGet(() -> ResponseEntity.status(404).body(ApiResponse.fail(ErrorCode.NOT_FOUND)));
    }
}
