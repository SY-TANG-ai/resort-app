# Holiday Resort Booking System — API Contract & Stub Baseline

**Version 2.3.0 · 2026-11-29 · Owner: Customer 域（集成 owner）**

> 各版本的改动见文末「变更记录」。

> 上游依据：`DEV_PLAN.md` v3.0、`Design/Group1-Stage2.docx`（Design Specification v3.0）。
> 配套工程：本目录下 `pom.xml` / `src/` / `sql/`；空壳返回的每一个 JSON 都与本文逐字对应。
> 本文与代码不一致时以本文为准；发现不一致就改本文并在群里说一声。

---

## 1. 通用约定

### 1.1 URL 与 HTTP

| 项 | 约定 |
|---|---|
| 路径写法 | 每个 Controller 方法的注解写**完整路径**（类上不写 `@RequestMapping`）。一条注解 = §4 表里一行，便于肉眼和脚本核对 |
| 路径参数 | `{id}` = 整数 ID，`{no}` = 订单号字符串 `R20261118001` 格式 |
| 业务失败 | **HTTP 200**，靠 envelope 的 `ok=false` 判断（无房、金额不符、没登录……）。禁止用 4xx 表达这类业务结果 |
| 非业务错误 | 参数不对（缺参数、类型不对、JSON 格式错）`VALIDATION_ERROR` **400**；地址不存在 `NOT_FOUND` **404**；请求方式不对 `METHOD_NOT_ALLOWED` **405**；未捕获异常 `INTERNAL_ERROR` **500**。body 仍是同一 envelope，`message` 是给用户看的中文，**不含 Java 报错原文**（原文只写日志） |
| 登录 | 统一用服务端 session（浏览器自动带 `JSESSIONID` cookie）。会员登录（C-02）后 session 里有 `memberId`；管理员登录（C-19）后有 `role=STAFF`。客人**不用登录**，查单 / 取消靠「订单号 + 证件号」 |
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
| 金额 | 所有金额字段（含数据库列）单位 = **元、整数**，`¥` 符号只出现在显示层。唯一的例外在 `PaymentGateway` 实现内部：支付宝网关参数按官方格式传，**`total_amount` 的单位同样是元、但要两位小数**（如 `100.00`），换算只在该实现内发生一次，结果不得回流到领域层或响应 |
| 金额取整 | 一律 `BigDecimal` + `HALF_UP` 到整数元；禁止 `double` 参与金额计算 |
| 日期 | ISO 8601 `yyyy-MM-dd`（如 `2026-12-01`） |
| 时间 | `yyyy-MM-dd'T'HH:mm:ss`，时区 **Asia/Shanghai (UTC+8)**（`ResortApplication` 和 `application.yml` 已设置） |
| 字符串 | UTF-8 / Unicode；状态与枚举**大小写敏感、全大写** |
| 布尔 | `is*` 前缀仅用于布尔（如 `isMember`、`synced`）；`memberPrice` **恒为金额**，绝不能当布尔用 |
| 密码 | BCrypt 单向哈希，`password_hash` 绝不出现在任何响应里（NFR-03） |
| 命名映射 | DB 列 `is_processed` ↔ Java 字段 `processed` ↔ JSON key `processed`（Jackson 会剥掉 boolean 的 `is` 前缀，这里直接定死，不猜） |
| seed 中的 ID | 见 §7，**冻结** |

### 1.4 枚举字面量

| 枚举 | 字面量 | 说明 |
|---|---|---|
| `BookingStatus` | `RESERVED` / `CHECKED_IN` / `CHECKED_OUT` / `CANCELLED` | 跟随 DS Fig 3。**不加 `CONFIRMED`**：是否已付用 `payment.processed` 区分。若小组改主意，必须同步改 DS、Fig 3、本契约版本号 +1 |
| `RoomAvailabilityStatus` | `AVAILABLE` / `BLOCKED` | 每房每天一行，由管理员设置。**「被订走」不在这里记**，只看 `booking_night` 有没有行 |
| `MembershipStatus` | `ACTIVE` / `EXPIRED` / `NONE` | 过期后不再打折 |
| `MembershipPlan` | `MONTH` / `YEAR` | 会员**时长与价格**档位：`MONTH` = 30 天 / 10 元，`YEAR` = 365 天 / 100 元（金额约定见 §1.5 第 3 条）。C-04 / C-05 的请求字段 `plan`。大小写敏感 |
| 支付方式（字符串，不建枚举） | `Alipay` | **只支持支付宝**（DS §4.2、RS FR-03）。大小写敏感；请求、数据库、`Payment` 类都用这个字面量。其他任何值（包括 `Wechat`）都由 Q6 的 `processPayment()` 抛 `IllegalArgumentException`，返回 `INVALID_PAYMENT_METHOD` |
| `ReminderDeliveryStatus` | `SENT` / `FAILED` | 发信时才插入记录，规则见 §6.3 |

