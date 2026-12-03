# 进销存独立服务 · 电商套（SHOP）上 ume

2026-12-03 用户决定：shop-app 的进销存只经独立服务 `inventory-svc`，服务补齐前缺口功能下线（返回「本形态不可用」）。
本目录只管服务端：部署、开户、缺口清单。shop-app 侧的远程适配器由商品订单域会话做。

状态：**2026-12-03 用户选方案甲（新建空库 `n_inventory_svc`）；第 1–4、6 步已在 ume 执行完毕；第 5 步（备份）用户决定不执行。**

## 执行记录（2026-12-03，UTC 10:38–10:43）

- 第 1 步：库与账号已建；`n_secret` 原授权存档在 db61 `~/inventory-svc-shop-20261203/n_secret-grants-before.tsv`。
- 第 2 步：.81 容器 `inventory-shop`，程序包 SHA-256 `d6c45eceed4f2e2fe592700a30882657d690b1a34b477248a8e21b1a5bd50233`（v2 `ac0398792` 构建），`release-ref`=`ac0398792`。
  **首启 V17 失败**：V17 建 4 个触发器，.61 开着 binlog、服务账号没有 SUPER → 1419。表已建好、触发器没建。
  处理：用 db61 的 root 客户端补建 V17 第 169–312 行的 4 个触发器，再 `UPDATE inv_flyway_history SET success=1 WHERE version='17'`（校验和不动），重启后服务自己跑完 V18–V27。
  **166 或任何新环境同样会撞上**：要么先用 root 跑 V17，要么由 DBA 设 `log_bin_trust_function_creators=1`。
- 健康 UP，`/actuator/info` 为 `SHOP`；库 58 张表（57 + 历史表）。
- 第 3 步：SHOP 系统凭证（capabilities `RESERVATION`）写在 .81 `/data0/app/inventory-shop/shop-client.env`（root 600）。
- 第 4 步：14 个业主，均为 SHOP / SVC、已装档案：`n_base.mch_entity` 里 12 个 ACTIVE 商家，加上旧库已有业主的 `M261119TS0PN0XBK9`、`MUME88600253990002308`（`MUME02380159443150569472` 已在 ACTIVE 内）。
- 冒烟：在 .81 上用该凭证加 `X-Inventory-Owner-Ref` 读商品，返回 200（空账）；换错密钥返回 401。
- 第 5 步 `04-backup-cron-db61.sh`：2026-12-03 用户决定不跑，`n_inventory_svc` 不设每日备份；脚本留作需要时用。
- 第 6 步 Nacos（UTC 11:38，用户批准）：`05-nacos-81.sh`，程序包 SHA-256 `cdb18218d2235d22ddc6111e68b6c0d223c8fdccd7f82aedf4000884b54e41c2`（`0a465dccb`）。
  监听 `0.0.0.0`（回环与内网都通，.81 无公网网卡），登记 `inventory-shop-ume81@DEFAULT_GROUP` → `192.168.3.81:8086`，
  Nacos 账号复制自同机 shop-app；`/nacos/v3/client/ns/instance/list` 查到健康临时实例。
  shop-app `conf/ai-shop-all-v2.env` 加 `SHOP_NACOS_DISCOVERY_SERVICES_INVENTORY=inventory-shop-ume81`（备份 `.bak-20261203T113919Z`），
  下次重启生效；`base-url`（`127.0.0.1:8086`）留作兜底。
对 .61 / .81 的每一步写入、部署、翻转都先给用户看命令、批准后执行，写入前先备份。

## 0 执行顺序（方案甲）

| 步 | 在哪 | 脚本 | 做什么 | 回滚 |
|---|---|---|---|---|
| 1 | ume-db61 | `01-create-db.sh` | 建库 `n_inventory_svc`、账号 `inv_shop_svc@192.168.3.81`（本库全权；`n_secret` 只读 + `sec_key*`、`sec_access_log` 写）；先存 `n_secret` 现有授权 | `01-create-db.sh --rollback` |
| 2 | .81 | `02-install-81.sh <ref>` + `run.sh` | 装到 `/data0/app/inventory-shop`，生成 env（600），起容器，首启自建 V1–V27 | `run.sh stop` |
| 3 | .81 | `03-onboard-81.sh credential` | 签 SHOP 系统凭证 → `/data0/app/inventory-shop/shop-client.env`（600） | 运维接口吊销 |
| 4 | .81 | `03-onboard-81.sh owner <entity_no> <名称>` | 每个商家开业主（写入方即 SVC）并装 `profile-shop.json` | — |
| 5 | ume-db61 | `sudo bash 04-backup-cron-db61.sh` | 每日 02:40 备份 `n_inventory_svc`，保留 14 天 | 脚本末行 |

