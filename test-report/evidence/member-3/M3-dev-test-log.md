# 成员 3（Management Staff + 邮件 / PMS / 提醒）实际开发与测试记录

> 执行人：成员 3（陈胤帆）· 日期：2026-11-30 · 分支：`feat/staff`（基于 `main` 的 `e73c16d`）
> 用途：写 Test Report 时，以本文件和两张结果表（`M3-room-results.csv`、`M3-system-results.csv`）为准。
> 本文件只记录**实际做了什么、实际结果是什么**；与指南不一致的地方单独列在第 3 节。

---

## 1. 结果总览

| 项 | 数值 |
|---|---|
| 全项目 `mvn clean test` | **232 个测试：231 通过、0 失败、1 跳过**（跳过的是需要真实 DirectMail 密钥的外部测试） |
| 其中成员 3 新增 | 12 个测试类、77 个测试（76 通过、1 跳过） |
| 改动前基线 | 155 个，全部通过（成员 1、2 的测试改动后仍全部通过） |
| 成员 3 代码覆盖率（JaCoCo） | 行 **91%**、分支 **78%** |
| 全项目覆盖率 | 行 88%、分支 75% |
| 浏览器实测 | 本机 Chrome 158（headless，Puppeteer 驱动）走完管理端主流程，截图 7 张 |

覆盖率按类（覆盖行数 / 总行数，覆盖分支数 / 总分支数）：

| 类 | 行 | 分支 |
|---|---|---|
| RoomService | 82 / 84 | 44 / 50 |
| RoomRepository | 70 / 73 | 21 / 28 |
| AdminController | 29 / 29 | 5 / 6 |
| ReminderService | 38 / 44 | 15 / 18 |
| ReminderRepository | 22 / 22 | 6 / 10 |
| DirectMailSender | 111 / 125 | 47 / 64 |
| StubMailSender | 27 / 28 | 20 / 24 |
| StubPmsInterface | 23 / 24 | 3 / 4 |

没覆盖到的主要是 `DirectMailSender` 的 `InterruptedException` 分支、`ReminderService.runScheduledReminders`（定时入口，测试里关闭了自动触发），以及 `Room` 的 setter。

---

## 2. 实际开发过程（按指南的阶段顺序）

### 阶段 A：数据库

1. `sql/schema.sql`：
   - `reminder` 加 `attempted_at TIMESTAMP`，配合「每次尝试一行」的重试计数；
   - `payment` 加可为空的 `gateway_trade_no VARCHAR(64)`，留给成员 1 存支付宝 trade_no（`out_trade_no` 已经就是 payment_id）。
2. 查询索引最初写在 `CREATE TABLE` 里，跑测试时出错（见 DEF-M3-01），后来拆到新文件 `sql/indexes.sql`，只在云端 MySQL 上执行一次。
3. `sql/seed.sql`：成员 1 已经把会员密码换成真实 BCrypt，我只更正了两处过时的注释（V1）。seed 的 ID 和数据没有改。
4. 验证：schema 在**普通模式 H2** 上连续跑两次、在 **MySQL 模式 H2** 上跑 schema → seed → indexes，全部成功。本机没有 MySQL，云端 MySQL 上的执行由成员 2 部署时验证。

### 阶段 B：Room / 搜房 / 改房态 / 管理页 / 提醒

1. `Room`、`RoomAvailability`、`Reminder` 改成强类型（`LocalDate`、枚举）。改之前确认了没有其他人使用这两个类。
2. `admin/RoomRepository`：成员 2 已经先写了 `findAvailableRoomIds`、`findNightlyPrices`、`isRoomAvailableForNight`（下单、延住要用）。这三个方法的**签名和口径原样保留**，在此基础上新增了 `searchOffers`、`findConflicts`、`upsertAvailability`、`listAvailability`、`listOccupancy`、`findRoom`、`listRooms`。
3. `admin/RoomService`：
   - `searchRooms`：只返回间数够的房型；价格逐晚相加；会员价用 `PriceCalculator`，9 折只打一次；`appliedPrice` 是当前访客实际适用的价格；
   - `updateRoom`：改成 BLOCKED 且有冲突、`confirmed=false` 时只返回订单号，不写库；确认后写库，给每位受影响客人发一封通知，再推送 PMS；
   - `listRoomDays`：给管理页用的房态表。
