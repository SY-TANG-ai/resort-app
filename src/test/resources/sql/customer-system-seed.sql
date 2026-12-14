-- Customer 系统测试（阶段 5）自建最小数据。
-- 用法：测试类加 @Sql(scripts = "classpath:sql/customer-system-seed.sql", executionPhase = BEFORE_TEST_METHOD)。
-- 原则（开发指南阶段 5 第 3 条）：每个测试自行创建数据、自行清理，不依赖 seed.sql，也不依赖成员 1/3 的任何结构。
--
-- 先按外键逆序清空，再插入两张房 + 三晚房态：
--   room 901 Deluxe 800 元 / room 902 Suite 1200 元，今天起第 1~3 天全部 AVAILABLE。
--
-- 为什么用 DATEADD 而不是写死日期：写死 '2026-12-10' 之类会在那一天过去后被
-- 「禁止历史日期下单 / 报价」的规则判为非法，测试会在某一天之后突然变红。
-- 这里用 CURRENT_DATE 偏移，和测试类里的 LocalDate.now().plusDays(n) 保持一致。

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
  (901, DATEADD('DAY', 1, CURRENT_DATE), 'AVAILABLE', 800),
  (901, DATEADD('DAY', 2, CURRENT_DATE), 'AVAILABLE', 800),
  (901, DATEADD('DAY', 3, CURRENT_DATE), 'AVAILABLE', 800),
  (902, DATEADD('DAY', 1, CURRENT_DATE), 'AVAILABLE', 1200),
  (902, DATEADD('DAY', 2, CURRENT_DATE), 'AVAILABLE', 1200),
  (902, DATEADD('DAY', 3, CURRENT_DATE), 'AVAILABLE', 1200);
