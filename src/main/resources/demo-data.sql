-- Local showcase inventory for December 2026 and January 2027.
INSERT INTO room (room_id, room_number, room_type, capacity, standard_price)
SELECT 100+n, CONCAT('S-', 100+n), 'Standard', 2, 480 FROM SYSTEM_RANGE(1, 10) AS rooms(n)
UNION ALL
SELECT 200+n, CONCAT('D-', 200+n), 'Deluxe', 2, 680 FROM SYSTEM_RANGE(1, 10) AS rooms(n)
UNION ALL
SELECT 300+n, CONCAT('V-', 300+n), 'Suite', 4, 980 FROM SYSTEM_RANGE(1, 10) AS rooms(n);

INSERT INTO room_availability (room_id, stay_date, status, price)
SELECT room_id, DATEADD(DAY, n, DATE '2026-12-01'),
       CASE WHEN room_id = 202 AND n IN (11, 12) THEN 'BLOCKED' ELSE 'AVAILABLE' END,
       standard_price + CASE
         WHEN ISO_DAY_OF_WEEK(DATEADD(DAY, n, DATE '2026-12-01')) IN (6, 7) THEN 80 ELSE 0
       END
FROM room CROSS JOIN SYSTEM_RANGE(0, 61) AS days(n);

INSERT INTO guest (guest_id, name, identity_number, phone, email) VALUES
  (101, 'Avery Morgan', 'DEMO-ID-101', '13800000101', 'member@example.test'),
  (102, 'Jordan Lee',   'DEMO-ID-102', '13800000102', 'guest@example.test'),
  (103, 'Casey Ellis',  'DEMO-ID-103', '13800000103', 'inactive@example.test'),
  (104, 'Richard Zhang', 'DEMO-ID-104', '13800000104', 'richard.zhang@example.com'),
  (105, 'Morgan Patel', 'DEMO-ID-105', '13800000105', 'guest-105@example.test'),
  (106, 'Taylor Brooks', 'DEMO-ID-106', '13800000106', 'guest-106@example.test'),
  (107, 'Jamie Rivera', 'DEMO-ID-107', '13800000107', 'guest-107@example.test'),
  (108, 'Cameron Kim', 'DEMO-ID-108', '13800000108', 'guest-108@example.test'),
  (109, 'Alex Nguyen', 'DEMO-ID-109', '13800000109', 'alex.nguyen@example.com'),
  (110, 'Drew Parker', 'DEMO-ID-110', '13800000110', 'drew.parker@example.com'),
  (111, 'Samira Hassan', 'DEMO-ID-111', '13800000111', 'samira.hassan@example.com'),
  (112, 'Robin Walsh', 'DEMO-ID-112', '13800000112', 'robin.walsh@example.com'),
  (113, 'Quinn Davis', 'DEMO-ID-113', '13800000113', 'guest-113@example.test'),
  (114, 'Sasha Novak', 'DEMO-ID-114', '13800000114', 'guest-114@example.test'),
  (115, 'Emery Wilson', 'DEMO-ID-115', '13800000115', 'guest-115@example.test'),
  (116, 'Blair Reed', 'DEMO-ID-116', '13800000116', 'guest-116@example.test'),
  (117, 'Devin Clark', 'DEMO-ID-117', '13800000117', 'devin.clark@example.com'),
  (118, 'Tess Romero', 'DEMO-ID-118', '13800000118', 'tess.romero@example.com'),
  (119, 'Noah Bennett', 'DEMO-ID-119', '13800000119', 'noah.bennett@example.com'),
  (120, 'Mina Shah', 'DEMO-ID-120', '13800000120', 'mina.shah@example.com');