本机演练（2026-12-03，MySQL 9.7 空库）：27 个迁移一次跑完、`/actuator/info` 为 `SHOP`；系统凭证签发、开业主、装档案、凭证 + `X-Inventory-Owner-Ref` 写商品并读回均 200；未开户商家 404 `owner`。

业主号 `externalRef` = `mch_entity.entity_no`（V1 注释）。定时任务（预留到期回收、日快照）先关：ume 还没有任务服务登记 `INVENTORY_SHOP` 目标，排期。

## 1 阻塞：服务要的表不在 n_inventory

| | 服务代码（Flyway V1–V27） | .61 `n_inventory`（12-01 快照） |
|---|---|---|
| 表 | 58 张，历史表 `inv_flyway_history` | 25 张纸面设计，无历史表 |
| 只在一边 | `inv_command`、`inv_client_system`、`inv_open_credential`、`inv_inbound_order`、`inv_outbound_order`、`inv_outbox*`、`inv_event_*`、`inv_return_receipt`、`inv_refund_restore`、`inv_execution_retention*`、`inv_food_stock_*`、`inv_stock_count*` 等 37 张 | `inv_document`、`inv_document_line`、`inv_recipe*` 5 张 |

代码里没有任何地方读 `inv_document`。对账文档（`deploy/ume/v2-166-release/数据库清单-设计现场代码对账.md` §2）也记着：
库存模块实际的表在旧库 `ai_shop_ume_inv` / `inventory_ume_80` / `inventory_ume_stage`（各 58 张），不在 `n_inventory`。

服务首启默认跑 Flyway，`baselineOnMigrate` 基线为 0：指向 `n_inventory` 会从 V1 起在非空库上建表、改表，结果不可预期。**不能直接指过去。**

可选方案（待用户定）：

- **甲（已选）**：新建空库（如 `n_inventory_svc`），服务首启自己跑完 V1–V27；SHOP 业主由服务新开、写入方即 SVC。81 现有库存数据量小时，用 `imports?apply=false/true` 迁期初在仓。`n_inventory` 设计库保留，待设计与代码对齐后再并。
- **乙**：用现有旧库（`00-readonly-check.sql` 查出 81 实际在写的那个，`inv_flyway_history` 已到 V27），服务直接接上，再把 SHOP 业主 flip 成 SVC。数据连续、最快，但继续用“旧库”。
- **丙**：把服务代码改到 `n_inventory` 设计结构。工作量 L，不在本轮。

先跑 `00-readonly-check.sql`（只读）确认 81 实际连哪个库、各库版本与数据量，再定。

## 2 部署方式（定库后执行）

- 位置：.81，与 shop-app（`192.168.3.81:18190`，Docker host 网络）同机。服务默认 `SERVER_ADDRESS=127.0.0.1`、端口 8086，shop-app 回环直连 `http://127.0.0.1:8086`，不对外。166 同理与其 shop-app 同机。
- 形态：照 81 惯例用 Docker（`eclipse-temurin:21-jre-alpine`，`--network host`），目录 `/data0/app/inventory-shop/`，放 `inventory-svc.jar`（构建产物 `inventory-svc-*-exec.jar` 改名）与 `inventory.env`（600，样例 `backend/inventory/deploy/inventory.env.example` 电商套）。
- 上线前：`ss -ltn | grep ':8086\b'` 须无输出。
- 验证：`curl -s 127.0.0.1:8086/actuator/health` 为 UP，`/actuator/info` 的 `instance.code` 为 `SHOP`。

## 3 开户（服务起来后）

运维接口头：`X-Inventory-Admin-Token`、`X-Inventory-Actor`；令牌只在服务器上从 env 读取，不打印。

