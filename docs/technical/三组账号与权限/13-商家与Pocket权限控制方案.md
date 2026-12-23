# 商家与 Pocket 权限控制方案

2026-12-16 · 评审稿。以本地 P0 代码为基线，尚未发布到 81。本文说明谁能做什么、对哪些数据生效，以及撤权后如何验证。会员、平台运营继续独立认证，不继承商家权限。

## 1. 先确定业务边界

**老板决定谁在哪家店承担哪些职责，服务端决定每次操作能否执行，Pocket 根据当前门店的有效权限展示功能。** 岗位用于批量分配权限，岗位名只用于展示。兼岗可以增加动作，不能把一个动作的数据范围自动扩展给另一个动作。

例如同一员工在 A 店兼任店长和收银员，在 B 店只负责开单。A 店可查本店订单、管理班次、建单和收现金，仍无退款权。切到 B 店只保留建单工作台，不能沿用 A 店的付款方式或订单列表。A 店撤掉收银员后，还需核对是否通过其他角色、门店组或个人直授获得现金权。

| 身份或岗位 | 当前默认码 | Pocket 业务边界 |
|---|---|---|
| 老板 | 主体属主，保留 `*` | 本主体管理、采购、员工授权。仍受门店归属及交易状态限制 |
| 店长 MANAGER | `biz:order:view`、`pos:shift:others` | 本店订单、班次。收银需兼岗，无默认退款、授权和资金配置 |
| 收银员 CLERK | `biz:order:create`、`pay:cash:receive`、`pos:shift:own` | 本人开班、建单、现金。电子支付、外部记账、改价、退款分别控制 |
| 开单员 ORDER_TAKER | `biz:order:create` | 可选品建单，隐藏收款动作。指定收银台接单待验 |
| 仓管 PICKER | `biz:receive`、`biz:stock` | 收货与库存。商品入口不代表可以改价、发布或看营收 |
| 配送员 COURIER | `biz:delivery:self` | 仅本人任务，归属能力待建，暂不开放全店订单 |
| 客服 CS | `biz:review` | 评价处理入口待补，无整库会员及退款权 |
| 技师 TECHNICIAN | `biz:service:task:self` | 服务业本人任务，需已开通模块和真实派工验证 |

七岗共 11 条默认映射。单岗基线与实际员工的最终权限应分开核对。[预置 SQL](../../../deploy/ume/n-base-four-domains/18-role-p0.sql) · [业务目标](11-按业务职责重构商家与Pocket权限.md) · [逐岗实测](12-商家岗位P0实施与模拟器验收.md)

## 2. 数据库与授权入口

| 控制环节 | 数据或代码 | 判定规则 |
|---|---|---|
| 身份 | mch_login、mch_account | 解析当前登录人、主体成员、属主状态。禁止通过自定义岗位授予属主身份 |
| 权限目录 | sys_function、sys_function_point、BizPerms | 功能点登记动作码、后端实现状态及 UI 状态。登记、可委派、已授权、客户端可用是四种不同状态 |
| 岗位 | mch_role、mch_role_point | MAIN 下 entity_no 为 * 的预置共享。主体自定义岗位独立维护。解析同码时主体定义优先 |
| 授权 | mch_grant | 按身份、有效状态、授权范围解析角色与直授，门店组授权按覆盖门店展开。权限按店合并 |
| 业务条件 | StoreFeatureMatrix、业务服务 | 叠加门店能力、动作、对象归属、交易状态等约束。数据范围由接口查询与业务逻辑落实 |

授权操作顺序如下。

1. 老板选择员工和门店，读取 GET /biz/roles、GET /biz/role-perms。优先选预置岗位，需要额外职责时再选择自定义岗位。保存自定义岗位用 POST /biz/roles，岗位定义与员工授权分开操作。
2. 服务端用 BizPerms.selectableCodes 控制目录，用 assignableCodes 限制可委派范围。门店管理、税配置、发票设置、临时密码、本人配送和储值退款等不可直接通过普通自定义角色勾选。预置专用码须保留原有约束。
3. 保存后重新取员工门店上下文，比较变更前后有效码。**建议补充**每个码的来源、有效期、影响门店和操作者记录，移除岗位前预览仍会保留的权限。敏感操作应能追溯到原单与授权记录。

核心代码见 [BizPerms](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizPerms.java)、[岗位服务](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/MerchantRoleServiceImpl.java) 和 [身份解析](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/BizIdentityResolverImpl.java)。

## 3. 从登录到页面、按钮和 API

