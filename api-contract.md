# Holiday Resort Booking System — API Contract & Stub Baseline

**Version 1.0.0 · Frozen 2026-11-18 · Owner: Customer 域（集成 owner）**

> 状态：**FROZEN**。三人确认后，才开始写任何业务实现。
> 上游依据：`DEV_PLAN.md` v2.0 §3–§6、`Design/Group1-Stage2.docx`（Design Specification v3.0）。
> 配套工程：本目录下 `pom.xml` / `src/` / `sql/`；空壳返回的每一个 JSON 都与本文逐字对应。
> 本文是**唯一真相**。凡与 `resort-app/collaboration-map.html`、`contract-gaps.html` 的旧示例冲突，一律以本文为准（看板里 `memberPrice: true` 这类旧写法已作废）。

---

## 0. 这份契约解决什么，不解决什么

契约 + 空壳只能保证**线接得上**：URL 存在、字段名和类型对得上、能编译、页面能打开。它保证不了**两边想的是同一件事**：单位、空值、枚举字面量、字段的计算口径、谁在什么时候写状态、共享表被谁改过。

所以本文特意把后一类也写死：§1.3 单位与取整、§1.4 枚举字面量、§1.5 字段含义与计算口径、§6 时序与唯一写入点、§7 冻结的 seed。

**三份样例是硬要求**：每个接口都要有「成功有数据 / 成功但空 / 业务失败」三种形态。空壳也必须实现后两种，否则「无房」「金额不符」这些路径在 P1 根本不会被页面执行到，问题会一直藏到合并那天。

**空壳的作用**是给三人并行提供一个**能编译的公共底座**（方法签名 + 占位返回 + 契约测试），不是给页面看。

**冲突无法避免**，所以目标不是「不冲突」，是「冲突当天、在两行代码里被发现」：每天把三条分支合到同一个 `main`，功能没写完也提交（用 stub 保证编译过），禁止攒到「写完」。见 §9。

---

## 1. 通用约定

### 1.1 URL 与 HTTP

| 项 | 约定 |
|---|---|
| 路径写法 | 每个 Controller 方法的注解写**完整路径**（类上不写 `@RequestMapping`）。一条注解 = §4 表里一行，便于肉眼和脚本核对 |
| 路径参数 | `{id}` = 整数 ID，`{no}` = 订单号字符串 `R20261118001` 格式 |
| 业务失败 | **统一 HTTP 200**，靠 envelope 的 `ok=false` 判断。禁止用 4xx 表达「无房」「金额不符」这类业务结果 |
| 系统异常 | 参数级 `VALIDATION_ERROR` 用 400，未捕获异常 `INTERNAL_ERROR` 用 500；body 仍是同一 envelope |
| 验证方式 | GET 类端点可直接敲浏览器地址栏；POST / PATCH 必须用页面按钮或 Postman（地址栏敲不出来） |
| 空壳调试参数 | `?empty=true`（集合端点返回 S2）、`?fail=<ERROR_CODE>`（任意端点返回 S3）。仅空壳阶段存在，P1 由真实逻辑替代 |
| 根路径 | `GET /` 返回静态首页；**不算契约端点**，不在 §4 表内 |

### 1.2 统一 envelope：恒三字段

三个字段**永远存在**。`data` 在失败时恒为 `null`，`error` 在成功时恒为 `null`。前端不需要判断「字段在不在」。

**S1 · 成功有数据**

```json
{ "ok": true, "data": { "memberId": 1, "email": "rose@example.com" }, "error": null }
```

**S2 · 成功但空**（只对集合类端点 C-07、C-12 适用；「查不到房」是正常结果，不是错误）

```json
{ "ok": true, "data": [], "error": null }
```

**S3 · 业务失败**

```json
{ "ok": false, "data": null, "error": { "code": "AMOUNT_MISMATCH", "message": "提交金额与订单总额不符" } }
```

单对象端点「找不到」属于 S3，用 `BOOKING_NOT_FOUND` / `MEMBER_NOT_FOUND` / `PAYMENT_NOT_FOUND`，**不返回** `data: null` 配 `ok: true`。

`error.code` 的字面量必须来自 §1.6 错误码表，与 `com.resort.shared.ErrorCode` 的枚举常量逐字一致。

### 1.3 单位、格式与取整（最容易各写各的）