### 1.5 字段含义与计算口径（跨域字段由写实现的人署名定义）

1. **`available`（`GET /api/rooms/search`）= 可订的房间数，单位「间」**，不是天数、不是日期行数。
   口径：`COUNT(DISTINCT room_id)`，条件为 `[checkIn, checkOut)` 内**每一天**在 `room_availability` 中 `status='AVAILABLE'`（不是 `BLOCKED`），且该 `room_id` 在这些日期上于 `booking_night` 中**均无行**。
   **署名：Management 域（写 `RoomService.searchRooms` 的人）**。Customer 域写搜房页时不得自行改口径。这条专门防「值一样都是 3，一边是 3 间一边是 3 个日期行」。
2. **金额口径**：`standardTotal = Σ(区间内每一晚的 room_availability.price) × room_count`（每晚价格可以不同，所以是逐晚相加，不是「单价 × 晚数」）；`memberTotal = standardTotal × 0.9`（`discountRate = 0.9`），`HALF_UP` 取整。`PriceCalculator.quote()` / `orderTotal()` 是全系统唯一计价入口，任何域不得自己乘 0.9。
3. **Q6 与数据库的分工**：付款一律调 `PaymentCheck.verify(paymentID, bookingID, amount, method)`，它内部调 Q6 的 `Payment.processPayment()`，并把 Q6 抛出的异常换成 `INVALID_PAYMENT_METHOD` / `AMOUNT_MISMATCH`，订单不存在返回 `BOOKING_NOT_FOUND`。应付金额由 `AmountDue` 按 bookingID 查询，**数据只存在 `booking.total`**，`AmountDue` 不自己保存（会员费按档位分两条虚拟 bookingID：`bookingID = 0` = 年卡 100 元，`bookingID = -1` = 月卡 10 元）。**数据库** `payment.is_processed` 只在校验通过后由 `BookingService.confirmPayment()`（会员费为 `MemberService`）写入。`GET /api/payments/{id}/query` 只读；沙箱回调只触发主动查询、**不写状态**；dev 没有回调，结果一律主动查询。
4. **防超售**：`booking_night(room_id, stay_date)` 唯一键；一个事务插入该次预订的全部房晚，冲突整单回滚；取消时删行。不是前端判断，不是乐观锁。
5. **`room_count`** = 本次预订占用的房间数，与 `available` 同为「间」。
6. **`applied`**（C-08）= `false` 表示房态变更影响其他订单、需二次确认（`confirmed=true` 后才生效）；此时 `affectedBookings` 列出订单号，并按 FR-07 通知客人。
7. **房间分配**（C-09）：订单只记房型，具体哪几间房在下单时分配：取该房型里、入住期间每晚都可订的房间，**按 `room_id` 从小到大**取 `room_count` 间。这样测试结果是确定的。
8. **订单号**：`R` + 下单日期 `yyyyMMdd` + 当天 3 位序号，如 `R20261118001`。`booking_number` 有唯一键，万一重复就重新生成。
9. **登录失败**（C-02）：密码错一次 `failed_logins + 1`；从第 5 次起，返回里 `resetOffered = true`，页面显示「发送重置邮件」按钮（FR-09）。登录成功清零。**不锁账户**。
10. **重置密码**（C-03）：生成 8 位临时密码，BCrypt 后存库、`failed_logins` 清零，用 `MailSender` 发给会员；会员用临时密码登录即可。

### 1.6 错误码表

