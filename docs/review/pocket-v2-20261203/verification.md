# 验证记录

两组 Maven 使用 OpenJDK 21，在同一审查工作树的 v2 `25876047b` 运行。共 132 个定向用例，127 个通过，1 个出错或失败，4 个按环境条件跳过。下表按类计数。

| 测试类 | 合计 | 断言失败 | 执行错误 | 跳过 |
|---|---:|---:|---:|---:|
| AuditDesignTableTest | 3 | 0 | 0 | 0 |
| NoIdPathAliasFlowTest | 3 | 0 | 0 | 0 |
| BizOfflineRecordFlowTest | 30 | 0 | 0 | 0 |
| GroupAuditFlowTest | 7 | 0 | 0 | 0 |
| GroupOrderFlowTest | 14 | 0 | 0 | 0 |
| MemberEnrollFlowTest | 10 | 0 | 0 | 0 |
| StockSyncWritebackTest | 18 | 0 | 0 | 0 |
| StoreSyncFlowTest | 9 | 0 | 1 | 0 |
| ReservationLifecycleTest | 12 | 0 | 0 | 0 |
| CheckServiceTest | 26 | 0 | 0 | 4 |

宿主测试的失败发生在 `StoreSyncFlowTest.since_returns_changes_and_tombstones_only` 第 254 行。测试准备用 MySQL 的 `date_sub(updated_at, interval 1 minute)` 回拨记录时间，H2 报函数不存在。该测试未执行到增量快照断言。餐饮测试有 4 个需要一次性测试数据库的并发场景，因环境变量 `FOOD_TEST_DISPOSABLE` 未设置而跳过。以上测试均未连接真实门店或生产渠道。

复跑命令（在仓库根目录使用 JDK 21）：

```sh
mvn -o -f backend/pom.xml -pl shop-app -am test -Dtest=StoreSyncFlowTest,StockSyncWritebackTest,NoIdPathAliasFlowTest,BizOfflineRecordFlowTest,MemberEnrollFlowTest,GroupAuditFlowTest,GroupOrderFlowTest,AuditDesignTableTest -Dsurefire.failIfNoSpecifiedTests=false
mvn -o -f backend/pom.xml -Pfood-embedded -pl :food-core -am test -Dtest=CheckServiceTest,ReservationLifecycleTest -Dsurefire.failIfNoSpecifiedTests=false
```

| 仓库检查 | 结果 |
|---|---|
| `python3 scripts/check-app-contract.py --check` | B/C 端 652 个调用，对上 650 个；2 个既有缺口为 C 端我的卡、B 端履约渠道影响。 |
| `node scripts/check-ops-contract.mjs --check` | 运营端 500 个调用，对上 492 个，8 个既有缺口。 |
| `python3 scripts/gen-ui-catalog.py --check` | 347 个界面，清单与代码一致。 |

API 清单已与仓库原有的 3,288 种方法和路径核对，新增识别的私有媒体入口及入口类型见 [API 提取说明](api-notes.md)。按最终提交重算方法级 API 到库表追踪后，逐项检查模块表与 API 原表的行数、方法、路径、实现来源及行号一致；Pocket 模板与声明对照可见 [Pocket 对照](pocket.md)。这组仓库闸门各有扫描范围，不能替代 Pocket 正式适配器端到端验收。
