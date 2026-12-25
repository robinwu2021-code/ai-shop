# TDD-美业过敏提醒

状态：已确认（§7），已实现（§6），没有合并、没有部署
档位：1（新增一张行业库的表、三个接口；不加权限码）
关联：[美业-任务清单](美业-任务清单.md) 5.17、[TDD-美业核心流程补齐-第二批](TDD-美业核心流程补齐-第二批.md) §4、[TDD-散客登记迁行业库](TDD-散客登记迁行业库.md)、[TDD-美业通知提醒与单据打印](TDD-美业通知提醒与单据打印.md)
代码基线：ai-shop `e05eec9e54`、Pocket `origin/main@e8ddaa09`
创建：2026-12-24 · 最后更新：2026-12-24

店员问到顾客对什么过敏，记一段文字；下次做服务时，看得到这张单的人和做这位顾客的技师都看得到。顾客要求就删。

**这份设计取代「第二批」§4 里 5.17 的方案**。两处不同：原来想在三个返回里各加一个 `serviceNotice` 字段，现在前台改用单独的接口读（原因见 §2.3）；原来没写散客下次来会换号，§1.3 补上。

## §0 对账一 · 需求 → 设计

没有对应的 PRD，验收标准写在这里。

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 一位顾客在一个主体里只有一段文字，最多 200 字 | 新表 `bty_customer_allergy`，V13 |
| AC2 | 看得到这张单的人，在签到页、服务单上看得到；关单后不再给，只有「顾客资料」权限的人还能查 | `customer-allergy/get`；`AppointmentAccess#merchant` |
| AC3 | 做这位顾客的技师，在自己的任务上看得到；换给别人、做完后就看不到 | `service-task/mine`；`ServiceTaskWorkflowServiceImpl#assigned` |
| AC4 | 有「顾客资料」权限的人能填、改、删；技师做着时能填、改，不能删 | `customer-allergy/save`、`/delete` |
| AC5 | 「没有纪录」「没登记顾客」「读取失败」分得开，任何一种都不写成「無過敏」 | 返回的 `state`；Pocket 文案 |
| AC6 | 散客认成会员时跟着走；两边都有时两段都留，不丢字 | 认领的那个事务里合并 |
| AC7 | 别的主体、别的门店的单，读写都当作不存在 | `BookingStoreScope`、按主体加门店取单 |
| AC8 | 日志、审计、通知、打印件、快照、请求记录里都没有这段文字 | §2.5、§2.6 |
| AC9 | 删除是真的删掉那一行，不是打标记 | Mapper 的物理删除 |
| AC10 | 两个人同时改，后存的那个被拒绝并重新读，不会悄悄盖掉 | `expectedRevision` |
| AC11 | 旧后端配新 App、新后端配旧 App 都能用 | §2.7 |

**不做**：偏好、肤质、护理记录、前后照片；按条目管理过敏原；顾客自己填写或查看；按过敏原自动拦下某项服务；记录谁看过。

## §1 现状与影响面

### 1.1 后端：没有地方存

美业核心 = `backend-plugins/shop-industry-beauty/beauty-core/src/main/java/ai/neargo/shop/beauty/`。

| 位置 | 现在怎样 |
|---|---|
| 美业核心 `port/BeautyPrintSourceFactsPortImpl.java` 的 `notes()` | 单据上的 `safetyNotice` 取自**服务项目**的注意事项（`taskSnapshot().notes()`），与顾客无关 |
| 同文件的 `NO_NOTES` | 项目没写注意事项时印「無特別註記，施作前請再向顧客確認過敏與禁忌」 |
| `backend/print/print-core/src/main/resources/print/print-scene-examples.json` | 样例写「染劑過敏，請先試敏」。只是样例，实际单据没有顾客的过敏 |
| `CustomerBriefVO`、`WorkOrderDetailVO`、`ServiceTaskWorkflowService.MyTask` | 都没有过敏字段 |
| 会员表的商家备注 `MbrMember.remark` | 通用备注，认不出哪句是过敏 |
| 设计稿里的 `mbr_customer_profile`、`bty_customer_profile`、`bty_care_note` | 只在文档里，代码和迁移都没有 |

