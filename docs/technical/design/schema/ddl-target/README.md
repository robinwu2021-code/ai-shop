# 库表目标形态（ddl-target）

状态：设计稿，设计先行、待迁移。创建：2026-12-22。依据：用户 2026-12-22 对[零售任务清单](../../../零售-任务清单.md) T7.1–T7.5 的决定。
落地要做的迁移与代码改名见[迁移与改名清单](../../../库表目标形态-迁移与改名清单.md)。

## 1 这个目录是什么

五个库按 12-22 的决定改完之后应该长什么样：平台基础库 `n_base`、基础能力库 `n_common`、门店交易库 `n_trade`、会员营销库 `n_member`、报表库 `n_report`。

它和旁边的 [`../ddl/`](../ddl/) 是两回事：

| | `ddl/` | `ddl-target/` |
|---|---|---|
| 是什么 | 现行结构 | 目标形态 |
| 谁在读 | 实体生成器（`backend/scripts/gen-trade-entities.py`，pre-push 闸门）、几份测试建库脚本、门店交易库的 V1 基线 | 只给人看，和比对闸门 |
| 怎么改 | 跟着模块迁移改 | 改 `rules.json`，重跑生成器 |

没有原地改 `ddl/`，是因为它被当作现行结构在用：改一个列名，实体生成器就会生成出库里没有的字段，测试建出来的库也和迁移对不上。目标形态先于迁移，所以另放一处。等某条规则的迁移和代码都落地了，`ddl/` 跟着迁移变，那条规则在这里自然变成「没有差异」，可以从 `rules.json` 里删掉。

其余 9 个库（密钥、平台商城、行业、库存、支付商户、支付、账务结算、平台服务、任务）这次没做，没有目标形态。

## 2 文件

| 文件 | 内容 | 谁写 |
|---|---|---|
| `rules.json` | 规则：去哪张表、补哪张表、怎么拆、哪些列改名、补哪些键、哪些注释 | 手写，唯一要改的地方 |
| `01-n_base.sql` 等 5 份 | 目标形态的建表语句 | 生成 |
| `changes.tsv` | 逐项改动：库、表、对象、任务、改动、原、新 | 生成 |
| `flyway-drift-allowlist.tsv` | 目标形态与模块迁移的差异登记 | 闸门写出，处置手填 |

生成器是 [`scripts/gen-target-ddl.py`](../../../../../scripts/gen-target-ddl.py)。它同时重出两处文档，保证三处一致：

- [字段文档](../../数据库设计/字段/)里这五个库的字段表和「目标形态的键」一行；
- [迁移与改名清单](../../../库表目标形态-迁移与改名清单.md)里「逐表改动」一段。

```bash
python3 scripts/gen-target-ddl.py            # 重出
python3 scripts/gen-target-ddl.py --check    # 只核对是否最新
python3 scripts/gen-target-ddl.py --gate --check   # 目标形态过比对闸门
```

`--gate` 借用 `scripts/check-ddl-vs-flyway.py` 的逻辑，起一个本机临时 MySQL：先把五个目标库的语句实建一遍，再和模块迁移比表名、主键和唯一键。差异登记在本目录的白名单里，不动 `ddl/` 那份。新出现的差异用 `--gate --write-allowlist` 写进白名单，再把处置填成「补迁移」并注明「设计先行，待迁移」。不为了让闸门变绿去改迁移。

## 3 规则

主库、报表库的旧规划依赖拆表前结构，保存在 `inputs/`，其余库仍读 `../ddl/` 的主文件。规划规则不读取 `../ddl/modules/` 的迁移补充表。

