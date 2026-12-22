# 餐饮门店通知表（fnb_notice_rule、fnb_notice_delivery）

TDD-餐饮点餐事件与旁路 P4：门店设定哪些事件播给谁（规则），事件来时生成待播，收银机、厨显等设备领取、播完确认。

- **先建表，再部署**：在 .61 的 `n_industry` 上执行 `01-create.sql`（`CREATE TABLE IF NOT EXISTS`，可重复执行），
  之后才能部署带这两张表的版本。餐饮启动校验不查这两张表；缺表时通知消费者会一直重试、规则与领取端点报错，
  不影响点餐与结帐。
- 只在嵌入部署时会写这两张表；独立部署时通知端点回「依赖不可用」。
- 表结构与测试建表脚本 `food-core/src/test/resources/db/n_industry/V2__industry_supplement.sql` 第八节一致，
  设计稿在 `docs/technical/design/schema/ddl/06-n_industry.sql` 末尾。

## 执行记录

- .61 `n_industry` · 2026-12-21 23:55:30Z（UTC）：`01-create.sql` 执行成功，`fnb_notice_rule` 17 列、`fnb_notice_delivery` 22 列，都是 0 行。备份与核对见 [v2-166-release 执行记录](../v2-166-release/README.md) 末尾「餐饮旁路批次」。