### 1.2 Pocket：正式包为什么永远不显示

路径省略 `android/feature/beauty/src/main/kotlin/ai/neargo/pos/feature/beauty/`。

| 页 | 代码 | 画面 |
|---|---|---|
| B01 预约看板 | `AppointmentScreens.kt:208` | 把备注、偏好、过敏拼成一段，放在预约卡片上 |
| B04 签到 | `AppointmentScreens.kt:609` | 警示条 |
| B02 服务中 | `ServiceOrderScreens.kt:204` | 警示条 |
| B21 顾客档案 | `CustomerScreens.kt:195` | 「過敏、禁忌」一行，空的写「無」 |

「我的服務任務」（M14）和「我的今天」（B23）没有这一项；B23 的原型和页面总表说有，代码里没有。

正式包有三道原因，要一起解决：

1. **没有数据**：`RemoteBeauty.kt` 的 `toCustomer()` 从会员接口组顾客资料，从不填 `allergy`，一直是空字符串。
2. **整块收起**：`RemoteBeauty.kt:158` 的 `fullProfile` 固定为 `false`，B21 只显示一句「要等後台…」。只有调试包的 `FakeBeautyRepository` 有假数据。
3. **认不到人**：B04、B02 要先有 `memberNo` 才去读顾客。正式包的 `memberNo` 只来自**这台机器自己记的**预约（`RemoteBeauty.kt` 的 `people`）。别台机器约的、顾客自己约的、散客，都读不到。所以只补会员接口不够，必须**按预约号**查。

### 1.3 顾客怎么认

| 顾客 | 单上记的身份 | 说明 |
|---|---|---|
| 会员 | 预约 `customer_ref`；工单 `identity_kind=USER`、`identity_ref=`用户号 | `ReceptionIdentity#customerMember` 把会员号换成用户号 |
| 散客 | 预约 `guest_ref`；工单 `GUEST` 加散客号 | 登记在 `ind_guest_registration`，归一家门店 |
| 认领后的散客 | 单上**仍是**散客号，`claimed_user_no` 指向账号 | `ReceptionIdentity#recorded` 换成当前身份 |
| 没登记的 | 占位号 `BTG…` | `ReceptionIdentity#anonymous`，不是一个人 |

**两个限制，要先知道：**

- **散客每次登记都是新号。** `GuestRegistrationStore#draft` 每次取新的散客号，电话是加密存的，不按电话找旧的。所以没认成会员的散客，**下次再来看不到上次填的**，要重新问。
- **没有顾客账号的会员填不了。** 柜台直接登记的会员没有用户号，预约也只能按散客开（任务 5.44，正式库 5 位会员有 4 位是这类，用户已定先不做）。这类顾客能在当次的预约上填，同样跟不到下次。

结账时才选会员的，单上的身份仍是散客，不会因为结账就跟到会员名下。

### 1.4 不受影响

零售、餐饮、支付、会员库、交易库；开单、开工、结账、售后的规则；打印模板与场景；B 端 `b-app`、顾客网页。

## §2 方案

### 2.1 按谁存

**主体 + 当前身份**（`USER` + 用户号，或 `GUEST` + 散客号）。

- **按主体，不按门店**：过敏在哪家分店都一样，换店就看不到反而危险。读取仍要先看得到本店的单或本主体的会员，不会变成全主体名单。散客号本来就只属于一家店。
- 不跨主体。品牌共享会员也不共享这段文字。
- 端上**只传预约号、会员号或任务号**，身份由后端换算，不接受端上传用户号或散客号。

**认领时合并**：在 `GuestRegistrationServiceImpl#finish` 的同一个事务里做，登记行这时已锁住。