| Code | 含义 | 典型端点 |
|---|---|---|
| `AMOUNT_MISMATCH` | 提交金额与订单总额不符 | C-04 / C-05 / C-14 |
| `INVALID_PAYMENT_METHOD` | 支付方式不在 Q6 白名单 | C-04 / C-05 / C-14 |
| `ROOM_UNAVAILABLE` | 下单时房晚冲突（唯一键冲突） | C-09 |
| `BOOKING_NOT_FOUND` | 订单号不存在，或证件号对不上 | C-10 / C-11 / C-13 / C-14 / C-16 |
| `MEMBER_NOT_FOUND` | 会员不存在 | C-03 / C-04 / C-05 |
| `DUPLICATE_EMAIL` | 邮箱已注册 | C-01 |
| `INVALID_CREDENTIALS` | 账号或密码错误 | C-02 / C-19 |
| `NOT_LOGGED_IN` | 会员没登录，或想操作别人的账号 | C-04 / C-05 |
| `NOT_STAFF` | 管理端接口需要管理员登录 | C-08 / C-12 / C-13 / C-16 |
| `ROOM_CONFLICT` | 房态变更影响其他订单 | C-08 |
| `CONFIRMATION_REQUIRED` | 需带 `confirmed=true` 才生效 | C-08 |
| `PAYMENT_NOT_FOUND` | 支付记录不存在 | C-15 |
| `REFUND_NOT_ALLOWED` | 不满足退款条件 | C-16 |
| `BOOKING_NOT_CANCELLABLE` | 当前状态不允许取消 | C-11 |
| `VALIDATION_ERROR` | 请求参数不对（HTTP 400）。**Q6 的付款异常不归这里**，见上面两个付款码 | 任意 |
| `NOT_FOUND` | 地址不存在（HTTP 404） | 任意 |
| `METHOD_NOT_ALLOWED` | 请求方式不对（HTTP 405） | 任意 |
| `INTERNAL_ERROR` | 未捕获的系统异常（HTTP 500） | 任意 |

---

## 2. 数据模型（9 张表，与 `sql/schema.sql` 逐字对应）

```
room(room_id PK, room_number, room_type, capacity, standard_price)
room_availability(room_id FK, stay_date, status, price)              -- 每房每天一行
guest(guest_id PK, name, identity_number, phone, email)
member(guest_id PK/FK, email UNIQUE, password_hash, failed_logins,
       membership_status, expiry_date)
booking(booking_id PK, booking_number UNIQUE, guest_id FK, room_type,
        check_in, check_out, room_count, source, special_requests, total, status,
        created_at)                                              -- 下单时间，15 分钟未付取消用
booking_night(booking_id FK, room_id FK, stay_date)              -- UNIQUE(room_id, stay_date)
payment(payment_id PK, booking_id FK, member_id FK, amount,
        payment_method, is_processed)                            -- 两个外键恰置其一
refund(refund_id PK, payment_id FK, amount, reason, refund_date)
reminder(reminder_id PK, booking_id FK, send_date, delivery_status)
```

要点：8 个业务对象 + `booking_night` 关联实体，共 9 张表、9 个 Java 实体类（均在 `shared`；其中 `Booking` / `BookingNight` 归 **Customer 域**，其余归 Member 域）。`guest` 存 FR-02 的姓名 / 证件 / 电话，特殊要求存在 `booking.special_requests`。空壳阶段不接数据库，`schema.sql` / `seed.sql` 只作为 P1 启用 H2 / MySQL 时的脚本。`member.email` 是登录账号（唯一），`guest.email` 是联系邮箱，注册时两处写同一个值。`room_availability` 的日期列统一 `stay_date`（`date` 是 SQL 关键字，故改名），`sql/schema.sql` 与本表一致。

---

## 3. 包与类归属

| 包 | 内容 | Owner |
|---|---|---|
| `com.resort` | `ResortApplication`（**全项目唯一 main**） | 集成 owner，其他人永不改 |
| `com.resort.shared`（`Booking` / `BookingNight` / `BookingStatus` 除外） | 6 实体 + 3 枚举 + `ApiResponse` / `ErrorInfo` / `ErrorCode` / `ApiException` + `PriceCalculator` + Q6 `Payment` + `AmountDue` / `PaymentCheck` | **Member 域（单一 owner）** |
| `com.resort.shared` 中的 `Booking` / `BookingNight` / `BookingStatus` | 订单实体、房晚关联实体与订单状态枚举（含 DS Fig 3 状态机、延住日期计算） | **Customer 域（自 shared 单 owner 豁免）** |
| `com.resort.member` | `MemberService` / `MemberController` | Member 域 |
| `com.resort.booking` | `BookingService` / `BookingController` / `ReminderService` | Customer 域 |
| `com.resort.admin` | `RoomService` / `AdminController` | Management 域 |
| `com.resort.adapter` | `PaymentGateway` / `MailSender` / `PmsInterface` 三接口 + 三个 Stub 实现 + `PmsStubController` | 三人各领一个实现，同包 |
| `com.resort.web` | `StubFixtures`（全部占位 JSON）、`StubGate`（`?fail=` 注入）、`ApiExceptionHandler`、`SessionGuard`（登录检查）、静态首页 | 集成 owner |

