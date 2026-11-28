-- ============================================================
-- Holiday Resort Booking System · 9 张表
-- 与 api-contract.md v1.0.0 §2 逐字对应；tools/verify_contract.py 会校验。
-- 空壳阶段本文件不会被执行，P1 接 H2(dev) / MySQL(cloud) 时启用。
--
-- 兼容性约定：
--  1) 金额统一 INT，单位「元」；只有 PaymentGateway 向支付宝发请求时才 ×100 换成分。
--  2) 所有主键显式给值（seed 里写死），不用 AUTO_INCREMENT，避开 H2/MySQL 方言差异。
--  3) 日期列名统一 stay_date（DEV_PLAN §3 写作 date，因 H2 关键字兼容性改名）。
-- ============================================================

CREATE TABLE IF NOT EXISTS room (
  room_id        INT PRIMARY KEY,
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
  guest_id        INT PRIMARY KEY,
  name            VARCHAR(80) NOT NULL,
  identity_number VARCHAR(40),
  phone           VARCHAR(30),
  email           VARCHAR(120)
);

CREATE TABLE IF NOT EXISTS member (
  guest_id          INT PRIMARY KEY,
  email             VARCHAR(120) NOT NULL UNIQUE,   -- 登录账号；guest.email 是联系邮箱，注册时两处写同一个值
  password_hash     VARCHAR(120) NOT NULL,   -- BCrypt，绝不出现在响应里
  failed_logins     INT NOT NULL DEFAULT 0,
  membership_status VARCHAR(20) NOT NULL,    -- ACTIVE / EXPIRED / NONE
  expiry_date       DATE,
  FOREIGN KEY (guest_id) REFERENCES guest(guest_id)
);

CREATE TABLE IF NOT EXISTS booking (
  booking_id        INT PRIMARY KEY,
  booking_number    VARCHAR(30) NOT NULL UNIQUE,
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
-- is_processed 的唯一写入点 = BookingService.confirmPayment()（契约 §6.2）。
CREATE TABLE IF NOT EXISTS payment (
  payment_id      INT PRIMARY KEY,
  booking_id      INT,
  member_id       INT,
  amount          INT NOT NULL,              -- 单位：元
  payment_method  VARCHAR(20) NOT NULL,     -- 只允许 Alipay
  is_processed    INT NOT NULL DEFAULT 0,
  FOREIGN KEY (booking_id) REFERENCES booking(booking_id),
  FOREIGN KEY (member_id) REFERENCES member(guest_id),
  CONSTRAINT chk_payment_owner CHECK (
    (booking_id IS NOT NULL AND member_id IS NULL)
    OR (booking_id IS NULL AND member_id IS NOT NULL)
  )
);

CREATE TABLE IF NOT EXISTS refund (
  refund_id    INT PRIMARY KEY,
  payment_id   INT NOT NULL,
  amount       INT NOT NULL,                 -- 单位：元
  reason       VARCHAR(80),
  refund_date  DATE,
  FOREIGN KEY (payment_id) REFERENCES payment(payment_id)
);

-- 入住前 1 天一次；发信时才插入记录。已有 SENT 记录就不再发，FAILED 最多共试 3 次。
CREATE TABLE IF NOT EXISTS reminder (
  reminder_id       INT PRIMARY KEY,
  booking_id        INT NOT NULL,
  send_date         DATE NOT NULL,
  delivery_status   VARCHAR(20) NOT NULL,   -- SENT / FAILED（发信时才插入）
  FOREIGN KEY (booking_id) REFERENCES booking(booking_id)
);
