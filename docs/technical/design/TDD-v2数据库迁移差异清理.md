# v2 数据库迁移差异清理

状态：已实施

## 1. 范围

从 593a927381 的 260 项差异出发。只在隔离 MySQL 回放，不修改已发布的版本脚本，不对业务库执行 SQL。表的部署归属见[数据库表清单](../reference/数据库表清单.md)。

## 2. 方案

1. 依据 InvoiceServiceMysqlTest 的前置表回放发票权限和菜单迁移，验证数据写入。为渠道插件补独立设计，按 Mapper 区分库归属。
2. 主库先加载测试基线，再执行正式增量。公共表按合库脚本核验。区分模块迁移、分库部署和历史设计，补齐设计缺表，核对主键和唯一键。
3. 保存独立、可审阅的 SQL 预期，检查时不能用本次迁移结果生成预期。现有实体与测试生成输入保持可用。

## 3. 风险

历史迁移能创建的表不一定仍由应用使用。回放验证表和主键、唯一键，不推断线上列、数据或索引状态。

## 4. 回退

按批次回退检查脚本和设计文档，业务库无需回滚。

## 5. 验收

- 隔离 MySQL 执行 python3 scripts/check-ddl-vs-flyway.py --check，最终要求差异、未登记、过期均为零。
- 验证缺表、键变化、迁移失败能被检出，回归数据库清单和文档生成检查。

## 6. 逐库处理结果

下表按清理前的白名单行数统计。核对范围由 [flyway-map.json](schema/ddl/flyway-map.json) 指定。主文件和 modules 下的补充 SQL 合起来给出预期结构。补充 SQL 是版本化的实建快照，检查期间不自动刷新。表的运行时归属仍以 Mapper、JDBC 和部署脚本为准。

| 库或序列 | 原差异 | 依据与处理 |
|---|---:|---|
| cim | 38 | 渠道序列单独回放，按 Mapper 标注主库 23 张、交易库 15 张。 |
| n_base | 1 | 以测试 V1、V2 为起点，仅在回放输入中还原已提前添加的四列，完整执行 V3 至 V13。补入申请表，执行商户登录 46 和地址 56。覆盖连锁替代品牌门店绑定、角色模板、收银 PIN 唯一键等。 |
| n_common | 1 | 不再独立建库。对照 n-base-merge/tables.tsv 的 20 张迁入表和另一来源的 sys_event_consumed，另以 30-number-range.sql 校验 sys_number_range。前 21 张仅核对名称与迁入来源，跨库搬表没有独立的建表序列可用于核键。 |
| n_industry | 130 | 118 张仅在迁移侧的表补入模块设计。7 张取自餐饮切库定稿，提成规则取自发布脚本 02。厨显订阅按 subscription_no 和请求幂等字段校正四处键差异。旧迁移中已退役的表不因此重新列入业务清单。 |
| n_trade_full | 19 | 补入退货、结算、收银交班和订单等迁移表。 |
| n_member | 5 | 补入评价和主题表。两张主题表的后续归属仍按交易库处理。 |
| n_service | 42 | 3 条权限迁移使用发票集成测试同形的历史平台依赖并校验写入。按服务路由和 MySQL 测试快照补齐通知、物流、文件与风控，发票代办使用 V5、V6，实时收件箱使用发布脚本 63。修订 8 张遗漏的发票表及唯一键。移除服务设计中无此路由的表，地理、承运商等归属疑点仍见[旧库调用清单](旧库调用清单.md)。 |
| n_secret | 5 | 按迁移校正密钥和版本唯一键，包括材料摘要与凭据编号。 |
| n_report | 16 | 按报表模块实建表和唯一键修订。旧报表和主库草案仅供 ddl-target/inputs 中的规划规则使用。 |
| n_job | 3 | 修正任务运行和日志唯一键。按 food-job/pack.sh 的第三步读取游标表，并独立核验作用域唯一键。默认 Mapper 仍在主库，不据此认定任务库已经部署。 |
| 合计 | 260 | 现行比对白名单仅保留表头。 |

## 7. 复验

运行以下命令。DDL_MYSQL_BIN 指向本机 MySQL 8.4 的 bin 目录。负例只向临时目录写测试文件。

```sh
python3 scripts/check-ddl-vs-flyway.py --mysql-bin "$DDL_MYSQL_BIN" --check
DDL_MYSQL_BIN="$DDL_MYSQL_BIN" python3 scripts/tests/test-ddl-contract.py
python3 scripts/test_table_inventory.py
python3 scripts/gen-target-ddl.py --check
```

外仓维护的 n_inventory_svc、n_pay_acquiring、n_pay_settle、n_mall 不在此回放范围。ddl-target 是未实施的规划，单独维护差异。测试快照不能证明生产环境已执行脚本。