1. Pocket 登录或切店后，RemotePermContextApi 用 X-Store-No 请求 GET /biz/context。BizContextFilter 和身份解析器校验成员与门店。客户端指定的店号仅表达选择。
2. 服务端按当前店展开有效岗位权限和直接授权，返回 owner、perms、staffRoles、currentStoreNo 等信息。X-Permission-Version 用于识别授权变化。staffRoles 只用于显示岗位，生产客户端不从预置表推算权限。
3. PermissionSource 将上下文交给 PermissionPolicy。工作台保留有可用子项的入口，直达页面也要校验，提交按钮按具体动作和当前对象再次判断。没取到上下文时不放行业务写入。本人资料、切换员工、退出保留。
4. 服务端对每次请求独立检查。目标规则是登录有效、门店可访问、具备对应动作、资源属于允许范围、业务状态允许、需要的授权凭证有效，全部满足才执行。跨店或缺权时不得产生交易副作用。
5. 正常业务请求返回 Forbidden 或版本变化时，ApiClient 通知 PermissionSource 清除当前授权并刷新。切店和换员工按账号与店号隔离缓存。离线 PIN 换人不得使用原登录令牌刷新新员工权限。

**收银员示例**，以下为现有响应字段的简化示意。

```json
{"currentStoreNo":"S001","owner":false,"staffRoles":["CLERK"],
 "perms":["biz:order:create","pay:cash:receive","pos:shift:own"]}
```

| 业务动作 | 服务端检查 | Pocket 入口及拒绝结果 |
|---|---|---|
| 开单 | POST /biz/store-orders 需要 biz:order:create | Register 可用。建单失败停止后续收款 |
| 现金与外部登记 | POST /biz/payment/offline-records 按方式分别检查 pay:cash:receive、mch:pay:offline:record | PayScreens 仅展示已授权方式。示例只显示现金 |
| 电子收款与查单 | mch:pay:collect 可收款。GET /biz/payment/collect-status 等仅收款权查询限本店本人交易摘要，完整查看另验 mch:pay:order:view | 示例隐藏扫码。增配电子收款后也不开放全店支付流水 |
| 原单退款 | POST /biz/store-orders/refunds 按原单逐渠道检查 mch:pay:cash:refund、mch:pay:external:refund 或 mch:pay:refund，混合单需同时满足。mch:pay:external:refund 管线下收的转账、外接刷卡机等，Pocket 还没有入口 | 订单详情先验订单可见，再验退款渠道。示例无退款入口 |
| 储值消费退款 | BizStoredValueController 验当前店和 biz:sv:refund | 不继承支付退款权，真实提现未开放 |
| 员工身份 | /biz/staff/temp-password 仅重发临时密码。修改其他员工登录联系方式或指定密码限属主 | 店长默认不可变更他人登录身份。员工本人修改资料走独立接口 |
| 会员数据 | GET /biz/store/snapshots/members 不接受单独建单权 | 当前店缺权时不读取会员快照。按条件查找最小顾客摘要待补 |

[43 项功能及 40 个码](Pocket当前权限映射.tsv)中同一入口的“任一”仅用于该功能映射。付款方式、混合退款、对象归属等组合条件仍需单独判断。Pocket 侧重点核对 RemotePermContext.kt、PermissionSource.kt、Permissions.kt、PosNavHost.kt、PayScreens.kt 和 OrderDetailScreen.kt。

## 4. 撤权、异常与业务验收

| 场景 | 当前控制与上线验收条件 |
|---|---|
| 在线撤权 | 已有版本信号与拒绝刷新。需联调验证停留在旧页面时提交被拒、页面退出或降级，其他授权来源仍正确保留 |
| 断网或刷新失败 | 普通网络失败可保留同人同店缓存，离线超过 72 小时进入只读。离线无法保证立即感知撤权。建议退款、改身份与授权强制在线，离线交易重放按当前权限复验 |
| 临时授权 | 仅明确支持的终端退款可请求授权。不得将本地 PIN 结果当作通用付款或退款权。待验订单、金额、人员、过期、重复核销和申请人与复核人分离 |
| 换店、换人、兼岗 | 用 A 店店长兼收银、B 店仅开单账号验证。检查旧响应不会覆盖新身份、旧订单不能跨店读取、撤掉一岗不会误删其他授权 |
| 正向任务 | 配送员、客服、技师只看到个人页只能证明入口受限。分别用本人配送单、待回复评价、已派工服务单验证正常办理，并验证他人任务不可见 |

## 5. 发布决策

- **推荐保留**七岗最小授权。店长需要收银时追加收银岗。默认不授退款、外部记账、批量会员与登录资料管理。扩权时明确业务动作和门店。
- **需要业务决定**现金退款是否必须双人复核、是否允许离线现金收款及限额、客服可见的顾客信息范围。待决期间不为七岗追加这些敏感权限。
- **上线前置条件**先评估共享预置对存量员工的影响并备份，核对数据库、服务端与 Pocket 版本，完成真实接口的允许、拒绝、跨店、撤权及交易重试验收。当前模拟器采用本地模拟服务，不能替代以上验收。
