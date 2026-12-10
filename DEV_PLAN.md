# Holiday Resort Booking System — 开发方案 v3.0

> 修订：2026-11-27。取代 v2.0（2026-11-18）。设计基线不变：`Design/Group1-Stage2.docx`（DS v3.0）。
> v3.0 的主要变化：**按 Stage 3 / Stage 4 两档收缩范围**；修正了几处空壳里的设计漏洞（见 `REVIEW.md`）；协作流程简化成学生项目能坚持的程度。
> 接口细节以 `api-contract.md`（最新 v2.3.0，请求字段见契约 §4.1）为准，本文不重复。

---

## 0. 已确认前提

| 项 | 结论 |
|---|---|
| 技术栈 | Java 17 + Spring Boot 3 + Maven + JUnit 5；数据库访问用 **`JdbcTemplate`**（比 JPA 简单，SQL 直接对应 DS §3.3）；前端是 `static/` 下的静态 HTML + JS |
| 包结构 | `com.resort.{shared, member, booking, admin, adapter, web}`（DS Fig 5） |
| 数据库 | 开发与 Stage 3 演示用 **H2（MySQL 模式）**，`schema.sql` / `seed.sql` 已实测可执行；Stage 4 再上 ECS 上的 MySQL |
| Q6 | `shared/Payment.java` 已改成作业原样骨架，只填了 `processPayment()`；测试在 `shared/PaymentTest.java` |
| 课堂口径 | 按实际要求，不按 assignment sheet 最严苛解释；老师已明确允许使用生成式 AI |
| 支付方式 | **只支持 Alipay**（DS §4.2、RS FR-03）；`Wechat` 和其他值一律拒绝 |

---

## 1. 范围：分两档做

时间不够把 v2.0 的全部内容在 Stage 3 前做完，所以分两档。**Stage 3 只要求本机能跑、能测**。

| | Stage 3 前必须完成 | Stage 4 前再做 |
|---|---|---|
| 运行环境 | 本机 `dev`：H2 + Stub 支付 + 日志邮件 | 腾讯云 ECS + MySQL（`cloud`） |
| 支付 | `StubPaymentGateway` + Q6 校验；支付结果主动查询 | 支付宝沙箱真实对接（RSA2 签名、回调） |
| 邮件 | `StubMailSender` 写日志，测试里检查「发了几封、发给谁」 | 阿里云 DirectMail 真实发送 |
| PMS | Stub | Stub（DS 里本来就是 optional） |
| 页面 | 能走通主流程的简单页面即可 | 完整 UI 与界面设计原则（Stage 4 Q3/Q4） |
| 测试 | 单元测试 + 接口测试 + JaCoCo 覆盖率 + 缺陷记录 | 用户测试（Q7）、变更需求 CR1–CR3 的设计（Q8） |

> 如果 Stage 3 前还有余力，优先接支付宝沙箱（测试报告 §2.2 会更好写），其他云端内容不要提前做。

---

## 2. 架构（不变，简述）

```
浏览器（static/*.html，fetch JSON）
   ↓
Controller（各域）  —— 只做参数接收和返回 envelope
   ↓
Service（各域）     —— 业务规则都在这里
   ↓
shared              —— 实体 + PriceCalculator + AmountDue + 枚举；Repository 用 JdbcTemplate
   ↓
adapter             —— PaymentGateway / MailSender / PmsInterface（dev 用 Stub）
```

slice 之间不互相改数据：要改别的域负责的数据，调用对方的 Service（DS §4.1）。

---

## 3. 数据模型（9 张表，见 `sql/schema.sql`）

与 v2.0 相比只改了三处：

1. `booking` 加 **`created_at`**：没有下单时间就没法判断「15 分钟未付」。
2. `room_availability.status` 只有 **`AVAILABLE` / `BLOCKED`**（管理员设置）。「被订走」只看 `booking_night` 有没有行，不再写 `OCCUPIED`，避免同一件事存两份、两边对不上。
3. 支付方式只允许 **`Alipay`**（字符串，与 Q6 写法一致），不再用 `ALIPAY` 枚举。

---

## 4. 分工（沿用 Stage 1 的三个角色）

| 域 | 负责的包与类 | 页面 | 自己写的测试（见 §7） |
|---|---|---|---|
| **Member** | `shared/**`（维护者，`Booking` / `BookingNight` / `BookingStatus` 除外）、`member/**`、支付 adapter | 注册登录、会员中心 | TC-MEM、TC-PRICE |
| **Customer** | `booking/**`、`shared/Booking` · `shared/BookingNight` · `shared/BookingStatus`、`web/**`（集成） | 搜房预订、支付、查单 | TC-BOOK、TC-PAY、TC-JOB |
| **Management** | `admin/**`、Mail/PMS adapter、管理员登录 | 管理端（房态、订单列表、退款） | TC-ROOM、TC-ADMIN |

跨域调用只有三条：搜房页 → `RoomService.searchRooms()`；管理端订单页 → `BookingService.listBookings / updateStatus / issueRefund`；会员费 → `PaymentGateway`。

---