**三条跨域调用必须在合并时验证**（详见 §6.1）：
- 搜房页（Customer 写）→ `RoomService.searchRooms()`（admin 域）
- 管理端订单 / 状态 / 退款页（Management 写）→ `BookingService.listBookings / updateStatus / issueRefund`（booking 域）
- 会员费 / 续费（member 域）→ `PaymentGateway`（Customer 域实现）

---

## 4. 端点总表（20 条）

「成功 data」列是 S1 的 `data` 顶层 key 集合，与 `web/StubFixtures.payload("C-XX")` 逐字一致。「空形态」= S2 是否适用。

| ID | 方法 | 路径 | 负责域 | Controller 方法 | Service 方法 | 成功 data 的 key | 空形态 | 失败码 |
|---|---|---|---|---|---|---|---|---|
| C-01 | POST | `/api/members/register` | Member | `MemberController.register` | `MemberService.register` | memberId, email | — | DUPLICATE_EMAIL, VALIDATION_ERROR |
| C-02 | POST | `/api/members/login` | Member | `MemberController.login` | `MemberService.login` | memberId, isMember, resetOffered | — | INVALID_CREDENTIALS |
| C-03 | POST | `/api/members/password-reset` | Member | `MemberController.resetPassword` | `MemberService.requestPasswordReset` | email, sent | — | MEMBER_NOT_FOUND |
| C-04 | POST | `/api/members/{id}/membership` | Member | `MemberController.buyMembership` | `MemberService.buyMembership` | memberId, expiryDate, active, amount | — | NOT_LOGGED_IN, AMOUNT_MISMATCH, INVALID_PAYMENT_METHOD |
| C-05 | POST | `/api/members/{id}/renew` | Member | `MemberController.renew` | `MemberService.renew` | memberId, expiryDate, active, amount | — | NOT_LOGGED_IN, AMOUNT_MISMATCH, INVALID_PAYMENT_METHOD |
| C-07 | GET | `/api/rooms/search?checkIn=&checkOut=&roomCount=` | **Management（跨域）** | `AdminController.searchRooms` | `RoomService.searchRooms` | roomType, price, memberPrice, available | **S2** | VALIDATION_ERROR |
| C-08 | PATCH | `/api/rooms/{id}/availability` | Management | `AdminController.updateRoom` | `RoomService.updateRoom(..., confirmed)` | affectedBookings, applied | — | ROOM_CONFLICT, CONFIRMATION_REQUIRED |
| C-09 | POST | `/api/bookings` | Customer | `BookingController.createBooking` | `BookingService.createBooking` | bookingNo, status, total | — | ROOM_UNAVAILABLE, VALIDATION_ERROR |
| C-10 | GET | `/api/bookings/{no}?identityNumber=` | Customer | `BookingController.getBooking` | `BookingService.getBooking` | bookingNo, roomType, status, total, checkIn, checkOut | — | BOOKING_NOT_FOUND |
| C-11 | POST | `/api/bookings/{no}/cancel` | Customer | `BookingController.cancel` | `BookingService.cancelBooking` | bookingNo, status | — | BOOKING_NOT_FOUND, BOOKING_NOT_CANCELLABLE |
| C-12 | GET | `/api/admin/bookings` | **Customer（跨域）** | `BookingController.listBookings` | `BookingService.listBookings` | bookingNo, guest, status, total | **S2** | — |
| C-13 | PATCH | `/api/bookings/{no}/status` | **Customer（跨域）** | `BookingController.updateStatus` | `BookingService.updateStatus` | bookingNo, status | — | BOOKING_NOT_FOUND |
| C-14 | POST | `/api/payments` | Customer | `BookingController.confirmPayment` | `BookingService.confirmPayment` → `PaymentCheck.verify` → Q6 | paymentId, processed, amount | — | AMOUNT_MISMATCH, INVALID_PAYMENT_METHOD, BOOKING_NOT_FOUND |
| C-15 | GET | `/api/payments/{id}/query` | Customer | `BookingController.queryPayment` | `PaymentGateway.query` | paymentId, processed, amount | — | PAYMENT_NOT_FOUND |
| C-16 | POST | `/api/bookings/{no}/refund` | Customer | `BookingController.issueRefund` | `BookingService.issueRefund` | refundId, amount, reason | — | BOOKING_NOT_FOUND, REFUND_NOT_ALLOWED |
| C-17 | POST | `/api/reminders/run` | Customer | `BookingController.runReminders` | `ReminderService.sendDailyReminders(today)` | sent, date | — | — |
| C-18 | POST | `/api/pms/records` | Management | `PmsStubController.record` | `PmsInterface.record` | recordType, synced | — | VALIDATION_ERROR |
| C-19 | POST | `/api/staff/login` | Management | `AdminController.staffLogin` | 比对 `resort.staff` 配置 | staffName, role | — | INVALID_CREDENTIALS |
| C-20 | PATCH | `/api/bookings/{no}/extend` | Customer | `BookingController.extendStay` | `BookingService.extendStay` | bookingNo, status, checkOut | — | BOOKING_NOT_FOUND, ROOM_UNAVAILABLE, VALIDATION_ERROR |
| C-21 | POST | `/api/payments/alipay/notify` | Customer | `BookingController.alipayNotify` | `BookingService.handlePaymentNotification` | **纯文本 `success` / `failure`，无 envelope** | — | — |

