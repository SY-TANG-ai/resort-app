# resort-app 审核意见（v1 → v2）

审核对象：`SY-TANG-ai/resort-app` 的 `208aece initial structure build`。审核日期：2026-11-27。

## 总体评价

骨架的方向是对的：包结构和 DS Fig 5 一致，统一 envelope、错误码、seed、三条跨域调用都想清楚了，`booking_night` 唯一键防超售的设计也写进了 SQL。

问题主要有两类：

- **有几处会直接影响作业得分或功能实现的漏洞**，见下面 A 类，v2 已全部修改。
- **流程和范围超出了学生项目在 Stage 3 前能完成的量**，见下面 B 类，v2 做了简化。

## A. 必须修的问题（v2 已改）

| # | 问题 | 后果 | v2 的改法 |
|---|---|---|---|
| A1 | **`mvn test` 跑不通**：`ContractTest` 测 PATCH 端点时报 `Invalid HTTP method: PATCH`（JDK 自带的 HTTP 客户端不支持 PATCH）。契约 §11 也写了「未在本机执行 mvn test」 | 三人 clone 下来第一步就是红的 | `pom.xml` 加 `httpclient5`（test 作用域）。现在 14 个测试全部通过 |
| A2 | **`Payment` 不是作业 Q6 的原样骨架**：字段类型、构造方法、`processPayment(int, String)` 的签名都改过 | Q6 明确要求 "keep the other part of source code unchanged"，直接扣分 | 改回作业原文，只填方法体。由于原方法没有参数，新增 `AmountDue` 按 `bookingID` 查应付金额（会员费约定 `bookingID = 0`） |
| A3 | **支付方式白名单是 `ALIPAY` / `WECHAT`** | 和 DS §4.2「只支持 Alipay」不一致，写法也和 Q6 的 `"Alipay"` 不同 | **只允许 `"Alipay"`**，`Wechat` 也拒绝；删除 `PaymentMethod` 枚举 |
| A4 | **`booking` 表没有下单时间** | 「15 分钟未付自动取消」无法判断是否超时 | 加 `created_at`（schema、seed、`Booking` 实体） |
| A5 | **「房间被订走」存了两份**：`room_availability.status = OCCUPIED` 和 `booking_night` 都记了 | 下单或取消时只改了其中一处，两边就对不上 | `status` 只保留 `AVAILABLE` / `BLOCKED`，占用只看 `booking_night` |
| A6 | **没有管理员账号**，管理端接口谁都能调 | FR-16～FR-20 的权限无法测试 | 新增 C-19 `POST /api/staff/login`（账号在 `application.yml`）和错误码 `NOT_STAFF` |
| A7 | **查订单只凭订单号** | 猜到订单号就能看到别人的姓名和证件号 | C-10 加 `identityNumber` 参数，两项都对上才返回 |
| A8 | 15 分钟 job 可能取消已付款的订单（第 14 分 59 秒付款、回调晚到） | 钱收了，订单却被取消 | 契约 §6.3 写明：取消前先主动查询一次支付 |
| A9 | 金额写成「单价 × 晚数」 | 每晚价格可以不同（FR-16 按天改价），算出来会错 | 契约 §1.5 写明逐晚相加 |
| A10 | README 和脚本里的 Python 路径是一个不存在的 `/workspace/path_literals/...` | 别人照着运行会失败 | 删除两个脚本，以 `mvn test` 为准 |

另外修改后验证过：`schema.sql` 和 `seed.sql` 在 H2（MySQL 模式）上能执行成功；手动插入重复房晚，会被唯一键拒绝。

## B. 简化的地方（v2 已改）

| v1 | 问题 | v2 |
|---|---|---|
| Stage 3 前就要做 ECS + MySQL、支付宝沙箱、DirectMail 真实对接 | 时间不够；Stage 3 只要求「能测」 | Stage 3 只做本机 `dev`（H2 + Stub），云端和真实服务挪到 Stage 4 |
| 契约冻结、major/minor/patch 版本规则、每天三分支合并、两个 Python 一致性门禁 | 学生项目很难坚持，反而容易被流程拖住 | 改契约群里说一声 + 版本号 +1；至少每两天合一次 `main`；`mvn test` 就是门禁 |
| Service 全是 `Object xxx(Map<String, Object>)` | 写业务、写单元测试、写 Q1 类图都不方便 | `DEV_PLAN.md` §5 给出强类型签名（按 DS §4.2），P1 开始时替换 |
| 没有测试计划 | Stage 3 要交测试计划和测试报告 | `DEV_PLAN.md` §7 按模块列出用例和对应需求；加了 JaCoCo；Q6 的 10 个用例已写好 |

