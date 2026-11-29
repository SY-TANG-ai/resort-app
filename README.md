# resort-app · 契约空壳（Stub Baseline）

配套契约：**`api-contract.md` v2.1.0**（请求字段见 §4.1）。
上游：`DEV_PLAN.md` v3.0、`Design/Group1-Stage2.docx`（DS v3.0）。

## 这是什么 / 不是什么

**是**：一份能编译、能启动、18 条端点全部返回占位 JSON 的 Spring Boot 工程。它给三人并行提供**能编译的公共底座**：包结构、方法签名、统一 envelope、错误码、契约测试都齐了。

**不是**：不是系统，不是能用的业务实现。Service 方法体目前只取 `StubFixtures` 里的占位数据；不接数据库、不接沙箱、不发邮件、不跑 job。

## 目录

```
resort-app/
  api-contract.md              接口契约（改动要升版本号）
  REVIEW.md                    v2 审核意见与改动清单
  pom.xml                      Java 17 + Spring Boot 3.2.5，web + test + JaCoCo
  .env.example                 环境变量模板（真实 .env 不进 git）
  sql/schema.sql               9 张表 DDL（空壳不执行）
  sql/seed.sql                 冻结的 seed（空壳不执行）
  src/main/java/com/resort/
    ResortApplication.java     全项目唯一 main，其他人永不改
    shared/                    9 实体 + 4 枚举 + envelope + ErrorCode + PriceCalculator + Q6 Payment + AmountDue + PaymentCheck
    member/                    MemberService / MemberController
    booking/                   BookingService / BookingController / ReminderService
    admin/                     RoomService / AdminController
    adapter/                   PaymentGateway / MailSender / PmsInterface + 三个 Stub
    web/                       StubFixtures（占位 JSON）/ StubGate / ApiExceptionHandler / SessionGuard（登录检查）
  src/main/resources/
    application.yml / application-dev.yml / application-cloud.yml
    static/index.html          端点清单占位页
  src/test/java/com/resort/ContractTest.java                  18 条端点、状态码、登录拦截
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

启动后三条可见证据（不用理解 Spring 原理，眼睛能看到就够）：

1. 控制台出现 `Mapped "{[/api/members/register]}"` → 容器扫到了你写的类；
2. 浏览器直接打开 `http://localhost:8080/api/rooms/search?checkIn=2026-12-01&checkOut=2026-12-03&roomCount=1` → 看到 §5 的 C-07 JSON；
3. 加 `?fail=AMOUNT_MISMATCH` 或 `?empty=true` → 看到 S3 / S2 两种形态。

POST / PATCH 端点地址栏敲不出来，用 Postman 或页面按钮；请求字段见契约 §4.1。会员接口要先调 C-02 登录，管理端接口要先调 C-19 登录（默认 `admin` / `Admin@123`，演示前用环境变量 `STAFF_PASSWORD` 改掉）。

## 三人怎么领

| 域 | 只改这些文件 | 外部集成（Stage 4 才做） |
|---|---|---|
| Member | `shared/**`（维护者，`Booking` / `BookingNight` / `BookingStatus` 除外）、`member/**`、`adapter/StubPaymentGateway.java`、`adapter/AlipayPaymentGateway.java` | 支付宝开放平台沙箱 |
| Customer | `booking/**`、`shared/Booking` · `shared/BookingNight` · `shared/BookingStatus`、`web/**`（集成 owner）、`ResortApplication.java`、`deploy/*` | 腾讯云 ECS + MySQL + HTTPS |
| Management | `admin/**`、`adapter/StubMailSender.java`、`adapter/DirectMailSender.java`、`adapter/StubPmsInterface.java` | 阿里云 DirectMail、PMS 接口 |

**三条跨域调用**（合并时必验，见契约 §6.1）：搜房页 → `RoomService.searchRooms()`；管理端订单页 → `BookingService.listBookings()`；会员费 → `PaymentGateway`。

## 协作方式

1. `git pull origin main`，只改自己包里的文件；
2. 每人一条 `feat/<domain>` 分支，**至少每两天**合一次 `main`，功能没写完也先提交（用 stub 保证编译通过）；
3. `mvn test` 全绿再提 PR，另一人 review 后合进 `main`；
4. 做完一个功能，在群里发「URL + 实际返回的 JSON」或测试截图，截图存 `docs/evidence/`；
5. 发现接口不一致：改 `api-contract.md`、版本号 +1、群里说一声。

## P1 要填什么

按 `DEV_PLAN.md` v3.0 §5 把 Service 换成强类型方法签名，再按 §6 的六条规则实现，边写边补 §7 的测试：

- `RoomService.searchRooms()`：`available` 是**间数**，空结果返回 S2；
- `PriceCalculator`：全系统唯一计价入口，逐晚相加，`HALF_UP` 取整；
- `booking_night(room_id, stay_date)` 唯一键 + 一个事务插全部房晚，冲突整单回滚；
- `confirmPayment()` 用 `PaymentCheck.verify(...)` 校验（内部调 Q6，只允许 `Alipay`），通过后才写 `payment.is_processed`；`AmountDue.useLookup` 改成查 `booking.total`；
- 两个 scheduled job（入住前 1 天提醒、15 分钟未付自动取消）；
- 会员 / 管理员登录已用 session 接好（`web/SessionGuard`），P1 只需把会员登录换成真实的 BCrypt 比对。

Stage 3 前只做 `dev`（H2 + Stub）；支付宝沙箱、DirectMail、ECS 留到 Stage 4。
