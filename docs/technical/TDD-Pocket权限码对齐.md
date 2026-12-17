# Pocket 权限码与服务端对齐

## §0 需求与验收

依照[权限方案](三组账号与权限/07-Pocket与服务端权限方案.md)及[既有角色目录规则](TDD-B端角色页收起未接入App的权限码.md)，本次只对齐已有能力，增加一个最小化的员工查询端点，不增加权限码或数据库列。

| 验收 | 要求 | 实现位置 |
|---|---|---|
| AC1 | Pocket 操作码均有服务端定义。已使用的七项进入可选集合，固定管理点继续保护 | BizPerms、MerchantRoleServiceImpl |
| AC2 | 保存角色不因组合显示项而额外授予其他能力，保留未编辑的原始点 | RemoteRolePermsSource |
| AC3 | 当前门店权限决定底栏、商品、收款和方案操作。无采购权限时只能浏览目录 | PermissionPolicy、PageIndex、PosNavHost、Mall、PayScreens |

### P0 增量验收

承接《三端角色权限功能对齐清单》和 08 代码导读。影响商家请求响应头、Pocket 权限缓存、业务路由、菜单和授权。无表结构变动，其他认证域不变。

| 验收 | 预期 | 落点 |
|---|---|---|
| P0.1 | 修改服务端常量后可重新生成客户端契约且能检测漂移 | BizPerms、生成脚本、PermCodes |
| P0.2 | 同一策略控制业务路由、菜单与按钮，撤权时退出受限页 | PermissionPolicy、页面权限表、Compose |
| P0.3 | 服务端有效权限版本变化或业务拒绝时重新拉取，切店丢弃迟到结果，明确拒绝清缓存 | BizContextFilter、ApiClient、PermissionSource |
| P0.4 | 无授权单核销链的敏感动作只允许本人持权。终端退款需在线有效授权，直接权限照常 | 服务端核销策略、Pocket 操作闸门 |

## §1 契约

GET /biz/role-perms 继续与已实现的功能点、模块注册表取交集。解除客户端未接入标记的码为 biz:order:create、biz:order:reprice、biz:invoice:tax-override、biz:booking:view、biz:booking:manage、pay:cash:receive、mch:pay:offline:record。可选不代表自动授予。PUT /ops/biz-role/points 保留该预置角色已有的发票设置和员工密码重设点，不能从无到有附加。角色预置与个人直授不做数据迁移。

GET /biz/context 的当前门店 perms、owner 决定操作权限。门店方案和设备条件继续独立判断。商城采购仍要求 biz:store:admin。员工密码重发使用 biz:staff:pwd-reset 或老板通配，不能由普通管理员码推断。临时授权不扩大为角色权限。

### AC4 店长密码协助

POST /biz/staff/password-target 使用 X-Store-No 和 biz:staff:pwd-reset，入参 employeeCode 为 4 到 8 位数字。仅返回本主体、本店合格在职门店型员工的 mchAccountNo、employeeCode、maskedName。本人、老板、跨店、任一店长、停用、全局账号及联系方式账号不可查，失败不返回员工资料。查找无写入，确认后使用既有 POST /biz/staff/temp-password 和 Idempotency-Key，服务端重新校验。仅在联网且具有权限时展示，切人切店清空。保留 /biz/staff 的完整管理权限要求。旧服务无查询能力时禁止回退全员列表。

## §2 实施顺序

P0 先补失败用例，再由 Java 权限定义生成 Kotlin 常量。商家业务响应携带 X-Permission-Version，内容为当前店有效权限的稳定摘要。Pocket 通过 context 同步版本，其他业务响应发现版本变化或拒绝时合并刷新，不重放写请求。旧服务缺少版本时仍按拒绝与定时刷新。集中定义页面和操作规则，限制无核销路径的授权。最后执行双仓测试及隔离模拟器员工走查。


1. 先测角色目录、预置保存、单一现金与扫码、只读及纯库存角色。
2. 修正服务端目录与预置角色保存，建立双仓码值核对。Pocket 角色保存避免从组合项展开全部权限。
3. 按当前上下文过滤功能和入口。核对采购详情、挂起后返回与切店后的状态。
4. 实现按工号查询与二次确认，覆盖正反向对象范围和前端请求。
5. 运行影响模块测试、构建及模拟器验证。不在共享库修改角色。

## §5 对账

AC1 对应 BizPermsTest 和预置角色保存测试。AC2 对应 RemoteRolePermsTest。AC3 对应 StoreTabPermissionTest 和操作条件测试。线上验收另核对当前商家的模块注册、功能点目录及实际会话，不能从模板推断个人最终授权。

AC4 由 PasswordTargetTest 和 Pocket 员工 API 测试覆盖。

### P0 增量验证