4. `admin/AdminController`：
   - C-08 改用强类型请求体并做校验，路径里的房间号传给 Service；
   - C-07 读取可选的会员 session；
   - C-19 改成强类型请求体；
   - 新增 C-22（房态表）、C-23（管理员退出）。
5. `shared/ReminderRepository` + `booking/ReminderService`：明天入住、`RESERVED` 的订单每单发一封；每次尝试一行记录；已有 `SENT` 就跳过；总尝试数最多 3 次。

### 阶段 C：外部集成

1. `adapter/DirectMailSender`（cloud profile）：
   - 用 JDK 的 `HttpClient` 加 HMAC-SHA1 实现阿里云 `SingleSendMail`，**没有新增 Maven 依赖**；
   - 有连接超时和读超时；只有超时、5xx、限流才重试，最多 `max-attempts` 次；4xx 不重试；
   - 每日、总量两道配额；
   - 日志只写打码邮箱、标题、状态码和错误码。
2. `adapter/StubMailSender`（dev / test profile）：
   - 不再恒返回 true：空地址、没有 `@`、`fail` 开头的地址返回 false，方便测试和演示「发送失败」；
   - 有内存发件箱；
   - 只有 dev profile 才把正文写进日志。
3. `adapter/MailTemplates`：入住提醒、房态变更通知两类模板，标题前缀不同。
4. PMS：
   - `PmsInterface` 保留成员 2 正在调用的 `record(...)`，新增 `receiveRecord`、`pushBooking`、`pushRoomChange`；
   - 只接受 BOOKING / ROOM_CHANGE；
   - `PmsStubController` 的类型由请求决定（原来写死 ROOM_CHANGE）。

### 阶段 D：页面与全局样式

1. 新建 `static/admin.html` + `static/admin.js`（管理端）、`static/styles.css`（全站样式）、`static/help.html`（帮助页）。
2. `index.html` 和 `api.js` 归成员 2，**没有修改**；`admin.js` 只通过 `ResortApi.request` 调接口，做法和成员 1 的 `member.js` 一致。

### 阶段 E：只提供变量名

DirectMail 需要的环境变量见第 5 节。

---

## 3. 与指南 / 原计划不一致的地方

| # | 指南写的 | 实际做法 | 原因 |
|---|---|---|---|
| D1 | `shared/RoomRepository.java` | 保留在 `admin/RoomRepository.java` | 成员 2 已经在 `admin` 包建了这个类，`BookingService` 和 `BookingRepositoryTest` 都在 import 它，挪包会让别人的代码编译失败 |
| D2 | 方法名 `lockAvailableRoomIds` | 沿用成员 2 的 `findAvailableRoomIds` | 同上；真正防并发的是 `booking_night` 唯一键，这个方法只负责选房 |
| D3 | 提醒「每日 09:00」 | 每天 **09:00、12:00、15:00** 各跑一轮，每轮每单只试一次 | 只在 09:00 跑一次的话，失败后要到第二天才会重试，而那时订单已经不是「明天入住」了，「最多 3 次」实际上无法实现。分三轮跑，重试之间至少隔 3 小时 |
| D4 | schema 里补索引 | 索引单独放在 `sql/indexes.sql` | `@JdbcTest` 会换成普通模式的 H2，它不认 `CREATE TABLE` 里的 `INDEX`；MySQL 8 的 `CREATE INDEX` 又没有 `IF NOT EXISTS`，直接写进 schema 会导致脚本不能重复执行（DEF-M3-01） |
| D5 | 删除 `?fail` / `?empty` 由成员 2 在阶段 E 统一做 | 我名下的 Controller 也暂时保留这两个参数 | `ContractTest` 还在使用 `?empty=true`；`StubFixtures` 在我名下的文件里已经**零引用**（解决了成员 1 提的 V3） |
| D6 | DS-RUN-08 要测 PMS 超时 | PMS 记为 N/A | 真实 PMS 在 DS 里是可选的，目前只有 Stub，没有网络调用，也就没有超时可测 |
| D7 | `admin.js` 接进现有页面 | 新建独立的 `admin.html` | `index.html` 归成员 2，不能同时改同一个文件 |
| D8 | DirectMail 外部测试 | 测试写好了，但记为 **BLOCKED** | 还没有 DirectMail 的 AccessKey 和验证过的发信域名 |

