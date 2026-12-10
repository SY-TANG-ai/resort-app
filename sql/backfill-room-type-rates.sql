-- Run after schema.sql. Use the lowest-ID available room as the legacy rate for its type and date.
INSERT INTO room_type_daily_rate (room_type, stay_date, price)
SELECT r.room_type, a.stay_date, a.price
FROM room_availability a JOIN room r ON r.room_id = a.room_id
JOIN (
  SELECT r.room_type, a.stay_date, MIN(a.room_id) AS room_id
  FROM room_availability a JOIN room r ON r.room_id = a.room_id
  WHERE a.status = 'AVAILABLE'
  GROUP BY r.room_type, a.stay_date
) first_room ON first_room.room_id = a.room_id AND first_room.stay_date = a.stay_date
WHERE NOT EXISTS (
  SELECT 1 FROM room_type_daily_rate rate WHERE rate.room_type = r.room_type AND rate.stay_date = a.stay_date
);
