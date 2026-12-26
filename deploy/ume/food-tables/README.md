# 餐饮表 · 建表稿

状态：**草稿，本机验证过，没有在任何共享库执行过**。创建：2026-12-22
依据：[餐饮行业库 · 表清单](../../../docs/technical/design/餐饮行业库-表清单-2026-12-22.md)（用户 12-22 确认）、[命名与字段规范](../../../docs/technical/design/数据库设计/02-命名与字段规范.md) §3、§4

## 1 文件

| 文件 | 目标库 | 做什么 | 什么时候执行 |
|---|---|---|---|
| `01-n_industry-create.sql` | `n_industry` | 建 15 张：先付 9、先吃后付再加 5、操作防重 1 | 餐饮切库时 |
| `02-n_industry-later.sql` | `n_industry` | 建 4 张：外送地址 1、外卖平台 3 | 开外送或接外卖平台时 |
| `03-n_trade_full-create.sql` | `n_trade_full` | 建 8 张：结账 3、退菜 3、分开付 1、退菜操作记录 1。代码迁移 `V24` 是同一份条文，两边一起改 | [审查单](../../../docs/technical/审查单-交易库-餐饮结账与退菜8张表-2026-12-22.md)批准后 |
| `04-n_industry-drop-banquet-plan.sql` | `n_industry` | 删 `fnb_banquet_plan` | 见 §4，换包之后 |
| `05-n_industry-occupancy-history.sql` | `n_industry` | `fnb_table_occupancy` 加列：先付的桌也留占用历史 | 换包之前；旧代码照样能写 |
| `06-n_trade_full-menu-columns.sql` | `n_trade_full` | `prd_stock_lock` 加一列 `claim_qty`（[审查单](06-审查单.md)，结构 12-23 已批准，执行另批） | **换包之前**；新包按实体查这张表时带这一列 |
| `07-n_industry-order-exception.sql` | `n_industry` | 建 1 张：要店员处理的点单异常 `fnb_order_exception`（12-23 新增） | 换包之前；启动校验要求有这张表 |
| `08-n_industry-order-batch-stock.sql` | `n_industry` | `fnb_order_batch` 加 3 列：不建零售单的批次占库存走到哪一步（12-23 新增） | 换包之前；启动校验要求有这 3 列 |
| `09-n_industry-recipe.sql` | `n_industry` | 配方 3 张表（[审查单](09-审查单.md)，**草稿，没批准执行**） | 打开餐饮之前；启动校验要求它们 |
| `10-n_industry-day-close.sql` | `n_industry` | 建 5 张：日结 `fnb_business_day`、`fnb_close_run`、`fnb_close_balance`、`fnb_close_exception`、`fnb_close_adjustment`（12-23 新增，本机建、回退、重建过） | 打开 `business-close` 或经营报表之前；都不开就不用建 |
| `11-n_industry-queue-short-no.sql` | `n_industry` | `fnb_queue_ticket` 加 2 列（叫号次数、最近叫号时间）和短号的唯一键（12-23 新增，本机建、回退、重建过） | 换包之前；启动校验要求有这 2 列和唯一键 |
| `13-n_industry-line-portion.sql` | `n_industry` | 建 2 张：菜品行分出的份 `fnb_order_line_portion`、赠菜记录 `fnb_line_gift`（12-23 新增） | 换包之前；启动校验要求有这两张表 |
| `15-n_industry-reservation-preorder.sql` | `n_industry` | 建 1 张：预约单预点的菜 `fnb_reservation_preorder`（12-23 新增，本机建、重复建、回退、重建、有数据回退都试过） | 打开 `reservation-preorders` 之前；不开就不用建 |
| `17-n_industry-fee-source-binding.sql` | `n_industry` | 建 1 张：收哪些附加费 `fnb_fee_source_binding`（12-24 新增，方案已定、代码已写，[方案](../../../docs/technical/TDD-餐饮附加费开关与两张表.md)） | 打开 `fees` 之前；不开就不用建 |
| `18-n_industry-fee-contract-claim.sql` | `n_industry` | 建 1 张：购物车挂的附加费 `fnb_fee_contract_claim`（12-24 新增，**不建、不执行**，同上 §4） | 不执行 |
| `20-n_industry-reservation-phone.sql` | `n_industry` | `fnb_reservation` 加 1 列：预订人电话 `contact_phone`（12-26 新增，本机 9.7.4 带 `INSTANT` 执行、重复执行、有数据回退都试过，[方案](../../../docs/technical/TDD-餐饮开业后五项规则.md) §5） | 换包之前；启动校验要求有这一列 |
| `21-n_industry-reservation-note.sql` | `n_industry` | `fnb_reservation` 加 1 列：预订备注 `note`（12-26 新增，本机 9.7.4 带 `INSTANT` 执行、重复执行、有数据回退都试过，[方案](../../../docs/technical/TDD-餐饮开业后五项规则.md) §10.3） | 换包之前，20 之后；启动校验要求有这一列 |

**还没有脚本的一张**：`fnb_menu_channel_binding`（菜单绑定外卖平台的店）。接外卖平台之前要补，放哪个库先定，见 [02-food-trade.sql](../industry-release/02-food-trade.sql) 开头；不接平台用不到，服务照常启动。

每份都有同名的 `-rollback.sql`。改过任何一份，先在本机跑 `verify-local.sh`：从零建库、全部执行、逐份回退、重建，每步比对结构。建表都不带 `IF NOT EXISTS`：表已经存在就停下，不会悄悄跳过。