> `PmsStubController` 空壳阶段暂放 `adapter` 包（与旧看板一致），P1 可移入 `web`。
> C-06（会员报价）已删除：会员价由 C-07 的 `memberPrice` 给出；会员过期不是错误，只是按原价算（FR-14）。
> C-10 / C-11 只有订单号与证件号**同时**对上才处理，否则一律 `BOOKING_NOT_FOUND`（不提示哪一项错）。
> **C-21 是全站唯一不返回 envelope 的端点**：`produces=text/plain`，只回纯文本 `success`（已收下，别再重试）/ `failure`（没处理成，请重试）；回 JSON 会被支付宝判为处理失败并无限重试。因此它**既不走三字段、也不支持 `?fail=`**。回调必须**先验签**，通过后**只触发一次主动查询**，**绝不写 `is_processed`**（见 §6.2 第 3 条）。
> 管理端接口（C-08 / C-12 / C-13 / C-16）要求 session 里 `role=STAFF`，否则 `NOT_STAFF`；C-04 / C-05 要求 session 里的 `memberId` 等于路径里的 `{id}`，否则 `NOT_LOGGED_IN`。
> 每个端点都支持 `?fail=<ERROR_CODE>` 返回 S3；C-07 / C-12 额外支持 `?empty=true` 返回 S2。
> 「Service 方法」列是 P1 的调用目标；空壳阶段 Controller 调本域 Service，Service 统一返回 `web.StubFixtures` 的占位数据（C-15 经 `PaymentGateway`、C-18 经 `PmsInterface`）。

---

### 4.1 请求字段

金额：订房和会员费的 `amount` 是数字（元），与 Q6 的 `double` 对应；其他金额字段一律整数元。日期一律 `yyyy-MM-dd`。没列出的端点没有请求体。

C-20 请求体是 JSON，只提交新的退房日 `newCheckOut`（必须晚于原退房日；延住期间的房晚被占则整笔不生效，退房日保持不变）。C-21 是唯一例外：请求体为 `application/x-www-form-urlencoded`（支付宝回调格式，**不是 JSON**）。

