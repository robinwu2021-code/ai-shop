# TDD-店主兼任技师绑定

状态：已实现（未部署）
关联：[美业-任务清单](美业-任务清单.md) §1.0 的 5.36、§7 第 7 条；[TDD-美业服务执行开工完工](TDD-美业服务执行开工完工.md)；[TDD-美业请假与停用技师](TDD-美业请假与停用技师.md)
代码基线：ai-shop `4452b50779`
创建：2026-12-23 · 最后更新：2026-12-23

一人店里店主就是技师。开工要用技师本人的登录账号，而后端不许把店主账号绑给技师，客人付完款就做不下去。用户已定：店主可以把自己的账号绑到本人那条技师记录，照常按本人开工、算业绩；不做「店主替别人开工」。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 店主账号能绑到本主体的一条人员记录，也能换绑、解绑 | `PersonnelServiceImpl#linkPersonnelAccount` |
| AC2 | 仍只有店主能操作；一个账号只绑一个人员；版本不对照旧拒绝 | 同上，原检查不动 |
| AC3 | 绑定后美业认得出店主是哪位技师：能看自己的任务、开工、完工、算业绩 | `PersonnelOperatorFactsPort`、`ServiceExecutionAccess`，都不用改 |
| AC4 | 没绑的店主照旧开不了工 | 同上 |
| AC5 | 停用、离职绑了店主的技师：人员停掉，店主账号不动，仍能登录、权限不变，结果里说明 | `PersonnelServiceImpl#changePersonnelStatus` |
| AC6 | 停用普通员工的技师：照旧连带停用账号 | 同上 |
| AC7 | 绑定、解绑不改变店主的权限和登录 | 不写账号表 |
| AC8 | 拒绝带原因，旧码不变 | `BizDetailedException`，见 §2 |
| AC9 | 人员列表看得出绑了哪个账号，不给手机和 Email | `PersonnelVO.account` |
| AC10 | 查得出可以绑的账号，含店主，去掉已绑的 | `GET /biz/staff` 加 `linkedPersonnel` |
| AC11 | 停用或离职的人员也能解绑，账号不会永远占着 | `linkPersonnelAccount` |
| AC12 | 店主移转后，绑定跟着账号走，新旧店主都不被误停 | 不改代码，见 §1 |

## §1 现状与影响面

绑定只有一列：`mch_personnel.mch_account_no`。读它的地方全部查过：

| 场景 | 店主绑了以后 | 处理 |
|---|---|---|
| 绑定 | 遇到店主账号直接回 10400 | **改**：放开 |
| 停用、离职 | 遇到店主账号直接拒绝，人员停不掉 | **改**：只停人员，账号不动，结果里说明 |
| 恢复在职 | 不动账号 | 不改。绑定还在，恢复后马上能开工 |
| 解绑、换绑 | 只改人员那一行，不碰账号、角色、会话 | 不改 |
| 离职后的占用 | 占用检查把离职人员也算在内，而离职人员又不许解绑：账号永远占着。员工账号可以换一个，店主只有一个，换不了 | **改**：解绑不再要求在职 |
| 调店、派到别的门店 | 绑定是主体级的，任职按门店。店主在当前门店有有效任职才算本人；没派到的门店开不了工，与员工相同 | 不改 |
| 开工认人 `PersonnelOperatorFactsPort` | 按账号号对，不看是不是店主。店主会话是登录人号，查询时换成本主体的账号号 | 不改 |
| 「做自己的服务任务」权限 `biz:service:task:self` | 判权限的 SQL 对店主一律放行，网关也是 | 不改，店主有这个权限 |
| 美业排班「我的」、任务单、售后提交 | 都经 `requireSelf` | 不改 |
| 通知 `personnelUserNos` | 店主已按登录人号投递；同一条里店主又是前台时只收一份 | 不改 |
| 员工列表里停用店主账号 | 照旧拒绝 | 不改 |
| 店主移转 | 账号号不变，绑定不动。原店主变普通员工，要授「技师」角色才能再开工；之后停用他会连带停账号。新店主若绑了技师，之后停用技师不再停他的账号 | 不改：每次按当时是不是店主判断 |
| 店主注销 | 账号停用，权限判定先拒绝 | 不改 |
| 美业业绩 | 按人员号算，不看账号 | 不改 |

