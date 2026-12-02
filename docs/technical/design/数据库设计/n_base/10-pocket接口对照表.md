# pocket 接口对照表（交给 pocket 的版本）

状态：**草稿 · 服务端部署到 166 并冒烟通过后再交给 pocket**（2026-12-02 用户定）。逐条：[`10-pocket接口对照表.tsv`](10-pocket接口对照表.tsv)（99 条，来自 pocket Android 代码与文档的全部调用）。
依据：[09 API 设计](09-API设计.md) §0.6（路径不放编号）、§1–§6。

## 一句话

路径里的编号全部拿掉：**GET 放查询串，写操作放 JSON body**；编号前的复数名改单数（`/biz/stores/{storeNo}/context` → `GET /biz/store/context?storeNo=`）。门店、主体可以不传，服务端取 `X-Store-No` / `X-Entity-No`；连锁取 `X-Chain-No`，不带取当前门店所在连锁。

## 交付节奏

1. 服务端发布：新路径上线；pocket 已接的旧路径保留为**弃用别名**，行为与新路径一致。
2. 166 冒烟通过 → 本表交给 pocket（状态改「已交付」，记日期与 pocket 侧版本）。
3. pocket 按本表改完并发版。
4. 观察期后服务端删除旧路径别名（另记日期）。

## 总数

| 变化 | 条数 | pocket 要做什么 |
|---|---:|---|
| 改路径（含改名） | 28 | 换路径，编号挪到查询串 / body |
| 新接口 | 10 | 连锁、切店等，按本表接 |
| 加字段 / 服务端修正 / 已有 | 12 | 读新字段；三处现有缺陷由服务端修（见下） |
| 不变 | 17 | 无 |
| 不改（不在本次四域）/ 不做 | 32 | 无（PIN、技师、进件、套餐、旧登录） |

## 一、改路径（28）

| 模块 | pocket 状态 | 旧 | 新 | 参数怎么传 | 说明 |
|---|---|---|---|---|---|
| 主体 | 已接 | `GET /biz/entities/create-results/{requestNo}` | `GET /biz/entity/create-result` | requestNo 查询串 |  |
| 主体 | 已接 | `GET /biz/entities/{entityNo}/profile-template` | `GET /biz/entity/profile-template` | entityNo 查询串 |  |
| 主体 | 已接 | `GET /biz/entities/{entityNo}/profile-draft` | `GET /biz/entity/profile-draft` | entityNo 查询串 |  |
| 主体 | 已接 | `POST /biz/entities/{entityNo}/profile-draft` | `POST /biz/entity/profile-draft` | entityNo 进 body |  |
| 主体 | 已接 | `POST /biz/entities/{entityNo}/files` | `POST /biz/entity/files` | entityNo 作 multipart 表单字段 |  |
| 主体 | 已接 | `GET /biz/entities/{entityNo}/commands/{requestNo}` | `GET /biz/entity/command` | entityNo、requestNo 查询串 |  |
| 主体 | 已接 | `POST /biz/entities/{entityNo}/review-submissions` | `POST /biz/entity/review-submissions` | entityNo 进 body |  |
| 主体 | 文档要 | `POST /biz/entities/{entityNo}/channel-requests` | `POST /biz/entity/channel-requests` | entityNo 进 body | 进件域落地时按此路径 |
| 主体 | 文档要 | `POST /biz/entities/{entityNo}/revisions` | `POST /biz/entity/revisions` | entityNo 进 body | 进件域落地时按此路径 |
| 门店 | 已接 | `GET /biz/stores/{storeNo}/context` | `GET /biz/store/context` | storeNo 查询串（不传取 X-Store-No） | 响应加 storeNo、entityNo、state、chain（09 §0.4/§0.5） |
| 门店 | 已接 | `GET /biz/merchant/store-openings/{requestNo}` | `GET /biz/merchant/store-opening` | requestNo 查询串 | 响应带 state |
| 门店 | 文档要 | `GET/PUT /biz/stores/{storeNo}/setup-progress` | `GET/PUT /biz/store/setup-progress` | storeNo 查询串 / body（不传取 X-Store-No） | 未实现，登记 |
| 切店 | 已接 | `GET /biz/stores/{storeNo}/context` | `GET /biz/store/context` | storeNo 查询串（不传取 X-Store-No） | 响应加 storeNo、entityNo、state、chain（09 §0.4/§0.5） |
| 连锁 | 文档要 | `GET /biz/chain/stores/{storeNo}` | `GET /biz/chain/peer` | storeNo 查询串 | 同连锁他店概况 |
| 连锁 | 文档要 | `GET /biz/chain/updates` | `GET /biz/chain/store-dispatches` | — | updates → store-dispatches |
| 连锁 | 文档要 | `GET /biz/chain/updates/{id}` | `GET /biz/chain/store-dispatch` | dispatchNo 查询串 | updates → store-dispatches |
| 连锁 | 文档要 | `POST /biz/chain/updates/{id}/apply` | `POST /biz/chain/store-dispatches/apply` | {dispatchNo, keep[]}；Idempotency-Key |  |
| 连锁 | 文档要 | `POST /biz/chain/stores/{storeNo}/stock` | `POST /biz/chain/peer-stock` | {storeNo, codes[]} |  |
| 连锁 | 文档要 | `GET /biz/chain/franchises/{storeNo}` | `GET /biz/chain/franchise` | storeNo 查询串 |  |
| 连锁 | 文档要 | `PATCH /biz/chain/franchises/{storeNo}` | `PATCH /biz/chain/franchise` | {storeNo, perm, on} |  |
| 连锁 | 文档要 | `GET /biz/chain/dispatches/{id}/progress` | `GET /biz/chain/dispatch-progress` | dispatchNo 查询串 |  |
| 连锁 | 文档要 | `POST /biz/chain/dispatches/{id}/nudge` | `POST /biz/chain/dispatches/nudge` | {dispatchNo}；Idempotency-Key |  |
| 员工与角色 | 已接 | `POST /biz/staff/{mchAccountNo}/status` | `POST /biz/staff/status` | {mchAccountNo, active} |  |
| 员工与角色 | 已接 | `POST /biz/staff/{mchAccountNo}/store` | `POST /biz/staff/store` | {mchAccountNo, storeNo, role, granted} |  |
| 员工与角色 | 文档要 | `GET /biz/stores/{storeNo}/staff-roster` | `GET /biz/store/staff-roster` | storeNo 查询串（不传取 X-Store-No）；X-Device-Id |  |
| 员工与角色 | 文档要 | `PUT /biz/stores/{storeNo}/staff-roster/{staffId}/pin` | `PUT /biz/store/staff-roster/pin` | {staffId, pinHash}（storeNo 取 X-Store-No） |  |
| 员工与角色 | 已接 | `POST /biz/role/{roleCode}` | `POST /biz/role` | {roleCode, name, perms[]} | 预置角色不可改（403） |
| 员工与角色 | 已接 | `POST /biz/role/{roleCode}/delete` | `POST /biz/role/delete` | {roleCode} | 有授权在用 → 409 |

