# 支付宝沙箱 · 订房付款证据（2026-12-14）

> 对应需求：FR-03、FR-13、DS-EXT-03、DS-RUN-02
> 执行人：何淼（成员 1）
> 环境：cloud profile + H2 + 真实支付宝沙箱，`resort.payment.checkout=page`

## 1. 流程

1. 登录 `guest@example.test` → 搜房 `2026-12-20`~`2026-12-22` → 订 Suite 1 间
2. `POST /api/payments` → 返回 `processed: false` + 收银台链接（`out_trade_no = c3-21`）
3. 浏览器打开收银台，用沙箱买家账号付款 **1960.00 元**
4. 支付后支付宝页面显示「系统繁忙」（其前端报错），但**交易已成功**
5. 回到应用点击 Pay → 后台主动查询网关 → 确认已付 → 标记 `is_processed=1`

## 2. 支付宝侧事实（`alipay.trade.query` 原始响应）

```
out_trade_no : c3-21
total_amount : 1960.00
trade_status : TRADE_SUCCESS
trade_no     : 2026121422001488310509312340
send_pay_date: 2026-12-14 01:37:33
buyer_logon_id: egh***@sandbox.com
```

## 3. 本站侧事实

```
订单          R20261214001   Suite ×1   1960 元
paymentId     21
processed     true
paidAt        2026-12-14T01:38:55
```

## 4. 说明

**支付宝页面报"系统繁忙"但交易成功** —— 这正说明「以网关查询为准、不以页面反馈为准」的必要性：
用户在收银台看到的提示并不可靠，唯一可信的是 `alipay.trade.query` 的 `trade_status`。

支付后再次点击 Pay 触发的是 C-14 的确认分支（先查网关，已付则直接返回 `processed: true`），
不是重复扣款，也不是"绕开支付宝"。
## 5. 截图

| 文件 | 内容 |
|---|---|
| `TC-FR-03_2026-12-14_08-booking-paid-list.png` | My Bookings 列表，订单 R20261214001，Suite ×1，¥1960 |
| `TC-FR-03_2026-12-14_09-booking-paid-detail.png` | Booking Details 弹窗，**Payment status: Paid** |
