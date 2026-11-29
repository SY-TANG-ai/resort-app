# 成员 1（Member 域）实际开发与测试过程记录

> 用途：这是组长第 3 条要求的「实际开发&测试过程」原始记录，供撰写 Test Plan & Test Report 时直接摘用。
> 记录的是**实际发生过什么**，不按原计划粉饰；与原框架不一致的地方单列在第三节。
> 时间范围：2026-11-28 ~ 2026-11-29。执行人：成员 1（何淼）。

---

## 一、过程时间线

| 时间 | 事件 | 结果 |
|---|---|---|
| 11-28 上午 | 拿到 `resort-app-v2.zip`（成员 2 的契约空壳），核对设计与契约 | 发现 v2 只存在于本地，GitHub 上仍是 v1 |
| 11-28 中午 | 搭建本机环境（原机无 Java/Maven/Git） | JDK 21.0.13.1 + Maven 3.9.16 + Git 2.56.1 |
| 11-28 下午 | 实现 Member 五条业务：注册/登录/重置/购卡/续费 | `mvn test` 44 绿，接口冒烟 14 项通过 |
| 11-28 晚 | 换一台**无任何环境**的电脑（副机）独立复验 | 44 绿；15 个响应 JSON 两轮 SHA-256 完全一致 |
| 11-29 13:41 | **成员 2 把 `main` 推到 `953af5d`**（Customer 域 +4003/−176） | 我们的分支基线 `bed43bc` 落后一格 |
| 11-29 14:30 | 合并到最新 `main` | 遇到 2 个真冲突，110 绿 |
| 11-29 15:40 | 收到组长三份 instruction 与分工指南，逐条比对 | 发现 10 项结构性缺口 |
| 11-29 下午 | 按指南改造：DTO、Repository 归位、支付链、测试分层、前端模块 | **134 绿**，见第四节 |
| 11-29 傍晚 | 组内追加需求：会员改为 30/365 双档位（开通与续费都支持） | 契约升 v2.3.0，**139 绿** |
| 11-29 晚 | 提前落地 Alipay adapter（不接真实沙箱） | 新增 13 条本地 mock 测试，**155 绿** |

---

## 二、缺陷记录（实际发现并修复的）

> TR 的「发现并修好的缺陷」比「全部通过」更有说服力，这一节可直接搬用。

| 编号 | 严重度 | 缺陷 | 怎么发现的 | 修法 | 回归 |
|---|---|---|---|---|---|
| **DEF-01** | 高 | `MemberService.login` 加了 `@Transactional`，失败计数写库后抛出的 `ApiException` 把这次计数一起回滚 → **第 5 次永远不提示重置密码** | 单元测试全绿（测试与业务在同一事务里读不到回滚），**启动服务手动连错 5 次**才暴露 | 去掉登录方法的事务；新增 `TC-MEM-05b`（`propagation = NOT_SUPPORTED`）在事务外验证计数真的提交 | PASS |
| **DEF-02** | 阻塞 | 合并后 `shared/MemberRepository` 与 `member/MemberRepository` 抢同一个 bean 名 `memberRepository` → Spring 容器起不来，**14 个用例 0.03 秒集体报错**（表象像用例全挂，实为上下文未启动） | 合并到最新 `main` 后首次跑测试 | member 包内仓储改名 `MemberAccountRepository`；按指南改造时进一步并入 `shared/MemberRepository`，该类已删除 | PASS |
| **DEF-03** | 高 | `sql/seed.sql` 的密码哈希是占位符 `$2a$10$PLACEHOLDER_...` → 一接真实 BCrypt，所有登录用例全红 | 首次用真实 BCrypt 比对 | 换成 `BCrypt('Member@123')` 的真实结果（演示账号 `rose@example.com` / `Member@123`） | PASS |
| **DEF-04** | 中 | 合同测试把 `password-reset` 打在 `rose` 身上 → 改掉她的密码，同 JVM 内后续登录用例**随执行顺序随机变红** | 合并审查逐行核对请求体 | 改打刚注册的临时账号 `newbie@example.com` | PASS |
| **DEF-05** | 低 | 跑 `mvn test` 会重写 `test-report/evidence/member-2/TC-DS-PERF-OPS-*.csv`，`git status` 出现假改动 | 提交时发现多出一个被修改文件 | 还原并不纳入提交；**隐患未根治**，建议成员 2 让测试写 `target/` | 已规避 |
| **DEF-06** | 中 | 用 PowerShell `Set-Content -Encoding UTF8` 改写 `.java` 会写入 BOM，javac 报「非法字符 '\ufeff'」 | 改造后首次编译失败 | 改用无 BOM 写入 | PASS |
| **DEF-07** | 低 | `MemberTest` 里断言第 6 次失败返回 5（应为 6） | 测试红 | 修正期望值 | PASS |
| **DEF-08** | 中 | `MemberController` 用真实时钟 `LocalDate.now()` 判断响应里的 `active`，而 `MemberService` 用注入的 `Clock` → 一旦注入固定时钟，**响应说「有效」而 Service 按「过期」处理**，两边打架 | 按指南做静态扫描（找 `LocalDate.now()` 直接调用）时发现 | Controller 也注入同一个 `Clock`；`@WebMvcTest` 里用 `@TestConfiguration` 提供固定时钟 | PASS |
| **DEF-09** | 中 | `buyMembership` 用「今天 + 天数」计算到期日，导致**已生效会员再次点「购买」会丢掉剩余天数**（例如年卡剩 300 天，再买月卡变 30 天） | 加入双档位时审计算术，意识到与 FR-14「提前续费不丢剩余天数」冲突 | 开通与续费统一走 `Member.renewFrom(today, days)`，即 `max(今天, 原到期日) + 天数`；补 `TC-MB-FR14-05` 锁死 | PASS |

