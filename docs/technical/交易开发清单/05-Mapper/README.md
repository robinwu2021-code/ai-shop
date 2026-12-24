# 05 Mapper 层

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- Mapper 457 个；句柄分布：trade 157；main 120；memberMarketing 44；industry 42；product 36；platform 21；invoice 12；notification 10；common 9；logistics 5；secret 1
- 碰非设计表的 202 个；句柄库 ≠ 设计库 30 个（方案 H1）。
- 设计表 → 目标 Mapper（n_trade + n_industry 118 张，阶段验收表）：N 个实体Mapper共表，收为一个 5；已完成 29；已有 56；待建实体Mapper 21；有实体Mapper但句柄不对 7

明细：[mappers.tsv](mappers.tsv)（现有 Mapper → 表 → 句柄 → 库）、[target-mappers.tsv](target-mappers.tsv)（设计表 → 目标实体与 Mapper）。