| 散客名下 | 账号名下 | 结果 |
|---|---|---|
| 有 | 没有 | 移到账号名下 |
| 没有 | 有 | 不动 |
| 有 | 有，一样 | 留账号的，删散客的 |
| 有 | 有，不一样 | 账号的在前、散客的在后，换行接在一起，删散客的。**超过 200 字也整段留着**，下次修改时才要求缩短 |

不自动挑一段，也不按时间取新：丢掉一句的后果比多看一句严重。同一次认领重复执行，散客那行已经不在，结果不变。

保存散客的内容时，先锁登记行再换算一次身份，避免刚好同时认领而写到旧号上。读取时如果账号名下没有、原散客号下还有（退回旧包期间认领的），也取出来显示，下次保存时并过去。

### 2.2 库表：V13

文件 `beauty-core/src/main/resources/db/industry/beauty/V13__customer_allergy.sql`，库 `n_industry`。

```sql
CREATE TABLE IF NOT EXISTS `bty_customer_allergy` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体',
  `identity_kind` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '顾客身份：USER 账号、GUEST 散客',
  `identity_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '用户号或散客号',
  `content_cipher` text CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '过敏提醒密文（AES-GCM），不存明文',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '第一次填的人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '最后改的人',
  `version` bigint NOT NULL DEFAULT '1' COMMENT '版本，每改一次加一',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '固定为 0：删除是删掉整行，不打标记',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_customer_allergy_identity` (`tenant_no`, `entity_no`, `identity_kind`, `identity_ref`),
  CONSTRAINT `ck_bty_customer_allergy_kind` CHECK (`identity_kind` IN ('USER', 'GUEST'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='顾客的过敏提醒，一位顾客在一个主体里一行';
```

- **加密**：沿用 `GuestCredentialCrypto` 和已有的密钥 `shop.member.guest.credential-key`，用途另写 `allergy`，不加配置。密文绑定身份，合并时要解开重新加密，不能用 SQL 直接改号。密钥没配或换掉时，只有过敏提醒读写失败，不影响开单。
- **为什么不放现有的表**：`ind_guest_registration` 只有散客；工单、预约是一次一张，放进去就要逐张找、逐张删；会员库按用户的约定不放行业资料。
- `MEMORY.md` 要求新增表先经用户同意，并更新数据库清单。

**先后依赖**（核对日期 2026-12-24）：

| 迁移 | 正式库 | 与 V13 的关系 |
|---|---|---|
| V2–V8、V11、V12 | 已执行 | 无 |
| V9、V10 | **没有执行**，等首店包跑稳后逐步另批 | 不改这张表。V13 先于或后于它们都行 |
| V13 | 新增 | **必须在换包之前**：`BeautyIndustrySchemaCheck` 启动时核对，少这张表新包起不来。旧包不认识它，照跑 |

V13 是目前 `origin/v2` 和各美业工作树里第一个没用的号；旧分支上的 V13–V17 属于已退役的那套序列。自助付款、库表收尾也在并行，**合并时谁先进谁占号**，后合的顺延。

正式库没有迁移历史表，由人手工执行，不会因为跳过 V9、V10 而报错。以后若打开 Flyway，V9、V10 要先补齐或记进基线。

退回旧包：表留着即可，不用删。

### 2.3 接口

前缀 `/biz/x/beauty`，路径不放编号。门店从请求头取，照旧先过 `BookingStoreScope`。

| 方法 | 路径 | 参数 |
|---|---|---|
| GET | `/customer-allergy/get` | `appointmentNo`、`memberNo` 恰好一个 |
| POST | `/customer-allergy/save` | 对象、`text`（去掉首尾空白后 1–200 字）、`expectedRevision`（没有时传 0）、`consent`（第一次填必须为 `true`） |
| POST | `/customer-allergy/delete` | `appointmentNo`、`memberNo` 恰好一个，加 `expectedRevision` |