## 二、新接口（10）

| 模块 | pocket 状态 | 旧 | 新 | 参数怎么传 | 说明 |
|---|---|---|---|---|---|
| 切店 | 文档要 | `POST /biz/devices/current/store` | `POST /biz/devices/current/store` | {storeNo}；Idempotency-Key、X-Device-Id | 返回新店 context；App 用返回的 storeNo/entityNo 调 StoreScopeStore.save；有未上传离线单 → 70130 |
| 切店 | 文档要 | `— （未定）设备解除绑定` | `DELETE /biz/devices/current` | X-Device-Id |  |
| 连锁 | 文档要 | `GET /biz/chain/overview` | `GET /biz/chain/overview` | — |  |
| 连锁 | 文档要 | `GET /biz/chain/store-groups` | `GET /biz/chain/store-groups` | — | 05 §4.4 |
| 连锁 | 文档要 | `PUT /biz/chain/store-groups` | `PUT /biz/chain/store-groups` | Idempotency-Key |  |
| 连锁 | 文档要 | `GET /biz/chain/stores` | `GET /biz/chain/stores` | — |  |
| 连锁 | 文档要 | `GET /biz/chain/hq-roles` | `GET /biz/chain/hq-roles` | — |  |
| 连锁 | 文档要 | `— （未定）下发内容预览` | `POST /biz/chain/dispatches/preview` | 同建下发 body，不落库 |  |
| 连锁 | 文档要 | `POST /biz/chain/dispatches` | `POST /biz/chain/dispatches` | Idempotency-Key | body 见 09 §5.3 |
| 员工与角色 | 文档要 | `POST /biz/staff/{mchAccountNo}/login` | `POST /biz/staff/login` | {mchAccountNo, loginPhone?, loginEmail?, employeeCode?}；Idempotency-Key |  |

## 三、加字段与服务端修正（12）