环境类问题（非代码缺陷，但影响可复现性）：

| 编号 | 问题 | 处理 |
|---|---|---|
| ENV-01 | `winget` 的 App Execution Alias 损坏，退出码 `0x8A150001` | 改用镜像直接下载 |
| ENV-02 | GitHub Release / Adoptium 直连下载被截断（20.9MB / 39.8MB），`curl` 却返回 0 | 改为按服务器 `Content-Length` 续传 + SHA-256 校验 |
| ENV-03 | PowerShell 执行策略禁止运行 `.ps1` | `-ExecutionPolicy Bypass` 调用 |
| ENV-04 | `mvn -Dxxx.yyy=zzz` 被 PowerShell 按点号拆开 | 所有 `-D` 参数加引号 |

---

## 三、与原框架 / 指南不一致的地方（Deviation）

> 每条都给出原因，便于在 TR 的 Constraints / 设计差异一节说明。

| 编号 | 项 | 指南要求 | 实际做法 | 原因 |
|---|---|---|---|---|
| DEV-01 | `PaymentGateway` 类型 | `pay/query/refund/verifyNotification` 四方法 + 强类型 record，禁止裸 `Object` | 保持现有 `pay(Map)` / `query(int)` / `verifyNotification(Map)`，返回 `Object` | 接口已被成员 2 的 `BookingService`、`BookingExpiryService` 共 4 处调用；改签名会破坏他名下文件。**建议在真实 Alipay adapter 落地时一并改造** |
| DEV-02 | `AlipayPaymentGateway` | 阶段 C 实现 RSA2 + sandbox + timeout | **代码已实现**：RSA2 签名/验签、precreate、trade.query、trade.refund、可配超时、缺配置快速失败；13 条本地 mock 测试全绿。**真实沙箱联调未做** | 沙箱账号/密钥尚未申请；按组内决定留到 Stage 4，届时只需填 `.env` 并切 `cloud` profile，代码无需再改 |
| DEV-03 | `buyMembership` 起算日 | 「成功后从确认日激活」 | 到期日 = 今天 + 365 天（不保留旧剩余天数） | 按 FR-10 字面；「保留剩余天数」只用于 `renew`（FR-14/15）。若组内认为购买也应保底，改一行 |
| DEV-04 | 支付链顺序 | 指南 §3.4 写作 insertPending → PaymentCheck | 实际 PaymentCheck → insertPending | 与成员 2 的 `BookingService.confirmPayment` 保持一致，且金额/方式错时不留孤儿 pending 行 |
| DEV-05 | session 刷新 | `SessionGuard.refreshMembership` | 状态键 `memberStatus` / `memberExpiry` 写在 `MemberController` 内 | `SessionGuard` 归成员 2，集成时这两个常量应挪进去 |
| DEV-06 | `member.js` 接线 | 页面可用 | 文件已实现（注册/登录/重置/购卡/续费/会员中心渲染），但**未引入** `index.html` | `index.html`、`app.js` 归成员 2 |
| DEV-07 | 会员期长度 | 无（RS/DS 均未规定） | 改为**双档位**：`MONTH`=30 天、`YEAR`=365 天，开通与续费都支持（契约 v2.3.0） | 原实现是「开通固定 365、续费固定 30」，组内认为不对称且不合理；2026-11-29 组长授权「先改后通知」 |
| DEV-08 | 主键生成 | 「增加唯一 id」 | `MAX(id)+1` | schema 明确不用 `AUTO_INCREMENT`；并发写入有撞主键风险，建议改自增 |
| DEV-09 | `TC-ADD-01` 归属 | 指南把重复回调幂等分给成员 1 | 未执行 | 回调入口 `C-21` 在成员 2 的 `BookingController`，测试写在谁的类里需澄清 |
| DEV-10 | 会员费金额 | 无（RS/DS 均未规定） | **按档位定价：月卡 10 元、年卡 100 元**（暂定），`AmountDue` 用两条虚拟 bookingID（0=年卡、-1=月卡） | 原值 99 元来自空壳 `AmountDue.MEMBERSHIP_FEE`，是 Vito 为满足 Q6「按 bookingID 查应付额」随手定的技术占位值，被契约样例固化。组内 2026-11-29 决定改为分档，**数字为暂定，需组长确认** |
| DEV-11 | 金额单位 | 契约 §1.3 写「网关请求参数按官方要求用分」 | 实际按**元**实现（`total_amount` 两位小数） | 支付宝开放平台的 `total_amount` 单位就是元，不是分；契约这句写错了，需成员 2 修正，否则后人照着实现会错 100 倍 |
| DEV-12 | `pay()` 的语义 | 契约 §6.2 是 `pay → query → markProcessed` 的同步流程 | 已实现为「precreate 建单 → 返回二维码」，`processed` 恒为 false；`query` 才是最终依据 | 预创建不等于已付款。**异步付款成功后由谁 `markProcessed` 尚未定义**（契约说回调只查不写），需与成员 2 定流程后再接线 |

