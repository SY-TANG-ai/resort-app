-- ============================================================
-- Holiday Resort Booking System · 9 张表（Owner：成员 3）
-- 与 api-contract.md §2 对应。dev / test 由 Spring 在启动时执行（classpath:db/schema.sql），
-- cloud 由 deploy/init-db.sh 在 MySQL 上执行一次。H2（MySQL 模式）与 MySQL 共用这一份。
--
-- 兼容性约定：
--  1) 金额统一 INT，单位「元」；只有 PaymentGateway 内部按支付宝格式换算。
--  2) 代理主键统一 AUTO_INCREMENT，插入后由 Repository 经 getGeneratedKeys 取回；
--     不再用 MAX(id)+1（check-then-act 竞态）。member(guest_id) 是 guest 的外键，
--     与 guest 同主键，不独立自增；room_availability / booking_night 用复合主键。
--  3) 日期列名统一 stay_date（date 是 SQL 关键字）。
--  4) 本文件只用 H2 普通模式和 MySQL 都认的写法（@JdbcTest 会换成普通模式的 H2）。
--     查询索引单独放在 sql/indexes.sql，只在云端 MySQL 初始化时执行一次。
-- ============================================================

CREATE TABLE IF NOT EXISTS room (
  room_id        INT AUTO_INCREMENT PRIMARY KEY,
  room_number    VARCHAR(20) NOT NULL,
  room_type      VARCHAR(40) NOT NULL,
  capacity       INT NOT NULL,
  standard_price INT NOT NULL                 -- 单位：元
);

CREATE TABLE IF NOT EXISTS room_availability (
  room_id    INT NOT NULL,
  stay_date  DATE NOT NULL,
  status     VARCHAR(20) NOT NULL,           -- AVAILABLE / BLOCKED（被订走看 booking_night）
  price      INT NOT NULL,                   -- 单位：元
  PRIMARY KEY (room_id, stay_date),
  FOREIGN KEY (room_id) REFERENCES room(room_id)
);

CREATE TABLE IF NOT EXISTS guest (
  name_encrypted VARCHAR(1024),
  name_lookup BINARY(32),
  identity_number_encrypted VARCHAR(1024),
  identity_number_lookup BINARY(32),
  phone_encrypted VARCHAR(1024),
  phone_lookup BINARY(32),
  email_encrypted VARCHAR(1024),
  email_lookup BINARY(32),
  pii_key_version VARCHAR(32),
  guest_id        INT AUTO_INCREMENT PRIMARY KEY,
  name            VARCHAR(80) NOT NULL,
  identity_number VARCHAR(40),
  phone           VARCHAR(30),
  email           VARCHAR(120)
);

CREATE TABLE IF NOT EXISTS member (
  email_encrypted VARCHAR(1024),
  email_lookup BINARY(32) UNIQUE,
  pii_key_version VARCHAR(32),
  guest_id          INT PRIMARY KEY,         -- = guest.guest_id（外键），随 guest 分配，不独立自增
  email             VARCHAR(120) NOT NULL UNIQUE,   -- 登录账号；guest.email 是联系邮箱，注册时两处写同一个值
  password_hash     VARCHAR(120) NOT NULL,   -- BCrypt，绝不出现在响应里
  failed_logins     INT NOT NULL DEFAULT 0,
  membership_status VARCHAR(20) NOT NULL,    -- ACTIVE / EXPIRED / NONE
  expiry_date       DATE,
  FOREIGN KEY (guest_id) REFERENCES guest(guest_id)
);

CREATE TABLE IF NOT EXISTS booking (
  booking_number_encrypted VARCHAR(1024),
  booking_number_lookup BINARY(32) UNIQUE,
  pii_key_version VARCHAR(32),
  booking_id        INT AUTO_INCREMENT PRIMARY KEY,
  guest_id          INT NOT NULL,
  room_type         VARCHAR(40) NOT NULL,
  check_in          DATE NOT NULL,
  check_out         DATE NOT NULL,
  room_count        INT NOT NULL,
  source            VARCHAR(20),
  special_requests  VARCHAR(500),
  total             INT NOT NULL,             -- 单位：元
  status            VARCHAR(20) NOT NULL,    -- RESERVED / CHECKED_IN / CHECKED_OUT / CANCELLED
  created_at        TIMESTAMP NOT NULL,      -- 下单时间，15 分钟未付自动取消要用
  FOREIGN KEY (guest_id) REFERENCES guest(guest_id)
);

-- NFR-04 防超售：唯一键落在数据库，不靠前端判断。
-- 一个事务插入本次预订的全部房晚，任一冲突则整单回滚；取消时删除这些行。
CREATE TABLE IF NOT EXISTS booking_night (
  booking_id INT NOT NULL,
  room_id    INT NOT NULL,
  stay_date  DATE NOT NULL,
  PRIMARY KEY (booking_id, room_id, stay_date),
  UNIQUE (room_id, stay_date),
  FOREIGN KEY (booking_id) REFERENCES booking(booking_id) ON DELETE CASCADE,
  FOREIGN KEY (room_id) REFERENCES room(room_id)
);