不受影响：零售、餐饮代码；美业插件代码；收银员 PIN、打印、门店授权。

## §2 方案与计划

### 契约变更

不加接口、表、列、权限码、错误码，**没有要执行的脚本**。用到的三个接口（`GET /biz/personnel`、`POST /biz/personnel/account-links`、`POST /biz/personnel/status-changes`）和 `GET /biz/staff` 都已登记权限规则（`biz:store:admin`）。

加字段：

| 接口 | 字段 | 说明 |
|---|---|---|
| `GET /biz/personnel` 的每个人员 | `account` | `{accountNo, displayName, employeeCode, owner, status}`；没绑明确回 `null`，不省略。新建人员的返回同一个对象，也一样 |
| `POST /biz/personnel/status-changes` 返回 | `accountEffect` | `NONE` 没动账号；`DISABLED` 账号一起停了；`OWNER_KEPT` 绑的是店主，只停了人员。`accountDisabled` 含义不变 |
| `GET /biz/staff` 的每个账号 | `linkedPersonnel` | `{personnelNo, displayName, status, revision}`；没绑不出现。只有这个列表给，别的接口回员工时没有它，不代表没绑 |

`account` 不带手机和 Email。店主没设显示名时 `displayName` 为空，由 App 写「店主」。

拒绝原因放在错误响应的 `data.reason`，码不变：

| 码 | `reason` | 情形 |
|---|---|---|
| 10404 | `ACCOUNT_NOT_FOUND` | 账号不存在，或不是本主体的 |
| 10400 | `ACCOUNT_DISABLED` | 账号已停用 |
| 10409 | `ACCOUNT_LINKED_ELSEWHERE` | 已绑到别人；同时给 `linkedPersonnelNo`、`linkedPersonnelName` |
| 10409 | `PERSONNEL_SUSPENDED` | 人员已停用，先恢复 |
| 10409 | `PERSONNEL_LEFT` | 人员已离职 |
| 10409 | `REVISION_CHANGED` | 别人刚改过这位人员，重新查一次 |

### 行为

- **绑定**：账号要在本主体、在用、没被别人占着；人员要在职。店主与员工同一套规则。
- **解绑**（`accountNo` 为空）：不要求在职。
- **停用、离职**：绑的是员工，停人员也停账号；绑的是店主，只停人员。绑定保留，恢复后接着用；离职后要换人先解绑。
- 判断是不是店主时已锁住账号行，与店主移转互斥。

### 不另开「可绑账号」接口

`GET /biz/staff` 已回本主体全部账号，含店主，权限相同，只缺「绑给了谁」。加一个字段就够，不用登记新规则，也不用在正式环境执行脚本。

### 计划