| 顺序 | 任务 | 规则 |
|---|---|---|
| 1 | T7.5 | 拿掉 `rpt_event`：事件是公共能力，报表从基础能力库的统一事件取数 |
| 2 | T7.4、T2.4 | 把模块迁移已建、设计里没有的表补进来：`ord_pos_hold`（取自 n_trade V7）；班次钱箱日结四张 `ord_cash_shift`、`ord_cash_entry`、`ord_cash_count`、`ord_day_close`（取自 n_trade V8，连同[它的 TDD](../../../TDD-班次钱箱日结上服务端.md) §2.8 里属于这五个库的三处注释） |
| 3 | T7.1 | 门店订单拆表、去掉两个重复状态列（见 §4） |
| 4 | T7.4 | 物理主键引用改业务编号；业务编号改非空并有能生效的唯一键；名为 `uk_` 的普通索引改成唯一键；只有主键的表补唯一键和索引；状态列注释写明取值 |
| 5 | T7.2 | `timestamp` 改 `datetime(3)`；毫秒数 bigint 的业务时间改 `datetime(3)`，原来用 0 表示没发生的改成空，列名里的 `_ms` 去掉 |
| 6 | T7.3 | 金额列统一 `_amount` 后缀：`_minor` 改 `_amount`，已含 `amount` 的只去掉 `_minor`，不带后缀的加上 |

几条口径：

- **业务编号非空**：指表自己的编号。唯一键里和它在一起的租户、主体、门店列一并非空，否则唯一键管不住空值。别的表的编号（如还没建单时为空的订单号）不在内。
- **时间**：已经是 `datetime` 的列不动，精度对齐归[全库字段标准](../../数据库设计/04-全库字段标准与对齐确认.md)那条线。
- **金额**：都是整数分，只改名不改类型。`ord_item.amount` 本来就叫 amount，不动。
- **只有主键的表补键**：按代码里的实际查询定。储值 8 张表现在仓库里没有读写代码（内嵌支付域已删），键取自删除前的代码和仍在的迁移。没有任何代码的表按字段文档和列含义定，`rules.json` 里每条键的 `why` 写了依据。

## 4 门店订单表（T7.1）

`ord_store_order` 现在 105 列，目标形态 76 列：27 列移到扩展表，2 列去掉。

### 4.1 拆出的 5 张扩展表

每张都是「用到才有一行」，按 `(tenant_no, store_order_no)` 和主表一对一。柜台收银的单一张扩展表都没有。

| 扩展表 | 移走的列 | 哪些单有这一行 |
|---|---|---|
| `ord_store_order_pickup` | `group_no`、`period_no`、`arrive_date`、`pickup_no`、`pickup_name`、`pickup_owner_ref`、`pickup_owner_store_no`、`require_buyer_confirm`（8 列） | 拼团、集单、到店自提、邻里自提 |
| `ord_store_order_delivery` | `address_id`（改名 `address_no`）、`receiver_name`、`receiver_phone`、`receiver_address`、`receiver_salutation`、`express_no`、`express_company`（7 列） | 快递、商家自送、外卖与渠道配送、上门预约 |
| `ord_store_order_points` | `points_integrated`、`points_deduct`、`points_deduct_minor`、`points_granted`、`points_fee_minor`（5 列） | 用了积分的线上单 |
| `ord_store_order_fee` | `merchant_recv_minor`、`channel_fee_minor`、`commission_minor`、`service_fee_minor`（4 列） | 走平台分账的线上单 |
| `ord_store_order_appointment` | `appointment_at`、`appointment_slot_no`、`appointment_released_at`（3 列） | 上门预约 |

评审数的「团购与自提 10 列」只移了 8 列，另外三个候选列留在主表：

- `community_no`：下单顾客所属社区，是数据权限的行过滤列；线上单和行业单（餐饮、美业）都写，不专属团购。
- `verify_code`：所有线上单付款后都出码，餐饮自取、到店服务也用它核销，小票上也印。
- `buyer_nickname`：只有行业单和渠道单写，团购单不写。

### 4.2 去掉的两个状态列

5 个状态列里 `pay_state`、`progress` 是「页面用」的，都由一段 SQL 集中算出来（`StoreOrderProjectionSql`），Java 不直接赋值。目标形态只留 `status`、`pay_stage`、`refund_progress`。

**`progress`（履约进度）** 全部由本行的列推出，没有任何取值带额外信息。按顺序，先中先得：