| 项 | 冻结约定 |
|---|---|
| 金额 | 所有金额字段（**含数据库列**）单位 = **元**、整数，`¥` 符号只出现在显示层。只有支付宝开放平台的**网关请求参数**按官方要求用分，由 `PaymentGateway` 实现内部 `元 × 100` 换算一次，换算结果不得回流到领域层或响应 |
| 金额取整 | 一律 `BigDecimal` + `HALF_UP` 到整数元；禁止 `double` 参与金额计算 |
| 日期 | ISO 8601 `yyyy-MM-dd`（如 `2026-12-01`） |
| 时间 | `yyyy-MM-dd'T'HH:mm:ss`，时区 **Asia/Shanghai (UTC+8)** |
| 字符串 | UTF-8 / Unicode；状态与枚举**大小写敏感、全大写** |
| 布尔 | `is*` 前缀仅用于布尔（如 `isMember`、`synced`）；`memberPrice` **恒为金额**，绝不能当布尔用 |
| 密码 | BCrypt 单向哈希，`password_hash` 绝不出现在任何响应里（NFR-03） |
| 命名映射 | DB 列 `is_processed` ↔ Java 字段 `processed` ↔ JSON key `processed`（Jackson 会剥掉 boolean 的 `is` 前缀，这里直接定死，不猜） |
| seed 中的 ID | 见 §7，**冻结** |

### 1.4 枚举字面量

| 枚举 | 字面量 | 说明 |
|---|---|---|
| `BookingStatus` | `RESERVED` / `CHECKED_IN` / `CHECKED_OUT` / `CANCELLED` | 跟随 DS Fig 3。**不加 `CONFIRMED`**：是否已付用 `payment.processed` 区分（对应 DEV_PLAN §7 待决项 1 的默认决策）。若小组改主意，必须同步改 DS、Fig 3、本契约版本号 +1 |
| `RoomAvailabilityStatus` | `AVAILABLE` / `OCCUPIED` / `BLOCKED` | 每房每天一行 |
| `MembershipStatus` | `ACTIVE` / `EXPIRED` / `NONE` | 过期后不再打折 |
| `PaymentMethod` | `ALIPAY` / `WECHAT` | Q6 `Payment.processPayment()` 白名单，其余抛 `IllegalArgumentException` |
| `ReminderDeliveryStatus` | `PENDING` / `SENT` / `FAILED` | 去重靠 `reminder` 记录本身 |

### 1.5 字段含义与计算口径（跨域字段由写实现的人署名定义）

1. **`available`（`GET /api/rooms/search`）= 可订的房间数，单位「间」**，不是天数、不是日期行数。
   口径：`COUNT(DISTINCT room_id)`，条件为 `[checkIn, checkOut)` 内**每一天**在 `room_availability` 中 `status='AVAILABLE'`，且该 `room_id` 在这些日期上于 `booking_night` 中**均无行**。
   **署名：Management 域（写 `RoomService.searchRooms` 的人）**。Customer 域写搜房页时不得自行改口径。这条专门防「值一样都是 3，一边是 3 间一边是 3 个日期行」。
2. **金额口径**：`standardTotal = Σ(区间内每一晚的 room_availability.price) × room_count`；`memberTotal = standardTotal × 0.9`（`discountRate = 0.9`），`HALF_UP` 取整。`PriceCalculator.quote()` / `orderTotal()` 是全系统唯一计价入口，任何域不得自己乘 0.9。
3. **`payment.processed` 的唯一写入点 = `BookingService.confirmPayment()`**。`GET /api/payments/{id}/query` 只读；沙箱回调只触发主动查询、**不写状态**；dev 没有回调，结果一律主动查询（DEV_PLAN §10.2）。
4. **防超售**：`booking_night(room_id, stay_date)` 唯一键；一个事务插入该次预订的全部房晚，冲突整单回滚；取消时删行。不是前端判断，不是乐观锁。
5. **`room_count`** = 本次预订占用的房间数，与 `available` 同为「间」。
6. **`applied`**（C-08）= `false` 表示房态变更影响其他订单、需二次确认（`confirmed=true` 后才生效）；此时 `affectedBookings` 列出订单号，并按 FR-07 通知客人。

### 1.6 错误码表

