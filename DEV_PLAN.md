# Holiday Resort Booking System — 开发方案 v2.0

> 修订：2026-11-18。设计基线 = `Design/Group1-Stage2.docx`（**Design Specification v3.0**，Fig 1–8 / Table 1–3，最终版）。
> 本版取代 2026-11-10 的 v1.0；凡与 DS v3.0 冲突处，一律以本版为准。
> ⚠️ `Design/Group1-Stage2_DS.md`（v1.0，11-16）与 `Design/Traceability_Matrix.md`（11-16，含 FR-21/22、`PmsPort`、`PricingPolicy`、`RoomDayAvailability`）都是**旧稿，不作为开发依据**。
> 目标不变：做出一个能跑、能演示、能部署的系统。三人沿用 Stage 1 的角色分域 Member / Customer / Management staff。

---

## 0. 已确认前提

| 项 | 结论 |
|---|---|
| 技术栈 | Java 17 + Spring Boot 3 + Maven + JUnit 5；前端静态 HTML/JS 放 `src/main/resources/static/` |
| 包结构 | `com.resort.{shared, member, booking, admin, adapter, web}`（DS Fig 5） |
| 数据库 | dev 用 H2（MySQL 兼容模式）；**cloud 用 MySQL，跑在 ECS 上**（DS Fig 6）。schema / seed 两份共用，SQL 保持可移植 |
| 外部服务（必须真实） | 支付宝开放平台沙箱、阿里云 DirectMail、腾讯云 ECS 上云 |
| 第四个接口集 | **PMS interface set**（NFR-06，DS §5.2 / Fig 8）——真实 PMS 可选，先给本地 stub 实现 |
| 上云归属 | **Management 域同学负责** |
| 双轨 | `dev` = localhost + H2 + stub 支付 / 日志邮件；`cloud` = 真实沙箱 + DirectMail + ECS + MySQL。`--spring.profiles.active` 切换；dev 同时是演示当天的备用链路 |
| Q6 | Java `Payment` 类骨架原样保留，只填 `processPayment()` 方法体；金额不符或方式非法抛 `IllegalArgumentException`（DS §4.2） |
| 课堂口径 | 按实际要求，不按 assignment sheet 最严苛解释；老师允许使用生成式 AI |

---

## 1. 架构

### 1.1 请求链路

```
浏览器（静态页，HTTPS）
   ↓ fetch JSON
web 包 —— 静态资源 + JSON 边界：参数校验 / 会话 / 统一 envelope / 错误码映射
   ↓
各域 Controller —— MemberController | BookingController | AdminController（DS Fig 4）
   ↓
各域 Service —— MemberService | BookingService + ReminderService | RoomService
   ↓
shared kernel —— 8 个实体 + Repository + PriceCalculator + 枚举 + schema + seed
   ↓
adapter —— PaymentGateway impl | MailSender impl | PMS interface | datasource
   ↓
Alipay 沙箱 / Aliyun DirectMail / MySQL / PMS(optional)
```

`web` 依赖三个 slice 包，三个 slice 包只依赖 `shared` 与 `adapter`，**slice 之间不互相依赖**（DS Fig 5）。唯一的跨域调用是客人的搜房页调 admin 域的 `RoomService.searchRooms()`，见 §4。

### 1.2 部署视图（DS Fig 6）

- **cloud**：腾讯云 ECS 上跑 Spring Boot jar + `MySQL resort data`（JDBC），浏览器经 HTTPS 访问；对外连 Alipay 沙箱（签名请求 + payment callback）与 Aliyun DirectMail（HTTPS）；PMS 为 optional 节点。公网 IP 直接访问，**不绑域名**（规避 ICP 备案）。
- **dev**：应用与数据库跑在一台本机。**支付回调到不了本机，所以 dev 的支付结果一律用主动查询**（DS §2.4 / §4.3）；cloud 上回调只当触发器，状态仍以主动查询为准。
- 数据与日志落 `/opt/resort/data/`，systemd 守护，安全组放行 8080。

### 1.3 关键设计判断

