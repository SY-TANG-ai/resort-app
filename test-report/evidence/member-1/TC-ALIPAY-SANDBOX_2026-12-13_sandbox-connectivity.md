# 支付宝沙箱联调证据（2026-12-13）

> 对应需求：FR-03、FR-10、FR-15、FR-20、DS-EXT-03、DS-RUN-08
> 对应指南：成员1 指南阶段 4 第 4 条（`@Tag("external")` sandbox suite）
> 执行人：何淼（成员 1）
> 环境：Windows 11 · Temurin 21.0.13.1 · Maven 3.9.16 · 网关 `openapi-sandbox.dl.alipaydev.com`

## 1. 执行命令

```bash
# 密钥只放在环境变量里，不进仓库
set ALIPAY_APP_ID=...            # 沙箱 APPID
set ALIPAY_PRIVATE_KEY=...       # 应用私钥（PKCS#8）
set ALIPAY_PUBLIC_KEY=...        # 支付宝公钥（X.509）
mvn test -Dtest=AlipaySandboxExternalTest
```

## 2. 结果

```
Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

| # | 测试 | 观察到的网关响应 | 判定 |
|---|---|---|---|
| 1 | `preCreateReturnsQrCode` | `code=10000`，返回 `qr_code` | PASS |
| 2 | `queryUnknownTradeReturnsBusinessError` | `code=40004` `ACQ.TRADE_NOT_EXIST` | PASS |
| 3 | `refundUnknownTradeIsRejected` | `code=40004` `ACQ.TRADE_NOT_EXIST` | PASS |
| 4 | `pagePayIsAvailableInSandbox` | HTTP 200，返回收银台 HTML（62 KB） | PASS |

单号（本站自己的 `out_trade_no`，不含买家信息）：

```
precreate : 164125452
page.pay  : 357867000
```

二维码地址为一次性，不在此记录（沙箱订单过期即失效）。

## 3. 这次联调确认了什么

1. **签名链路正确**：请求被网关接受并按业务规则应答（40004 而不是签名错误），
   说明 APPID / 应用私钥 / 支付宝公钥 / 网关四者匹配，RSA2 加签正确。
2. **出网正常**：本机可直连沙箱网关（无 IP 白名单限制，与平台说明一致：沙箱豁免）。
3. **precreate 可用**：能生成二维码，且返回值 `processed=false`（预创建 ≠ 已付款）。

## 4. 这次联调发现的沙箱行为（重要）

| 接口 | 沙箱实测行为 | 影响 |
|---|---|---|
| `alipay.trade.precreate` | 返回 10000 + qr_code，但**买家付款前用 query 查不到该单**（`ACQ.TRADE_NOT_EXIST`） | 「先建单再立刻 query 判断是否已付」在沙箱里无法验证；只能等买家扫码后再查 |
| `alipay.trade.create` | `40004` `ACQ.INVALID_PARAMETER`，当前沙箱应用不可用 | 不能作为建单主路径 |
| `alipay.trade.page.pay` | **可用**，GET 网关直接返回收银台 HTML | 浏览器演示的最短路径 |
| `alipay.trade.query` | 交易不存在时稳定返回 40004 | 可用于校验连通性 |
| `alipay.trade.refund` | 同上 | 同上 |

### 限流现象

短时间连续调用后，网关会返回：

```
code=20000 sub_msg=系统异常 msg=Service Currently Unavailable
```

这是沙箱侧的限流/不可用，不是签名问题。测试里对此做两件事：
重试两次；仍失败则用 JUnit `Assumptions.abort` 中止，**结果记 BLOCKED 而不是 FAIL**
（符合测试指南「外部环境不可用记 BLOCKED，不得伪造 PASS」）。

## 5. 对 pay() 流程的结论

现有实现是「调 pay() → 调 query() → 无条件 markProcessed()」，在沙箱下会**把未付款订单标成已付**，
因为 precreate 之后 query 一定查不到单（更谈不上已付）。

建议改为浏览器跳转收银台：

```
下单 → 生成 page.pay 跳转链接 → 用户用沙箱买家账号付款
     → 前端轮询 query（或 C-21 回调触发 query）→ 只有 TRADE_SUCCESS 才 markProcessed
```

沙箱买家账号由开放平台控制台「沙箱账号」页提供，仅用于人工付款，
**不写入仓库、不写进本文档**；需要时从控制台现取。

## 6. 复现注意

- 沙箱密钥与生产网关**不通用**，网关不要指向 `openapi.alipay.com`
- 每次运行用不同的 `out_trade_no`（本测试用时间戳派生）
- 若出现 `20000`，等 30~60 秒再跑，不要连打