| 步 | 内容 |
|---|---|
| 1 | TDD |
| 2 | 人员服务：放开绑定、停用分流、解绑不限在职、原因、列表带账号 |
| 3 | 员工列表带人员 |
| 4 | 宿主流程用例、美业店主开工用例 |
| 5 | 受影响用例、文档校验、回填 §5 §6 |

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-merchant …/service/impl/PersonnelServiceImpl.java` | 绑定、停用、列表 |
| 修改 | `shop-merchant …/service/impl/MerchantStaffServiceImpl.java` | `list` 带人员 |
| 修改 | `shop-merchant …/dto/PersonnelVO.java`、`PersonnelChangeVO.java`、`StaffVO.java` | 加字段 |
| 修改 | `shop-merchant …/entity/MchPersonnel.java` | 状态常量 |
| 修改 | `shop-merchant …/mapper/MerchantMappers.java` | 占用检查取出占用的人员 |
| 修改 | `shop-merchant …/api/biz/BizPersonnelController.java` | 注释 |
| 新增 | `shop-app …/scenario/OwnerTechnicianLinkFlowTest.java` | 真实接口走绑定、停用、登录、移转 |
| 新增 | `shop-app …/scenario/OwnerTechnicianBeautyIT.java` | 真实宿主加美业插件，绑定前后 |
| 新增 | `beauty-core …/scenario/OwnerTechnicianIT.java` | 店主会话开工、完工、算业绩 |

## §3 App 要怎么接

| 场景 | 怎么接 | 旧后端 |
|---|---|---|
| 人员列表显示绑了谁 | 用 `account`；`owner=true` 标「店主」 | 有 `account` 且为 `null` 是没绑；没有这个字段是后端旧，显示「读不到绑定状态」 |
| 选账号 | `GET /biz/staff`，留 `status=ACTIVE` 且没有 `linkedPersonnel` 的；`isOwner=true` 的就是店主 | 没有 `linkedPersonnel`：全列出来，选到已占用的由后端拒绝 |
| 绑定 | `POST /biz/personnel/account-links`：`personnelNo`、`expectedRevision`（取人员的 `revision`）、`accountNo`；请求头 `Idempotency-Key` | 绑店主回 10400，`data` 为空：提示后端还没更新 |
| 解绑 | 同上，`accountNo` 传 `null` | 停用、离职的人员回 10409 |
| 已绑到别人 | 按 `reason` 提示并写出 `linkedPersonnelName`。要改绑：从 `GET /biz/staff` 取那个账号的 `linkedPersonnel`，用它的 `personnelNo`、`revision` 先解绑 | 只有码，没有原因 |
| 停用、离职前的提示 | `account.owner=true` 时写「只停技师，店主仍可登录」；否则写「登录也会停」 | 绑了店主的停不掉 |
| 停用、离职后的提示 | 按 `accountEffect` | 看 `accountDisabled` |

绑定后不用重新登录。店主当前在哪家店，那家店就要有他的任职，否则仍开不了工（10403）。

## §5 对账三 · 实现 → 验证

2026-12-23，本机临时 MySQL 9.7.4。

| AC | 测试 |
|---|---|
| AC1、AC4、AC7、AC9 | `OwnerTechnicianLinkFlowTest#ownerLinksAndUnlinksHimself` |
| AC2、AC6、AC8、AC10 | `OwnerTechnicianLinkFlowTest#employeesKeepTheOldRulesAndRefusalsSayWhy` |
| AC3 认得出店主 | `OwnerTechnicianLinkFlowTest#ownerLinksAndUnlinksHimself`；加美业插件：`OwnerTechnicianBeautyIT#ownerReachesHisTasksOnlyWhileLinkedToAnActiveTechnician` |
| AC3 开工、完工、算业绩 | `OwnerTechnicianIT#linkedOwnerStartsAndCompletesHisOwnTaskAndItCountsForHim` |
| AC5 | `OwnerTechnicianLinkFlowTest#suspendingTheOwnerTechnicianKeepsTheOwnerSignedIn`（停用后重新登录）、`#ownerRelinksAfterHisRecordLeft` |
| AC11 | `OwnerTechnicianLinkFlowTest#ownerRelinksAfterHisRecordLeft` |
| AC12 | `OwnerTechnicianLinkFlowTest#transferKeepsLinksAndJudgesTheOwnerOfTheDay` |

AC3 分两段验证：真实绑定到美业认出本人，在宿主用例里；开工到算业绩，在美业用例里，认人端口是受控替身。没有一条用例把两段串在一起。

| 范围 | 结果 |
|---|---|
| 新用例 7 条（宿主 6、美业 1） | 通过 |
| 受影响旧用例：`PersonnelFactsPersistenceIT` 18、`MerchantStaffLoginRulesFlowTest` 3、`shop-merchant` 单元测试 13、美业任务与排班 16 | 通过 |
| `BizEndpointPermTest` 13、`PlatformTableAccessTest` 1 | 通过 |
| `ArchitectureTest` 36 | 4 条失败、1 条跳过，失败的都是带行业插件时的老红 |
| `StoreOnlyStaffFlowTest` 11 | 2 条失败（店长重设密码、改员工编号回 70006），改动前的基线上同样失败 |
| `PersonnelControllerTest` 3 | 3 条失败（测试上下文缺 `apiActionGuard`），改动前的基线上同样失败 |

没跑：`PersonnelMaintenanceIT`、`PersonnelOperatorFactsIT`，它们还按已并掉的 `mch_personnel_account` 等旧表写。没在 App 真机上验证。

## §6 对账二 · 设计 → 实现

改动文件与 §2 模块设计一致。`MerchantMappers.java` 的占用检查由只数条数改为取出占用的人员，用来回 `linkedPersonnelName`，锁的范围不变。生成的词条与常量清单一并更新。
