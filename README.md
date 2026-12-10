# resort-app · 度假村预订系统

配套契约：**`api-contract.md` v2.3.0**（请求字段见 §4.1）。
上游：`DEV_PLAN.md` v3.0、`Design/Group1-Stage2.docx`（DS v3.0）。

## 这是什么

一份能编译、能启动、全部端点返回真实业务结果的 Spring Boot 工程：Controller 只做参数接收与 envelope 封装，业务规则全在 Service，数据经 `JdbcTemplate` 读写数据库——dev 用 H2（MySQL 兼容模式），云端用 MySQL。会员、支付、房态、订单、提醒、邮件、PMS 均已实现，`sql/schema.sql` 与 `sql/seed.sql` 启动时自动加载。

空壳阶段的 `web/StubFixtures` 与 `web/StubGate`（连同 `?fail=` / `?empty=` 调试参数）已在阶段 E 删除：所有端点都是真实实现，没有任何占位后门。

## 目录

```
resort-app/
  api-contract.md              接口契约（改动要升版本号）
  REVIEW.md                    v2 审核意见与改动清单
  pom.xml                      Java 17 + Spring Boot 3.2.5，web + test + JaCoCo
  .env.example                 环境变量模板（真实 .env 不进 git）
  sql/schema.sql               9 张表 DDL（启动时自动执行）
  sql/seed.sql                 冻结的 seed（启动时自动执行，可重复）
  sql/indexes.sql              索引（init-db.sh 在 schema.sql 后执行）
  src/main/java/com/resort/
    ResortApplication.java     全项目唯一 main，其他人永不改
    shared/                    9 实体 + 4 枚举 + envelope + ErrorCode + PriceCalculator + Q6 Payment + AmountDue + PaymentCheck
    member/                    MemberService / MemberController
    booking/                   BookingService / BookingController / ReminderService
    admin/                     RoomService / AdminController
    adapter/                   PaymentGateway / MailSender / PmsInterface + 三个 Stub
    web/                       ApiExceptionHandler（统一错误处理）/ SessionGuard（登录检查）
  src/main/resources/
    application.yml / application-dev.yml / application-cloud.yml
    static/                    页面：index.html（端点清单 / 入口）/ help.html / admin.html + api.js / app.js / member.js / admin.js / styles.css
  src/test/java/com/resort/ContractTest.java                  22 条端点、状态码、登录拦截
  src/test/java/com/resort/shared/PaymentTest.java           Q6 的 10 个测试用例
  src/test/java/com/resort/shared/PaymentCheckTest.java      付款错误码
  src/test/java/com/resort/shared/PriceCalculatorTest.java   计价规则
```

## 怎么跑（需要 Java 17 + Maven）

```bash
mvn spring-boot:run      # 启动 dev（yml 已默认 dev），http://localhost:8080
mvn test                 # 全部测试，合并 main 前必跑；覆盖率报告在 target/site/jacoco/index.html
```

**PowerShell 用户注意**：`-Dxxx.yyy=zzz` 会被 PowerShell 按点号拆开，Maven 收到 `.yyy=zzz` 后报
`Unknown lifecycle phase ".run.profiles=dev"`。三种解法：① 直接 `mvn spring-boot:run`（yml 已是 dev）；
② 加引号 `mvn spring-boot:run "-Dspring-boot.run.profiles=dev"`；③ 用 `mvn --% spring-boot:run -Dspring-boot.run.profiles=dev`。
切云端时同理：`java -jar target/resort-app-1.0.0.jar "--spring.profiles.active=cloud"`。

**JDK 版本**：pom 写的是 `java.version=17`，用 JDK 17 / 21 / 23 都可以——高版本 JDK 会以 `--release 17`
编译，产出仍是 Java 17 字节码。若出现 `Unsupported class file major version 67` 之类的报错，再考虑装 JDK 21 LTS。

启动后两条可见证据（不用理解 Spring 原理，眼睛能看到就够）：

1. 浏览器打开 `http://localhost:8080/api/rooms/search?checkIn=2026-12-01&checkOut=2026-12-03&roomCount=1` → 看到契约 §5 的 C-07 JSON（真实搜房结果，空结果返回空数组而非报错）；
2. 打开 `http://localhost:8080/` → 首页 / 帮助 / 管理端入口，页面直接调这些接口。

POST / PATCH 端点地址栏敲不出来，用 Postman 或页面按钮；请求字段见契约 §4.1。会员接口要先调 C-02 登录，管理端接口要先调 C-19 登录（默认 `admin` / `Admin@123`，演示前用环境变量 `STAFF_PASSWORD` 改掉）。