| Code | 含义 | 典型端点 |
|---|---|---|
| `AMOUNT_MISMATCH` | 提交金额与订单总额不符 | C-04 / C-05 / C-14 |
| `INVALID_PAYMENT_METHOD` | 支付方式不在 Q6 白名单 | C-04 / C-05 / C-14 |
| `ROOM_UNAVAILABLE` | 下单时房晚冲突（唯一键冲突） | C-09 |
| `BOOKING_NOT_FOUND` | 订单号不存在 | C-10 / C-11 / C-13 / C-16 |
| `MEMBER_NOT_FOUND` | 会员 ID 不存在 | C-03 / C-04 / C-05 / C-06 |
| `DUPLICATE_EMAIL` | 邮箱已注册 | C-01 |
| `INVALID_CREDENTIALS` | 账号或密码错误 | C-02 |
| `MEMBERSHIP_EXPIRED` | 会员已过期 | C-06 |
| `ROOM_CONFLICT` | 房态变更影响其他订单 | C-08 |
| `CONFIRMATION_REQUIRED` | 需带 `confirmed=true` 才生效 | C-08 |
| `PAYMENT_NOT_FOUND` | 支付记录不存在 | C-14 / C-15 |
| `REFUND_NOT_ALLOWED` | 不满足退款条件 | C-16 |
| `BOOKING_NOT_CANCELLABLE` | 当前状态不允许取消 | C-11 |
| `VALIDATION_ERROR` | 参数校验失败 / Q6 抛出的 `IllegalArgumentException` | 任意 |
| `INTERNAL_ERROR` | 未捕获的系统异常 | 任意 |

---

## 2. 数据模型（9 张表，与 `sql/schema.sql` 逐字对应）

```
room(room_id PK, room_number, room_type, capacity, standard_price)
room_availability(room_id FK, stay_date, status, price)              -- 每房每天一行
guest(guest_id PK, name, identity_number, phone, email)
member(guest_id PK/FK, email UNIQUE, password_hash, failed_logins,
       membership_status, expiry_date)
booking(booking_id PK, booking_number UNIQUE, guest_id FK, room_type,
        check_in, check_out, room_count, source, special_requests, total, status)
booking_night(booking_id FK, room_id FK, stay_date)              -- UNIQUE(room_id, stay_date)
payment(payment_id PK, booking_id FK, member_id FK, amount,
        payment_method, is_processed)                            -- 两个外键恰置其一
refund(refund_id PK, payment_id FK, amount, reason, refund_date)
reminder(reminder_id PK, booking_id FK, send_date, delivery_status)
```

要点：8 个业务对象 + `booking_night` 关联实体，共 9 张表、9 个 Java 实体类（均在 `shared`，单一 owner = Member 域）。`guest` 存 FR-02 的姓名 / 证件 / 电话 / 特殊要求。空壳阶段不接数据库，`schema.sql` / `seed.sql` 只作为 P1 启用 H2 / MySQL 时的脚本。`room_availability` 的日期列统一 `stay_date`（DEV_PLAN §3 写作 `date`，因 H2 关键字兼容性改名），`sql/schema.sql` 与本表一致。

---

## 3. 包与类归属

| 包 | 内容 | Owner |
|---|---|---|
| `com.resort` | `ResortApplication`（**全项目唯一 main**） | 集成 owner，其他人永不改 |
| `com.resort.shared` | 9 实体 + 5 枚举 + `ApiResponse` / `ErrorInfo` / `ErrorCode` / `ApiException` + `PriceCalculator` | **Member 域（单一 owner）** |
| `com.resort.member` | `MemberService` / `MemberController` | Member 域 |
| `com.resort.booking` | `BookingService` / `BookingController` / `ReminderService` | Customer 域 |
| `com.resort.admin` | `RoomService` / `AdminController` | Management 域 |
| `com.resort.adapter` | `PaymentGateway` / `MailSender` / `PmsInterface` 三接口 + 三个 Stub 实现 + `PmsStubController` | 三人各领一个实现，同包 |
| `com.resort.web` | `StubFixtures`（全部占位 JSON）、`StubGate`（`?fail=` 注入）、`ApiExceptionHandler`、静态首页 | 集成 owner |

**三条跨域调用必须在合并时验证**（详见 §6.1）：
- 搜房页（Customer 写）→ `RoomService.searchRooms()`（admin 域）
- 管理端订单 / 状态 / 退款页（Management 写）→ `BookingService.listBookings / updateStatus / issueRefund`（booking 域）
- 会员费 / 续费（member 域）→ `PaymentGateway`（Customer 域实现）