| 模块 | 接口 | 变化 | 说明 |
|---|---|---|---|
| 登录与身分 | GET /biz/auth/identities/mine | 已有·加字段 | 返回 ticket + identities[] → 调 identities/enter 即切换身分；每项加 managementNo、isDefault |
| 登录与身分 | GET /biz/auth/session | 已有·加字段 | 加 managementNo、默认门店 |
| 登录与身分 | GET/POST /biz/auth/password | 已有 | 不动 |
| 主体 | GET /biz/entities | 加字段 | 每项加 managementNo、paymentReady；status 可能为 EVICTED / CANCELLED |
| 主体 | POST /biz/entities | 服务端修正 | 服务端写入集团归属 |
| 门店 | GET /biz/stores/mine | 加字段 | stores[] 加 state、chain |
| 门店 | GET /biz/merchant/store-creation-context | 加字段 | 统一 {canQuickStart, sources[], storeOpeningSupported}；别名 firstStoreSources 留一个版本，App 改读 sources |
| 门店 | POST /biz/merchant/store-openings | 服务端修正 | sourceStoreNo 改可选（给已有主体加店不再失败）；fields 增 phone、hours |
| 门店 | GET /biz/store | 加字段 | 加 state |
| 门店 | — （无）门店资料编辑 | 已有 | 沿用现有门店资料保存接口；缺 taxNo、receiptTitle 字段时补 |
| 切店 | GET /biz/context | 已有 | 切店后刷新 |
| 员工与角色 | GET /biz/role-perms | 已有·改 | 只返回已实现的功能点 |

## 四、pocket 自己要改的三处（与路径无关）

| # | 现状 | 改法 |
|---|---|---|
| 1 | App 内切店（`AppStoreDeviceHost.switchTo`，`StoreModule.kt:50`）只改本机绑定，不调 `StoreScopeStore.save`，`X-Store-No` / `X-Entity-No` 仍是旧店 | 调 `POST /biz/devices/current/store`，用返回的 `storeNo`、`entityNo` 存作用域 |
| 2 | 建店上下文读 `firstStoreSources` / `storeOpeningSupported` | 改读 `sources`、`canQuickStart`、`storeOpeningSupported`（别名只留一个版本） |
| 3 | 连锁门店侧叫 `updates` | 改叫 `store-dispatches`；总部侧 `dispatches` 不变 |

## 五、不改的（32）

| 模块 | 接口 | 原因 |
|---|---|---|
| 登录与身分 | POST /biz/auth/login | 旧登录，已被 identities 取代 |
| 登录与身分 | POST /biz/auth/employee-otp/send | 登录域另做 |
| 登录与身分 | POST /biz/auth/staff-login | 旧员工登录，已被 identities EMPLOYEE_PASSWORD 取代 |
| 登录与身分 | — （未定）token 续期 | 维持过期重登 |
| 主体 | GET /biz/plan | 套餐域 |
| 门店 | GET /biz/stores/{storeNo}/entitlements | 套餐域，不在本次四域 |
| 门店 | POST /biz/stores/{storeNo}/end-sessions | 套餐域，不在本次四域 |
| 门店 | GET /stores/{storeNo}/profile | fnb-ui 接口，不在本次四域 |
| 连锁 | GET /biz/chain/brand-members | 品牌会员属会员域，不在本次四域 |
| 连锁 | PATCH /biz/chain/brand-members | 品牌会员属会员域，不在本次四域 |
| 连锁 | PUT /biz/chain/brand-members/rule | 品牌会员属会员域，不在本次四域 |
| 员工与角色 | GET /biz/auth/pos-pin | 不在本次四域 |
| 员工与角色 | PUT /biz/auth/pos-pin/policy | 不在本次四域 |
| 员工与角色 | PUT /biz/auth/pos-pin | 不在本次四域 |
| 员工与角色 | POST /biz/auth/pos-pin/verify | 不在本次四域 |
| 员工与角色 | GET /biz/auth/pos-pin/recovery/methods | 不在本次四域 |
| 员工与角色 | POST /biz/auth/pos-pin/recovery/challenges | 不在本次四域 |
| 员工与角色 | POST /biz/auth/pos-pin/recovery/challenges/{challengeId}/verify | 不在本次四域 |
| 员工与角色 | PUT /biz/auth/pos-pin/recovery | 不在本次四域 |
| 员工与角色 | GET /biz/personnel | 不在本次四域 |
| 员工与角色 | POST /biz/personnel | 不在本次四域 |
| 员工与角色 | POST /biz/personnel/{personnelNo}/status-changes | 不在本次四域 |
| 进件关联 | GET /biz/merchant/payment | 不在本次四域 |
| 进件关联 | POST /biz/merchant/payment/{payChannel}/refresh | 不在本次四域 |
| 进件关联 | POST /biz/merchant/payment | 不在本次四域 |
| 进件关联 | POST /biz/merchant/payment/store/{storeNo} | 不在本次四域 |
| 进件关联 | GET /biz/merchant/apply | 不在本次四域 |
| 进件关联 | — /biz/merchant/onboarding | 不在本次四域 |
| 进件关联 | GET /biz/pay/v2/capability-progress | 不在本次四域 |
| 进件关联 | POST /biz/pay/v2/onboardings | 不在本次四域 |
| 进件关联 | GET /biz/pay/v2/onboardings/{no} | 不在本次四域 |
| 进件关联 | POST /biz/pay/v2/onboardings/{no}/files | 不在本次四域 |