| ID | 请求字段（GET 为查询参数，其余为 JSON 请求体） | 必填 |
|---|---|---|
| C-01 | `email`, `password`（至少 8 位）, `name`, `identityNumber`, `phone` | 全部 |
| C-02 | `email`, `password` | 全部 |
| C-03 | `email` | 是 |
| C-04 / C-05 | `method`（只能是 `Alipay`）, `amount`, `plan`（`MONTH` / `YEAR`） | 全部 |
| C-07 | `checkIn`, `checkOut`（必须晚于 `checkIn`）, `roomCount`（≥ 1） | 全部 |
| C-08 | `date`, `status`（`AVAILABLE` / `BLOCKED`）, `price`, `confirmed`（boolean，默认 false） | 除 `confirmed` |
| C-09 | `name`, `identityNumber`, `phone`, `email`, `roomType`, `checkIn`, `checkOut`, `roomCount`, `specialRequests` | 除 `specialRequests` |
| C-10 | `identityNumber` | 是 |
| C-11 | `identityNumber` | 是 |
| C-13 | `status`（`BookingStatus` 字面量） | 是 |
| C-14 | `bookingNo`, `method`（只能是 `Alipay`）, `amount` | 全部 |
| C-16 | `amount`（不超过已付金额）, `reason` | 全部 |
| C-17 | `date`（默认今天，演示时可指定） | 否 |
| C-18 | `recordType`（`BOOKING` / `ROOM_CHANGE`）, `payload`（对象） | 全部 |
| C-19 | `username`, `password` | 全部 |
| C-20 | `newCheckOut`（必须晚于原退房日） | 是 |
| C-21 | 表单字段：`out_trade_no`（= 本站 `paymentId`）, `trade_status`, `sign`，以及支付宝其余原样字段 | `out_trade_no`, `sign` |

## 5. 成功样例 S1（20 份，逐字对应 `StubFixtures`）

以下每个 JSON 都是完整 envelope，与 `StubFixtures` 一致。C-21 是唯一的例外（见其小节）。

#### C-01 · POST /api/members/register

```json
{ "ok": true, "data": { "memberId": 1, "email": "rose@example.com" }, "error": null }
```

#### C-02 · POST /api/members/login

```json
{ "ok": true, "data": { "memberId": 1, "isMember": true, "resetOffered": false }, "error": null }
```

#### C-03 · POST /api/members/password-reset

```json
{ "ok": true, "data": { "email": "rose@example.com", "sent": true }, "error": null }
```

#### C-04 · POST /api/members/{id}/membership

```json
{ "ok": true, "data": { "memberId": 1, "expiryDate": "2027-11-18", "active": true, "amount": 100 }, "error": null }
```

#### C-05 · POST /api/members/{id}/renew

