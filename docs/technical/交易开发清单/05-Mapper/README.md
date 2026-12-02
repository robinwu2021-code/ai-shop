# 05 Mapper 层

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- Mapper 638 个；句柄分布：main 195；trade 168；pay 89；inventory 39；product 38；industry 31；print 22；platform 17；invoice 12；common 7；notification 6；logistics 5；memberMarketing 4；payMerchant 3；secret 1；beautyTrade 1
- 碰非设计表的 392 个；句柄库 ≠ 设计库 30 个（方案 H1）。
- 设计表 → 目标 Mapper（n_trade + n_industry 109 张，阶段验收表）：N 个实体Mapper共表，收为一个 10；实体Mapper在行业插件，移到基座 4；已完成 41；已有 41；待建实体Mapper 13

明细：[mappers.tsv](mappers.tsv)（现有 Mapper → 表 → 句柄 → 库）、[target-mappers.tsv](target-mappers.tsv)（设计表 → 目标实体与 Mapper）。