---

## 4. 端点总表（18 条）

「成功 data」列是 S1 的 `data` 顶层 key 集合，与 `web/StubFixtures.payload("C-XX")` 逐字一致。「空形态」= S2 是否适用。

| ID | 方法 | 路径 | 负责域 | Controller 方法 | Service 方法 | 成功 data 的 key | 空形态 | 失败码 |
|---|---|---|---|---|---|---|---|---|
| C-01 | POST | `/api/members/register` | Member | `MemberController.register` | `MemberService.register` | memberId, email | — | DUPLICATE_EMAIL, VALIDATION_ERROR |
| C-02 | POST | `/api/members/login` | Member | `MemberController.login` | `MemberService.login` | sessionId, isMember | — | INVALID_CREDENTIALS |
| C-03 | POST | `/api/members/password-reset` | Member | `MemberController.resetPassword` | `MemberService.requestPasswordReset` | email, sent | — | MEMBER_NOT_FOUND |
| C-04 | POST | `/api/members/{id}/membership` | Member | `MemberController.buyMembership` | `MemberService.buyMembership` | memberId, expiryDate, active, amount | — | MEMBER_NOT_FOUND, AMOUNT_MISMATCH, INVALID_PAYMENT_METHOD |
| C-05 | POST | `/api/members/{id}/renew` | Member | `MemberController.renew` | `MemberService.renew` | memberId, expiryDate, active, amount | — | MEMBER_NOT_FOUND, AMOUNT_MISMATCH |
| C-06 | GET | `/api/members/{id}/quote` | Member | `MemberController.quote` | `MemberService.quote()` | roomType, standardPrice, memberPrice, discountRate | — | MEMBER_NOT_FOUND, MEMBERSHIP_EXPIRED |
| C-07 | GET | `/api/rooms/search` | **Management（跨域）** | `AdminController.searchRooms` | `RoomService.searchRooms` | roomType, price, memberPrice, available | **S2** | VALIDATION_ERROR |
| C-08 | PATCH | `/api/rooms/{id}/availability` | Management | `AdminController.updateRoom` | `RoomService.updateRoom(..., confirmed)` | affectedBookings, applied | — | ROOM_CONFLICT, CONFIRMATION_REQUIRED |
| C-09 | POST | `/api/bookings` | Customer | `BookingController.createBooking` | `BookingService.createBooking` | bookingNo, status, total | — | ROOM_UNAVAILABLE, VALIDATION_ERROR |
| C-10 | GET | `/api/bookings/{no}` | Customer | `BookingController.getBooking` | `BookingService.getBooking` | bookingNo, roomType, status, total, checkIn, checkOut | — | BOOKING_NOT_FOUND |
| C-11 | POST | `/api/bookings/{no}/cancel` | Customer | `BookingController.cancel` | `BookingService.cancelBooking` | bookingNo, status | — | BOOKING_NOT_FOUND, BOOKING_NOT_CANCELLABLE |
| C-12 | GET | `/api/admin/bookings` | **Customer（跨域）** | `BookingController.listBookings` | `BookingService.listBookings` | bookingNo, guest, status, total | **S2** | — |
| C-13 | PATCH | `/api/bookings/{no}/status` | **Customer（跨域）** | `BookingController.updateStatus` | `BookingService.updateStatus` | bookingNo, status | — | BOOKING_NOT_FOUND |
| C-14 | POST | `/api/payments` | Customer | `BookingController.confirmPayment` | `BookingService.confirmPayment` → `Payment.processPayment()` | paymentId, processed, amount | — | AMOUNT_MISMATCH, INVALID_PAYMENT_METHOD, PAYMENT_NOT_FOUND |
| C-15 | GET | `/api/payments/{id}/query` | Customer | `BookingController.queryPayment` | `PaymentGateway.query` | paymentId, processed, amount | — | PAYMENT_NOT_FOUND |
| C-16 | POST | `/api/bookings/{no}/refund` | Customer | `BookingController.issueRefund` | `BookingService.issueRefund` | refundId, amount, reason | — | BOOKING_NOT_FOUND, REFUND_NOT_ALLOWED |
| C-17 | POST | `/api/reminders/run` | Customer | `BookingController.runReminders` | `ReminderService.sendDailyReminders(today)` | sent, date | — | — |
| C-18 | POST | `/api/pms/records` | Management | `PmsStubController.record` | `PmsInterface.record` | recordType, synced | — | VALIDATION_ERROR |