1. **实体与 Repository 全在 `shared`，单一 owner**；各域只放自己的规则与 Service，跨域改数据只能走对方 Service（DS §4.1）。这是三人并行不打架的前提。
2. **邮件只有一条通道 `MailSender`**（在 `adapter` 包）：注册确认（member）、入住提醒（booking）、FR-07 房态变更通知（admin）都走它。实现归 Member 域，另外两人只调用接口，不各写一套发信。
3. **支付有两条业务路径**：订房支付（booking 域 `confirmPayment`）与会员费 / 续费（member 域 `buyMembership` / `renew`）共用同一个 `PaymentGateway` 和 Q6 的 `Payment.processPayment()`；`payment` 表里 `booking_id` 与 `member_id` 恰好置一个（DS §3.2 / §3.3 / §4.2）。
4. **防超售靠数据库唯一键**：`booking_night(room_id, stay_date)` 唯一，一个事务插入该次预订的所有房晚，冲突即整单回滚；取消时删除这些行（DS §3.3 / §4.3）。不是前端判断，也不是乐观锁版本号。

---

## 2. 分为哪些部分

| # | 部分 | 内容 | Owner | 别人可否改 |
|---|---|---|---|---|
| 1 | `shared/` | 8 实体 + `booking_night` 等 9 张表 + Repository + `PriceCalculator` + 枚举 + schema + seed + 两套 yml | **Member 域** | 否，提需求 |
| 2 | `member/` | `MemberService` / `MemberController`；注册、登录、5 次失败后密码重置邮件、购买 / 续费会员、会员费支付 | Member 域 | 否 |
| 3 | `booking/` | `BookingService` / `BookingController` / `ReminderService`；下单、支付（Q6）、查单、取消、管理端列表 / 状态 / 退款、15 分钟未付自动取消 job、每日提醒 job | Customer 域 | 否 |
| 4 | `admin/` | `RoomService` / `AdminController`；`Room` + `RoomAvailability`、搜房、改房态与改价、冲突二次确认、FR-07 通知、PMS 记录 | Management 域 | 否 |
| 5 | `adapter/` | `PaymentGateway`（沙箱）、`MailSender`（DirectMail）、PMS interface（stub）、datasource；每类一个 profile 实现 | 三人各领一个实现，同包 | 否 |
| 6 | `web/` | 静态页 + JSON envelope / 会话 / 参数校验 / 错误码映射 + help 页 | 集成 owner 维护；各域写自己那部分 controller 子包 | 按域分 |
| 7 | 基础设施 | `api-contract.md`、Git 分支、JUnit、ECS 部署脚本、`docs/evidence/` | 全员（部署归 Management 域） | 是 |

页面：**注册登录 / 会员中心 / 搜房预订 / 支付 / 订单管理 / 预订管理 + 首页 + help 页**。v1.0 写的「四个静态页」是错的，以 DS Fig 7 的 guest 路径 + management 路径为准。

---

## 3. 数据模型（v3.0，相对 v1.0 变化最大）

**8 个对象**：`Room`、`RoomAvailability`、`Booking`、`Guest`、`Member`、`Payment`、`Refund`、`Reminder`（DS Table 1）。

**9 张表**（DS §3.3，全部整数主键）：

```
room(room_id PK, room_number, room_type, capacity, standard_price)
room_availability(room_id FK, date, status, price)          -- 每房每天一行
guest(guest_id PK, name, identity_number, phone, email)
member(guest_id PK/FK, email UNIQUE, password_hash, failed_logins,
       membership_status, expiry_date)
booking(booking_id PK, booking_number UNIQUE, guest_id FK, room_type,
        check_in, check_out, room_count, source, special_requests, total, status)
booking_night(booking_id FK, room_id FK, stay_date)          -- UNIQUE(room_id, stay_date)
payment(payment_id PK, booking_id FK, member_id FK, amount,
        payment_method, is_processed)                        -- 两个外键恰置其一
refund(refund_id PK, payment_id FK, amount, reason, refund_date)
reminder(reminder_id PK, booking_id FK, send_date, delivery_status)
```