-- 订房支付与会员费共用一个网关；两个外键恰置其一。
-- is_processed 的写入点 = BookingService.confirmPayment() 与 C-21 回调（契约 §6.2）。
CREATE TABLE IF NOT EXISTS payment (
  payment_id      INT AUTO_INCREMENT PRIMARY KEY,
  booking_id      INT,
  member_id       INT,
  amount          INT NOT NULL,              -- 单位：元
  payment_method  VARCHAR(20) NOT NULL,     -- 只允许 Alipay
  is_processed    INT NOT NULL DEFAULT 0,
  paid_at         TIMESTAMP NULL,           -- 首次确认支付成功的时间
  gateway_trade_no VARCHAR(64),             -- 支付宝返回的 trade_no；out_trade_no 就是 payment_id，可为空
  FOREIGN KEY (booking_id) REFERENCES booking(booking_id),
  FOREIGN KEY (member_id) REFERENCES member(guest_id),
  CONSTRAINT chk_payment_owner CHECK (
    (booking_id IS NOT NULL AND member_id IS NULL)
    OR (booking_id IS NULL AND member_id IS NOT NULL)
  )
);

CREATE TABLE IF NOT EXISTS refund (
  refund_id    INT AUTO_INCREMENT PRIMARY KEY,
  payment_id   INT NOT NULL,
  amount       INT NOT NULL,                 -- 单位：元
  reason       VARCHAR(80),
  refund_date  DATE,
  FOREIGN KEY (payment_id) REFERENCES payment(payment_id)
);

-- 入住前 1 天提醒。每次发信尝试插入一行（SENT 或 FAILED），所以「试了几次」直接数行数：
-- 已有 SENT 就不再发；同一订单的尝试（SENT + FAILED）总数最多 3 次。
CREATE TABLE IF NOT EXISTS reminder (
  reminder_id       INT AUTO_INCREMENT PRIMARY KEY,
  booking_id        INT NOT NULL,
  send_date         DATE NOT NULL,          -- 这次尝试是哪一天发的（入住前 1 天）
  delivery_status   VARCHAR(20) NOT NULL,   -- SENT / FAILED（发信时才插入）
  attempted_at      TIMESTAMP,              -- 这次尝试的时间（Asia/Shanghai）
  FOREIGN KEY (booking_id) REFERENCES booking(booking_id)
);

-- Public room-type catalogue. Profiles are independent of room assignments and rates.
CREATE TABLE IF NOT EXISTS room_type_profile (
  room_type VARCHAR(40) PRIMARY KEY,
  floor_from INT NOT NULL,
  floor_to INT NOT NULL,
  area_sqm INT NOT NULL,
  bed_count INT NOT NULL,
  bed_type VARCHAR(80) NOT NULL,
  capacity INT NOT NULL
);
CREATE TABLE IF NOT EXISTS room_type_image (
  room_type VARCHAR(40) NOT NULL,
  display_order INT NOT NULL,
  image_url VARCHAR(255) NOT NULL,
  alt_text VARCHAR(160) NOT NULL,
  PRIMARY KEY (room_type, display_order),
  FOREIGN KEY (room_type) REFERENCES room_type_profile(room_type)
);
CREATE TABLE IF NOT EXISTS room_type_amenity (
  room_type VARCHAR(40) NOT NULL,
  display_order INT NOT NULL,
  amenity_name VARCHAR(80) NOT NULL,
  available BOOLEAN NOT NULL,
  PRIMARY KEY (room_type, display_order),
  FOREIGN KEY (room_type) REFERENCES room_type_profile(room_type)
);

CREATE TABLE IF NOT EXISTS account (
  account_id INT AUTO_INCREMENT PRIMARY KEY,
  email VARCHAR(120) NOT NULL UNIQUE,
  password_hash VARCHAR(120) NOT NULL,
  verified BOOLEAN NOT NULL DEFAULT FALSE,
  member_id INT UNIQUE,
  FOREIGN KEY (member_id) REFERENCES member(guest_id) ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS account_token (
  account_id INT NOT NULL,
  purpose VARCHAR(12) NOT NULL,
  token_hash VARCHAR(64) NOT NULL,
  expires_at TIMESTAMP NOT NULL,
  PRIMARY KEY (account_id, purpose),
  FOREIGN KEY (account_id) REFERENCES account(account_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS account_booking (
  booking_id INT PRIMARY KEY,
  account_id INT NOT NULL,
  FOREIGN KEY (booking_id) REFERENCES booking(booking_id) ON DELETE CASCADE,
  FOREIGN KEY (account_id) REFERENCES account(account_id)
);

-- Consecutive public booking references have an independent counter per business date.
CREATE TABLE IF NOT EXISTS booking_sequence (
  booking_date DATE PRIMARY KEY,
  last_sequence BIGINT NOT NULL
);

-- Temporary import queue for SQL fixtures. The application drains it at startup.
CREATE TABLE IF NOT EXISTS booking_number_import (
  booking_id INT PRIMARY KEY,
  original_number VARCHAR(30) NOT NULL,
  FOREIGN KEY (booking_id) REFERENCES booking(booking_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS account_guest_profile (
  profile_id VARCHAR(36) PRIMARY KEY,
  account_id INT NOT NULL,
  encrypted_details VARCHAR(2048) NOT NULL,
  key_version VARCHAR(32) NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (account_id) REFERENCES account(account_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS booking_room_type (
  booking_id INT NOT NULL,
  room_type VARCHAR(40) NOT NULL,
  room_count INT NOT NULL,
  line_total INT NOT NULL,
  PRIMARY KEY (booking_id, room_type),
  FOREIGN KEY (booking_id) REFERENCES booking(booking_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS room_type_daily_rate (
  room_type VARCHAR(40) NOT NULL,
  stay_date DATE NOT NULL,
  price INT NOT NULL CHECK (price BETWEEN 1 AND 100000),
  PRIMARY KEY (room_type, stay_date)
);
