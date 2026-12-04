# 美业预约表建到行业库：.61 `n_industry` 变更

依据 [TDD-美业预约收口行业库](../../../docs/technical/TDD-美业预约收口行业库.md) §2.9、[ADR-068](../../../docs/technical/ADR/ADR-068-门店交易库按耦合簇换表与行业插件公用部分并回.md) 修订三。
**未执行**：每一步执行前都要用户批准。

## 做什么

| 步 | 命令 | 改不改 | 内容 |
|---|---|---|---|
| 1 | `run.sh check <cnf>` | 只读 | 行业库里这 10 张表在不在、几行、与定稿差在哪；交易库 `n_trade_full` 旧预约表各几行 |
| 2 | `run.sh apply <cnf>` | 建表 | 10 张表都为空（或不存在）才执行：备份已有的空表结构 → `02-create-booking-tables.sql` → 按 `expected-structure.tsv` 核对列与唯一键 → 共用表 `ind_config_revision` 缺防重两列时执行 `04-config-revision-request-key.sql`（用户 12-04 Q8「行业库唯一键」；餐饮已同意，餐饮的 `expected-structure` 已对齐，不另带 ALTER），再核对两列与唯一键 |
| 3 | `run.sh copy <cnf>` | 写数据 | 用户 12-04 Q2「配置复制一次」：目标三张配置表为空、源表列齐全才执行；一个事务里把 `n_trade_full` 的 `rsv_resource`、`rsv_schedule_rule`、`rsv_personnel_skill` 复制过来，资源上指向旧占用的 `open_occupation_no` 置空 |

不在这里：预约与占用不搬（Q2）；`n_trade_full` 里的旧 `rsv_*`、`ord_appointment*` 不删，新版在 81 回归通过后另给 `DROP` 脚本再批。

**顺序**：先跑 2（及 3），再换新包。新包的 `BeautySchemaCheck` 在行业库缺这些表时拒绝启动（停在启动，不会写错库）。81 的 `run.sh` 里 `shop.booking.rsv-*` 四个参数新包不再读，留着无害。

## 10 张表

`rsv_resource`、`rsv_schedule_rule`、`rsv_personnel_skill`、`rsv_resource_bucket`、`rsv_booking`、`rsv_booking_unit`、`rsv_booking_segment`（结构与原交易库设计逐字一致）；
`bty_appointment`、`bty_appointment_item`、`bty_appointment_revision`（原 `ord_appointment*` 改名；修订表加 `request_key_hash`、`request_hash` 与防重唯一键，去掉 `next_retry_at`、`applying_key`）。

## 产物与再生成

`02-create-booking-tables.sql`、`03-copy-config.sql`、`expected-structure.tsv`、`tables.txt`、`config-columns.tsv` 都由 `gen.py` 从美业测试行业库建表脚本 `db/n_industry/V1__industry_design.sql`（= 设计 DDL `06-n_industry.sql`）生成：

```bash
MYSQL="docker exec -i shop-test-mysql mysql" MYSQL_ARGS="-uroot -pshoptest" python3 deploy/ume/beauty-booking-industry/gen.py --check
```

2026-12-04 在本机测试库演练过：源库按改动前的交易库设计建、放两行配置 → `check` → `apply`（核对通过）→ `copy`（1+1 行，占用指针为空）→ 再 `copy`、再 `apply` 均拒绝。