`save` 的对象是三选一：`appointmentNo`、`memberNo`，或技师用的 `workOrderNo` 加 `taskNo`。

三个接口都返回同一个对象：

```json
{ "state": "RECORDED", "text": "對染髮劑過敏", "revision": 3, "updatedAt": "2026-12-24T06:00:00Z", "updatedByName": "王店長", "canEdit": true, "canDelete": true }
```

| `state` | 意思 | 端上怎么写 |
|---|---|---|
| `RECORDED` | 有纪录 | 显示文字 |
| `NONE` | 没人填过，或已删除 | 「沒有過敏紀錄，施作前請詢問顧客」 |
| `UNREGISTERED` | 这笔预约没登记顾客，或会员没有顾客账号，存不了 | 「先登記顧客才能填寫過敏提醒，施作前請詢問顧客」 |

其余字段没有就不给。查不到姓名时不给 `updatedByName`。版本不对回 10409，端上重新读。

**技师的任务清单** `GET /service-task/mine`：`MyTask` 加一个 `allergy`，内容同上，多一种 `UNAVAILABLE`（解不开或读失败）。清单不能因为一段提醒读不到就打不开，但**必须说读不到**，不能当成没有。

**为什么不直接放进预约详情和服务单**：`WorkOrderDetailVO` 是开工、换人、加项等十来个写接口共用的返回，顾客看自己的服务单也从它转出来；预约、接待的结果又会被存成快照。放进去就要逐处确认没有被存下来，以后加字段的人也容易漏。单独一个接口只有一处读、一处判权限。`MyTask` 只有一个只读接口在用，也不落库，所以直接加。

独立部署的美业（`beauty-server`）没接这三个接口，回「暂时不可用」。现在用的是内嵌部署。

### 2.4 权限：不加新码

| 谁 | 看 | 填、改 | 删 |
|---|---|---|---|
| 有 `biz:customer`（顾客资料） | 按会员随时；按预约要同时看得到那张单，关单后也行 | 可以 | 可以 |
| 只有 `biz:booking:view` 或 `biz:booking:manage` | 预约是已确认、已到店、服务中时；关单、取消、爽约后不给 | 不行 | 不行 |
| 技师，`biz:service:task:self` | 本人还没做完的任务 | 同左 | 不行 |
| 其他店员 | 不行 | 不行 | 不行 |
| 顾客、运营端 | 没有接口 | — | — |

- 第二行的人看得到提醒，但仍看不到顾客姓名和电话。这是「看得到这张单的人能看」的直接结果，见 §7 第 2 条。
- 店主本来就有全部权限；店主兼技师时两条都成立。

**怎样算「做这位顾客的技师」**：直接用现在开工、完工的判断，不另立一套。登录账号绑着一条在本店有效任职的人员记录（`ServiceExecutionAccess#requireSelf`），**并且**这项任务现在派给他（`ServiceTaskWorkflowServiceImpl#assigned`），**并且**任务还没做完（待开工、服务中、暂停）。

| 情形 | 看得到吗 |
|---|---|
| 预约派了他，顾客还没到店、没开服务单 | 看不到。任务在开单时才有 |
| 开了单，还没开工 | 看得到，动手前正需要 |
| 换给别人 | 原来的马上看不到，接手的马上看得到 |
| 一张单几位技师分着做 | 各自没做完时都看得到 |
| 做完、提前结束 | 看不到。要处理不适，由有顾客资料权限的人查 |
| 免费补做 | 那是一张新单，按新单算 |

已经看过的人画面上可能还留着，重新读取才会消失。

### 2.5 审计、日志、通知

