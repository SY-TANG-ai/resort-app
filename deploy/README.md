# deploy — 腾讯云 ECS 部署（Customer 域 / 成员 2）

本目录是 `cloud` profile 的部署材料，覆盖开发指南阶段 C（callback 路由 + 公网反向代理）
与阶段 E（ECS 部署）两处要求：**构建、数据库初始化、systemd、Nginx HTTPS、环境变量、回滚**。

> 状态：配置已写好，**尚未在真实 ECS 上验证**。本机没有 ECS、域名和证书，
> 真实部署与 HTTPS 连通性证据在测试阶段 6（`@Tag("cloud")`）补。
> 演示前必须替换 `CHANGE_ME` 与证书路径。

## 0. 文件清单

| 文件 | 作用 |
|---|---|
| `build.sh` | 本机执行：`mvn clean package`，产出 `target/resort-app-1.0.0.jar` |
| `init-db.sh` | ECS 执行：建库 + 跑 `sql/schema.sql`、`sql/seed.sql`（cloud 的 `sql.init.mode=never`，所以只在这里建表） |
| `resort-app.service` | systemd 单元，`cloud` profile，随机重启自恢复 |
| `nginx-resort-app.conf` | Nginx HTTPS 反向代理；`/api/payments/alipay/notify` 走同一条转发到 8080 |
| `deploy.sh` | ECS 执行：放 JAR、装 systemd、健康检查，失败即回滚 |
| `rollback.sh` | ECS 执行：切回上一个 JAR 并重启 |

## 1. 前置（一次性）

- ECS 安装 Java 17（`java -version` 为 17）、MySQL 8、Nginx。
- 域名已解析到 ECS 公网 IP，并已签发证书（如 `/etc/nginx/ssl/resort.crt` + `resort.key`）。
- 安全组放行 **443**；**8080 不要对公网开放**，只让 Nginx 从本机转发。

## 2. 环境变量

复制仓库根目录 `.env.example` 为 `/etc/resort/resort.env`（权限 `chmod 600`），填真实值。
systemd 单元用 `EnvironmentFile` 读取它，`application-cloud.yml` 的 `${VAR}` 全部来自这里：

`ALIPAY_APP_ID`、`ALIPAY_PRIVATE_KEY`、`ALIPAY_PUBLIC_KEY`、
`DIRECTMAIL_ACCESS_KEY_ID`、`DIRECTMAIL_ACCESS_SECRET`、`DIRECTMAIL_FROM`、
`DB_URL`、`DB_USER`、`DB_PASSWORD`，另外演示前把 `STAFF_PASSWORD` 换成非默认值。

> 密钥绝不进 git（`.gitignore` 已排除 `.env` / `*.pem` / `*.key`）。日志打印密钥属违规（DS-EXT-07）。

## 3. 部署顺序

```bash
# 本机：构建
./deploy/build.sh
# 上传到 ECS（路径示例）
scp target/resort-app-1.0.0.jar deploy/* user@<ECS_IP>:/opt/resort/
# ECS：初始化数据库（只需首次，或重建演示库时）
sudo SQL_DIR=./sql ./deploy/init-db.sh
# ECS：安装 systemd 单元
sudo cp /opt/resort/resort-app.service /etc/systemd/system/
sudo systemctl daemon-reload
# ECS：发布 + 健康检查（自动回滚）
sudo ./deploy/deploy.sh /opt/resort/resort-app-1.0.0.jar
```

## 4. Nginx HTTPS 与回调地址

`nginx-resort-app.conf` 里 443 全量反代到 `127.0.0.1:8080`，页面和 API 同一个域名，
所以 **C-21 回调地址是**：

```
https://<DOMAIN>/api/payments/alipay/notify
```

要点：

- 回调是 **form-urlencoded POST**，必须原样转发，不能被 Nginx 改写 body。
- 回调**不要求登录**（`alipayNotify` 不调用 `SessionGuard`），否则支付宝会拿到 401 而无限重试；不要给它加登录校验。
- 只有 `cloud` profile 开 `resort.payment.callback-enabled=true`；`dev` 恒为 false。
- 回调只触发主动查询、不写 `is_processed`（契约 §6.2），所以 Nginx 这层不需要做任何状态处理。

## 5. 回滚

`deploy.sh` 每次发布前把当前 JAR 备份成 `resort-app.jar.prev`；健康检查失败会自动切回。
手动回滚：`sudo ./deploy/rollback.sh`。

## 6. 待验证项（阶段 6）

- ECS 重启后 systemd 自动拉起、数据仍在 MySQL（`sql.init.mode=never`）。
- `https://<DOMAIN>/api/rooms/search?...` 返回三字段 envelope。
- 支付宝沙箱「交易成功」能打到 C-21 并返回纯文本 `success`。
- 日志不含密钥原文。

### 对外订单号加密与旧库切换（更新 16）

云端必须通过服务环境提供 `BOOKING_NUMBER_ENCRYPTION_KEY` 和
`BOOKING_NUMBER_LOOKUP_KEY`。每个值是独立生成的 32 随机字节的 Base64 编码。
同一个库的所有实例必须使用同一对密钥，并在应用重启和还原备份时保持一致。
当前订单号密文版本是 `v1`。本地内存库未配置密钥时使用进程内随机密钥。

已有数据库的切换顺序：

1. 停止处理该库的应用实例并备份。若第 15 条的加密列尚未部署，执行一次
   `sql/add-personal-data-encryption.sql`。执行当前 `sql/schema.sql` 补齐序号和导入队列表。
   已有库只执行建表脚本，`init-db.sh` 会重新加载 seed。
2. 在维护窗口内，用目标密钥和 `BOOKING_NUMBER_MIGRATE_LEGACY=true` 启动单个新版本实例。
   迁移按旧编号日期和最大后缀初始化计数器，回填后逐条验证密文与 HMAC，
   提交成功后删除旧 `booking.booking_number` 列。迁移实例需要该表的 ALTER 权限。
3. 若日志报告非标准编号，按内部订单 ID 核对。确认这些号码应原样保留且不参与日期计数后，
   用 `BOOKING_NUMBER_ALLOW_NONSTANDARD=true` 重新运行同一次迁移。
4. 核对原编号查单、付款流水和当日新编号后，移除迁移开关，再恢复服务。旧版应用回退需要恢复匹配版本的备份。

新建库直接执行当前 schema。SQL 样例通过导入队列提供编号，启动时转为密文并清空队列。
本次切换覆盖对外订单号。其他个人字段继续按更新 15 的范围推进。

常用入住人需要 `account_guest_profile` 表。已有部署库可执行当前 `sql/schema.sql` 补表。
资料使用同一部署密钥配置加密，密文绑定账号和资料 ID。

多房型订单需要 `booking_room_type`。已有数据库可执行当前 `sql/schema.sql` 补表，历史单房型订单按原字段读取。

每日房型价需要 `room_type_daily_rate`。已有库先执行 `sql/schema.sql`，
再执行 `sql/backfill-room-type-rates.sql`。回填以最低房间 ID 的旧可售价格为准，只填缺失的日期和房型。
已有订单金额无需迁移。