> `PmsStubController` 空壳阶段暂放 `adapter` 包（与旧看板一致），P1 可移入 `web`。
> 每个端点都支持 `?fail=<ERROR_CODE>` 返回 S3；C-07 / C-12 额外支持 `?empty=true` 返回 S2。
> 「Service 方法」列是 P1 的调用目标；空壳阶段 Controller 调本域 Service，Service 统一返回 `web.StubFixtures` 的占位数据（C-15 经 `PaymentGateway`、C-18 经 `PmsInterface`）。

---

## 5. 成功样例 S1（18 份，逐字对应 `StubFixtures`）

以下每个 JSON 都是完整 envelope。`data` 的 key 集合被 `tools/verify_contract.py` 拿来与 Java 代码自动比对。

#### C-01 · POST /api/members/register

```json
{ "ok": true, "data": { "memberId": 1, "email": "rose@example.com" }, "error": null }
```

#### C-02 · POST /api/members/login

```json
{ "ok": true, "data": { "sessionId": "s-8f21", "isMember": true }, "error": null }
```

#### C-03 · POST /api/members/password-reset

```json
{ "ok": true, "data": { "email": "rose@example.com", "sent": true }, "error": null }
```

#### C-04 · POST /api/members/{id}/membership

```json
{ "ok": true, "data": { "memberId": 1, "expiryDate": "2027-11-18", "active": true, "amount": 99 }, "error": null }
```

#### C-05 · POST /api/members/{id}/renew

```json
{ "ok": true, "data": { "memberId": 1, "expiryDate": "2027-12-18", "active": true, "amount": 99 }, "error": null }
```

#### C-06 · GET /api/members/{id}/quote

```json
{ "ok": true, "data": { "roomType": "Deluxe", "standardPrice": 800, "memberPrice": 720, "discountRate": 0.9 }, "error": null }
```

#### C-07 · GET /api/rooms/search

```json
{ "ok": true, "data": [ { "roomType": "Deluxe", "price": 800, "memberPrice": 720, "available": 3 } ], "error": null }
```

#### C-08 · PATCH /api/rooms/{id}/availability

```json
{ "ok": true, "data": { "affectedBookings": [ "R20261118001" ], "applied": false }, "error": null }
```

#### C-09 · POST /api/bookings

```json
{ "ok": true, "data": { "bookingNo": "R20261118001", "status": "RESERVED", "total": 1440 }, "error": null }
```

#### C-10 · GET /api/bookings/{no}

```json
{ "ok": true, "data": { "bookingNo": "R20261118001", "roomType": "Deluxe", "status": "RESERVED", "total": 1440, "checkIn": "2026-12-01", "checkOut": "2026-12-03" }, "error": null }
```

#### C-11 · POST /api/bookings/{no}/cancel

```json
{ "ok": true, "data": { "bookingNo": "R20261118001", "status": "CANCELLED" }, "error": null }
```

#### C-12 · GET /api/admin/bookings

```json
{ "ok": true, "data": [ { "bookingNo": "R20261118001", "guest": "王舒仪", "status": "RESERVED", "total": 1440 } ], "error": null }
```

#### C-13 · PATCH /api/bookings/{no}/status

```json
{ "ok": true, "data": { "bookingNo": "R20261118001", "status": "CHECKED_IN" }, "error": null }
```

#### C-14 · POST /api/payments

```json
{ "ok": true, "data": { "paymentId": 1, "processed": true, "amount": 1440 }, "error": null }
```

#### C-15 · GET /api/payments/{id}/query

```json
{ "ok": true, "data": { "paymentId": 1, "processed": true, "amount": 1440 }, "error": null }
```

#### C-16 · POST /api/bookings/{no}/refund

```json
{ "ok": true, "data": { "refundId": 1, "amount": 1440, "reason": "CANCELLED" }, "error": null }
```

#### C-17 · POST /api/reminders/run

```json
{ "ok": true, "data": { "sent": 1, "date": "2026-11-30" }, "error": null }
```

#### C-18 · POST /api/pms/records

```json
{ "ok": true, "data": { "recordType": "ROOM_CHANGE", "synced": true }, "error": null }
```

---

## 6. 跨域调用与时序