| 顺序 | 条件 | 进度 |
|---|---|---|
| 1 | `order_channel` 是门店 | NONE |
| 2 | `status` 已取消；或已全额退款且 `completed_at` 为空 | CANCELLED |
| 3 | `status` 已完成或已全额退款 | DONE |
| 4 | `status` 待付款 | NEW |
| 5 | `status` 履约中，且 `fulfillment` 是快递、商家自送、渠道配送 | DELIVERING |
| 6 | `ready_at` 非空，且 `fulfillment` 是到店自提、邻里自提 | READY_PICKUP |
| 7 | `ready_at` 非空，且 `fulfillment` 是渠道配送 | READY_COURIER |
| 8 | `ready_at` 非空 | READY_SHIP |
| 9 | 其余 | PREPARING |

**`pay_state`（付款状态）** 由 `order_channel`、`status`、`refund_progress`、`order_kind`、`paid_at` 推出：

| 顺序 | 条件 | 付款状态 |
|---|---|---|
| 1 | `order_channel` 是外部平台，且 `status` 不是已取消、已全额退款 | PLATFORM_PAID |
| 2 | `status` 待付款 | UNPAID |
| 3 | `status` 已取消，且 `refund_progress` 是未退 | CANCELLED |
| 4 | `status` 已全额退款 | REFUNDED |
| 5 | `order_kind` 是堂食点菜单，且 `paid_at` 为空 | UNPAID |
| 6 | `refund_progress` 未退 | PAID |
| 7 | `refund_progress` 部分退 | PARTIAL_REFUNDED |
| 8 | `refund_progress` 全额退 | REFUNDED |

现行 SQL 第 3、6–8 条比的是 `refunded_minor` 和 `pay_amount`，`refund_progress` 本来就是由这两个数算出来的，等价。

**唯一的例外是第 5 条**。堂食点菜单付没付，取决于它所属的结账单付清没有；现在这一位记在 `pay_state` 自己身上，本行别的列推不出来。目标形态改由 `paid_at` 承载：结账单付清时把它收的那几张点菜单的 `paid_at` 写上。这是代码要改的地方。

### 4.3 索引

- 去掉 `idx_store_channel_paystate`、`idx_store_progress`，换成 `idx_store_channel_status`（租户、门店、渠道、订单状态、退款进度、结账时间）和 `idx_store_status_fulfillment`（租户、门店、订单状态、履约方式、创建时间）。订单列表按付款状态、履约进度筛和计数，改成按这几列的组合条件。
- 自提点、团、期的索引随列移到 `ord_store_order_pickup`；快递单号的索引移到 `ord_store_order_delivery`。
- `(pickup_no, verify_code)` 的唯一键和索引去掉：代码按 `verify_code` 单列查，单列唯一键已经更强。

## 5 这次没覆盖的

- 其余 9 个库。班次钱箱 TDD §2.8 里要从支付库设计删掉 `pay_cash_shift`、`pay_cash_entry` 的那一条因此也没做。
- 现行结构 `ddl/` 没动：班次钱箱 TDD §2.8 的第 4、6 条（设计表清单 `db-module-tables.csv`、`backend/known-legacy-table-names.txt`、测试库结构重出）属于现行结构那条线，要等 `ddl/05-n_trade.sql` 补上这四张表和 `ord_pos_hold` 时一起做。
- 三处物理主键引用没改，被引用的表没有业务编号：`sys_api_resource_point.resource_id`、`rpt_publication_revision.publication_id`、`rpt_funds_daily_refund.revision_id`。待用户定，见迁移与改名清单 §5。
- 字段文档里有些小节对应的表不在这五个库的设计 DDL 里（如 `ord_queue_ticket`、`mch_resource`、`rvw_review`），这些小节没动。
- [清单](../../数据库设计/01-清单.md)里表名和计数本来就和设计 DDL 有出入（清单用规范名，DDL 有些已改名），这次只改了和 T7.1、T7.4、T7.5 有关的行。