1. `POST /api/inventory/admin/v1/systems/SHOP/credentials` 签 SHOP 系统凭证 → appKey/appSecret 只显示一次，直接写进 81 shop-app 的 env 文件（服务器内管道，不经会话）。
2. 每个商家一个业主：`POST /owners`（`systemCode=SHOP, externalRef=<商家号>`，新业主写入方即 SVC）→ `PUT /owners/{id}/profile`（不装档案时商品投影报 CAPABILITY_DISABLED）。方案乙下已有业主改用 `POST /owners/{id}/write-authority/flip {"to":"SVC"}`（先对账，不平则回滚）。
3. 新商家开账：服务**不会**在首次调用时自动开账（找不到业主返回 NOT_FOUND）。本轮定为运营 runbook（上面第 2 步）；要自动开账得改 `InventoryAuthFilter` 并补 TDD，另行排期。

## 4 缺口清单（TDD-进销存独立服务与多业态 T8.6 / INV-12）

| # | 能力 | 服务现状 | 结论 |
|---|---|---|---|
| 1 | 商品投影 | 有 `PUT /api/inventory/v1/items/by-ref/{ref}`（`Session.upsertItem`）；缺条码、商家编码、规格文本、在售、退役 / 空则退役、启停 | 部分 · S–M · 排期 |
| 2 | 原单回补 / 退货收货（StockDisposition） | 只有 `POST /reservations/restores`；缺处置确认与退货收货端点，回补会报 STOCK_ORIGINAL_POSTING_UNCONFIRMED | 部分 · M · 排期 |
| 3 | 需求计划 / 生产扣料 / 物料目录 | 无 | 缺 · L · 排期 |
| 4 | 美业执行留存 | 无 | 缺 · L · 排期 |
| 5 | POS 线下销售（`/biz/store/{storeNo}/offline-sale` 卖出 / 列表 / 撤销） | 通用出入库有（建单 + 加行 + 过账）；SHOP 档案没有 `OFFLINE_SALE` 出库、`OFFLINE_RETURN` 入库用途；缺按店按日查 | 部分 · M · **优先排期**（见下） |
| 6 | 库存同步 / 线上额度 | 有设在仓、余额、事件流；回写读本地流水要改成消费事件，缺按店 stockAt | 部分 · M · 排期 |
| 7 | 运营健康 / 对账 / 回填 | 只有运维对账与导入 | 缺 · L · 排期 |
| 8 | 订单库存轨迹 | 只有 `GET /reservations/{ref}` | 部分 · S · 排期 |
| 9 | 开放凭证校验 | 只有签发 / 列表 / 吊销，无校验端点 | 缺 · S · 排期 |

**第 5 项为什么优先**（2026-12-03 pocket 回归 1121 发现，rid `719cb27385ec44de`）：远程形态下 `BizOfflineSaleController` / `OfflineSaleService`
挂 `@ConditionalOnInventory` 不装，`POST /biz/store/{storeNo}/offline-sale` 回 404，App 静默忽略 → 线下卖出不扣库存，账实悄悄偏离。分三步：

1. 服务端（本会话）：SHOP 档案加 `OFFLINE_SALE`（出库）与 `OFFLINE_RETURN`（入库）用途，给 14 个业主重装档案（写 .81，先给用户看、批准后执行）。不改服务代码。
2. shop-app 远程适配（商品订单域）：卖出 = `createOutbound(purpose=OFFLINE_SALE, locationRef=店号)` + `appendOutbound` + `postOutbound`，命令键用 App 的销售单号保证重投幂等；
   撤销 = 按原单行 `createInbound(purpose=OFFLINE_RETURN, sourceRef=原出库单号)` + `postInbound`。动契约，先写 TDD §2。
3. 按店按日列表：服务端补查询端点（按用途 + 库位 + 日期查出入库单）后再接；在此之前远程形态下列表明确返回「本形态不可用」，不回 404。

补每一块都动端点契约，按 `ai-shop-dev-standards` 要先在 TDD §2 写计划。服务端补完一块就通知商品订单域接上 shop-app 适配器；在此之前 shop-app 对应功能按用户决定下线。
