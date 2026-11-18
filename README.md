# resort-app · 契约空壳（Stub Baseline）

配套契约：**`api-contract.md` v1.0.0（唯一真相）**。
上游：`DEV_PLAN.md` v2.0、`Design/Group1-Stage2.docx`（DS v3.0）。

## 这是什么 / 不是什么

**是**：一份能编译、能启动、18 条端点全部返回占位 JSON 的 Spring Boot 工程。它给三人并行提供**能编译的公共底座**：包结构、方法签名、统一 envelope、错误码、契约测试都齐了。

**不是**：不是系统，不是能用的业务实现。Service 方法体目前只取 `StubFixtures` 里的占位数据；不接数据库、不接沙箱、不发邮件、不跑 job。

## 目录

```
resort-app/
  api-contract.md              冻结的契约（唯一真相，改动要升版本号）
  pom.xml                      Java 17 + Spring Boot 3.2.5，只引 web + test
  .env.example                 环境变量模板（真实 .env 不进 git）
  sql/schema.sql               9 张表 DDL（空壳不执行）
  sql/seed.sql                 冻结的 seed（空壳不执行）
  tools/verify_contract.py     契约 ↔ 代码 ↔ SQL 一致性校验，不需要 Maven
  tools/check_javac.py         临时注解桩 + javac 静态编译检查，不需要 Maven
  src/main/java/com/resort/
    ResortApplication.java     全项目唯一 main，其他人永不改
    shared/                    9 实体 + 5 枚举 + envelope + ErrorCode + PriceCalculator
    member/                    MemberService / MemberController
    booking/                   BookingService / BookingController / ReminderService
    admin/                     RoomService / AdminController
    adapter/                   PaymentGateway / MailSender / PmsInterface + 三个 Stub
    web/                       StubFixtures（占位 JSON）/ StubGate / ApiExceptionHandler
  src/main/resources/
    application.yml / application-dev.yml / application-cloud.yml
    static/index.html          端点清单占位页
  src/test/java/com/resort/ContractTest.java
```

## 怎么跑（需要 Java 17 + Maven）

```bash
mvn spring-boot:run                                    # 启动 dev（yml 已默认 dev），http://localhost:8080
mvn test                                               # 契约测试 + 单元测试，PR 合并前必跑
"D:/Anaconda/python.exe" tools/verify_contract.py      # 静态一致性校验，本机可直接跑
"D:/Anaconda/python.exe" tools/check_javac.py          # 静态编译检查，本机可直接跑
```

**PowerShell 用户注意**：`-Dxxx.yyy=zzz` 会被 PowerShell 按点号拆开，Maven 收到 `.yyy=zzz` 后报
`Unknown lifecycle phase ".run.profiles=dev"`。三种解法：① 直接 `mvn spring-boot:run`（yml 已是 dev）；
② 加引号 `mvn spring-boot:run "-Dspring-boot.run.profiles=dev"`；③ 用 `mvn --% spring-boot:run -Dspring-boot.run.profiles=dev`。
切云端时同理：`java -jar target/resort-app-1.0.0.jar "--spring.profiles.active=cloud"`。

**JDK 版本**：pom 写的是 `java.version=17`，用 JDK 17 / 21 / 23 都可以——高版本 JDK 会以 `--release 17`
编译，产出仍是 Java 17 字节码。若出现 `Unsupported class file major version 67` 之类的报错，再考虑装 JDK 21 LTS。

启动后三条可见证据（不用理解 Spring 原理，眼睛能看到就够）：

1. 控制台出现 `Mapped "{[/api/members/register]}"` → 容器扫到了你写的类；
2. 浏览器直接打开 `http://localhost:8080/api/members/1/quote` → 看到 §5 的 C-06 JSON；
3. 加 `?fail=AMOUNT_MISMATCH` 或 `?empty=true` → 看到 S3 / S2 两种形态。

POST / PATCH 端点地址栏敲不出来，用 Postman 或页面按钮；请求体可以为空（`@RequestBody(required=false)`）。

## 三人怎么领

| 域 | 只改这些文件 | 外部集成（P1/P2 才做） |
|---|---|---|
| Member | `shared/**`（单一 owner）、`member/**`、`adapter/StubMailSender.java` | 阿里云 DirectMail |
| Customer | `booking/**`、`adapter/StubPaymentGateway.java`、`web/**`（集成 owner） | 支付宝开放平台沙箱 |
| Management | `admin/**`、`adapter/StubPmsInterface.java`、ECS 部署脚本 | 腾讯云 ECS + MySQL |

**三条跨域调用**（合并时必验，见契约 §6.1）：搜房页 → `RoomService.searchRooms()`；管理端订单页 → `BookingService.listBookings()`；会员费 → `PaymentGateway`。

## 每天的协作纪律

1. `git pull origin main`，只改自己包里的文件；
2. 功能没写完也提交，用 stub 保证 `mvn test` 绿，**禁止攒到「写完」**；
3. `mvn test` + `tools/verify_contract.py` 通过再提 PR，另一人 review 后合进 `main`；
4. 在群里发「URL + 实际返回的 JSON」，不发进度百分比 —— 这就是没有前端时的可见性证据；
5. 集成 owner 每天在合并后的 `main` 上跑一次能跑的那半截链路；每周完整走一遍 DEV_PLAN §5 验收线；
6. 撞出来的不一致回写 `api-contract.md`、版本号 +1、群里广播、截图存 `docs/evidence/`。

**冲突无法避免**，目标只是让它当天、在两行代码里被发现。

## P1 要填什么

每个 Service 方法体里都有 `// TODO(P1)` 注释，按契约 §1.5 的口径实现：

- `RoomService.searchRooms()`：`available` 必须是**间数**（口径见契约 §1.5 第 1 条），空结果返回 S2；
- `PriceCalculator`：`HALF_UP` 取整，全系统唯一计价入口，任何域不得自己乘 0.9；
- `BookingService.confirmPayment()`：`payment.processed` 的**唯一写入点**，回调只触发主动查询；
- `booking_night(room_id, stay_date)` 唯一键 + 一个事务插全部房晚，冲突整单回滚；
- `confirmPayment()` 内部调 Q6 的 `Payment.processPayment()` 骨架，`ALIPAY` / `WECHAT` 之外抛 `IllegalArgumentException`；
- 两个 scheduled job（入住前 1 天提醒、15 分钟未付自动取消）；
- 三个 adapter 换成真实实现并按 dev / cloud profile 注入。
