# Stage 4 联调发现的缺陷（成员 1）

> 这 4 个缺陷**只有在接真实支付宝网关后才会暴露**，单元测试与桩测试都覆盖不到。
> 对应结果表里的 DEF-10 ~ DEF-13。

---

## DEF-10 · 会员被「免费」开通（高）

**现象**：点购买会员后收银台没有出现，系统却直接把会员开通了。

**现场**：`TC-FR-10_2026-12-14_14-trade-has-success.png`

支付宝返回：

```
该订单已付款，可登录支付宝查看交易记录。
错误码：TRADE_HAS_SUCCESS
```

**根因**：`out_trade_no` 直接等于 `paymentId`。demo 用 H2 内存库，重启后自增 ID 从 1 重新开始，
于是又生成了 `paymentId = 21`；而 21 是前一天联调时**真的付过**的那笔交易。
支付宝对同一 `out_trade_no` 只认一笔交易，直接返回「已付款」，查询到 `TRADE_SUCCESS` 就开通了会员。

**处理**：新增 `shared/OutTradeNo`，单号改为「可配置前缀 + paymentId」（如 `c3-21`），
生产留空即与原行为一致；解析只取末尾数字，兼容旧格式。

---

## DEF-11 · 1960 元订房被 100 元交易标记已付（高）

**现象**：订房支付 1960 元，点支付后很快变成「已支付」，但支付宝里没有这笔 1960 元的交易。

**根因**：`paymentId` 被复用（业务事务回滚会释放自增号）。一笔 100 元会员费交易先占了 `c2-21`
并已支付；随后 1960 元订房也拿到 21，单号同样是 `c2-21`，
网关查询命中那笔已付的 100 元交易，代码只判 `processed` 就标记成功。

**处理**：`gatewayConfirmedPaid(queryResult, expectedAmount)` 增加金额比对（容差 0.01），
网关金额与本站应付不符时按未付处理。订房确认、回调、会员费、会员确认四处统一。

---

## DEF-12 · 点「Pay with Alipay」没有反应（中）

**现象**：cloud profile 下点支付按钮无任何反应，页面停在 Awaiting payment。

**现场**：`TC-FR-03_2026-12-14_15-pay-button-no-response.png`

**根因**：前端 `showAlipayLink()` 的域名白名单只放行 `alipay.com` / `*.alipay.com`，
而沙箱收银台是 `openapi-sandbox.dl.alipaydev.com`（**alipaydev**），链接被静默丢弃。
会员那条链走 `member.js` 的 `window.open`，没有白名单，所以不受影响。

**处理**：白名单增加 `alipaydev.com` / `*.alipaydev.com`，仍限制 https 与支付宝域。

---

## DEF-13 · 订房付款后订单永远未支付（高）

**现象**：付款成功，但订单状态一直停在未支付。

**根因**：`C-14` 每次都先 `pay()` 再判断，而 page/qr 模式下 `pay()` 必定返回付款入口，
于是直接返回 `processed=false`，从不查询网关。

**处理**：已有未支付记录时**先查网关**，确认已付就 `markProcessed` 并返回 `processed: true`；
只有确实未付才继续出码。查询异常按未付处理，不把支付请求打成 500。

---

## 另附：沙箱侧异常（不是我们的缺陷）

`TC-DS-EXT-03_2026-12-14_13-sandbox-http504.png` 是沙箱网关返回 **HTTP 504** 的现场。
同一时段 `query` / `refund` 仍能正常返回 40004，说明密钥与签名无误，属沙箱侧瞬时不可用。
测试已按 `BLOCKED` 语义处理（重试两次后退避中止，不伪造 PASS）。
