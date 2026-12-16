# 商家岗位 P0
## §0 验收
[需求](../requirements/三端角色权限功能对齐清单.md) 对应 AC1 七岗与数据库一致，AC2 收款退款按渠道隔离，AC3 员工登录资料与会员隔离，AC4 Pocket 逐岗核验。
## §1 契约
沿用门店 context 与角色目录，新增码见增量 SQL。新客户端与服务端协同上线，未授权操作关闭。
## §2 实施计划
1. BizPerms 与数据库脚本先测岗位最小授权，再验证重复执行。
2. 修改收款、退款、员工和同步接口，验证服务端拒绝。
3. 生成 Pocket 常量，调整支付、授权和路由，跑 JVM 测试与模拟器。
## §5 验证
- AC1 本地 MySQL 8.4 使用测试结构的四张相关表。执行 05、14、17 后重复执行 18，两次导出一致。84 个权限点，七岗 11 条映射，OWNER 保留 *，非通配孤立码 0，QA 自定义 CLERK 不变。BizPermsTest、BizRoleSeedTest 核对最小授权及种子。
- AC2、AC3 后端另跑 BizEndpointPermTest、PayMemberActionsTest、PaymentReadRouterTest、StoreFeatureMatrixTest、MerchantP0Test、CourierOrderViewTest，合计八类 80 项通过。覆盖现金与外部登记、本人状态、混合退款、储值隔离、员工身份和会员快照。使用独立 Maven 缓存，以 570128b7c4^ 的 inventory-api 和 inventory-client 解决本地依赖版本不兼容。未执行完整 Spring/MySQL 集成套件。
- AC4 Pocket core/common、core/ui、auth、sale、members、orders、home、system、staff 及 app 的 MemberSnapshotTest 共 857 项通过。含 PermissionPolicyTest、StoreOrderCancelTest、RoleNamesTest。模拟器入口验证及现金流程见[验收记录](三组账号与权限/12-商家岗位P0实施与模拟器验收.md)。业务任务验收仍有缺口。
## §6 对账
[需求](../requirements/三端角色权限功能对齐清单.md) → [决策](ADR/ADR-商家岗位授权.md) → [增量 SQL](../../deploy/ume/n-base-four-domains/18-role-p0.sql) 与 BizPerms → Pocket PermCodes、Permissions 及[映射](三组账号与权限/Pocket当前权限映射.tsv)。运行 python3 scripts/check-pocket-permissions.py 通过，覆盖 40 个码和 43 个功能。新增现金退款可见、储值消费退款仅后端、本人配送待实现。共享环境未上线。