要点：`booking_number` 与 member `email` 唯一；状态用命名枚举，跟随 Fig 3（**RESERVED / CHECKED_IN / CHECKED_OUT / CANCELLED**）；密码用 BCrypt 之类单向哈希且绝不出现在响应里（NFR-03）；金额 ¥、日期 ISO 8601、消息文本 Unicode、日期金额走统一格式目录。

**提醒口径按 DS v3.0**：`sendDailyReminders(today)` 选「次日入住、且还没有 `Reminder` 记录」的有效订单，每单发一封，返回发送数 —— 即**只有 1 天前一次**，去重靠记录本身。v1.0 dev_plan 的「3 天 / 1 天双节点」作废。

---

## 4. 分工（按 DS §4.1 / §4.2 重排，这是 v1.0 变化最大的地方）

| 域 | 拥有的类与方法（DS §4.2 签名） | 页面 | 外部集成 | 兼任 | 自己写的测试 |
|---|---|---|---|---|---|
| **Member** | `MemberService.register / login / buyMembership / renew`；`Member`；会员费走 `PaymentGateway`；注册确认走 `MailSender` | 注册登录页、会员中心 | **阿里云 DirectMail**：`MailSender` 实现（实名、发件域、配额硬上限），三个域共用 | **共享内核维护者** | 重复邮箱、错密码、5 次失败、过期不打折、提前续费保留剩余天数 |
| **Customer** | `BookingService.createBooking / confirmPayment / getBooking / cancelBooking / listBookings / updateStatus / issueRefund`；`ReminderService.sendDailyReminders`；`Payment`(Q6) / `Refund` / `Reminder`；两个 scheduled job | 搜房预订页、支付页、订单管理页 | **支付宝开放平台沙箱**：APPID / RSA2 / 测试账号、`PaymentGateway` 实现、签名请求、主动查询、退款 | **集成 owner**（端到端主流程在此） | 金额不符、非法方式、房晚冲突、15 分钟超时、取消释放房晚、提醒去重 |
| **Management** | `RoomService.searchRooms / updateRoom(..., confirmed)`；`Room` / `RoomAvailability`；冲突二次确认、FR-07 通知、PMS 记录 | 预订管理页 | **腾讯云 ECS 上云**（用户指定）：Java 17、jar、MySQL、systemd、安全组、HTTPS、部署脚本、固定演示地址 | 部署与云端证据 | 房态冲突与二次确认、改价、订单列表、房间不可用时通知 |
| `web` / 共享 | envelope、会话、错误码、help 页；`PriceCalculator.quote / orderTotal`、schema、seed | 首页、help 页 | 两套 profile + 环境变量模板 | 集成 owner 维护 `web` | 基础单测、envelope 与错误码 |

**三处跨域关系必须写进契约**（v1.0 没写，会直接导致两人等对方）：

1. 客人的**搜房页**由 Customer 域写，但 `RoomService.searchRooms()` 属于 **admin 域**（DS §4.1「answers room searches for both guests and staff」）→ Customer 调 Management 的接口。
2. 管理端的**订单列表 / 改状态 / 退款**页面由 Management 域写，但 `listBookings / updateStatus / issueRefund` 属于 **booking 域的 `BookingService`** → Management 调 Customer 的接口。
3. **会员费与续费也要过沙箱支付**（`buyMembership` / `renew` 带 `method` + `amount`）→ `PaymentGateway` 由 Customer 域实现，Member 域调用。

### REST 清单（冻结进 `api-contract.md`，覆盖 DS §5.3 八类契约）

| 类别 | 端点 | 对应 DS §4.2 方法 |
|---|---|---|
| account | `POST /api/members/register`、`POST /api/members/login`、`POST /api/members/password-reset` | `register`、`login` |
| membership | `POST /api/members/{id}/membership`、`POST /api/members/{id}/renew`、`GET /api/members/{id}/quote` | `buyMembership`、`renew`、`quote` |
| room | `GET /api/rooms/search`、`PATCH /api/rooms/{id}/availability`（body 含 `confirmed`） | `searchRooms`、`updateRoom` |
| booking | `POST /api/bookings`、`GET /api/bookings/{no}`、`POST /api/bookings/{no}/cancel` | `createBooking`、`getBooking`、`cancelBooking` |
| administration | `GET /api/admin/bookings`、`PATCH /api/bookings/{no}/status` | `listBookings`、`updateStatus` |
| payment | `POST /api/payments`、`GET /api/payments/{id}/query` | `confirmPayment` + 主动查询 |
| refund | `POST /api/bookings/{no}/refund` | `issueRefund` |
| reminder / PMS | `POST /api/reminders/run`（**仅演示用手动触发**）、`POST /api/pms/records`（stub） | `sendDailyReminders`、PMS interface |