## 5. Service 方法签名（已按 DS §4.2 换成强类型）

空壳阶段的 Service 方法曾是 `Object xxx(Map<String, Object> request)`，写业务、写单元测试、写 Stage 4 Q1 的类图都不方便；现已按 DS §4.2 换成下面的强类型签名（金额用 `int` 元，Q6 的 `Payment` 除外）：

```java
// admin
List<RoomOffer> searchRooms(LocalDate checkIn, LocalDate checkOut, int roomCount)
RoomUpdateResult updateRoom(int roomId, LocalDate date, RoomAvailabilityStatus status, int price, boolean confirmed)

// shared（✅ 已实现并有测试）
int quote(int nightlyPrice, boolean activeMember)                       // 单晚价，会员 9 折，HALF_UP
int orderTotal(List<Integer> nightlyPrices, int roomCount, boolean activeMember)  // 逐晚相加 × 间数，再打折
Payment PaymentCheck.verify(int paymentId, int bookingId, double amount, String method)  // 付款校验，内部调 Q6

// booking
Booking createBooking(Guest guest, String roomType, LocalDate checkIn, LocalDate checkOut, int roomCount, String requests)
boolean confirmPayment(String bookingNumber, String method, double amount)   // 内部调 PaymentCheck.verify
Booking getBooking(String bookingNumber, String identityNumber)
Booking cancelBooking(String bookingNumber, String identityNumber)
List<Booking> listBookings()
Booking updateStatus(String bookingNumber, BookingStatus newStatus)
Refund issueRefund(String bookingNumber, int amount, String reason)
int cancelUnpaidBookings(LocalDateTime now)        // 15 分钟 job
int sendDailyReminders(LocalDate today)            // ReminderService，入住前 1 天

// member
Member register(String email, String password, Guest guest)
Member login(String email, String password)        // 第 5 次失败起 resetOffered = true；Controller 把 memberId 写进 session
boolean requestPasswordReset(String email)        // 邮件发 8 位临时密码
Member buyMembership(int memberId, String method, double amount)
Member renew(int memberId, String method, double amount)   // 从原到期日往后延
```

Controller 只负责把请求转成这些参数（字段名见契约 §4.1）、检查登录（`SessionGuard`），再把返回值包进 `ApiResponse`。

---

## 6. 七条关键规则（写代码和写测试都按这个）

1. **计价只在 `PriceCalculator`**：任何地方都不许自己乘 0.9。每晚价格可以不同，所以是逐晚相加。
2. **防超售靠 `booking_night` 唯一键**：一个事务插入全部房晚，任一冲突整单回滚（`@Transactional`），返回 `ROOM_UNAVAILABLE`。取消时删除这些行。
3. **付款**：订房和会员费都调 `PaymentCheck.verify(...)`（内部调 Q6 的 `processPayment()`，并把异常换成 `INVALID_PAYMENT_METHOD` / `AMOUNT_MISMATCH` / `BOOKING_NOT_FOUND`），通过后再调网关；`payment.is_processed` 以「网关确认已付」为准写入（方案 B，见契约 §6.2 / C-21）。应付金额只存在 `booking.total`：`BookingService` 启动时用 `AmountDue.useLookup(...)` 告诉 Q6 怎么查（已改为查 `booking.total`）。
4. **15 分钟未付取消**：`@Scheduled(fixedRate = 60000)`；条件是 `RESERVED` + 没有已处理付款 + `created_at` 超过 15 分钟。**取消前先 `PaymentGateway.query` 一次**，已付就不取消。
5. **提醒只在入住前 1 天**：每天一次 `@Scheduled(cron = "0 0 9 * * *", zone = "Asia/Shanghai")`。发信时才插入 `reminder` 记录：已有 `SENT` 的不再发，所以重跑不会重复发信；`FAILED` 的下次再试，同一订单最多 3 次。
6. **状态转换只按 Fig 3**：`RESERVED → CHECKED_IN → CHECKED_OUT`，`RESERVED → CANCELLED`；其他转换一律拒绝。
7. **登录**：统一用 session（`web/SessionGuard`）。会员接口用 `requireMember(session, id)`，管理端接口用 `requireStaff(session)`；客人不登录，查单 / 取消核对证件号。

---

## 7. 测试清单（直接对应 Stage 3 测试报告的登记表）

编号规则 `TC-<模块>-<NNN>`；每个模块至少一个反例或边界用例。测试已全部落地，当前 `mvn test` 共 234 例、0 失败、1 跳过（跳过项为 DirectMail 真实发信，缺真实密钥），覆盖 `PaymentTest`（Q6）、`PaymentCheckTest`、`PriceCalculatorTest`、`ContractTest`（状态码、登录拦截、搜房参数校验）以及各域 Service / Controller 与系统测试。