- `BeautyAudit.Action` 加两个：`ALLERGY_SAVE`「改過敏提醒」、`ALLERGY_DELETE`「刪除過敏提醒」。存下来是 `BEAUTY_ALLERGY_SAVE`、`BEAUTY_ALLERGY_DELETE`，不超过 32 位，不受任务 6.6 影响。
- 只记谁、何时、对哪位顾客。目标是预约号或工单号；从会员页改的记会员号。快照只放编号和版本，**不放文字、字数、改前改后**。合并跟着原来的「散客認成會員」那条，不另记。
- 不记谁看过。
- 日志：入参被拒时，`GlobalExceptionHandler` 只记路径和字段名，不记值，能直接用。新的请求、返回对象和实体的 `toString()` 都写成 `[REDACTED]`，写法同 `CustomerBriefVO`。
- 防重：只比对 `expectedRevision`，不收 `Idempotency-Key`，也就不存请求内容。没收到结果又重送的会得到 10409，重新读一次就看得到已经存好。
- 不发任何通知，推送、站内信都不带。

### 2.6 打印、快照，以及删除后还剩什么

**单据上不印。** 纸会留在台面、被别人拿走；打印中心又把内容存进 `prn_job.payload_snapshot` 供补打，顾客要求删除时删不干净。

但有一句要改：现在项目没有注意事项时印「無**特別註記**…」，顾客明明有过敏纪录时会让技师放心。改成**不管有没有纪录都印同一句**，不泄露有没有：

> 施作前請看手機上的過敏提醒，並再向顧客確認

项目自己有注意事项的，这句接在后面。单据号含内容摘要，所以换包后旧工单再印会算新的一张，不算补打。

两份旧文档写着「过敏提醒必在票面」（[TDD-打印域](design/TDD-打印域-方案与规格.md) §四、§六，[TDD-美业包-场景与工作流](design/TDD-美业包-场景与工作流.md)），与 [多端功能矩阵](../requirements/美业系统-多端功能矩阵.md) 的「不默认打印过敏史」相反。前两份已按不印改。

**删除后**：

| 地方 | 还有吗 |
|---|---|
| `bty_customer_allergy` | 没有，整行删掉 |
| 预约修订、工单与任务快照、接待操作、送审 | 从来没写进去 |
| 打印任务与单据 | 从来没写进去 |
| 审计 | 有「谁在何时改过、删过」，没有内容 |
| 数据库备份、binlog | **有密文**，到它们自己过期为止。从旧备份恢复后，要把之后删过的再删一次 |
| Pocket | 只在内存里，不写进离线资料和草稿；离开页面就没有。网络日志（`ApiClient.kt`）失败时只记路径和错误码 |
| 店员手写在别处的 | **管不到**：会员备注、售后原因、接待异常备注都是随手填的 |

`BaseEntity.deleted` 带 `@TableLogic`，框架自带的删除只会打标记，所以 Mapper 要自己写 `DELETE`。先例见 `BeautyMappers` 里删 `bty_reception_operation` 的那条。

账号注销（`UserServiceImpl#deregisterAccount`）现在不通知行业插件，这一行会留着，见 §7 第 8 条。

### 2.7 Pocket 画面

文案用繁体。四处看，一处改。

```
B04 簽到 / B02 服務中（顧客卡片下面）
┌──────────────────────────────┐
│ ⚠ 過敏：對染髮劑過敏            修改 │   有紀錄：警示色
└──────────────────────────────┘
┌──────────────────────────────┐
│ 沒有過敏紀錄，施作前請詢問顧客   填寫 │   沒有紀錄：一般色
└──────────────────────────────┘
┌──────────────────────────────┐
│ 過敏提醒讀取失敗，請先詢問顧客   重試 │   讀取失敗：警示色
└──────────────────────────────┘

M14 我的服務任務（每張任務卡，在「已超時」那些提醒的上面）
┌──────────────────────────────┐
│ 剪髮＋染髮                          │
│ 14:00–15:30 · 王** · 待開工         │
│ ⚠ 過敏：對染髮劑過敏                │
│ [開工]  [換技師]  [過敏提醒]         │
└──────────────────────────────┘

B35 過敏提醒（新頁，四處共用）
┌──────────────────────────────┐
│ ‹ 過敏提醒                          │
│ 顧客：王小美                        │
│ ┌──────────────────────────┐ │
│ │ 對染髮劑過敏                  │ │
│ └──────────────────────────┘ │
│ 只寫過敏與禁忌，不要寫病歷   6 / 200 │
│ ☐ 已告知顧客用途，顧客同意記錄       │   第一次填寫才有
│ 王店長 · 12/24 14:00 更新            │
│ [刪除]                      [儲存]  │   沒有刪除權限的不顯示
└──────────────────────────────┘
刪除確認：「刪除這位顧客的過敏提醒？刪除後無法恢復。」
```