-- The original membership records use Member@123.
INSERT INTO member (guest_id, email, password_hash, membership_status, expiry_date) VALUES
  (101, 'member@example.test', '$2a$10$hTXzVnv87v0.YC6TVXG8kuZSQP0QgtFCznSBdg8FZgZ/kSCmwwCry',
   'ACTIVE', DATE '2027-12-01'),
  (103, 'inactive@example.test', '$2a$10$hTXzVnv87v0.YC6TVXG8kuZSQP0QgtFCznSBdg8FZgZ/kSCmwwCry',
   'NONE', NULL),
  (104, (SELECT email FROM guest WHERE guest_id = 104), '$2a$10$yF/kwNCYtp5Wp5ZfhjeeVuQaNudW4s4giMBcix01/xM3ChfuOS8J2', 'ACTIVE', DATE '2027-01-15'),
  (110, (SELECT email FROM guest WHERE guest_id = 110), '$2a$10$XwuujVNpIZmNRuswfQZ/d..fxOgCwhPuNuMGeb9IykB.NkVrFbFWK', 'ACTIVE', DATE '2027-01-15'),
  (119, (SELECT email FROM guest WHERE guest_id = 119), '$2a$10$gF4oPaWFGjEaRdJ6FmqYuOT1Jw9ijkdranKJpt/xmB9omv/NA9yGi', 'ACTIVE', DATE '2027-01-15');

-- Each row describes one stay and its owning account. Dates are relative to startup.
CREATE LOCAL TEMPORARY TABLE demo_stay (
  booking_id INT PRIMARY KEY, guest_id INT, room_id INT,
  arrival_day INT, departure_day INT, status VARCHAR(20), account_id INT NOT NULL
);

INSERT INTO demo_stay VALUES
  (101, 101, 201, 12, 14, 'RESERVED', 101),
  (102, 102, 102,  1,  3, 'CHECKED_OUT', 102),
  (103, 103, 101,  3,  5, 'CHECKED_OUT', 103),
  (104, 104, 203,  4,  6, 'CHECKED_OUT', 104),
  (105, 105, 301,  5,  7, 'CHECKED_OUT', 101),
  (106, 106, 103,  8, 11, 'CHECKED_IN', 102),
  (107, 107, 302,  9, 11, 'CHECKED_IN', 103),
  (108, 108, 204, 11, 13, 'RESERVED', 104),
  (109, 109, 104, 13, 16, 'RESERVED', 109),
  (110, 110, 303, 14, 16, 'RESERVED', 110),
  (111, 111, 205, 15, 17, 'RESERVED', 111),
  (112, 112, 105, 16, 18, 'RESERVED', 112),
  (113, 113, 304, 17, 19, 'CANCELLED', 109),
  (114, 114, 206, 19, 21, 'RESERVED', 110),
  (115, 115, 106, 20, 23, 'RESERVED', 111),
  (116, 116, 305, 34, 37, 'RESERVED', 112),
  (117, 117, 207, 40, 43, 'RESERVED', 117),
  (118, 118, 306, 47, 50, 'RESERVED', 118),
  (119, 119, 107, 54, 57, 'RESERVED', 119),
  (120, 120, 308, 60, 62, 'RESERVED', 120);

INSERT INTO booking (booking_id, guest_id, room_type, check_in, check_out,
                     room_count, source, special_requests, total, status, created_at)
SELECT stay.booking_id, stay.guest_id, room.room_type,
       DATEADD(DAY, stay.arrival_day - 1, DATE '2026-12-01'),
       DATEADD(DAY, stay.departure_day - 1, DATE '2026-12-01'),
       1, 'WEB', CASE stay.booking_id
         WHEN 101 THEN 'Quiet room if available'
         WHEN 104 THEN 'Extra towels, please'
         WHEN 106 THEN 'A room near the elevator, if available'
         WHEN 108 THEN 'Expected arrival after 9 p.m.'
         WHEN 110 THEN 'Please provide an extra blanket'
         WHEN 114 THEN 'High floor preferred'
         WHEN 117 THEN 'Could we leave our luggage at reception before check-in?'
         WHEN 119 THEN 'Please let us know if early check-in is available'
         ELSE ''
       END,
       CAST(SUM(night.price) * CASE WHEN stay.account_id IN (SELECT guest_id FROM member WHERE membership_status = 'ACTIVE') THEN 0.9 ELSE 1 END AS INT),
       stay.status, DATEADD(DAY, GREATEST(0, stay.arrival_day - 4), TIMESTAMP '2026-12-01 09:00:00')
