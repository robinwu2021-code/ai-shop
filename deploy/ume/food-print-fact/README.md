# 餐饮打印事实表（fnb_print_fact）

TDD-餐饮点餐事件与旁路 P2a：出品单、加菜单、结帐单、预结单冻结给打印中心的文档存在行业库的 `fnb_print_fact`。

- **先建表，再部署**：在 .61 的 `n_industry` 上执行 `01-create.sql`（`CREATE TABLE IF NOT EXISTS`，可重复执行），
  之后才能部署带这张表的版本。餐饮启动校验不查这张表；缺表时打印消费者会一直重试、预结单端点报错，不影响点餐与结帐。
- 只在嵌入部署且开了打印中心（`shop.print.enabled=true`）时会写这张表。
- 表结构与测试建表脚本 `food-core/src/test/resources/db/n_industry/V2__industry_supplement.sql` 第七节一致，
  设计稿在 `docs/technical/design/schema/ddl/06-n_industry.sql` 末尾。

## 执行记录

- .61 `n_industry` · 2026-12-21 23:55:30Z（UTC）：`01-create.sql` 执行成功，`fnb_print_fact` 20 列、0 行。备份与核对见 [v2-166-release 执行记录](../v2-166-release/README.md) 末尾「餐饮旁路批次」。