| 页 | 看 | 填、改 | 说明 |
|---|---|---|---|
| B04 签到 | ✓ | ✓ | 按预约号查，不再靠 `memberNo` |
| B02 服务中 | ✓ | ✓ | 同上 |
| M14 我的服务任务 | ✓ | ✓ | 经 `BeautyStaffTasks` 的 `alerts` 与 `links`，员工模块不用认识过敏 |
| B21 顾客档案 | ✓ | ✓ | 只放开这一行，`fullProfile` 不动。会员没有顾客账号时写「這位會員還沒有顧客帳號，請在預約或服務單上填寫」 |
| B01 看板 | ✗ | ✗ | **去掉 `AppointmentScreens.kt:208` 里的 `it.allergy`**：看板摆在柜台，旁人看得到 |
| B03 服务单详情、B23 我的今天 | ✗ | ✗ | 前者多是做完后看；后者的接口不给顾客资料 |

- B21 空着时现在写「無」，改成「沒有紀錄」：没问过不等于不过敏。
- 旧后端回 404 时 B04、B02、B21 整块不显示（实际多半回 10500，见 §6）；M14 没有 `allergy` 字段也不显示。旧 App 不认识新字段，照旧。
- 离线时写「離線中，讀不到過敏提醒，請先詢問顧客」，不显示上次的内容。

### 2.8 顾客网页预约：首版不收

- **还没登录就问健康资料不合适**：顾客到确认预约才登录，填到一半离开的资料没有归属。
- **收了就要能自己看、改、删**，还要用途说明和同意纪录；首版没有「我的资料」页。
- **不能当作店里已经知道**：顾客填了、店里没看，比没填更危险。

首版页面也不要放备注栏引导顾客写过敏。

以后要接：顾客端另做 `/mp` 的读、写、删三个接口，只认登录的本人，按预约的主体写进同一张表的 `USER` 那行，表不用改。要先定三件事：同意文案、店员写的顾客看不看得到、两边改不一样时听谁的。

### 2.9 计划：改哪些文件

一次一项，后一项依赖前一项；B1–B4 可以一起合入。

| # | 做什么 | 主要文件 |
|---|---|---|
| B1 | 表、实体、Mapper、登记 | V13；新 `entity/BtyCustomerAllergy`；`BeautyMappers`、`BeautyIndustryTables`、`BeautyDataScopeRegistration`；测试库 `db/n_industry/V1__industry_design.sql`；数据库清单 |
| B2 | 读写删与权限 | 新 `policy/CustomerAllergyStore`、`service/impl/CustomerAllergyServiceImpl`、`BizCustomerAllergyController`、对应 DTO；`BeautyAudit` |
| B3 | 认领合并 | `GuestRegistrationServiceImpl#finish`、`GuestRegistrationStore` |
| B4 | 技师任务带提醒；改单据那句话 | `ServiceTaskWorkflowServiceImpl#myTasks`、`ServiceTaskWorkflowService.MyTask`；`BeautyPrintSourceFactsPortImpl` |
| P1 | Pocket 读写与 B35 | `BeautyData.kt`、`RemoteBeauty.kt`、新 `CustomerAllergy.kt` |
| P2 | Pocket 四处显示，看板去掉 | `AppointmentScreens.kt`、`ServiceOrderScreens.kt`、`CustomerScreens.kt`、`ServiceTasks.kt`、`BeautyGlue.kt` |
| D1 | 文档 | 两份打印旧文档、接口清单、库表清单、功能清单、B 端网关接口清单 |

