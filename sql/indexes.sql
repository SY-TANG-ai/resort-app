-- ============================================================
-- 查询索引（Owner：成员 3）。只在云端 MySQL 上、schema.sql 之后执行一次：
--   mysql -u root --force "$DB_NAME" < sql/indexes.sql
-- 用 --force 是因为 MySQL 8 的 CREATE INDEX 没有 IF NOT EXISTS：重复执行时
-- 「索引已存在」的报错可以忽略，其余语句照常执行。
--
-- 外键列（booking_night.booking_id、booking.guest_id、payment.booking_id / member_id、
-- refund.payment_id、reminder.booking_id）MySQL 会自动建索引，这里不重复建。
-- dev / test 用的 H2 数据量很小，不需要这些索引，所以不放进 schema.sql。
-- ============================================================

-- 搜房按房型汇总、下单按房型取房
CREATE INDEX idx_room_type ON room (room_type);

-- 搜房 / 冲突检查 / 管理页房态表按日期查
CREATE INDEX idx_availability_date ON room_availability (stay_date);

-- 次日提醒：status = 'RESERVED' AND check_in = 明天
CREATE INDEX idx_booking_status_checkin ON booking (status, check_in);

-- 15 分钟未付取消：status = 'RESERVED' AND created_at < now - 15min
CREATE INDEX idx_booking_status_created ON booking (status, created_at);

-- Exact-match indexes for encrypted guest fields.
CREATE INDEX idx_guest_name_lookup ON guest (name_lookup);
CREATE INDEX idx_guest_identity_number_lookup ON guest (identity_number_lookup);
CREATE INDEX idx_guest_phone_lookup ON guest (phone_lookup);
CREATE INDEX idx_guest_email_lookup ON guest (email_lookup);