### 6.1 三条跨域关系

| # | 页面由谁写 | 实际实现由谁写 | 合并时必须验证什么 |
|---|---|---|---|
| 1 | Customer 域：搜房预订页 | Management 域：`RoomService.searchRooms()` | `available` 是「间数」而不是日期行数；空结果返回 S2 而不是 S3 |
| 2 | Management 域：预订管理页 | Customer 域：`listBookings / updateStatus / issueRefund` | `status` 字面量全大写、与 `BookingStatus` 一致；列表空时 S2 |
| 3 | Member 域：会员中心 | Customer 域：`PaymentGateway` | 会员费也走 Q6 白名单与金额校验；`payment.member_id` 与 `booking_id` 恰置其一 |

### 6.2 支付时序（唯一写入点，禁止两边都以为对方会写）

1. 前端 `POST /api/bookings` → `createBooking()` 建单，状态 `RESERVED`，一个事务写 `booking_night`。
2. 前端 `POST /api/payments` → **`confirmPayment()` 是 `payment.processed` 的唯一写入点**，内部调 `Payment.processPayment()`（Q6 骨架）。
3. `cloud` 上沙箱回调到达后**只触发** `GET /api/payments/{id}/query`，不写状态；`dev` 没有回调，由前端定时主动查询。
4. `GET /api/payments/{id}/query` 只读，返回 `processed`。
5. 15 分钟未付自动取消 job 只处理 `processed=false` 的订单。

> 若把回调当写入点，dev 下会出现「钱付了、状态没写、15 分钟 job 把已付款订单取消并释放房晚」——这正是契约要防的语义不一致。

### 6.3 两个 scheduled job（P1 实现，空壳只留方法签名）

- `ReminderService.sendDailyReminders(LocalDate today)`：选「次日入住、且还没有 `reminder` 记录」的有效订单，每单发一封（**只有入住前 1 天一次**，DS v3.0），发信统一走 `MailSender`。`POST /api/reminders/run` 仅作演示按钮，不写进正式流程。
- 15 分钟未支付自动取消：取消 `processed=false` 且超时的订单，删除 `booking_night` 行释放房晚。

### 6.4 二次确认

`PATCH /api/rooms/{id}/availability` 若影响其他订单，返回 `applied:false` + `affectedBookings`，并按 FR-07 通知客人；调用方带 `confirmed=true` 重试才真正生效。

---

## 7. 冻结的 seed（`sql/seed.sql`，ID 不许改）

| 表 | 冻结内容 |
|---|---|
| `room` | `room_id` = 1 / 2 / 3；`D-101 / Deluxe / 2 人 / 800`，`S-201 / Standard / 2 人 / 500`，`V-301 / Suite / 4 人 / 1200` |
| `room_availability` | 每房 2026-12-01 ~ 2026-12-03 共 9 行，`price` = 该房型 `standard_price`；其中 `room 1` 的 12-01 / 12-02 为 `OCCUPIED`（与 `booking_night` 一致），其余 `AVAILABLE` |
| `guest` | `guest_id` = 1（王舒仪，`rose@example.com`）/ 2（李雷） |
| `member` | **`guest_id = 1`**，即示例 URL 恒为 `/api/members/1/quote`；`membership_status='ACTIVE'`，`expiry_date='2027-11-18'`，`failed_logins=0`；密码明文 `Member@123`（BCrypt 哈希存库） |
| `booking` | `R20261118001`：guest 1 / Deluxe / 12-01 ~ 12-03 / 1 间 / total 1440 / `RESERVED`；`R20261118002`：guest 2 / Standard / 12-05 ~ 12-06 / `CHECKED_OUT` |
| `booking_night` | `(booking 1, room 1, 2026-12-01)`、`(booking 1, room 1, 2026-12-02)` |
| `payment` | `payment_id=1`，`booking_id=1`、`member_id=NULL`（两外键恰置其一），amount 1440，`ALIPAY`，`is_processed=1` |
| `refund` | 空 |
| `reminder` | `reminder_id=1`，booking 1，`send_date='2026-11-30'`，`PENDING` |

**seed 里的 id 与字段名同样冻结**。改任意一个 → 契约版本号 +1 + 群里广播 + 同步改 `StubFixtures` 与 `ContractTest`。否则会出现「契约一个字没动，另两人 pull 下来编译挂 / 示例 URL 404」。

---

