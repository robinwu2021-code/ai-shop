# 本机测试库：MySQL（可选）

默认测试库仍是 H2 内存库（`h2db` profile）。设了 `SHOP_TEST_DB=mysql`，`shop-app` 的 Spring 测试改连本机的测试专用 MySQL：
方言、锁、检查约束、JSON 函数、MyBatis 的 databaseId 分支都和线上一致，H2 下跳过或误红的那一类问题能在本机看到。

## 用法

```bash
backend/scripts/test-mysql.sh up                     # 起测试专用 MySQL（127.0.0.1:3499，数据在内存盘，重启即清）
SHOP_TEST_DB=mysql mvn -o -pl shop-app -am test -Dtest=StoreGoodsFlowTest
SHOP_TEST_DB=mysql mvn -o -pl shop-app -am test -Dsurefire.forkCount=4 -Dtest=...   # 4 个进程并行
backend/scripts/test-mysql.sh reset                  # 清掉异常退出留下的 shopt_* 测试库
```

可调环境变量：`SHOP_TEST_MYSQL_PORT`（默认 3499）、`SHOP_TEST_MYSQL_URL`、`SHOP_TEST_MYSQL_USER`（root）、`SHOP_TEST_MYSQL_PASSWORD`（shoptest）。

## 怎么做到的

- **每个 Spring 测试上下文一个独立库**：`support/MysqlTestDatabaseContextCustomizerFactory` 在上下文启动前建 `shopt_<随机>`
  （主库）与 `shopt_<随机>_svc`（平台服务库），跑建表脚本，上下文关闭时删掉 —— 与 H2 的「每个上下文一个内存库」同一个隔离口径，
  所以多进程并行也互不干扰。
- **建表脚本**：`schema-mysql-test.sql`、`schema-service-mysql-test.sql` 由 `backend/scripts/gen-mysql-test-schema.py` 从 H2 版
  测试建表脚本转换（结构以 H2 版为准，不另维护），推送前检查会核对它与 H2 版一致。H2 的两个 Java 触发器（旧表同步到门店授权、
  角色权限点）换成了等价的 MySQL 触发器与存储过程。
- **测试专用实例调了参**：内存盘、关掉每表一个文件与逐次落盘。600 多张表建库约 1 秒（默认配置约 9 秒）。
- 进销存库、任务库这一版仍在 H2（各有一套 H2 迁移、是独立数据源，与主库混用不冲突）。
- 只在真 MySQL 上安装的原生能力（服务执行权限、执行库存保留、资源实际占用等）与 H2 版一样缺省：它们启动时按描述文件逐项核对结构，
  要装就得完整安装；`MapperSmokeTest` 把 `shopt_` 库当作 H2 版的投影看待。

## 实测（2026-12-02，商品相关 110 个测试类、937 例）

| 方式 | 耗时 | 结果 |
|---|---:|---|
| H2，单进程（默认） | 399 秒 | 既有失败 37 例 |
| MySQL，单进程 | 约 640 秒 | 与 H2 相同 |
| MySQL，4 进程 | 214 秒 | 与 H2 相同 |

单进程下 MySQL 比 H2 慢约 1.6 倍：建库只多 2 秒左右一个上下文，主要是每条 SQL 都要走一趟网络。效率来自并行：每个上下文独立库，
`-Dsurefire.forkCount=4` 能把整套压到 H2 单进程的一半左右。

差异修过的两处：`GoodsOptimisticLockFlowTest` 的锁冲突错误码（H2 50200 / MySQL 3572）、`MapperSmokeTest` 的缺表报错格式。
`ManualCounterPurchaseIT`、`ManualServiceAdmissionIT` 在两种库下都红（它们核对的是打包后的类来源，与选哪个库无关）。
