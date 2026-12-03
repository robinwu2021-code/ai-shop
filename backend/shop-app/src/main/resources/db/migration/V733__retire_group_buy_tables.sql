-- 拼团旧表退役（会员营销收尾 E1，TDD-会员营销库收敛 P6-C1）。
-- 拼团读写已全部切到会员营销库的 pmt_group、pmt_group_member，代码里没有旧表引用。
-- 用户 2026-12-03：系统未上线、仍在联调重构阶段，不留缓冲期，直接下线；出问题再改。
-- 旧表里的联调数据不迁移（V336 记录该库当时 mkt_group_buy 只有 2 行）。
DROP TABLE IF EXISTS mkt_group_member;
DROP TABLE IF EXISTS mkt_group_buy;