统一响应**恒三字段** `{ "ok": ..., "data": ...|null, "error": {...}|null }`：成功时 `error` 恒为 `null`，失败时 `data` 恒为 `null`，`error` 为 `{ "code", "message" }` 对象（不再用字符串）。错误码字面量、三份样例与全部 18 条端点的请求/响应以 **`resort-app/api-contract.md` v1.0.0 §1.2 / §1.6 / §4–§5 为准**；参数校验与会话处理在契约应用之前完成，每个失败码由页面转成「问题 + 后果 + 恢复动作」的文案。

---

## 5. 完成顺序（v1.0 的 W11–W16 已过期，按剩余窗口重排）

| 阶段 | 目标 | 出口（能演示什么） | 主导 |
|---|---|---|---|
| **P0 · 本周（11/18 起，一次组会）** | ① 冻结 `api-contract.md`（9 表字段、REST 清单、envelope、错误码、seed、包归属与三条跨域调用）② 定下 §7 的 4 个待决项 ③ 三人**立刻提交外部申请**（沙箱 APPID/RSA2、DirectMail 实名、ECS + MySQL 开通）④ 建包骨架、schema、seed | localhost 首页、seed 数据、三人 `mvn test` 绿 | 全员 |
| **P1 · 第 1–2 周** | 三条切片在 dev 并行跑通；`adapter` 三个实现先给 stub；两个 scheduled job 与 `booking_night` 并发机制落地 | 注册登录 / 会员购买、搜房下单支付、房态改价各自跑通；15 分钟超时与提醒 job 可手动验证 | 各域 |
| **P2 · Stage 3 前一周** | stub 换真实实现，切 `cloud` 联调；**Management 域部署 ECS + MySQL**，全组用公网地址走完整链路 | Stage 3 的可测系统就是这一版 | Management 域 + 集成 owner |
| **P3 · Stage 3 之后** | 本地 + 云端两套截图、异常演示、测试补齐、UI 承诺项（help / 可访问性 / 响应时间 / 格式目录）、README、Q1–Q8 材料 | 每个功能正常 / 报错成对截图；Stage 4 交付齐 | 全员 |

**验收线（云端跑通即算系统完成）**：注册会员 → 登录 → 购买会员（走沙箱）→ 同一会话内看到 90% 会员价 → 搜到可用房 → 下单占 `booking_night` → 支付（金额不符被拒 / 成功）→ 管理端查到订单、改状态、退款 → 改房态触发 FR-07 通知与二次确认 → 触发入住前 1 天提醒看到记录 → 15 分钟未支付自动取消并释放房晚。

---

## 6. 合作方式