## 8. Profile 与环境变量

| Profile | 数据库 | 支付 | 邮件 | 用途 |
|---|---|---|---|---|
| `dev` | 本机 H2（P1 接） | Stub，结果走主动查询 | Stub 写日志 | 三人日常开发；演示当天备用链路 |
| `cloud` | ECS 上 MySQL（Management 域部署） | 支付宝开放平台沙箱 | 阿里云 DirectMail | 正式演示 |

**空壳阶段两个 profile 行为相同（都返回 Stub 数据）**，只有配置标识不同；P1 换真实现时按 profile 注入，不改 Controller。

环境变量（见 `.env.example`，空壳阶段全部有空默认值，不阻塞启动）：
`ALIPAY_APP_ID`、`ALIPAY_PRIVATE_KEY`、`ALIPAY_PUBLIC_KEY`、`DIRECTMAIL_ACCESS_KEY_ID`、`DIRECTMAIL_ACCESS_SECRET`、`DIRECTMAIL_FROM`、`DB_URL`、`DB_USER`、`DB_PASSWORD`。密钥绝不进 git；RSA2 私钥尤其不能提交。

---

## 9. 变更流程与联调纪律

1. **契约版本号**：破坏性改动（改字段 / 删端点 / 改枚举 / 改 seed id）升 major；新增端点升 minor；澄清措辞升 patch。任何改动都要改本文顶部版本号 + 群里广播 + 同步改 `StubFixtures` / `ContractTest` / `sql/`。
2. **共享内核单一 owner**：`shared` 下实体、枚举、计价只有 Member 域能改；另两人提需求，不直接动文件。
3. **每天合并**：`main` 为默认分支，每人一条 `feat/<domain>` 分支，PR 合并。功能没写完也提交，用 stub 保证 `mvn test` 绿，**禁止攒到写完**。
4. **可见性证据**：每完成一个功能，在群里发「URL + 实际返回的 JSON」，不发进度百分比。「我这部分做没做出来」靠自己那条 URL + 自己的测试，**不用等别人、不需要前端**。
5. **集成 owner 每天**在合并后的 `main` 上跑一次能跑的那半截链路；每周完整走一遍 DEV_PLAN §5 验收线。
6. **冲突处理**：撞出来的不一致回写本文、版本号 +1、截图存 `docs/evidence/`。冲突无法避免，目标是当天在小改动里发现。

---

## 10. 门禁：契约测试与一致性校验

| 工具 | 作用 | 何时跑 |
|---|---|---|
| `src/test/java/com/resort/ContractTest.java` | 用 `TestRestTemplate` 打真实 URL，校验 S1 三字段恒存在、S2 空数组、S3 `error.code` 合法、18 条端点全部可达 | 每次 PR 合并前，随 `mvn test` |
| `tools/verify_contract.py` | 静态比对：§4 端点表 ↔ Java `@XxxMapping` 路径；§1.6 错误码 ↔ `ErrorCode` 枚举；§2 表字段 ↔ `schema.sql`；§5 JSON key ↔ `StubFixtures` | 每天合并前；**不需要 Maven，本机可直接跑** |

```bash
# 一致性校验（本机即可）
"D:/Anaconda/python.exe" tools/verify_contract.py

# 启动空壳（需 Java 17 + Maven）
mvn spring-boot:run -Dspring-boot.run.profiles=dev

# 契约测试
mvn test
```

---

## 11. 空壳阶段明确不做的事

- 不接数据库：`schema.sql` / `seed.sql` 只是脚本，Spring 不自动加载。
- 不接真实外部服务：三个 adapter 全是 Stub 实现，无密钥也能启动。
- 不写业务逻辑：Service 方法签名齐备、方法体只取 `StubFixtures` 占位数据，注释里标注 P1 该填什么。
- 不做真实前端：`static/index.html` 只是端点清单占位页，方便确认服务起来了。
- 不实现两个 scheduled job、不实现 `booking_night` 并发、不实现沙箱签名与 DirectMail 调用。

> 本机环境：Java 11、无 `mvn` 命令、`~/.m2` 无 Spring Boot 缓存，因此空壳**未在本机执行 `mvn test`**。已用 `tools/verify_contract.py` 做静态一致性校验、用 `javac` 做语法检查。三人各自装好 Java 17 + Maven 后，第一次 `mvn test` 就是第一道真门禁。