上线：备份 → 执行 V13 → 换后端 → 发 Pocket。每步单独批准。不进首店包。

## §5 对账三 · 实现 → 需求（测试）

后端接在本机 MySQL 上跑，只跑相关的类；Pocket 跑 `feature/beauty` 相关的类。实际写在哪、跑没跑见 §6。

| AC | 测试 |
|---|---|
| AC1、AC9、AC10 | `CustomerAllergyIT`：200 字存得下、201 字拒绝；一位顾客存两次仍一行；删除后直接查表是 0 行；旧版本保存回 10409 |
| AC2、AC4、AC7 | `CustomerAllergyIT`：四种权限各走一遍读、写、删；关单、取消、爽约后只有预约权限的读不到；别店、别主体的单回 404 |
| AC3 | `ServiceTaskHandoverIT` 加用例：换人后原技师没有、接手的有；做完后读和写都拒绝 |
| AC5 | `CustomerAllergyIT` 三种 `state`；`ServiceTaskWorkflowIT`：密文坏掉时清单照常打开，那一项是 `UNAVAILABLE` |
| AC6 | `GuestClaimReceiptIT` 加用例：四种合并；合并后超过 200 字不丢；重复认领结果不变；认领和保存同时发生，不留在旧散客号下 |
| AC8 | `CustomerAllergyIT`：用一段特别的文字走完预约到关单，再查行业库所有文本与 JSON 列，除密文外找不到；`BeautyAuditTest`、`BeautyPrintSourceFactsPortImplTest`：审计和三种单据里没有 |
| AC11 | `RemoteBeautyTest`：404 时整块不显示，读取失败时显示重试；`ServiceTasksTest`：没有 `allergy` 字段照旧 |
| V13 | `BeautySchemaMigrationIT`：可以重跑；在 V9、V10 之前手工执行也成立；没执行时新包拒绝启动 |
| 接口形状 | `BeautyNoIdPathTest`、`BeautyArchitectureTest` |

真机要看：B04、B02、M14 三处都看得到；换技师后原来那台重新读取就没有；打一张任务单，确认没有内容。

## §6 对账二 · 设计 → 实现

2026-12-24 实现，后端与 Pocket 各在自己的分支上，没有合并、没有部署。

| 设计 | 代码 |
|---|---|
| V13、实体、登记 | `V13__customer_allergy.sql`、`BtyCustomerAllergy`、`BeautyMappers.CustomerAllergyMapper`、`BeautyIndustryTables`、`BeautyDataScopeRegistration`、`BeautySchemaCheck`（要求 V13） |
| 存取、加密、合并 | `policy/CustomerAllergyStore`；散客号换账号在 `GuestRegistrationStore#owners`、`#lockedOwner` |
| 接口与权限 | `BizCustomerAllergyController`、`CustomerAllergyServiceImpl` |
| 认领合并 | `GuestRegistrationServiceImpl#finish` |
| 技师任务 | `ServiceTaskWorkflowServiceImpl#myTasks`，`MyTask.allergy` |
| 审计 | `BeautyAudit.Action` 的 `ALLERGY_SAVE`、`ALLERGY_DELETE` |
| 单据那句话 | `BeautyPrintSourceFactsPortImpl#notes` |
| Pocket | `CustomerAllergy.kt`（读写、提示条、B35）；B04、B02、B21、M14 接上，B01 去掉；`BeautyGlue.kt` |

**与设计不同的地方**

