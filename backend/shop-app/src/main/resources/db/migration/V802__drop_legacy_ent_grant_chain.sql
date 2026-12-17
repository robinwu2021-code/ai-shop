-- 卡券发放、持有、流水、批次、使用旧结构六张表：主代码里没有读写方，各环境 0 行。V803 按设计结构重建（TDD-券迁移 P2～P4）。
DROP TABLE IF EXISTS ent_usage;
DROP TABLE IF EXISTS ent_use_intent;
DROP TABLE IF EXISTS ent_ledger;
DROP TABLE IF EXISTS ent_instance;
DROP TABLE IF EXISTS ent_grant;
DROP TABLE IF EXISTS ent_issue_batch;