### 契约需要补充的地方（`api-contract.md` 归成员 2，我没有改，请合入时更新）

| 端点 | 变化 |
|---|---|
| C-07 | 返回字段在 `roomType / price / memberPrice / available` 之外新增 `appliedPrice`（当前访客实际价格）和 `nights`。**`price` / `memberPrice` 改为「一间房住满整个住宿期」的总价**（逐晚相加），不再是单晚价格 |
| C-08 | 返回字段在 `affectedBookings / applied` 之外新增 `notified`、`notifyFailed`；`date / status / price` 必填，缺少时返回 400。房间不存在、日期早于今天也返回 400 |
| C-17 | 返回字段新增 `failed`、`skipped` |
| C-18 | 返回字段新增 `direction`（INBOUND）、`recordId`；`recordType` 只能是 BOOKING / ROOM_CHANGE，否则返回 400 |
| C-22（新） | `GET /api/admin/rooms?from=&to=`，仅管理员；每间房每天一格：`roomId, roomNumber, roomType, date, status, price, bookingNo`；最多 31 天 |
| C-23（新） | `POST /api/staff/logout`，清除 session 里的 `role` |

---

## 4. 缺陷记录（开发和测试中真实遇到的）

| ID | 发现方式 | 现象 | 原因 | 处理 | 严重度 | 状态 |
|---|---|---|---|---|---|---|
| DEF-M3-01 | 全量 `mvn test` | 成员 1、2 的 `@JdbcTest`（BookingRepositoryTest、MemberRepositoryTest、BookingExpiryServiceTest）共 17 个用例无法启动：`Unknown data type: "IDX_ROOM_TYPE"` | 我把 `INDEX` 写进了 `CREATE TABLE`，只有 MySQL 模式的 H2 认这种写法；`@JdbcTest` 换成普通模式的 H2 后建表失败 | 索引拆到 `sql/indexes.sql`；schema 在普通 / MySQL 两种 H2 模式下各跑两遍验证 | High（会阻塞别人的测试） | 已修复，已复测 |
| DEF-M3-02 | `DirectMailSenderTest#timeoutFailsFast` | 期望请求 2 次，实际只统计到 1 次 | **测试脚本的问题**：模拟服务器是单线程的，第一个请求还在「睡眠」，第二个请求排队等着，没有被处理 | 模拟服务器改用线程池；被测代码没有改 | Low（测试缺陷） | 已修复，已复测 |
| DEF-M3-03 | `StaticPagesAccessibilityTest` | 断言输入框有 15 个，实际有 13 个 | **测试脚本的问题**：期望值写错了 | 改为 13；同时确认 13 个输入框都有 `<label for>` | Low（测试缺陷） | 已修复，已复测 |
| CF-M3-01 | 全量 `mvn test` | `ContractTest` 的 C-08 打点返回 400 | 测试发的是空请求体，而契约 §4.1 规定 `date / status / price` 必填；我的实现按契约做了校验 | 单独提交了一个 1 行修改（`656f8ef`），改用合法请求体，**由成员 2 决定是否合入** | Medium（跨 Owner 冲突） | 待成员 2 确认 |

浏览器实测时控制台出现过一个 404，是浏览器自动请求的 `/favicon.ico`（站点没有图标），不影响功能，没有作为缺陷记录。

---

## 5. 交给成员 2（集成 / 上云）的事项

### 5.1 cloud profile 需要的环境变量（DirectMail）