| 模块 | 负责 | 要覆盖的用例 | 对应需求 |
|---|---|---|---|
| TC-PAY | Customer | ✅ 金额相等 / Wechat 被拒 / 少付 / 多付 / 其他方式 / 大小写 / 空值 / 会员费 / 订单不存在 | FR-03, FR-13, NFR-01 |
| TC-BOOK | Customer | 正常下单（房间按 room_id 从小到大分配）；房间数 0 和超过可订数；**两个线程同时订同一房同一晚只成功一个**；取消后房晚释放；凭错误证件号查单 / 取消失败 | FR-02, FR-05, FR-06, NFR-04 |
| TC-JOB | Customer | 14 分钟不取消、16 分钟取消；已付款不取消；提醒只发给次日入住的；重跑不重复发 | FR-04 |
| TC-PRICE | Member | ✅ 非会员原价；会员 9 折；每晚价格不同的总价；HALF_UP 取整；折扣只打一次。待补：会员过期当天和次日 | FR-11, FR-12, FR-14 |
| TC-MEM | Member | 正常注册；重复邮箱；密码存哈希且不出现在响应里；第 4 / 5 / 6 次错密码（第 5 次起 `resetOffered`）；临时密码能登录；提前续费保留剩余天数；✅ 没登录 / 操作别人账号被拒 | FR-08, FR-09, FR-10, FR-15, NFR-02, NFR-03 |
| TC-ROOM | Management | ✅ 搜房参数校验（退房早于入住、房间数 0）；搜房结果的 `available` 是间数；`BLOCKED` 的日期不可订；改房态有冲突时先返回受影响订单、`confirmed=true` 才生效，并给客人发通知 | FR-01, FR-07, FR-16, FR-19 |
| TC-ADMIN | Management | ✅ 未登录调管理端接口被拒、管理员密码错误被拒；订单列表；合法和非法状态转换；退款金额不能超过已付金额 | FR-17, FR-18, FR-20 |

工具：单元测试用 JUnit 5 + Mockito（`spring-boot-starter-test` 自带）；接口测试用 `TestRestTemplate`（参考 `ContractTest`）；覆盖率用 JaCoCo（已加进 `pom.xml`，`mvn test` 后看 `target/site/jacoco/index.html`）。

**测试失败不要删**：先记进缺陷表（编号 `DEF-xxx`，写明严重程度），修好后再跑一遍并记录结果。测试报告里「发现并修好的缺陷」比「全部通过」更有说服力。

---

## 8. 时间安排

> Stage 3 的提交日期请组内确认后填进来（演示前 2 天提交，迟交不收）。

| 阶段 | 做什么 | 完成标志 |
|---|---|---|
| P0（1 天） | 三人确认本方案和契约 v2.0.0；`pom.xml` 加 `spring-boot-starter-jdbc`、`h2`、`spring-security-crypto`（只为 BCrypt）；Spring 启动时自动跑 `schema.sql` / `seed.sql` | 三人 `mvn test` 全绿，能连上 H2 |
| P1（主体） | 按 §5 改签名，三条切片各自实现，边写边补 §7 的测试 | 每人自己的测试全绿 |
| P2（Stage 3 前 2 天） | 合并 `main`，走一遍主流程；补缺陷表、跑覆盖率、截图 | 测试报告需要的数字和截图齐全 |
| P3（Stage 4） | 云端部署、真实沙箱和邮件、完整 UI、Q1–Q8 | 见 §1 右栏 |

---

## 9. 协作方式（够用就好）

1. 每人一条 `feat/<domain>` 分支，**至少每两天**合一次 `main`，合并前 `mvn test` 必须全绿。
2. `shared` 包由 Member 域维护（`Booking.java` / `BookingNight.java` / `BookingStatus.java` 除外，这三个由 Customer 域直接维护）；另外两人需要加字段时在群里提，由维护者改。
3. 改契约（字段、端点、枚举、seed）：群里说一声 → 改 `api-contract.md` 和测试 → 版本号 +1。
4. 做完一个功能就在群里发「URL + 返回的 JSON」或测试截图，截图存 `docs/evidence/`，测试报告直接用。
5. 密钥只放环境变量，不进 git（见 `.env.example`）。

---

## 10. 还需要小组拍板的事

| # | 问题 | 建议 |
|---|---|---|
| 1 | DS 正文说付款后进入 "confirmed"，但 Fig 3 没有这个状态 | 按 Fig 3 不加；「是否已付」看 `payment.is_processed` |
| 2 | Fig 1 类图仍是 6 个类，和 §3 的 8 个对象、9 张表对不上 | 开发以 §3 为准；Stage 4 Q1 时把类图补齐 |
| 3 | Fig 7 有 "room deletion"，但 `RoomService` 没有删除方法 | 不做删除，用 `BLOCKED` 代替，Stage 4 改图 |
| 4 | 作业 Q6 原文写「不是 Alipay 或 Wechat 就抛异常」 | **已决定只支持 Alipay**，和 DS §4.2 一致；Stage 4 回答 Q6 时说明 Wechat 也会抛异常，并给出理由（个人开发者申请不到微信商户号） |
| 5 | Stage 3 提交日期 | 组内确认，决定 P1 有几天 |

---

## 11. 常用命令

```bash
mvn spring-boot:run      # 启动（默认 dev），http://localhost:8080
mvn test                 # 全部测试 + 生成覆盖率报告
```
