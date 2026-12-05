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
- 换包（UTC 14:58，用户批准）：`0e6c1d8da`（§2.26 线下卖出端点），SHA-256 `1f41b5ce44a2f8bf478a1e464a8bcad1b0db6167e658cf98f6330fee9cda8686`，
  旧包备份 `inventory-svc.jar.bak-20261203T145856Z`；健康 UP、Nacos 重新登记；SHOP 凭证 + 业主头 `GET /console/docs/offline-sales` 200、无凭证 401。
- 换包（UTC 16:10，用户批准「三步都批准」）：v2 `8f867702f`（统一业务时区 AC-61 + §2.27），SHA-256 `64f7a6f37b94c2ca9ccefca579c6a70b09b93e1b7f01ca4e6a1bc0a03bed9979`，
  旧包备份 `inventory-svc.jar.bak-20261203T161000Z`；健康 UP、Nacos 重新登记；带凭证 `GET /console/docs/offline-sales` 200、无凭证 401。
  `SHOP_BUSINESS_ZONE` 未配，取默认 `+08:00`。
- 第 8 步现有商品建账（UTC 16:15，用户批准）：先备份 .61 `~/backups/n-inventory-svc-20261203T161506Z.sql.gz`；`07-goods-items-81.sh apply`：
  物料 SK261203KVJFGTAXQZ `ITM202612031615280000244`（QA-Goods-1 · Red）、SK261203CB31H4T25W `ITM202612031615280001994`（Blue）、
  SK2612032JMF50SWSR `ITM202612031615280002203`（QA-Goods-2）；INIT `IN202612031615290003191` 过账（Red 10、QA-Goods-2 2），`plan` 核对在库 10 / 0 / 2。
  门店库位的 `source_location_id` 都指向商家默认仓 `LOC202612031142080001189`，按门店号入库 / 卖出的账都落在默认仓（06 的单据同样如此），各店共用这一份数。
- 第 7 步期初（UTC 15:24，用户批准，数量取商城现库存 `n_trade_v2.prd_store_sku`）：`06-opening-81.sh apply`。
  14 家里只有 `MUME88600253990002308` 在旧库 `ai_shop_ume_inv` 有物料（3 个）；建物料后开两张 INIT 入库单过账：
  商家级 `IN202612031524130003112`（Box 8、Tissue 20、Var 5），门店 STUME12517541085359112192 `IN202612031524130006027`（Tissue 18）。
  `verify`：卖 1 → 同键重发回同单号、在库不变 → 同键换内容 409 → 列表 1 行 → 撤销加回 → 重复撤销 400；净变化 0，
  留 `OUT202612031524240008850` / `IN202612031524250010123`（备注「后端验证」）。
  旁注：QA-Goods-2（15:10 回归那件）不在进销存账上，10404 是设计内行为，App 改扣商城库存。
- 2026-12-04 19:13Z 商品订单域清空重建 .81 时删掉了 inventory-shop（容器与目录），整目录备份在
  .81 `/data0/backup/shop-cleanup-20261204T191329Z/inventory-shop.tgz`（删前 `release-ref`=`46b47ec71`）；`n_inventory_svc` 未动。