1. **契约先行**：`api-contract.md` 三人确认后才动手。改契约在群里说，不直接改文件。
2. **共享内核单一 owner**：实体、Repository、计价、schema、seed 只有 Member 域维护者能改；另外两人提需求。
3. **包归属**：一人一个包 + 一条 `feat/<domain>` 分支；`adapter` 三人各写一个实现类但同包，类名严格用 DS 命名 `PaymentGateway` / `MailSender` / PMS interface（**不再叫 `EmailService`**）。
4. **Git**：`main` 为默认分支，PR 合并，互不改对方包内文件；每次合并前 `mvn test`，交叉 review 对方测试。
5. **密钥**：全走环境变量（`ALIPAY_APP_ID`、`ALIPAY_PRIVATE_KEY`、`ALIPAY_PUBLIC_KEY`、`DIRECTMAIL_ACCESS_KEY_ID`、`DIRECTMAIL_ACCESS_SECRET`、`DIRECTMAIL_FROM`、`DB_URL`），`.gitignore` 排除，RSA2 私钥绝不进仓库。
6. **同步**：每完成一条切片在群里发「能演示什么 + 截图路径」，不汇报进度百分比。
7. **证据**：`docs/evidence/<域>-<功能>-ok.png` / `-fail.png` 成对存放，本地与云端各一套，别攒到最后补。
8. **演示双保险**：cloud 为主、dev 为备，脚本里两个地址都写；dev 下支付走主动查询。
9. **契约不只列字段名**（关键：契约 + 空壳只能保证「接得上」，不能保证「想的一样」）。`api-contract.md` 每个字段除名称与类型外，必须写：单位 / 日期格式 / 枚举字面量全集 / 可空性 / **字段含义与计算口径**；跨域字段（`available`、`status`、金额）由**写实现的人**署名定义，写页面的人不许猜。
10. **三份样例 JSON 钉死每个接口**：成功有数据 / 成功但空 `{"ok":true,"data":[]}` / 业务失败 `{"ok":false,"error":{...},"data":null}`；统一 HTTP 200，靠 envelope 的 `ok` 判断。空壳也必须实现空与失败两份，否则「无房」「金额不符」这些路径在 P1 根本不会被页面执行到。另附**时序与唯一写入点**：`confirmPayment()` 是 `payment.is_processed` 的唯一写入点，回调只触发主动查询、不写状态。
11. **契约测试 + 高频联调**：拿三份样例去打真接口、比对结构，PR 合并前随 `mvn test` 一起跑。**每天**把三条分支合到同一个 `main`（功能没写完也提交，用 stub 顶住、保证编译通过，**禁止攒到「写完」再交**），**每周**在合并后的同一份代码上一次启动、从头到尾走一遍 §5 验收线。三人各自本地跑通不等于合作没问题——各人跑的是自己的那份代码，语义不一致只有合并后才暴露；冲突无法避免，目标是让它**当天、在小改动里**被发现，而不是收尾时一次炸十几个。发现的不一致回写契约、版本号 +1、群里广播。
    - 「没有前端所以看不见」要拆开看：**我这部分做没做出来**靠自己那条 URL 返回预期 JSON + 自己的 `mvn test` 绿，不用等别人、不需要前端；**合起来对不对**才靠联调。后端各自在群里发「URL + 实际返回结果」，就是没有界面时的可见性证据。
    - 空壳（可编译的方法签名 + 占位返回）的作用是给并行提供**公共底座**，让另外两人 `pull` 下来不报错，不是给页面看。
12. **seed 也是契约**：seed 里的 id 与字段名一并冻结（如会员 id、示例订单号）；`shared` 加字段走「提需求 → owner 改 → 契约版本号 +1 → 广播」，不直接改文件。

> 直观演示见 `resort-app/contract-gaps.html`：6 个「字段名和类型都对、合作照样出错」的真实场景，可切换「空壳 / 合并后」视角查看页面症状与契约该补的那句。

---

## 7. 开工前需小组拍板的 4 件事

> 只列会直接决定表结构 / 接口 / 分工的，不列评分细节。

| # | 不一致（DS v3.0 文档内部） | 建议 |
|---|---|---|
| 1 | §2.2 正文说支付成功「moves to **confirmed state**」，但 Fig 3 状态机只有 RESERVED / CHECKED_IN / CHECKED_OUT / CANCELLED，§3.3 又说枚举跟随 Fig 3 | 按 Fig 3 不加新状态，用 `Payment.is_processed` 区分是否已付；若决定加 `CONFIRMED`，须同步改 Fig 3、§3.3 与状态转换代码 |
| 2 | **Fig 1 类图还是 v1.0 的 6 类**（含 `Reminder.dayOffset`、`Room.availability`），与 §3.1 的 8 对象、§3.3 的 9 表对不上 | 开发一律以正文 §3 为准；Stage 4 的 Q1 类图若要交，需把 `RoomAvailability` / `Refund` / `booking_night` 和 §4.2 的方法签名补进 Fig 1 |
| 3 | Fig 7 管理路径写了「**room deletion**」，但 §4.2 的 `RoomService` 只有 `searchRooms` / `updateRoom`，没有 `deleteRoom` | 决定做不做：不做就从图上删；做就补 `deleteRoom` + 二次确认 + 受影响订单处理 |
| 4 | 提醒口径：DS v3.0 是「入住前 1 天、每日 scheduled job、按 `Reminder` 记录去重」，v1.0 方案写的是「3 天 / 1 天 + 手动触发」 | 按 DS 实现每日 job；`POST /api/reminders/run` 只保留为演示按钮，不写进正式流程 |

