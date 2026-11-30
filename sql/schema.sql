-- ============================================================
-- Holiday Resort Booking System · 9 张表（Owner：成员 3）
-- 与 api-contract.md §2 对应。dev / test 由 Spring 在启动时执行（classpath:db/schema.sql），
-- cloud 由 deploy/init-db.sh 在 MySQL 上执行一次。H2（MySQL 模式）与 MySQL 共用这一份。
--
-- 兼容性约定：
--  1) 金额统一 INT，单位「元」；只有 PaymentGateway 内部按支付宝格式换算。
--  2) 主键由各 Repository 显式给值（目前是 MAX(id)+1），不用 AUTO_INCREMENT。
--  3) 日期列名统一 stay_date（date 是 SQL 关键字）。
--  4) 本文件只用 H2 普通模式和 MySQL 都认的写法（@JdbcTest 会换成普通模式的 H2）。
--     查询索引单独放在 sql/indexes.sql，只在云端 MySQL 初始化时执行一次。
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
  gateway_trade_no VARCHAR(64),             -- 支付宝返回的 trade_no；out_trade_no 就是 payment_id，可为空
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

-- 入住前 1 天提醒。每次发信尝试插入一行（SENT 或 FAILED），所以「试了几次」直接数行数：
-- 已有 SENT 就不再发；同一订单的尝试（SENT + FAILED）总数最多 3 次。
CREATE TABLE IF NOT EXISTS reminder (
  reminder_id       INT PRIMARY KEY,
  booking_id        INT NOT NULL,
  send_date         DATE NOT NULL,          -- 这次尝试是哪一天发的（入住前 1 天）
  delivery_status   VARCHAR(20) NOT NULL,   -- SENT / FAILED（发信时才插入）
  attempted_at      TIMESTAMP,              -- 这次尝试的时间（Asia/Shanghai）
  FOREIGN KEY (booking_id) REFERENCES booking(booking_id)
);