- 会员没有顾客账号时，`get` 回 `UNREGISTERED`，不报错；`save` 回 10409。
- 认领时散客的提醒解不开（密钥换过），认领整个失败、可以重试，不丢内容。
- 旧后端不回 404：ai-shop 把未知路径收成 10500，Pocket 分不出是不是旧后端，会显示「過敏提醒讀取失敗，請先詢問顧客」。所以**先换后端再发 Pocket**。真回 404、405 时照设计不显示。
- 没有权限看时（10403），B04、B02、B21 也整条不显示。
- M14 没有纪录、没有登记顾客时，写在任务说明那一行，不占提醒条。
- Pocket 的读写没放进 `BeautyData.kt`、`RemoteBeauty.kt`，都在新文件里；`BeautyCustomer.allergy` 去掉，只留一个来源。
- 换人与密文坏掉的用例写在 `CustomerAllergyIT#technicianSeesOnlyTheTaskInHand`，没有另加到 `ServiceTaskHandoverIT`、`ServiceTaskWorkflowIT`；三种单据里没有过敏内容，靠单据只读项目注意事项，加 `BeautyPrintSourceFactsPortImplTest` 固定那句话。

**跑过的**：`CustomerAllergyIT` 5 条、`GuestClaimReceiptIT` 11 条、`BeautySchemaMigrationIT` 7 条、受影响的其他真库用例，本机 MySQL 全过；美业四个模块的 `*Test` 全过（跳过 1 条）。宿主装上美业插件后能启动、「我的任务」读得到：`OwnerTechnicianBeautyIT`、`BeautyReceptionIdentityIT` 5 条全过。Pocket `CustomerAllergyTest`、`ReceptionUiTest`、`BeautyStaffTasksTest` 等相关类全过。

**没跑的**：Pocket 接真后端；真机；打一张真的任务单。

## §7 用户已定

2026-12-24 用户答「按建議做」，10 条都照建议：

| # | 问题 | 定了 |
|---|---|---|
| 1 | 存不存 | 存。一位顾客一段文字，最多 200 字，顾客要求就删，不另设期限 |
| 2 | 只能看预约、看不到顾客姓名的店员 | 能看，直到关单 |
| 3 | 技师能不能填和改 | 能，只限手上没做完的那一项；不能删 |
| 4 | 技师做完后还能不能看 | 不能。顾客回来说不舒服，由店主或前台查 |
| 5 | 同一主体的几家分店 | 共用 |
| 6 | 散客下次来是新的一位，看不到上次填的 | 先接受，提醒店员请他加入会员 |
| 7 | 第一次填要不要勾「已告知顧客，顧客同意」 | 要。同意的写法、要不要书面，**上线前先问法务**：这份设计没有做法律判断。文案只有一处：Pocket 词条 `beauty_allergy_consent`（四种语言） |
| 8 | 顾客注销账号时要不要自动删 | 要，但另排：要在公共模块加一个口子。补上之前，由店里手工删 |
| 9 | 单据上印不印 | 不印，只印一句固定的 |
| 10 | 新增表 `bty_customer_allergy`（行业库） | 同意 |

## §8 没查清的

- 没有连正式库。V2–V8、V11、V12 已执行，V9、V10 没执行，都引自[任务清单](美业-任务清单.md) §5 和[执行单](../../deploy/ume/beauty-next-release/README.md)。
- 现在线上的「店长」有没有 `biz:customer`，仓库里两处不一样：`deploy/ume/n-base-four-domains/05-seed-biz-roles.sql` 有，`db/n_base/V7__role_catalog.sql` 的店长模板没有。没有的话店长填不了，上线前要查。前台接待有（`V9__receptionist_front_desk_perms.sql`），但还没发布。
- 数据库备份和 binlog 各留多久，没有找到规定。它决定删除后密文最久还在多久。
- 顾客注销或退会后，会员页还能不能打开没有验证。打不开时，从他的旧预约仍能删。