| 变量 | 说明 | 必须 |
|---|---|---|
| `DIRECTMAIL_ACCESS_KEY_ID` | 阿里云 AccessKey ID（只需要 DirectMail 权限的子账号） | 是 |
| `DIRECTMAIL_ACCESS_SECRET` | 对应的 Secret，不进 git、不进日志 | 是 |
| `DIRECTMAIL_FROM` | 控制台里验证过的发信地址，如 `noreply@mail.xxx.com` | 是 |

`application-cloud.yml` 现有的 `resort.mail.access-key-id / access-secret / from` 已经能对上，**不需要改 yml**。
可选项都有默认值，不配置也能运行：`resort.mail.endpoint`（默认 `https://dm.aliyuncs.com/`）、`connect-timeout-ms`（3000）、`read-timeout-ms`（5000）、`max-attempts`（2）、`daily-limit`（200）、`total-limit`（1800）、`from-alias`（Holiday Resort）。

### 5.2 部署

- `deploy/init-db.sh` 在 `schema.sql` 之后加一行：`mysql -u root --force "$DB_NAME" < "$SQL_DIR/indexes.sql"`（`--force` 让重复执行时「索引已存在」的报错被跳过）。
- 真实 PMS 不需要配置，cloud 也用 `StubPmsInterface`。

### 5.3 发现的、不在我名下的问题（只记录，没有改）

| 文件（Owner） | 问题 | 影响 |
|---|---|---|
| `BookingService.listBookings`（成员 2） | 只返回订单号、客人、状态、总价，缺少 FR-17 要求的证件号、日期、房型、房间数、来源、特殊要求 | 管理页订单表只能显示 4 列。`admin.js` 已经按「有什么字段就显示什么」写好，后端补上字段后页面会自动显示 |
| `BookingController.extendStay`（成员 2） | 延住接口没有检查管理员 session | 任何人知道订单号就能延住（FR-18 是管理员功能） |
| `BookingService.issueRefund`（成员 2） | 退款调用的是 `paymentGateway.pay(action=refund)`，没有用 `PaymentGateway` 的退款方法 | cloud 下可能会发起一笔支付而不是退款，需要和成员 1 的 Alipay adapter 对一下 |
| `index.html`（成员 2） | 没有引入 `styles.css`，也没有帮助页和管理端入口 | 加 `<link rel="stylesheet" href="/styles.css">`，以及指向 `/help.html` 和 `/admin.html` 的链接 |
| `CustomerSystemTest`（成员 2） | 每次 `mvn test` 都会改写 `test-report/evidence/member-2/` 下的 CSV（成员 1 也提过，R5） | 我每次跑完都用 `git checkout` 还原，没有提交这个文件 |

---

## 6. 怎么复现

```bash
mvn clean test                                   # 期望：232 run，0 fail，1 skip
mvn spring-boot:run                              # 打开 http://localhost:8080/admin.html，账号 admin / Admin@123
# 浏览器实测脚本（需要 Node 和本机 Chrome；先 npm i puppeteer-core）
node test-report/evidence/member-3/admin-smoke.js test-report/evidence/member-3
```

演示建议：在 seed 数据上，把 D-101 的 2026-12-01 改成「不可售」，可以看到二次确认流程（受影响订单 R20261118001）。
提醒演示：调用 `POST /api/reminders/run`，body 为 `{"date":"2026-11-30"}`，会给 12-01 入住的 R20261118001 发提醒；dev 下邮件内容写在控制台日志里。

---

## 7. 2026-12-13 补充：真实邮件接通（分支 `feat/mail`，基于 main `bfd05e7`）

### 7.1 做了什么