另：Fig 5 图里是短包名 `web` / `shared` / …，正文写的是 `com.resort.*` —— 代码直接用 `com.resort.*`，无需讨论。Fig 4 显示各域自带一个 Controller，Fig 5 显示 `web` 依赖各域，二者按「`web` = 静态页 + JSON 边界，Controller 在各域包内」理解即可。

---

## 8. 检查清单

- [ ] `resort-app/api-contract.md` v1.0.0 三人确认；§7 的 4 个待决项有书面结论（v1.0.0 已按 Fig 3 默认不加 `CONFIRMED`）
- [ ] 契约含三份样例 JSON、单位与枚举字面量、跨域字段含义与计算口径、时序与唯一写入点
- [ ] 空壳工程（`resort-app/`）三人 clone 后 `mvn test` 绿；`tools/verify_contract.py` 13 项全过
- [ ] 契约测试就位，PR 合并前随 `mvn test` 一起跑
- [ ] 三条分支合到同一个 `main`，同一份代码一次启动走完整条验收链路（P1 至少两次）
- [ ] 三份外部申请已提交（沙箱 / DirectMail 实名 / ECS + MySQL）
- [ ] `com.resort.*` 六个包 + `application-dev.yml` / `application-cloud.yml` + 环境变量模板就位
- [ ] 9 张表 + `booking_night` 唯一键 + BCrypt + seed 完成，三人 `mvn test` 绿
- [ ] 三条切片各自跑通，三条跨域调用按契约联通
- [ ] 15 分钟未付自动取消 job、每日提醒 job 可验证
- [ ] 沙箱支付成功 / 被拒 / 退款三条路径跑通；会员费也走同一网关
- [ ] DirectMail 真实邮件到达（注册确认 / 提醒 / FR-07 通知），重试有硬上限
- [ ] PMS interface stub 就位，datasource 按 profile 切换
- [ ] UI 承诺项落地：15 分钟倒计时、文字+颜色冗余、键盘焦点、200% 缩放 / 44×44px / 读屏标签、help 页、统一格式目录；响应时间 2s / 5s / 5s / 3s 可测
- [ ] ECS + MySQL 部署完成，公网地址全组可访问
- [ ] 验收线整条链路在云端跑通
- [ ] `docs/evidence/` 本地 + 云端成对截图齐全
- [ ] README 含一键启动与 dev / cloud 切换说明

---

## 9. 常用命令

```bash
# 本地开发（dev：H2 + stub，支付结果走主动查询）
mvn spring-boot:run -Dspring-boot.run.profiles=dev

# 测试
mvn test

# 云端打包与启动（cloud：MySQL on ECS + 真实服务）
mvn package
java -jar target/resort-0.0.1.jar --spring.profiles.active=cloud

# 演示备用链路
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

## 10. 四个会真卡住的点

1. 沙箱网关用 `https://openapi-sandbox.dl.alipaydev.com/gateway.do`，生产是 `openapi.alipay.com/gateway.do`，**不要混用**；RSA2 强制，仅余额支付。
2. **支付回调只能到云主机**：dev 没有回调，必须靠主动查询拿结果（DS §2.4）；cloud 上回调只当触发器，别用它直接写订单状态。
3. DirectMail 的 2000 封是**终身**配额（限 200/天），重试循环必须加硬上限；每日提醒 job 与 FR-07 通知都要按 `Reminder` / 记录去重。
4. dev 用 H2、cloud 用 MySQL：schema 与 seed 只写一份，避免 `AUTO_INCREMENT` / 日期函数等方言差异；上云直接用公网 IP，不绑域名，规避 ICP 备案。
