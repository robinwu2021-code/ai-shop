# 商家预置角色与 Pocket 权限

2026-12-16 · [服务端 82 个权限点](商家角色权限矩阵.tsv) · [Pocket 42 个功能项](Pocket预置角色功能矩阵.tsv) · [代码导读](08-Pocket与服务端权限控制代码导读.md)

## 1. 商家有一个老板身份、五种可分配的预置员工岗位

已只读核对测试库 n_base 中 entity_no 为星号的 mch_role 和 mch_role_point。六组权限码逐项匹配 [BizPerms 的模板](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizPerms.java#L260)。本表适用于单一岗位、无个人直授的场景。老板由主体成员的 is_owner 标识确定，不作为普通员工岗位分配。

| 角色 | 库中权限点 | 命中 Pocket 功能项 | 零售底栏预期 | 职责边界 |
|---|---:|---:|---|---|
| 老板 OWNER | 星号通配 | 42 | 收银、商品、订单、门店 | 本主体全部门店，可配置员工与角色、结算及方案采购 |
| 店长 MANAGER | 51 | 40 | 收银、商品、订单、门店 | 管本店经营、退款、报表、班次、设备，可有限协助重发密码 |
| 店员 CLERK | 18 | 10 | 收银、订单、我的 | 收银、履约、发票、本人交班，无商品和库存管理权 |
| 理货员 PICKER | 2 | 1 | 商品、我的 | 到货分拣及库存，无订单查看权 |
| 配送员 COURIER | 2 | 1 | 订单、我的 | 查看配送所需的订单信息、发货与送达 |
| 客服 CS | 3 | 1 | 订单、我的 | 查订单、回复评价、处理售后，无直接退款权 |

功能项按 42 行映射取任一匹配码计数。一个权限码可控制多个功能，部分服务端权限点没有独立 Pocket 功能键。数字不代表页面数。底栏假设零售门店已开通相应模块，设备在线，未受方案限制。此表由真实预置配置和客户端路由规则推导。[模拟器验收](09-Pocket权限P0模拟器验收.md)使用自定义样本，未逐一登录本表六个岗位。

## 2. 如何读懂岗位差异

**老板与店长。** 店长拥有店员全部 18 个点，另有 33 个点，涵盖商品库存、会员营销、预约管理、改价、税率覆盖、退款、现金进出、日结、发票设置、报表导出、餐饮操作及设备等。店长有 biz:store，可维护店铺装修和配送规则。完整员工管理和商城采购需要 biz:store:admin。店长没有这一项，也没有 biz:finance。可以看收款流水不等于可以管理主体结算。biz:staff:pwd-reset 只提供限定范围的密码协助，不能新增员工或分配角色。

**店员。** 按业务拆分可逐项核对 18 个点。

| 领域 | 数量 | 完整权限码 |
|---|---:|---|
| 到货、核销和配送 | 3 | biz:receive、biz:verify、biz:ship |
| 建单、查单 | 2 | biz:order:create、biz:order:view |
| 收款 | 4 | pay:cash:receive、mch:pay:collect、mch:pay:order:view、mch:pay:offline:record |
| 预约 | 1 | biz:booking:view |
| 打印 | 5 | biz:print:read、biz:print:submit、biz:print:reprint、biz:print:simulate、biz:print:export |
| 发票 | 2 | biz:invoice:read、biz:invoice:issue |
| 班次 | 1 | pos:shift:own |

店员没有常规退款、改价、库存、会员、营业报表及现金进出权限。收银页面选取商品与维护商品资料是两种操作。门店如果只允许现金，可新建最小角色，授予建单、现金和本人班次三项，按需增加订单查看。须同时移除会补回电子收款权限的其他岗位或直授。

**三个专岗。**

| 岗位 | 全部权限码 | 页面与数据边界 |
|---|---|---|
| 理货员 | biz:receive、biz:stock | 到货登记、分拣和库存。默认不能看订单金额、开班、交班或编辑商品 |
| 配送员 | biz:ship、biz:order:view | 仅配送角色提供查单权限时，订单接口裁剪金额与核销码。兼任另一个有查单权的角色时按完整视图处理 |
| 客服 | biz:review、biz:aftersale、biz:order:view | 可以查看订单和处理售后，退款执行另查 mch:pay:refund |

配送员与客服都能看到订单入口。服务端还会判断返回字段，见 [身份解析](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/BizIdentityResolverImpl.java#L186) 和 [订单视图](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/api/biz/BizOrderController.java#L122)。配送、到货、评价和售后等点目前没有各自独立的 Pocket 功能键，需要按具体业务入口验收。

## 3. 配置和验收建议

1. 角色按店分配。在同一店兼任店员和理货员，合并后有 19 个不同权限点，因为双方都有 biz:receive。不同门店独立计算。切店后核对 GET /biz/context 的 currentStoreNo、owner、staffRoles 和 perms。
2. 运营可维护非老板预置模板，商户在自己的范围内创建自定义角色。角色配置目录 GET /biz/role-perms 只说明能勾选什么，运行时取数据库角色点和有效直授的并集。不能通过叠加更小的岗位来收回原有权限。
3. Pocket 的 [演示预置](../../../../pocket/android/core/common/src/main/kotlin/ai/neargo/pos/core/common/PresetRolePerms.kt) 包含 WAITER。演示仓管还包含订单查看和本人班次。测试库没有单独的 WAITER、CASHIER 或 STOCK 预置。建议演示角色从同一份预置快照生成，服务员等额外样本明确标为自定义。
4. 列表外的[运营角色](运营角色权限矩阵.tsv)和[会员身份及操作](会员权限矩阵.tsv)属于其他认证体系，不参与商家角色合并。