- 还原并换包（2026-12-05 UTC 00:42–00:44，用户批准「還原並換包」）：服务代码已迁到独立仓库 `../inventory`（TDD §2.37），
  程序包从该仓库 `e0d5796` 构建，SHA-256 `0b0aa2f7e29de50479f05a7e8c5fe9e466503f0eac26506eb496eef27e3a4c6a`，`release-ref`=`inventory@e0d5796`。
  先备份 db61 `~/backups/n-inventory-svc-20261205T004228Z.sql.gz`（61 张表、4 个触发器）；把 tgz 解回 `/data0/app/inventory-shop`
  （env、`shop-client.env` 原样），旧包存 `inventory-svc.jar.bak-20261205T004306Z`，`run.sh start`。
  库已在 V28（12-04 00:59 由 `46b47ec71` 跑过），本次无新迁移。健康 UP、`instance.code`=`SHOP`、内网 8086 200、
  Nacos 重新登记 `inventory-shop-ume81@DEFAULT_GROUP 192.168.3.81:8086`；SHOP 凭证 + 业主头 `GET /console/docs/offline-sales` 200，无凭证 / 错密钥 401。
  **注意**：重建后的 shop-app（`85c8d164f-retail`）启动参数是 `--shop.inventory.enabled=false`、`stock-authority=PLATFORM`，目前不调用本服务。
  回滚：`run.sh stop` 并删目录即回到 12-04 清理后的状态；或拷回 `.bak-20261205T004306Z` 两个文件再 `run.sh restart`。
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
- 形态：照 81 惯例用 Docker（`eclipse-temurin:21-jre-alpine`，`--network host`），目录 `/data0/app/inventory-shop/`，放 `inventory-svc.jar`（构建产物 `inventory-svc-*-exec.jar` 改名）与 `inventory.env`（600，样例：进销存独立仓库 `../inventory` 的 `deploy/inventory.env.example` 电商套）。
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
| 1 | 商品投影 | 建 / 改物料（条码、规格进 attributes）、改成记库存建账（§2.27）、在售 / 退役 / 启停 / 空则归档（§2.28 `POST /items/by-ref/{ref}/state`） | **已补** · 2026-12-03（81 需换包） |
| 2 | 原单回补 / 退货收货（StockDisposition） | 服务补处置观测 / 确认 / 补偿释放与退货收货 6 个端点；远程 + `stock-authority=INVENTORY` 时线上下单整条走服务预留（TDD §2.30） | **已补** · 2026-12-04 |
| 3 | 需求计划 / 生产扣料 / 物料目录 | 服务 15 个端点（`/materials`、`/demand-plans`、`/production`，§2.32）+ 配方维护 / 发布 / 按时点取（`/recipes`，§2.34，服务库 V28） | **已补** · 2026-12-04 |
| 4 | 美业执行留存 | `/execution-retentions/{observe,retain,issued}`（§2.33）；端到端到 RETAINED 要等远程 + INVENTORY 上线后联调 | **已补** · 2026-12-04 |
| 5 | POS 线下销售（`/biz/store/{storeNo}/offline-sale` 卖出 / 列表 / 撤销） | 服务 `/console/docs/offline-sales` 三个端点，商城远程分支已接（TDD §2.26） | **已补** · 2026-12-03 |
| 6 | 库存同步 / 线上额度 | 事件流 + `stock-at` + 商城拉取写回（§2.29）；开关 `shop.inventory.remote-stock-sync.enabled` 默认关，先切 INVENTORY 再开 | **已补** · 2026-12-03 |
| 7 | 运营健康 / 对账 / 回填 | 报表事实、概况、系统级健康（§2.33）；修投影 / 对差 / 链路健康是内嵌本地自检，远程明确回 403 | **已补** · 2026-12-04 |
| 8 | 订单库存轨迹 | `/reservations/{ref}/trace` 与系统级轨迹（§2.31） | **已补** · 2026-12-04 |
| 9 | 开放凭证校验 | `/system/open-credentials/verify` 与吊销；开放接口仍由商城对外（§2.31） | **已补** · 2026-12-04 |

**第 5 项**（2026-12-03 pocket 回归 1121 发现远程形态下 `POST /biz/store/{storeNo}/offline-sale` 回 404、App 静默忽略 → 线下卖出不扣库存，rid `719cb27385ec44de`）：
已按 TDD §2.26 补上，走 console 路径（按门店号解析库位、按 SKU 认物料），**SHOP 档案不用加用途、.81 不用重装档案**；部署只需重建 shop-app 与库存服务。

补每一块都动端点契约，按 `ai-shop-dev-standards` 要先在 TDD §2 写计划。服务端补完一块就通知商品订单域接上 shop-app 适配器；在此之前 shop-app 对应功能按用户决定下线。