---

## 四、测试执行结果（2026-11-29）

全仓 `mvn test`：

```
Tests run: 155, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

成员 1 名下新增 **59 个用例**，按层次分布（完全对齐测试指南 §3 分工表）：

| 层次 | 测试类 | 数量 | 技术手段 |
|---|---|---|---|
| Unit | `MemberTest` | 8 | 纯对象，不启动 Spring |
| Unit | `MemberServiceTest` | 18 | Mockito 替代 Repository/Gateway/MailSender，注入**固定 Clock** |
| Component | `MemberControllerTest` | 9 | `@WebMvcTest` + `MockMvc` + 同一 `MockHttpSession` |
| Component | `MemberRepositoryTest` | 8 | `@JdbcTest` + `@Sql` + H2(MySQL mode) |
| Component | `AlipayPaymentGatewayTest` | 13 | JDK `HttpServer` 本地 mock 网关，不访问真实沙箱 |
| Component | `PaymentGatewayProfileTest` | 3 | `ApplicationContextRunner` 验证 dev/test/cloud 三个 profile 的 bean 选择 |

另有归属成员 1 的既有用例 **23 个**（`PriceCalculatorTest` 7、`PaymentTest` 10、`PaymentCheckTest` 6），
以及合同测试中的 NFR-03 断言 1 条。

逐条结果见同目录 `M1-member-results.csv`（按指南 12 列格式填写）。
其中 **BLOCKED 3 条**：Alipay adapter（DEV-02）、支付计时（依赖真实网关）、重复回调（DEV-09）。

覆盖率（JaCoCo，本域为主）：

| 类 | 行覆盖 |
|---|---|
| `MemberRepository`（原 `MemberAccountRepository`） | 100% |
| `MemberService` | 90%+ |
| `MemberController` | 90%+ |

> 报告里请按域报，不要报全局数字（全局包含尚未实现的 admin/reminder 域）。

### 4.1 提交后的全局复验（2026-11-29 16:00）

| 检查 | 方法 | 结果 |
|---|---|---|
| 干净重建 | `mvn clean test` | 155 绿 |
| 用例间隐性依赖 | `mvn test -Dsurefire.runOrder=random` | 155 绿，说明没有依赖执行顺序的用例 |
| 接口端到端 | 起服务打真实 HTTP，13 项 | 全部符合契约（见下表） |
| 跨域数据一致性 | 我们写的会员费 payment 行，用成员 2 的 `GET /api/payments/{id}/query` 读 | payment 2/3 均返回 `processed=true, amount=99` |
| 后门残留 | 全仓搜 `StubFixtures` / `StubGate` | member 包**零引用**（只剩注释）；其余引用都在 booking/admin/room 等他人文件 |
| 编译/静态问题 | 搜 `System.out`、`printStackTrace`、`TODO` | member 包内均为 0 |

端到端实测（节选）：

```
01 登录 rose            {"memberId":1,"isMember":true,"resetOffered":false}
02 购买会员             {"memberId":1,"expiryDate":"2027-11-29","active":true,"amount":99}
03 续费                 {"memberId":1,"expiryDate":"2027-12-29","active":true,"amount":99}
04 新会话再看           {"isMember":true}                    ← 证明已落库
05 未登录购买           NOT_LOGGED_IN
06 买别人的账号         NOT_LOGGED_IN
07 注册                 {"memberId":3,"email":"e2e-test@example.com"}
08 重复注册（大写）     DUPLICATE_EMAIL
09 短密码               HTTP 400 + VALIDATION_ERROR「密码至少 8 位」
10 Wechat               INVALID_PAYMENT_METHOD（不是 400，说明白名单判断放在 Q6 而不是 DTO）
11 金额 100             AMOUNT_MISMATCH「应付金额 99.0 元」
12 重置密码             {"email":"...","sent":true}
13 未注册邮箱重置       MEMBER_NOT_FOUND
14 连错 5 次            第 5 次消息含「已连续失败 5 次，可发送重置邮件」
15 随后正确登录         {"isMember":false,"resetOffered":true}
```

> 第 10 项是本次改造的一个设计取舍：`MemberDtos` 里**没有**用 `@Pattern("Alipay")`，
> 因为那会把 Wechat 变成 400 `VALIDATION_ERROR`，而契约 §4 规定 C-04/C-05 的失败码是
> `INVALID_PAYMENT_METHOD`。判断放在 `PaymentCheck` 里，与成员 2 的 C-14 处理一致。

### 4.2 双档位价格实测（2026-11-29 16:45）

`AmountDue` 用两条虚拟 bookingID 区分档位（0 = 年卡 100 元、-1 = 月卡 10 元），
Q6 的 `Payment.processPayment()` 因此能对两档分别精确校验。起服务实测：

```
01 买月卡 amount=10      {"expiryDate":"2027-12-18","amount":10}     ← 原到期 2027-11-18 + 30，剩余天数保留
02 续年卡 amount=100     {"expiryDate":"2028-12-17","amount":100}    ← 2027-12-18 + 365
03 月卡付 100            AMOUNT_MISMATCH「应付金额 10.0 元」
04 年卡付 10             AMOUNT_MISMATCH「应付金额 100.0 元」
05 plan=WEEK             HTTP 400 VALIDATION_ERROR
06 GET /api/payments/2   {"processed":true,"amount":10}              ← 月卡付款行
07 GET /api/payments/3   {"processed":true,"amount":100}             ← 年卡付款行
```

第 03/04 项是这轮改造的关键验证：**同一个 Q6 `Payment` 类，靠 bookingID 就能分辨两档价格**，
不需要改动作业要求的原样 `Payment` 代码。

---

## 五、环境与可复现说明

| 项 | 值 |
|---|---|
| JDK | Temurin 21.0.13.1 |
| Maven | 3.9.16 |
| 数据库 | H2（MySQL 兼容模式），`jdbc:h2:mem:resort-test` |
| 时区 | Asia/Shanghai（固定 Clock 注入，断言不依赖真实时间） |
| 浏览器 | 未做页面级验证（`member.js` 未接线，见 DEV-06） |

复现命令：

```bash
mvn test
mvn spring-boot:run      # http://localhost:8080，演示账号 rose@example.com / Member@123
```

---

## 六、仍需组内确认

1. **会员期限与会员费金额**：RS/DS 均未规定，现为 365 天 / +30 天 / 99 元（DES-07）。
2. **`PaymentGateway` 强类型化时机**：建议与 Alipay adapter 一起改（DEV-01）。
3. **`TC-ADD-01` 写在谁的测试类里**（DEV-09）。
4. **`TC-MB-ADD01-01` 之外的 3 条 BLOCKED 是否在 TR 中统一说明**。