## C. 没改、但需要小组决定的事

1. 支付方式已定为**只支持 Alipay**。作业 Q6 原文把 Wechat 也算合法，Stage 4 回答 Q6 时要说明这一取舍。
2. DEV_PLAN §10 里的另外三个 DS 不一致问题：confirmed 状态、Fig 1 只有 6 个类、Fig 7 的 room deletion。
3. Stage 3 的提交日期。

## 改动文件一览

- 修改：`pom.xml`、`README.md`、`DEV_PLAN.md`（v3.0，重写）、`api-contract.md`（v2.0.0）、`sql/schema.sql`、`sql/seed.sql`、`shared/Payment.java`、`shared/Booking.java`、`shared/ErrorCode.java`、`shared/RoomAvailabilityStatus.java`、`admin/AdminController.java`、`booking/BookingController.java`、`web/StubFixtures.java`、`application.yml`、`static/index.html`、`ContractTest.java`
- 新增：`shared/AmountDue.java`、`src/test/java/com/resort/shared/PaymentTest.java`、`REVIEW.md`
- 删除：`tools/verify_contract.py`、`tools/check_javac.py`、`shared/PaymentMethod.java`

---

# 第二轮审核（2026-11-27）

这一轮把系统真正启动起来，发了一些异常请求，下面的问题都有运行结果为证。

## 已修改

| # | 问题（实测） | 改法 |
|---|---|---|
| R1 | 地址不存在、JSON 格式错、ID 不是数字、请求方式错误，全部返回 `INTERNAL_ERROR` + HTTP 200，而且把 Java 报错原文给用户看 | `ApiExceptionHandler` 按契约返回 400 / 404 / 405 / 500，message 改成给用户看的中文，原文只写日志 |
| R2 | 契约一边说付款失败返回 `AMOUNT_MISMATCH` / `INVALID_PAYMENT_METHOD`，一边又把 Q6 异常归为 `VALIDATION_ERROR` | 新增 `PaymentCheck`：调 Q6，再按提交的 method 区分两种错误码；订单不存在时返回 `BOOKING_NOT_FOUND` |
| R3 | 契约只写了响应，没写请求字段；搜房接口对「退房早于入住、房间数 -5」也返回成功 | 契约新增 §4.1 请求字段表；搜房三个参数必填并校验 |
| R4 | 会员登录返回的 `sessionId` 没有任何接口检查，谁都能替 1 号会员买会员；管理员又是另一套机制 | 统一用服务端 session（`web/SessionGuard`）；新增 `NOT_LOGGED_IN`；C-02 改为返回 `memberId` 和 `resetOffered` |
| R5 | 取消订单只凭订单号 | C-11 也要证件号 |
| R6 | seed 里预先放了一条 `PENDING` 提醒记录，按去重规则 1 号订单永远收不到提醒；`FAILED` 也会挡住重试 | 发信时才插入记录；只有 `SENT` 才跳过，`FAILED` 最多共试 3 次；删除 `PENDING`，清空 seed 的 reminder |
| R7 | （第一轮我自己加的）`AmountDue` 在内存里又存了一份订单总价，重启就丢 | 改成按 bookingID 查 `booking.total`，自己不保存 |
| R8 | 会员报价接口 C-06 在会员过期时返回错误，与 FR-14（过期只是按原价算）不符，而且没有房型和日期参数 | 删除 C-06 和 `MEMBERSHIP_EXPIRED`；会员价由搜房结果给出 |
| R9 | 没有开启定时任务，也没有设时区 | `@EnableScheduling`；时区固定 Asia/Shanghai |
| R10 | `PriceCalculator` 还是「单价 × 晚数」，与契约的逐晚相加不一致 | 改成按每晚价格列表计算，会员折扣在总价上打一次 |
| R11 | seed 里 2 号订单没有房晚和房态记录 | 补上 |

契约里还补充了几条规则：房间按 `room_id` 从小到大分配、订单号的生成规则、第 5 次输错密码后的行为、临时密码重置、房态冲突确认之后怎么处理。

`mvn test` 现在共 29 个测试，全部通过：

| 测试类 | 数量 |
|---|---|
| `ContractTest` | 6 |
| `PaymentTest` | 10 |
| `PaymentCheckTest` | 6 |
| `PriceCalculatorTest` | 7 |

## 已知但没改

- `member.email` 和 `guest.email` 两处都有邮箱。会员登录要用邮箱做唯一账号，所以保留两处，契约里写明了各自用途。
- seed 里的密码哈希还是占位字符串，P1 接 BCrypt 时替换。
- 管理员默认密码写在配置里，演示前用环境变量改掉。
