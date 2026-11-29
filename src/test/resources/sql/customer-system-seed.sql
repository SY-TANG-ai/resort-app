-- Customer 系统测试（阶段 5）自建最小数据。
-- 用法：测试类加 @Sql(scripts = "classpath:sql/customer-system-seed.sql", executionPhase = BEFORE_TEST_METHOD)。
-- 原则（开发指南阶段 5 第 3 条）：每个测试自行创建数据、自行清理，不依赖 seed.sql，也不依赖成员 1/3 的任何结果。
--
-- 先按外键逆序清空，再插入两张房 + 三晚房态：
--   room 901 Deluxe 800 元 / room 902 Suite 1200 元，2026-12-10 ~ 2026-12-12 全部 AVAILABLE。
-- 日期刻意避开 seed.sql 的 12-01 ~ 12-05，便于与 dev 演示数据共存。

DELETE FROM refund;
DELETE FROM payment;
DELETE FROM booking_night;
DELETE FROM reminder;
DELETE FROM booking;
DELETE FROM member;
DELETE FROM guest;
DELETE FROM room_availability;
DELETE FROM room;

INSERT INTO room (room_id, room_number, room_type, capacity, standard_price) VALUES
  (901, 'D-901', 'Deluxe', 2, 800),
  (902, 'S-902', 'Suite',  4, 1200);

INSERT INTO room_availability (room_id, stay_date, status, price) VALUES
  (901, '2026-12-10', 'AVAILABLE', 800),
  (901, '2026-12-11', 'AVAILABLE', 800),
  (901, '2026-12-12', 'AVAILABLE', 800),
  (902, '2026-12-10', 'AVAILABLE', 1200),
  (902, '2026-12-11', 'AVAILABLE', 1200),
  (902, '2026-12-12', 'AVAILABLE', 1200);
