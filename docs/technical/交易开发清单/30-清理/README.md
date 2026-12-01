# 30 清理 · 交易库只用 `n_trade_full` 设计表（review，2026-12-01）

> 依据：用户 12-01「交易用 n_trade_full，用之前设计的表；不在范围的，review 后进行清理，然后再对齐 Mapper」。
> 范围：交易句柄（`trade`/`product`）上的 Mapper，以及代码里属于交易域（`ord_`/`prd_`/`rsv_`/`chn_`/`cmt_`/`rfq_`/`ful_`、预约资源 `mch_*` 等）的表。
> 事实：.61 `n_trade_full` 现有 69 张表，与设计 `05-n_trade.sql` **逐张一致**；这 69 张即「设计表」，其余都在清理范围。
> 理想终态：[理想表清单](理想表清单.md)（68 张需要、1 张合并清除，175 张旧表各自的去向）。
> 明细：[review.tsv](review.tsv)（一表一行：类别、清理动作、目标库、目标表、拆库处置、句柄、Mapper 数、入口可达端点数、Pocket 端点数、引用类、方案、批次、拆库说明）。

## 1 结论

- 交易域里**不在 `n_trade_full` 的表 175 张**；其中 143 张能从入口追到（真在用），56 张在 Pocket 路径上。
- **没有可以直接删除的死代码**：175 张表的 Mapper 全部仍被业务代码引用（含经接口调用的实现类）。清理一律是「先把用法改到设计表或别库端口上，再删旧实体、Mapper 与相关代码」。
- 「退役」8 张背后都是在跑的功能（库存同步任务、美业服务执行的库存保留、旧券结账、旧预约时段、小区申请），删之前要先切到替代实现。

## 2 分类与清理动作

| 类别 | 张数 | 含义 | 清理动作 | 批次 |
|---|---:|---|---|---|
| 甲 别库表 | 23 | 设计归别的库（平台基础 `mch_entity/store/personnel*`、服务库发票/物流/打印、会员营销库卡券与专题、支付库积分、任务库游标、库存库配方、小区） | 交易代码不再经交易句柄读写：改经该库模块的端口；交易 SQL 里联这些表的去掉联表 | C1 |
| 乙 一对一对应设计表 | 24 | 换名即是设计表（`fnb_check`→`ord_visit`、`ord_offline_record`→`ord_payment`、`cim_*`→`chn_*`、`fnb_menu_*`→`prd_catalog_*`…） | 实体与 Mapper 改指设计表并对齐列，旧的删除 | C2 |
| 丙 并入设计表 | 100 | 多张旧表合进一张设计表（如收款 6 表→`ord_payment`、权益/改价/费用分摊→`ord_price_quote_allocation`） | 读写改到设计表（列映射见[缺表清单](../../零售域-缺表清单.md)、[对照表](../../零售域-旧表新表对照.md)），旧的删除 | C2 |
| 丁 不建表 | 17 | 设计定为不建表：动作账本进统一审计、防重进统一防重 + 业务唯一键 | 改用审计端口 / `RequestIdempotencyPort`，删表与 Mapper | C3 |
| 戊 退役 | 8 | `prd_store_stock_sync`、`prd_stock_sync_log`、`prd_stock_restore`、`prd_execution_retention(_route)`、`ord_legacy_coupon_checkout`、`mch_appointment_slot`、`cmt_community_apply` | 先切替代（库存只留 `prd_store_stock`/`prd_stock_lock` 与库存服务；旧券走卡券；时段走 `rsv_*`），再下线功能删代码 | C4 |
| 己 兼容期保留 | 2 | `mkt_coupon`、`mkt_user_coupon` | 只读兼容，卡券迁移完成后随 R2f 删除 | C4 |
| 庚 去向待定 | 1 | `usr_address`（11-27 定平台基础库，但设计里没有地址表） | 等用户定（R2b） | C0 |

## 3 批次与顺序

| 批次 | 内容 | 张数 | 按方案分布 | 为什么排这里 |
|---|---|---:|---|---|
| **C1** | 别库表移出交易句柄 | 23 | 积分/发票/打印等 14；物流 3；卡券 2；其他 4 | 拆库部署（.81）上交易句柄读这些表必然缺表；改动是「换端口」，不改业务规则；与方案 H1 同类 |
| **C2** | 旧表 → 设计表 | 124 | 餐饮商品 F1 39、渠道 R6 25、收款售后 R3 19、结账计价 R2 16、预约资源 R5 11、履约 R4 8、餐饮到店单 F2 6 | 主体工作量；按交易开发清单 §4.1 顺序随各方案推进（零售先、美业后、餐饮最后） |
| **C3** | 不建表 → 统一审计 / 统一防重 | 17 | 渠道 5、结账 3、其余散落 | 依赖 C2 里对应业务表的唯一键先就位 |
| **C4** | 退役 + 兼容期表 | 10 | 计价/卡券 6、预约 1、渠道 1、其他 2 | 依赖替代实现（R5 预约、R2f 卡券、库存服务）上线后才能删 |
| C0 | 收货地址 | 1 | R2b | 等决定 |

每一批的完成标准：
1. 该批表在 [review.tsv](review.tsv) 里的行全部消失（重跑生成器后 `05-Mapper/mappers.tsv` 不再出现这些表）；
2. `TradeMapperPrepareNativeTest` 基线（`backend/known-trade-prepare-failures.txt`）相应变短；
3. 受影响流程测试通过。

## 4 清理之后：Mapper 对齐

C1–C4 完成后，交易句柄上只剩 69 张设计表的 Mapper。对齐的验收看 [target-mappers.tsv](../05-Mapper/target-mappers.tsv)：
- 「待建实体 Mapper」（现 49 张）全部建好（MyBatis-Plus 实体 + `TradeTableMapper`/`ProductTableMapper`）；
- 「多个实体 Mapper 共表」（6 张：`ord_order`、`ord_sub_order`、`ord_item` 等）收为一个；
- 「在行业插件」的 4 张 `ord_appointment*` 移到基座；
- 跨表读只留 `TradeSqlMapper`，且只联 `n_trade_full` 内的表。

## 5 需要决定的

| # | 问题 | 建议 |
|---|---|---|
| Q1 | 清理是否包含删除 .61/.81 旧库里的旧表 | 不包含：`n_trade_full` 本来就没有这些表；旧库 `ai_shop_ume` 的表随下线另议（删库表需单独批准） |
| Q2 | 退役 8 张里在跑的功能（库存同步任务、美业执行库存保留）由什么替代 | 库存同步与执行保留改由库存服务的预占/确认承担（`prd_stock_lock` + 库存库），随 B3、R4 定 |
| Q3 | 先做哪一批 | **C1**（换端口、不改业务规则，直接消除 .81 缺表报错），再按方案顺序推进 C2 |
