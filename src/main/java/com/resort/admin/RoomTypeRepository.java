package com.resort.admin;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class RoomTypeRepository {
    private final JdbcTemplate jdbc;

    public RoomTypeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Image(String url, String alt) {}
    public record Amenity(String name, boolean available) {}
    public record Details(String roomType, int floorFrom, int floorTo, int areaSqm,
                          int bedCount, String bedType, int capacity,
                          List<Image> images, List<Amenity> amenities) {}

    public Optional<Details> findDetails(String roomType) {
        var profile = jdbc.query("""
                SELECT room_type, floor_from, floor_to, area_sqm, bed_count, bed_type, capacity
                FROM room_type_profile WHERE room_type = ?
                """, (rs, row) -> new Details(rs.getString("room_type"), rs.getInt("floor_from"),
                rs.getInt("floor_to"), rs.getInt("area_sqm"), rs.getInt("bed_count"),
                rs.getString("bed_type"), rs.getInt("capacity"), List.of(), List.of()), roomType)
                .stream().findFirst();
        if (profile.isEmpty()) {
            return Optional.empty();
        }
        var details = profile.get();
        var images = jdbc.query("""
                SELECT image_url, alt_text FROM room_type_image WHERE room_type = ? ORDER BY display_order
                """, (rs, row) -> new Image(rs.getString("image_url"), rs.getString("alt_text")), details.roomType());
        var amenities = jdbc.query("""
                SELECT amenity_name, available FROM room_type_amenity WHERE room_type = ? ORDER BY display_order
                """, (rs, row) -> new Amenity(rs.getString("amenity_name"), rs.getBoolean("available")), details.roomType());
        return Optional.of(new Details(details.roomType(), details.floorFrom(), details.floorTo(),
                details.areaSqm(), details.bedCount(), details.bedType(), details.capacity(), images, amenities));
    }
}
