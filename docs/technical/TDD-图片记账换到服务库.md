# TDD-图片记账换到服务库：上传图片读写 n_service 的 file_media_asset

> 状态：已实现（2026-12-25）· 档位：1（新增模块句柄 `shop.modules.media.datasource`；不建表、不改端点）
> 依据：正式库在用的 10 个库都没有 `sys_media_asset`，`POST /biz/upload/image` 每次都失败；菜品、证照、门店照片都受影响，零售和美业也一样。
> 设计去向：[数据库设计 01-清单](design/数据库设计/01-清单.md)、[运营端任务清单](运营端-任务清单.md) E3、[非餐饮交接清单](非餐饮-交接清单-2026-12-23.md) 附录都写明改用 `n_service.file_media_asset`。同类先例：[TDD-违禁词换到服务库](TDD-违禁词换到服务库.md)。

## §0 需求 → 设计

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 商家上传、压缩包导入、买家头像与凭证、线下收款凭证、商城付款凭证，都记到服务库的 `file_media_asset`，主库不再写 | `SysMediaAsset` 换表名；`MediaTableMapper` 收到 `media` 句柄 |
| AC2 | 读的地方同步换：公开图片来源、餐饮取图、凭证核对、运营端存储管理、扫描、回收、对账、磁盘补录 | 都经同一个 `SysMediaAssetMapper`，换一处全部换 |
| AC3 | 待回收状态能写进正式表 | 状态值由 `RECLAIMABLE` 改成设计值 `RECLAIM` |
| AC4 | 绑错库、没建表、缺列时应用起不来，并说明要配哪个键 | `MediaLedgerCheck` |

## §1 设计

- 新模块 `media`，默认绑到 `service`（与发票同一个数据源，写在 `application.yml`）。发票本来就要求 `SHOP_SERVICE_DB_URL` 等三项必填，所以**不需要新增现场配置**；`service` 没配照旧启动失败。
- 直接换表名，不做新旧表名开关：旧表只在已停用的旧库里有。
- 回收批次 `sys_media_purge_batch` 不动，仍在主库（正式库 `n_base` 有这张表）。提交回收时批次与图片行本来就不在一个事务里，分库不改变行为。
- `MediaPublicSourcePortImpl` 的只读事务改用 `media` 句柄的事务管理器，否则「可重复读」管不到这张表。
- **两张表不是完全一样**。正式表的 `status` 只有 10 位，`RECLAIMABLE` 是 11 位，写进去会报错，扫描任务从第一张待回收的图开始就中止。设计文档早已写明要统一成 `RECLAIM`，这里照做。其余变短的列（`content_type`、`entity_no`、`store_no`、`uploaded_by`、`purge_batch_no` 都是 32 位）按现在写入的值都放得下。

### 影响

| 谁 | 影响 |
|---|---|
| Pocket、商家端、买家端 | 接口与返回不变 |
| 运营端 | 存储管理接口的 `status` 由 `RECLAIMABLE` 变成 `RECLAIM`；页面不判断这个值，只改示例数据与注释 |
| 餐饮、美业 | 取图端口不变，只是读对了库 |
| 旧库 | `ai_shop_ume.sys_media_asset` 的 33 行不搬，见 §4 |

## §2 计划（改哪些文件）

| 文件 | 改什么 |
|---|---|
| `shop-store-mybatis/.../common/config/ModuleDataSources.java`、`MediaTableMapper.java` | 新增 `media` 句柄与标记 |
| `shop-store-mybatis/.../media/SysMediaAsset.java`、`SysMediaAssetMapper.java` | 表名、状态值、标记 |
| `shop-store-mybatis/.../media/MediaLedgerCheck.java` | 启动检查 |
| `shop-app/.../config/MybatisPlusConfig.java`、`ModuleMapperScanConfig.java`、`application.yml` | 扫描与默认绑定 |
| `shop-core/.../media/port/MediaPublicSourcePortImpl.java` | 事务管理器 |
| `backend/scripts/gen-service-test-schema.py` 与两份服务库测试结构 | 测试服务库从设计建表语句取 `file_media_asset` |

## §3 部署

1. 不用新增配置。换包前只读确认：`SHOP_SERVICE_DB_URL` 指向 `n_service`，应用账号对 `n_service.file_media_asset` 有增删改查权限。
2. 想单独指定数据源时才配 `SHOP_MODULES_MEDIA_DATASOURCE=<数据源名>`（对应 `shop.modules.media.datasource`）。
3. 退回旧包不用退库：旧包不读写这张表。
4. 本机、测试环境的服务库若没有这张表，应用会起不来；建表语句在 `docs/technical/design/schema/ddl/12-n_service.sql`。

## §4 旧库的 33 行要不要搬

旧库 `ai_shop_ume.sys_media_asset` 有 33 行，最后一笔是 2026-11-21。**建议先不搬**；这次没有动任何数据。

不搬的影响（只涉及这 33 张旧图，新传的都正常）：

| 场景 | 影响 |
|---|---|
| 打开公开图片 | 没有影响：按地址读文件，不查记账表 |
| 打开证照等私有图 | 没有影响：按签名和文件读，不查记账表 |
| 查看线下收款凭证 | 凭证图若在这 33 张里，会当作不存在 |
| 菜品重新保存、小程序商城取商品图 | 图片如果是这 33 张之一，会提示图片不可用，重新上传一次即可 |
| 运营端存储统计 | 这 33 张不计入空间、不进待回收清单，也就不会被误删 |

要补的话有两种办法，都要另外批准：

1. **补录**：运营端存储管理的「磁盘对账」会把磁盘上有、表里没有的文件记进来，不用写数据脚本。缺点是上传人为空；更早的两段式路径只能记成主体级的商品图。前提是文件确实在当前这台机器的上传目录里。
2. **照搬**：从旧表抄到新表，`RECLAIMABLE` 要改成 `RECLAIM`，回收批次号要核对对应批次在不在主库。

先跑下面的只读查询，看这 33 行是什么，再决定：

```sql
SELECT status, biz_type, COUNT(*) AS n, MIN(created_at) AS first_at, MAX(created_at) AS last_at,
       MAX(CHAR_LENGTH(asset_key)) AS key_len, MAX(CHAR_LENGTH(content_type)) AS type_len,
       SUM(purge_batch_no IS NOT NULL) AS in_batch
FROM ai_shop_ume.sys_media_asset GROUP BY status, biz_type;

SELECT asset_key, entity_no, store_no, biz_type, status FROM ai_shop_ume.sys_media_asset ORDER BY id;
```

## §5 测试与没验到的

- `MediaUploadFlowTest`：上传后服务库有 `ACTIVE` 行，主库旧表没有（改之前是红的）。
- `MediaLedgerCheckTest`：绑对库能启动，四种状态都写得进 10 位的列；留在主库、缺列都启动失败，信息里有要配的键。
- `MediaMapperRoutingTest`、`ModuleTxManagerConventionTest`：记账 Mapper 不会回到主库，回收批次不会被一起带走。
- 正式库结构的演练库（本机，首店基线 `459a5aa874` 加本次改动打的包）：不加任何配置能启动；上传商品图与证照都成功，记录写进 `n_service.file_media_asset`，公开图能打开。把 `media` 绑到交易库时，应用拒绝启动。
- 没验：没有连正式库；应用账号在 `n_service.file_media_asset` 上的权限要在换包前核对。