## 三人怎么领

| 域 | 只改这些文件 | 外部集成（`cloud` 档） |
|---|---|---|
| Member | `shared/**`（维护者，`Booking` / `BookingNight` / `BookingStatus` 除外）、`member/**`、`adapter/StubPaymentGateway.java`、`adapter/AlipayPaymentGateway.java` | 支付宝开放平台沙箱 |
| Customer | `booking/**`、`shared/Booking` · `shared/BookingNight` · `shared/BookingStatus`、`web/**`（集成 owner）、`ResortApplication.java`、`deploy/*` | 腾讯云 ECS + MySQL + HTTPS |
| Management | `admin/**`、`adapter/StubMailSender.java`、`adapter/DirectMailSender.java`、`adapter/StubPmsInterface.java` | 阿里云 DirectMail、PMS 接口 |

**三条跨域调用**（合并时必验，见契约 §6.1）：搜房页 → `RoomService.searchRooms()`；管理端订单页 → `BookingService.listBookings()`；会员费 → `PaymentGateway`。

## 协作方式

1. `git pull origin main`，只改自己包里的文件；
2. 每人一条 `feat/<domain>` 分支，**至少每两天**合一次 `main`，功能没写完也先提交（保证编译通过）；
3. `mvn test` 全绿再提 PR，另一人 review 后合进 `main`；
4. 做完一个功能，在群里发「URL + 实际返回的 JSON」或测试截图，截图存 `docs/evidence/`；
5. 发现接口不一致：改 `api-contract.md`、版本号 +1、群里说一声。

## 实现要点

按 `DEV_PLAN.md` v3.0 §5 的强类型方法签名与 §6 的关键规则实现，边写边补 §7 的测试：

- `RoomService.searchRooms()`：`available` 是**间数**，空结果返回 S2；
- `PriceCalculator`：全系统唯一计价入口，逐晚相加，`HALF_UP` 取整；
- `booking_night(room_id, stay_date)` 唯一键 + 一个事务插全部房晚，冲突整单回滚；
- `confirmPayment()` 用 `PaymentCheck.verify(...)` 校验（内部调 Q6，只允许 `Alipay`）；`AmountDue.useLookup` 查 `booking.total`。`is_processed` 的写入以「网关确认已付」为准（方案 B，见契约 §6.2 / C-21）；
- 两个 scheduled job（入住前 1 天提醒、15 分钟未付自动取消）；
- 会员 / 管理员登录用 session（`web/SessionGuard`），会员登录比对真实 BCrypt 哈希。

本机跑 `dev`（H2 + Stub 支付 / 邮件）；支付宝沙箱、DirectMail、ECS/MySQL 走 `cloud` 档（见契约 §6.2 与 `.env.example`）。

## 本地展示模式

在项目目录用 PowerShell 启动：

```powershell
& "$env:MAVEN_HOME\bin\mvn.cmd" spring-boot:run "-Dspring-boot.run.profiles=demo"
```

客人端使用 http://localhost:8081/guest，管理员端使用 http://localhost:8081/admin。帮助分别位于 /guest/help 和 /admin/help。展示模式使用独立的内存数据库和模拟支付、邮件。
每次重启都会恢复初始展示数据。普通开发、自动测试和云端使用各自原有的初始化配置。

- **Find Rooms**：查询明天入住、后天退房。展示数据有 30 间房，房态日期为 2026-12-01 至 2027-01-31，周末有不同价格。
- **My Bookings**：使用下列任一账号登录，查看该账号的示例订单。
- **Account & Membership**：普通账号 `guest@example.test`、有效会员 `member@example.test`、未生效会员 `inactive@example.test`。展示模式共 12 个已验证账号，上述三个账号的密码均为 `Member@123`。演示新注册或重置密码时，在服务控制台查看模拟邮件中的验证码。
- **Admin**：默认 `admin` / `Admin@123`，环境变量可覆盖。查询今日附近的房态，可看到已订和不可售的格子，并在订单列表查看 20 笔示例预订。将 D-201 的 2026-12-12 改为不可售，可演示冲突确认。
- **Pending Payment**：在搜房页新建一笔订单，进入付款页查看倒计时并体验模拟支付。

展示模式从项目目录启动时，会优先读取 `src/main/resources/static/` 下的网页、样式、脚本和图片。修改后刷新浏览器即可看到变化。Java 后端、Spring 配置和展示数据 SQL 在启动时加载，修改后需要重启。

展示模式还提供三种房型的详情。可点击首页房型名称，或在 Find Rooms 搜索后点击结果中的房型名称。新增接口与 SQL 需要重启展示服务后加载。