```json
{ "ok": true, "data": { "memberId": 1, "expiryDate": "2027-12-18", "active": true, "amount": 100 }, "error": null }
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

#### C-19 · POST /api/staff/login

```json
{ "ok": true, "data": { "staffName": "admin", "role": "STAFF" }, "error": null }
```

#### C-20 · PATCH /api/bookings/{no}/extend

```json
{ "ok": true, "data": { "bookingNo": "R20261118001", "status": "RESERVED", "checkOut": "2026-12-04" }, "error": null }
```

#### C-21 · POST /api/payments/alipay/notify

**不是 JSON**。请求是 `application/x-www-form-urlencoded`，响应是 `text/plain` 的两个字面量之一（`produces=text/plain`，无 envelope、无引号）：

```
success
```

```
failure
```

验签不过、`out_trade_no` 解析不出、或主动查询抛错时都返回 `failure`（让支付宝按自己的策略重试）；只有验签通过且主动查询成功才返回 `success`。两种情况都**不写 `is_processed`**。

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
2. 前端 `POST /api/payments` → `confirmPayment()` 调 `PaymentCheck.verify(...)`（内部用提交的金额和方式 `new Payment(...)` 再调 Q6 的 `processPayment()`）；通过后才调网关、写数据库 `is_processed`。
3. `cloud` 上支付宝沙箱回调打到 C-21（`POST /api/payments/alipay/notify`，需 `resort.payment.callback-enabled=true` 并经 Nginx HTTPS 暴露公网），回调**先验签**，通过后**只触发** `GET /api/payments/{id}/query`，不写状态，最后回纯文本 `success`/`failure`；`dev` 没有回调（`callback-enabled=false`），由前端定时主动查询。
4. `GET /api/payments/{id}/query` 只读，返回 `processed`。
5. 15 分钟未付自动取消 job 只处理 `processed=false` 的订单。

> 若把回调当写入点，dev 下会出现「钱付了、状态没写、15 分钟 job 把已付款订单取消并释放房晚」——这正是契约要防的语义不一致。

### 6.3 两个 scheduled job（P1 实现，空壳只留方法签名）

- `ReminderService.sendDailyReminders(LocalDate today)`：每天 9 点跑一次。选「次日入住、`RESERVED`、还没有 `SENT` 记录」的订单，每单发一封（**只有入住前 1 天一次**，DS v3.0），发信统一走 `MailSender`。**发信时才插入 `reminder` 记录**：成功记 `SENT`，失败记 `FAILED`；同一订单 `FAILED` 不满 3 条时下次再试。`POST /api/reminders/run` 仅作演示按钮，不写进正式流程。
- 15 分钟未支付自动取消：每分钟跑一次，取消 `status='RESERVED'`、没有已处理付款、且 `created_at` 早于 15 分钟前的订单，删除 `booking_night` 行释放房晚。**取消前先主动查询一次支付**，查到已付就不取消（防止「14 分 59 秒付款、回调晚到」被误取消）。

### 6.4 二次确认

`PATCH /api/rooms/{id}/availability` 若影响其他订单，返回 `applied:false` + `affectedBookings`，并按 FR-07 通知客人；调用方带 `confirmed=true` 重试才真正生效。

确认生效后，受影响订单**不会自动取消**：客人已收到 FR-07 通知；由管理员联系客人，再用 C-16 退款、C-13 改为 `CANCELLED`（取消时删除其 `booking_night` 行）。

---

## 7. 冻结的 seed（`sql/seed.sql`，ID 不许改）

| 表 | 冻结内容 |
|---|---|
| `room` | `room_id` = 1 / 2 / 3；`D-101 / Deluxe / 2 人 / 800`，`S-201 / Standard / 2 人 / 500`，`V-301 / Suite / 4 人 / 1200` |
| `room_availability` | 每房 2026-12-01 ~ 2026-12-03，外加 room 2 的 2026-12-05，共 10 行，全部 `AVAILABLE`，`price` = 该房型 `standard_price`；房间是否被占只看 `booking_night` |
| `guest` | `guest_id` = 1（王舒仪，`rose@example.com`）/ 2（李雷） |
| `member` | **`guest_id = 1`**；`email='rose@example.com'`，`membership_status='ACTIVE'`，`expiry_date='2027-11-18'`，`failed_logins=0`；密码明文 `Member@123`（P1 换成真实 BCrypt 哈希） |
| `booking` | `R20261118001`：guest 1 / Deluxe / 12-01 ~ 12-03 / 1 间 / total 1440 / `RESERVED`；`R20261118002`：guest 2 / Standard / 12-05 ~ 12-06 / `CHECKED_OUT`；`created_at` 均为 2026-11-18 |
| `booking_night` | `(booking 1, room 1, 2026-12-01)`、`(booking 1, room 1, 2026-12-02)`、`(booking 2, room 2, 2026-12-05)` |
| `payment` | `payment_id=1`，`booking_id=1`、`member_id=NULL`（两外键恰置其一），amount 1440，`Alipay`，`is_processed=1` |
| `refund` | 空 |
| 管理员 | 不在数据库，在 `application.yml`：`admin` / `Admin@123`（演示前用环境变量 `STAFF_PASSWORD` 改掉） |
| `reminder` | **空**（发信时才插入；预先放记录会挡住真正的提醒） |

seed 里的 id 别随便改：测试和示例 URL 都用到了它们。要改就同时改 `StubFixtures` / `ContractTest`，并在群里说一声。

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

## 9. 改契约与日常协作

1. 要改字段、端点、枚举或 seed：先在群里说，确认后改本文、改 `StubFixtures` / `ContractTest`，版本号 +1。
2. `shared` 包（实体、枚举、计价）由 Member 域维护，另两人提需求。**例外**：`shared/Booking.java`、`shared/BookingNight.java`、`shared/BookingStatus.java` 由 Customer 域直接维护，不必先提需求（见 §3 归属表）。
3. 每人一条 `feat/<domain>` 分支，**至少每两天**合一次 `main`；合并前 `mvn test` 必须全绿。
4. 做完一个功能，在群里发「URL + 实际返回的 JSON」。

## 10. 测试

`mvn test` 会跑两类测试：

| 测试类 | 作用 |
|---|---|
| `ContractTest` | 打 20 条真实 URL（先登录拿 cookie），检查三字段 envelope、空结果、业务失败、400 / 404 / 405、登录拦截、搜房参数校验，以及 C-21 必须返回纯文本 `success`/`failure` |
| `shared/PaymentTest` | Q6 的 10 个用例（金额相等 / Wechat 被拒 / 少付 / 多付 / 其他方式 / 大小写 / 空值 / 会员费 / 订单不存在） |
| `shared/PaymentCheckTest` | Q6 异常 → `INVALID_PAYMENT_METHOD` / `AMOUNT_MISMATCH` / `BOOKING_NOT_FOUND` |
| `shared/PriceCalculatorTest` | 会员 9 折、逐晚相加、HALF_UP、折扣只打一次、0 晚 / 0 间被拒 |

P1 起每个 Service 都要有自己的单元测试，清单见 `DEV_PLAN.md` §7。

## 11. 空壳阶段明确不做的事

- 不接数据库：`schema.sql` / `seed.sql` 已在 H2（MySQL 模式）上实测可执行，但 Spring 还不自动加载。
- 不接真实外部服务：三个 adapter 全是 Stub，无密钥也能启动。
- 不写业务逻辑：Service 方法体只取 `StubFixtures` 占位数据。
- 不做真实前端：`static/index.html` 只是端点清单页。

---

## 变更记录

| 版本 | 日期 | 改动 |
|---|---|---|
| 1.0.0 | 2026-11-18 | 初版 |
| 2.0.0 | 2026-11-27 | ① `Payment` 改回作业 Q6 原样骨架，支付方式只允许 `Alipay`，新增 `AmountDue`；② `booking` 加 `created_at`（15 分钟取消要用）；③ 房态去掉 `OCCUPIED`，占用只看 `booking_night`；④ 新增 C-19 管理员登录与 `NOT_STAFF`；⑤ C-10 加证件号核对；⑥ 金额逐晚相加；⑦ 15 分钟取消前先查一次支付；⑧ 删除两个 Python 校验脚本，以 `mvn test` 为准；⑨ 修复 PATCH 端点测试无法运行的问题 |
| 2.1.0 | 2026-11-27 | ① 错误处理按 400 / 404 / 405 / 500 返回，不再把 Java 报错原文给用户；② Q6 异常经 `PaymentCheck` 换成 `INVALID_PAYMENT_METHOD` / `AMOUNT_MISMATCH`；③ 新增 §4.1 请求字段，搜房参数必填并校验；④ 登录统一用 session，新增 `NOT_LOGGED_IN`，C-02 返回 `memberId` 和 `resetOffered`；⑤ C-11 取消也要证件号；⑥ 提醒改为发信时才插入记录，删除 `PENDING`，seed 的 reminder 清空；⑦ `AmountDue` 改为查 `booking.total`，不再自己保存；⑧ 删除 C-06 与 `MEMBERSHIP_EXPIRED`；⑨ 补充房间分配、订单号、重置密码、房态冲突后的处理；⑩ 时区与 `@EnableScheduling`；⑪ seed 补 booking 2 的房晚和房态 |
| 2.2.0 | 2026-11-29 | ① 补录 C-20 延住（`PATCH /api/bookings/{no}/extend`，只收 `newCheckOut`，回 `bookingNo/status/checkOut`）；② 新增 C-21 支付宝异步通知（`POST /api/payments/alipay/notify`），明确它是**全站唯一 `text/plain`、不返回 envelope、不支持 `?fail=`** 的端点，先验签、只触发主动查询、绝不写 `is_processed`；③ §4.1 补两条请求字段并说明 C-21 是表单编码；④ §5 补 S1 样例并将 C-21 单列为纯文本；⑤ §6.2 支付时序点明回调经 Nginx HTTPS 到达 C-21 |
| 2.3.0 | 2026-11-29 | ① C-04 / C-05 请求体新增必填字段 `plan`（`MONTH` = 30 天 / `YEAR` = 365 天），§1.4 增加 `MembershipPlan` 枚举；② 会员费按档位定价：月卡 10 元（`bookingID = -1`）、年卡 100 元（`bookingID = 0`），原「统一 99 元」废止；③ 开通与续费都从 `max(今天, 原到期日)` 起算，避免已生效会员重复购买时丢天数 |