FROM demo_stay stay
JOIN room ON room.room_id = stay.room_id
JOIN room_availability night ON night.room_id = stay.room_id
  AND night.stay_date >= DATEADD(DAY, stay.arrival_day - 1, DATE '2026-12-01')
  AND night.stay_date < DATEADD(DAY, stay.departure_day - 1, DATE '2026-12-01')
GROUP BY stay.booking_id, stay.guest_id, room.room_type, stay.arrival_day, stay.departure_day, stay.status, stay.account_id;

INSERT INTO booking_night (booking_id, room_id, stay_date)
SELECT booking.booking_id, stay.room_id, night.stay_date
FROM booking
JOIN demo_stay stay ON stay.booking_id = booking.booking_id
JOIN room_availability night ON night.room_id = stay.room_id
  AND night.stay_date >= booking.check_in AND night.stay_date < booking.check_out
WHERE booking.status <> 'CANCELLED';

-- One payment record per demo booking. The cancelled example never paid.
INSERT INTO payment (booking_id, amount, payment_method, is_processed, paid_at)
SELECT booking_id, total, 'Alipay',
       CASE WHEN status = 'CANCELLED' THEN 0 ELSE 1 END,
       CASE WHEN status <> 'CANCELLED' THEN DATEADD(MINUTE, 1 + MOD(booking_id, 10), created_at) END
FROM booking;

-- Each account uses the email of its primary guest. The original three accounts use Member@123.
INSERT INTO account (account_id, email, password_hash, verified, member_id)
SELECT owner.account_id, g.email,
       CASE owner.account_id
         WHEN 104 THEN '$2a$10$yF/kwNCYtp5Wp5ZfhjeeVuQaNudW4s4giMBcix01/xM3ChfuOS8J2'
         WHEN 109 THEN '$2a$10$Let87Mh7sSRYrGpcrOJH7uska/Tkh7aWragO8Z5eS/gAJ4kfF/Xne'
         WHEN 110 THEN '$2a$10$XwuujVNpIZmNRuswfQZ/d..fxOgCwhPuNuMGeb9IykB.NkVrFbFWK'
         WHEN 111 THEN '$2a$10$uMnk3xWxiHxa9aJ2qezYjOK2TqKa.AFp6oPSvYtRlGJhvnVfIAFXq'
         WHEN 112 THEN '$2a$10$POcAx1myvtbSlebjt0NdYeeDPOt2JegckqGSWoS6WKDxwd78/Wuza'
         WHEN 117 THEN '$2a$10$hb3M/2F1xKcmMYHAA.OE7.QICZvOxhGgLqC81HcbruDb/6y6Rzi3K'
         WHEN 118 THEN '$2a$10$p4zNzitsHhotBRQpRAKQjOrXA5HmGjuLrynnIShq5QAXKJfwPONEy'
         WHEN 119 THEN '$2a$10$gF4oPaWFGjEaRdJ6FmqYuOT1Jw9ijkdranKJpt/xmB9omv/NA9yGi'
         WHEN 120 THEN '$2a$10$QB4pxRwv4ENyLEGd1KLK5.xYlPbod1xwLjyjIOXjSeTtTfElqB2Oq'
         ELSE '$2a$10$hTXzVnv87v0.YC6TVXG8kuZSQP0QgtFCznSBdg8FZgZ/kSCmwwCry'
       END, TRUE, m.guest_id
FROM (SELECT DISTINCT account_id FROM demo_stay) owner
JOIN guest g ON g.guest_id = owner.account_id
LEFT JOIN member m ON m.guest_id = owner.account_id;

INSERT INTO account_booking (booking_id, account_id)
SELECT booking_id, account_id FROM demo_stay;

INSERT INTO booking_number_import (booking_id, original_number)
SELECT booking_id, CONCAT('DEMO-BOOK-', booking_id) FROM demo_stay;

DROP TABLE demo_stay;