1. **阿里云 DirectMail 开通**：发信域名 `mail.se-resort.bond`（SPF / DKIM / DMARC / MX 四条记录全部验证通过），发信地址 `noreply@mail.se-resort.bond`（触发邮件），专用 RAM 子账号只授予 `AliyunDirectMailFullAccess`。密钥只放在本机 `~/.resort-mail.env`（权限 600）和服务器环境变量里，不进 git。
2. **发信实现改为按配置选择**：原来按 profile（只有 `cloud` 才真实发信），但组长部署的是 `demo`。改成看 `resort.mail.mode`：`directmail` → `DirectMailSender`，`log` 或不配置 → `StubMailSender`。服务器加环境变量 `RESORT_MAIL_MODE=directmail` 即可真实发信，不用改 yml、不用切 profile。值写错时两个实现都不启用，应用启动失败，而不是悄悄不发信。
3. **邮件模板改为英文**：入住提醒、房态变更通知（`MailTemplates`），与组长的注册 / 找回密码邮件和网页统一。
4. **验证码改为 6 位数字**（`AccountService`，组长名下，单独提交待确认）：原来是 32 个字符的随机串，用户很难输入。同时加了「同一验证码输错 5 次作废」，因为 6 位数字只有 100 万种组合，不限次数可被脚本试出。输错计数放在内存里：失败时事务回滚，写数据库的计数会被一起撤销。

### 7.2 真实发信结果

| 邮件 | 触发方式 | 阿里云返回 | 证据 |
|---|---|---|---|
| 注册验证码 | 网页注册（localhost demo + directmail） | 200 | `TC-DS-EXT-04_2026-12-13_VerifyCode.png` |
| 找回密码验证码 | 网页忘记密码 | 200 | `TC-DS-EXT-04_2026-12-13_ResetCode.png` |
| 入住提醒 | `DirectMailExternalTest#sendsRealReminder` | 200 | `TC-DS-EXT-04_2026-12-13_CheckInReminder.png` |
| 房态变更通知 | `DirectMailExternalTest#sendsRealRoomChangeNotice` | 200 | `TC-DS-EXT-04_2026-12-13_RoomChangeNotice.png` |

另外在本机 demo 上用真实订单 `R20261213001` 走过一遍：提醒任务（以 12-21 为「今天」）sent=1；管理员把 D-201 的 12-22 改为不可售，第一次只返回受影响订单、不写库，确认后 notified=1。

**原 D8（DirectMail 外部测试 BLOCKED）已关闭**，`not-executed-tests.csv` 中对应行已删除。

### 7.3 开通过程中遇到的问题

| 现象 | 原因 | 处理 |
|---|---|---|
| 发信域名一直验证不过 | 控制台里填成了 `mail.resort.bond`，而购买的域名是 `se-resort.bond` | 删除后重建为 `mail.se-resort.bond` |
| 公网查询域名返回 NXDOMAIN | 新域名处于 `clientHold`（实名审核未完成） | 实名通过后自动解除 |
| 第一次真实发信 `400 Forbidden` | RAM 子账号没有授予 DirectMail 权限 | 添加 `AliyunDirectMailFullAccess` 后 200 |
| 用户在网页注册收不到验证码 | 访问的是云服务器（仍是旧代码 + 模拟邮件）而不是本机 | 本机测试统一用 `localhost:8081` |

### 7.4 测试

`mvn clean test`（不配置 DirectMail 密钥时）：**249 个，243 通过、4 失败、2 跳过**。跳过的是 2 个 `@Tag("external")` 真实发信测试；配置密钥后单独运行，2/2 通过。新增 `MailSenderSelectionTest`（4）、`MailTemplatesTest`（2）、`VerificationCodeTest`（2），全部通过。

4 个失败都在组长的 `CustomerSystemTest`，原因是测试里写死了 2026-12-10 ~ 12-12 的日期，到 12-12 后变成「过去的日期」被系统拒绝，与本次改动无关（在未修改的 main 上同样失败）。

### 7.5 交给成员 2 的事项

- 服务器环境变量：`RESORT_MAIL_MODE=directmail`、`DIRECTMAIL_ACCESS_KEY_ID`、`DIRECTMAIL_ACCESS_SECRET`、`DIRECTMAIL_FROM=noreply@mail.se-resort.bond`，密钥私下提供。
- 开启真实发信后，注册必须收到验证码，demo 里 `@example.test` 的假邮箱收不到，演示请用真实邮箱注册。
- `CustomerSystemTest` 的写死日期需要改为相对日期。
- `UPDATE-LOG.md` 没有提交到仓库。
