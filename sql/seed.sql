-- ============================================================
-- 固定演示数据 · 与 api-contract.md §7 对应（Owner：成员 3）
-- ID 不要随便改：ContractTest 和示例 URL 都用到了它们；要改就同步改测试，并在群里说一声。
-- dev 启动时按 schema.sql → seed.sql 顺序加载；可重复执行（先按外键逆序 DELETE）。
-- ============================================================

-- 可重复执行：按外键逆序清理
DELETE FROM reminder;
DELETE FROM refund;
DELETE FROM payment;
DELETE FROM booking_night;
DELETE FROM booking;
DELETE FROM member;
DELETE FROM guest;
DELETE FROM room_type_daily_rate;
DELETE FROM room_availability;
DELETE FROM room;

-- 3 种房型，金额单位「元」
INSERT INTO room (room_id, room_number, room_type, capacity, standard_price) VALUES
  (1, 'D-101', 'Deluxe',   2, 800),
  (2, 'S-201', 'Standard', 2, 500),
  (3, 'V-301', 'Suite',    4, 1200);

-- 每房 2026-12-01 ~ 12-03 共 9 行。
-- room 1 的 12-01 / 12-02 已被 booking 1 占用：占用只记在 booking_night，这里仍是 AVAILABLE。
INSERT INTO room_availability (room_id, stay_date, status, price) VALUES
  (1, '2026-12-01', 'AVAILABLE', 800),
  (1, '2026-12-02', 'AVAILABLE', 800),
  (1, '2026-12-03', 'AVAILABLE', 800),
  (2, '2026-12-01', 'AVAILABLE', 500),
  (2, '2026-12-02', 'AVAILABLE', 500),
  (2, '2026-12-03', 'AVAILABLE', 500),
  (2, '2026-12-05', 'AVAILABLE', 500),
  (3, '2026-12-01', 'AVAILABLE', 1200),
  (3, '2026-12-02', 'AVAILABLE', 1200),
  (3, '2026-12-03', 'AVAILABLE', 1200);

-- 会员 ID 恒为 1（测试和示例都用它）
INSERT INTO guest (guest_id, name, identity_number, phone, email) VALUES
  (1, '王舒仪', 'ID-2024141520286', '13800000001', 'rose@example.com'),
  (2, '李雷',   'ID-2024141520287', '13800000002', 'lilei@example.com');

-- password_hash 是 BCrypt('Member@123') 的结果（演示账号 rose@example.com / Member@123）。
INSERT INTO member (guest_id, email, password_hash, failed_logins, membership_status, expiry_date) VALUES
  (1, 'rose@example.com', '$2a$10$hTXzVnv87v0.YC6TVXG8kuZSQP0QgtFCznSBdg8FZgZ/kSCmwwCry', 0, 'ACTIVE', '2027-11-18');

-- R20261118001：2 晚 × 800 × 0.9 = 1440（会员价，见契约 §1.5 计价口径）
INSERT INTO booking (booking_id, guest_id, room_type, check_in, check_out,
                     room_count, source, special_requests, total, status, created_at) VALUES
  (1, 1, 'Deluxe',   '2026-12-01', '2026-12-03', 1, 'WEB', '', 1440, 'RESERVED',    '2026-11-18 10:00:00'),
  (2, 2, 'Standard', '2026-12-05', '2026-12-06', 1, 'WEB', '', 500,  'CHECKED_OUT', '2026-11-18 11:00:00');

INSERT INTO booking_number_import VALUES (1, 'R20261118001'), (2, 'R20261118002');

INSERT INTO booking_night (booking_id, room_id, stay_date) VALUES
  (1, 1, '2026-12-01'),
  (1, 1, '2026-12-02'),
  (2, 2, '2026-12-05');

-- 两个外键恰置其一：这里是订房支付，member_id 必须为 NULL
INSERT INTO payment (payment_id, booking_id, member_id, amount, payment_method, is_processed) VALUES
  (1, 1, NULL, 1440, 'Alipay', 1);

-- refund 故意留空，供 C-16 演示
-- 入住前 1 天：2026-11-30
-- reminder 为空：发信时才插入记录（SENT / FAILED），seed 里预先放记录会挡住真正的提醒。