## 2 和旧结构的差别

以旧迁移 V1–V38 建出来的最终结构为准。

| 改了什么 | 表 |
|---|---|
| 金额列 `_minor` 改叫 `_amount`（5 列） | `fnb_core_line_allocation`、`fnb_business_share_plan`、`fnb_settlement`、`fnb_settlement_item` |
| 加桌号 `table_no` | `fnb_check_cart`、`fnb_order_batch` |
| 加「哪个下单请求锁的车」`submit_request_key` | `fnb_check_cart` |
| 加单价、应收、币种 | `fnb_order_line` |
| 加正在进行的结账单号 | `fnb_check` |
| 新表：操作防重 | `fnb_operation_receipt`（行业库）、`fnb_return_action`（交易库） |
| 加代客方种类、显示名、批准人、设备凭证代数（并入代客授权） | `fnb_guest_session` |
| 不建：点餐设备并进 `ind_store_device` | `fnb_dining_device` |
| 不建：代客授权并进会话、代客防重并进 `fnb_operation_receipt`、口味加料只写不读 | `fnb_identity_authorization`、`fnb_identity_operation`、`fnb_order_modifier` |

- **一张桌一辆车、一张预点单一辆车**：`open_table_no`、`open_check_no` 由数据库按状态自动算出，车还没下单时才有值，再加唯一键。代码不写这两列。
- `table_no` 只在「能用共用桌车的先付会话」建车时填，否则同桌其他会话会被唯一键误挡。
- 公共列、编号长度、字符集按标准统一，每张表、每一列都有中文说明。有一处和标准不同：标准说流水、明细不加 `deleted`、只追加的不加 `version`，这里都加了，因为实体类统一继承 `BaseEntity`，查询也直接用 `deleted=0`。
- 旧的唯一键与检查约束都保留；去掉了没找到用处的「主体＋创建时间」等查询索引，慢了再加。
- 三个状态列从 32 位收到 24 位，代码里最长的取值是 23 位。
- `order_item_id` 仍存 `ord_item.id`：零售订单行没有业务编号，这是和标准不一致的一处。

## 3 本机验证（2026-12-22，MySQL 9.7 临时库）

| 项 | 结果 |
|---|---|
| 建表 → 回退 → 再建 | 通过；回退后 0 张 |
| 重复执行建表 | 停在第一张，报表已存在 |
| 旧表 28 张逐列比对 | 除 §2 改名的 5 列外，没有少列；没有变成必填 |
| 旧唯一键、检查约束 | 全部还在 |
| 代码实体的字段 | 25 个实体比过，只有改名的 5 列对不上 |
| 同一张桌建第二辆车；下单中再建；旧车退回可改 | 都被拒 |
| 下单后再建；外带没有桌号建两辆 | 都成功 |
| 同一张预点单建第二辆车 | 被拒 |
| 有金额没有币种的菜品行 | 被拒 |
| 04 的还原、删除 | 通过 |

独立审查后加了 4 个索引、改了 2 个、去掉 1 个，建表、回退、重建又跑过一遍，列没有变。

之后按表清单 §9 合并成 15 张，加上 05，在本机试过：

| 项 | 结果 |
|---|---|
| 旧代码的写法占桌、拼桌 | 成功 |
| 先付占桌 → 结束留历史 → 下一桌再占 | 成功 |
| 同一张桌同时两行先付占用；先付没来源；预点单没单号；没结束却写了结束原因 | 都被拒 |
| 普通扫码会话、店员代客会话 | 成功 |
| 代客没有批准人、设备没有凭证代数 | 都被拒 |
| 代客防重：先插入、再补原结果；同一请求重送 | 成功；重送被拒 |
| 05 回退：有先付占用时 | 报错停下，不丢数据；清掉后能退，列、键、约束与原来一致 |
| 全部回退再重建 | 通过 |

上表「旧表 28 张」「25 个实体」是合并前的结果。

没有验证的：索引在大数据量下的效果；代码连这套新表跑流程。代码现在仍连主库、用旧列名，要等代码改完才能跑。

## 4 执行前的先决条件

1. **代码先改完**：改列名、换数据源、启动校验、动作日志、服务费与服务单的查询。只建表不会让餐饮可用。
2. **.61 要用户另行批准**，执行前单独备份目标库，一个一个来，不并行。
3. 确认目标库没有同名表：

   ```sql
   SELECT table_schema, table_name FROM information_schema.tables
    WHERE table_schema IN ('n_industry','n_trade_full') AND table_name LIKE 'fnb\_%';
   ```
4. **04 要最后做**：新代码的启动校验已不要求 `fnb_banquet_plan`（`FoodIndustryTables` 的退役清单），旧包还要求。换上新包之后才能删，不然餐饮起不来。
5. **先付桌车的代码要先改**，否则 `uk_check_cart_open_table` 会把桌子卡住：现在按「还有效的会话」找桌车，会话 30 分钟过期后旧车仍是未下单，下一桌客人找不到它，新建又被唯一键拒绝。要改三处：按 `table_no` 找车；清台或过期时关掉旧车，免得新客人看到上一桌的菜；被唯一键拒绝后重新查一次。
6. `fnb_operation_receipt` 要和业务同一个事务写。排队现在是提交后才写日志、失败只记警告，要改；叫下一个号会换对象，防重不能只靠这个唯一键。
7. 回退前逐张数行数，任何一张有数据就不能回退。