| 验收 | 测试和结果 |
|---|---|
| P0.1 | scripts/check-pocket-permissions.py 用临时目录修改一个权限码，检查失败，--generate 后字节一致。38 码对应 42 个功能项 |
| P0.2 | pageRulesCoverStockAndOrderSubpages、serverPolicyDeniesUnsupportedApprovalPaths 通过。[模拟器实测及截图](三组账号与权限/09-Pocket权限P0模拟器验收.md) |
| P0.3 | changesOnlyWithStoreOrEffectiveAccess、responseTracksSelectedStoreContext、permissionSignalsExcludeContextAndNeverReplayDeniedWrites、stalePermissionNoticeClosesAccessBeforeNetworkRetry、forbiddenEvictsUserAndOfflineStaffSnapshot 通过 |
| P0.4 | terminalApprovalRequiresOnlineGrantAndSameStaff、clerkDecode 通过。完整支付链未在共享环境执行 |

## §6 当前实现与复测

P0 已在本地实现。BizContext、BizContextFilter 负责权限版本。scripts/pocket-permissions.tsv 只维护 Java 和 Kotlin 标识符映射。生成命令为 python3 scripts/check-pocket-permissions.py --generate。客户端改动覆盖 ApiClient、BridgeModule、RemotePermContext、PermissionSource、StorePage、StoreTabs、导航图、业务页面及 PermissionGateController。无新增权限点或数据库列。未提交，按工作区文件核对。

本轮 Maven 认证模块定向输出为 Tests run: 7, Failures: 0, Errors: 0, Skipped: 0。Pocket 的 testDebugUnitTest 和 core/common、core/auth、core/network JVM 测试及非模拟后端 assembleDebug 复跑结果为 BUILD SUCCESSFUL in 42s，32 个模块 414 份 XML 合计 2136 项，失败、错误及跳过均为零。首次并发构建时存储压力测试 10837 ms 超过 10000 ms，单独重跑通过，未放宽阈值。API 清单校验通过。

### 前轮验证快照


[当前 42 项功能映射](三组账号与权限/Pocket当前权限映射.tsv)覆盖 38 个唯一服务端码。旧 41 项对照表记录调整前的测试，不能用来推断当前门店的具体授权。功能映射中的“任一”用于识别功能组，具体操作还受下表约束。

| 范围 | 展示和操作条件 |
|---|---|
| 角色编辑 | 取当前门店的角色目录。相同码的单品改价与整单折扣同步变化。收款汇总项只展示，现金与电子收款独立编辑。复制角色受可选目录和固定点限制 |
| 收银与订单 | 建单看 `biz:order:create`，订单看 `biz:order:view`，会员识别看 `biz:customer`。无收款能力时隐藏收款操作 |
| 支付方式 | 现金看 `pay:cash:receive`，电子方式看 `mch:pay:collect`，混合支付需要两者，其他收款还要 `mch:pay:offline:record` |
| 商品与班次 | 商品或库存权限可进入商品页。现金进出需本人直接持权。本班业绩需本人班次或订单查看 |
| 账号与采购 | 重发密码与全员管理分开。方案可以浏览，采购动作需 `biz:store:admin`。目前仅终端退款开放在线单次授权 |
| 切店 | 权限响应中的门店不匹配则拒绝使用。切到新店先清空旧角色列表，禁止用旧角色目录展示新店 |

2026-12-16 本地验证记录

- Android 模拟器使用独立演示包，测试数据只在临时构建中注入。仅建单、现金和本人班次的员工看到收银和我的，会员识别隐藏，20 元测试购物车只列现金，未付款。仅库存员工看到商品和我的，无收银、订单、现金进出及本班业绩。模拟店长看到收银、商品、订单、门店，可浏览方案，门店卡片无升级按钮。
- Pocket 9 个模块 1009 项测试通过，非模拟后端的 Debug 包构建通过，API 清单校验通过。服务端 14 项定向测试通过，含临时放入 merchant 测试集运行的 BizPermsTest。网关控制器与路由在 Maven 类路径下用 JDK 21 单独编译通过。完整网关构建受库存依赖版本和接口不匹配阻塞，未验证完整网关启动与鉴权链。
- 未部署到 81，未修改共享角色或员工密码。上线联调时先核对模块注册和功能点状态，再用真实门店分别检查角色保存、切店后的 context、员工刷新后显示、无权请求的返回结果及密码协助。独立模拟包不覆盖真实登录和密码重发。

两仓相邻时在 ai-shop 根目录执行以下命令。其他目录布局可指定 `--pocket /path/to/pocket`。脚本核对静态码值、功能引用与隐藏集合，未连接业务库。

```sh
python3 scripts/check-pocket-permissions.py --table docs/technical/三组账号与权限/Pocket当前权限映射.tsv
```
