# n_base API 设计 · 按业务模块（对齐 pocket App）

状态：设计稿（2026-12-02）。
依据：[07 API 清单](07-API清单.md)（端点处置）· [08 数据库设计](08-数据库设计.md) · pocket Android 实际调用（`core/network/ApiClient.kt` 与 docs，99 条，48 条已接）。
本篇定**契约**：路径、作用域、请求 / 响应要点、错误；逐端点的处置与权限码仍以 07 TSV 为准，本篇改动已回写 07。

标记：**接** = pocket 已在调，契约不能随便改；**要** = pocket 文档 / 代码注释要的；**有** = 服务端已有、pocket 未接；**新** = 本次新增；**改** = 现有端点改形状。

---

## 0 通用约定

### 0.1 信封与错误

`{code, msg, data}`，`code="0"` 成功。pocket 把业务失败映射为 `business_<code>`，所以**错误码一经发布不改义**。本篇新增：

| 码 | 含义 |
|---|---|
| 70006 | 未选门店（缺 `X-Store-No`），沿用 |
| 70110 | 门店不能接单（响应带 `reason`：`LIFECYCLE` / `PAUSED` / `OFFLINE` / `PLAN`） |
| 70120 | 当前门店不在任何连锁 |
| 70121 | 无此连锁的该项权限 |
| 70122 | 连锁主体不合格（不同集团 / 非 ACTIVE / 进件未就绪） |
| 70130 | 本机有未上传离线单，不能切店（沿用 pocket 文档的 Conflict 语义） |

### 0.2 作用域：服务端怎么知道「哪家店、哪个主体、哪个连锁」

| 头 | 谁发 | 服务端怎么用 |
|---|---|---|
| `Authorization: Bearer` | 全部（登录前除外） | 身份；token 由 `identities/enter` 发 |
| `X-Store-No` | 门店类接口（pocket 自动附加） | 当前门店；校验当前身份对该店有授权 |
| `X-Entity-No` | 同上 | 只做**一致性校验**：必须等于该店 `entity_no`，否则 403。不作权限依据 |
| `X-Chain-No` | 连锁总部接口，可选 | 不带 = 当前门店所在连锁；带 = 指定连锁（管理多个连锁的人用） |

- 主体接口（`/biz/entities*`）不看门店头，按路径 `entityNo`（pocket 已如此）。
- pocket 发的 `X-User-Id`、`X-Identity-Id`、`X-Workspace-Id`、`X-Environment` 一律是空串，服务端**忽略**，不作任何判断。
- 连锁权限：解析出连锁后查 `mch_grant(resource_type=CHAIN, resource_no=chainNo)`，或集团所有人（`mch_group.owner_actor_no`）。

### 0.3 幂等

两种写法并存，服务端都认，**按模块固定一种**，不在同一模块混用：

| 模块 | 写法 | 回查 |
|---|---|---|
| 主体、建店（pocket 已接） | body `requestNo`（1–64） | `create-results/{requestNo}`、`commands/{requestNo}`、`store-openings/{requestNo}` |
| 连锁、员工、切店、运营端 | 头 `Idempotency-Key` | 同键重放返回首次结果 |

### 0.4 门店状态在响应里的统一形状（`StoreState`）

凡返回门店的接口都带这一块（[TDD-门店状态三维拆分](../../../TDD-门店状态三维拆分.md)）：

```json
"state": {
  "lifecycle": "ACTIVE",            // PENDING_OPEN | ACTIVE | DISABLED | CLOSED
  "businessState": "OPEN",          // OPEN | PAUSED
  "pauseReason": null,              // OPS | ENTITY_FROZEN
  "offline": false,                 // 运营强制下线
  "planSuspended": false,
  "acceptingOrders": true           // 读 mch_store.accepting_orders
}
```

兼容：旧 `status` 字段保留一个版本，值 = `lifecycle`；pocket 选店页现读 `status`，不受影响。

### 0.5 连锁归属在响应里的统一形状（`ChainRef`）

```json
"chain": {
  "chainNo": "CH…", "name": "…", "brand": {"brandNo": "…", "name": "…", "logo": "…"},
  "chainEntityNo": "E…",            // ① 连锁主体
  "ownership": "DIRECT",            // DIRECT 直营 | FRANCHISE 加盟（按集团算）
  "clearingRequired": false         // 门店主体 ≠ 连锁主体
}
```

不在连锁的门店：`"chain": null`（05 §4.1：此时没有品牌）。

### 0.6 URL 不放编号，一律 POST（2026-12-02 用户定；2026-12-14 按 22 号 D4 修订为「一律 POST」）

0. **新写的接口一律 POST**（查询也一样）：`POST /<端>/<资源单数>/<动作>`，动作用固定的词 `get` / `list` / `search` / `create` / `update` / `cancel` / `refund` / `void` 或现有业务动词；**编号全部放 JSON body**，字段用全称（`orderNo`、`payOrderNo`、`refundAttemptNo`）。查询类 POST 可安全重试、应答 `Cache-Control: no-store`；写操作照旧带 `Idempotency-Key`；应答格式不变。例外（22 号 §3.2）：外部渠道回调、短链与浏览器直接打开的地址、文件下载和图片、健康检查监控。闸门 `scripts/check-no-id-paths.py`（pre-push）：新增带 `{…}` 的映射又不在例外里就不准推，已有的进基线 `known-id-paths.txt` 只准变短。分批：第一批（刷卡和权限链路）2026-12-14 已做，见 `biz-noid-aliases.tsv` 末段；其余按 22 号 §3.3 排期。
1. **路径里不出现 `{编号}`**。~~GET / DELETE 的编号走查询串~~（2026-12-14 起新接口不再用 GET，见第 0 条；已上线的 GET 别名保留到端上切完），POST / PUT / PATCH 走 JSON body。
2. **编号前的集合名改单数**：`/ops/merchants/{merchantNo}/status` → `POST /ops/merchant/status {merchantNo, …}`；`/biz/stores/{storeNo}/context` → `GET /biz/store/context?storeNo=`；去掉 `/biz/management` 前缀（`/biz/management/spaces/{managementNo}/grants` → `/biz/space/grants`）。列表、新建仍用复数（`/biz/chains`、`/biz/brands`、`/ops/stores`）。
3. **作用域编号可省**：B 端 `storeNo` 不传取 `X-Store-No`，`chainNo` 不传按 §5.0 解析，`managementNo` 不传取当前身份所在集团，`entityNo` 不传取 `X-Entity-No`；传了以传的为准，并照常校验授权。
4. 逐条新路径见 [07 TSV](07-API清单.tsv) 最后一列「新路径」（100 个，已与全系统 1800 个端点比对无撞名）。
5. **过渡**：pocket 已接的（`/biz/entities/{entityNo}/…`、`/biz/stores/{storeNo}/context`、`/biz/staff/{mchAccountNo}/…`、`/biz/role/{roleCode}…`）旧路径保留为弃用别名，直到 pocket 新版本上线后删除；b-app、ops-web 与后端同版本改完，不留别名。

---

## 1 登录与身分

pocket 已接 7 个，契约不动。

| 方法 | 路径 | 标 | 要点 |
|---|---|---|---|
| POST | `/biz/auth/otp/send`、`/email-otp/send` | 接 | 不动 |
| POST | `/biz/auth/captcha/challenge`、`/verify` | 接 | 不动 |
| POST | `/biz/auth/identities` | 接 | 登录第一步、员工登录（`EMPLOYEE_PASSWORD`）、重设密码共用；返回 `ticket` + `identities[]` |
| POST | `/biz/auth/identities/enter` | 接 | `ticket, identityNo` → token |
| GET | `/biz/auth/identities/mine` | 要·有 | 已登录时返回与登录第一步同形的 `ticket + identities[]`，再调 `identities/enter` 即**切换身分**，不另设 switch 接口。改：每项加 `managementNo`、`isDefault` |
| POST | `/biz/auth/identities/default` | 新 | 设默认主体（07 已列） |
| GET | `/biz/auth/session` | 要·有 | 当前身分、主体；改：加 `managementNo`、默认门店 |
| GET / POST | `/biz/auth/password` | 要·有 | 设 / 改密码，不动 |
| POST | `/biz/auth/employee-otp/send` + `identities(grantType=EMPLOYEE_OTP)` | 要 | 员工忘记密码；本期只登记，不在四域范围（属登录域） |

不做：`/biz/auth/login`、`/biz/auth/staff-login`（旧，已被 `identities` 取代）；token 续期（pocket 无 refresh，维持过期重登）。

---

## 2 主体

pocket 已接 9 个，全部沿用。`/biz/entities*` 不带门店头。

| 方法 | 路径 | 标 | 改动 |
|---|---|---|---|
| GET | `/biz/entities` | 接·改 | 每项**加** `managementNo`、`status`（增 `EVICTED` / `CANCELLED`）、`paymentReady`（进件就绪，选连锁主体用） |
| POST | `/biz/entities` | 接·改 | 服务端写 `management_no` = 当前身份所在集团（G02）；请求不变 |
| GET | `/biz/entities/create-results/{requestNo}` | 接 | 不动 |
| GET/POST | `/biz/entities/{entityNo}/profile-template`、`profile-draft` | 接 | 不动 |
| POST | `/biz/entities/{entityNo}/files` | 接 | 不动 |
| GET | `/biz/entities/{entityNo}/commands/{requestNo}` | 接 | 不动 |
| POST | `/biz/entities/{entityNo}/review-submissions` | 接 | 不动 |
| POST | `/biz/entities/{entityNo}/channel-requests`、`revisions` | 要 | 属进件域，登记不展开 |

`legalForm`：服务端只收 `ENTERPRISE / INDIVIDUAL / NATURAL_PERSON`，读时把旧值 `COMPANY / SOLE / PERSONAL / MICRO` 映射后再返回（pocket 两种都认，迁完后去掉兼容）。

---

## 3 门店

### 3.1 我的门店与门店上下文

| 方法 | 路径 | 标 | 响应要点 |
|---|---|---|---|
| GET | `/biz/stores/mine?view=selection` | 接·改 | `[{entity, stores[]}]`；`stores[]` 现有 `storeNo, name, status, businessTypeCode, market, currency, currencyScale, timeZone`，**加** `state`（§0.4）、`chain`（§0.5，只给 `chainNo, name, brand`） |
| GET | `/biz/stores/mine` | 接·改 | 门店管理用；同上加 `state`、`chain` |
| GET | `/biz/stores/{storeNo}/context` | 接·改 | 现有 `storeName, address, market, currency, currencyScale, timeZone, industryCode, subIndustryCode` + `StoreContext`；**加** `storeNo, entityNo`（pocket 已在比对）、`state`、完整 `chain` |
| GET | `/biz/stores/{storeNo}/operating-context` | 改 | 合并进 `context` 的 `chain` 块后**删除**（07 原为「改」，改为删除；B 端 web 改读 `context`） |
| GET | `/biz/stores/{storeNo}/entitlements`、`POST end-sessions` | 接 | 不动（套餐域） |

### 3.2 建店

| 方法 | 路径 | 标 | 契约 |
|---|---|---|---|
| GET | `/biz/merchant/store-creation-context` | 接·**修** | 统一为：`{canQuickStart, sources[{entityNo, entityName, paymentReady}], storeOpeningSupported}`。**pocket 读 `firstStoreSources`、服务端回 `sources` 对不上**：服务端同时回 `sources` 与别名 `firstStoreSources` 一个版本，pocket 改读 `sources` 后删别名 |
| GET | `/biz/merchant/store-setup` | 接 | 不动 |
| POST | `/biz/merchant/store-openings` | 接·**修** | `requestNo, entityNo?, sourceStoreNo?, fields{storeName, address, businessTypeCode, market, industryCode, subIndustryCode, phone?, hours?}`。**`sourceStoreNo` 改可选**（现在服务端带 `entityNo` 就要求它，pocket 从不传，给已有主体加店必失败）；有值 = 复制该店设置。新店 `lifecycle=PENDING_OPEN` 或 `ACTIVE` 视开店审核 |
| GET | `/biz/merchant/store-openings/{requestNo}` | 接 | 返回带 `state` |

### 3.3 门店资料与状态

| 方法 | 路径 | 标 | 契约 |
|---|---|---|---|
| GET | `/biz/store` | 要·改 | 当前门店资料（小票抬头、电话、统编、营业时间），加 `state` |
| POST | `/biz/store` | 原型有·有 | 门店资料编辑沿用现有 `POST /biz/store`（营业时间、地址、坐标、店招…）；pocket Y08/Y02 接它，`taxNo`、`receiptTitle` 若缺则补字段 |
| GET | `/biz/store/list` | 改 | 加 `state` |
| POST | `/biz/store/{storeNo}/status` | 改 | body `{lifecycle: ACTIVE \| DISABLED}`；只动生命周期。`CLOSED` 只能运营端关 |
| GET/PUT | `/biz/stores/{storeNo}/setup-progress` | 要 | 开通后设定进度，登记不展开 |

营业 / 停业：本期只有运营端能改（§7）；B 端「暂停营业」等 B 端开放后加 `pause_reason=MERCHANT`。

---

## 4 切店与设备

pocket 现状：App 内切店只改本机绑定，**不更新 `X-Store-No / X-Entity-No`**，要回选店页才生效（`StoreModule.kt:50`）。设计：

| 方法 | 路径 | 标 | 契约 |
|---|---|---|---|
| GET | `/biz/stores/{storeNo}/context` | 接 | 进店前校验，见 §3.1 |
| POST | `/biz/devices/current/store` | 要→新 | 头 `Idempotency-Key`、`X-Device-Id`；body `{storeNo}`。校验本人对新店有授权、新店 `lifecycle=ACTIVE`；本机有未上传离线单 → 70130。返回新店的 `context`（含 `entityNo`）。**App 拿返回值写 `StoreScopeStore.save`**，之后请求自动带新头 |
| GET | `/biz/context` | 要·有 | 当前门店下的岗位与权限码；切店后刷新菜单，不动 |
| DELETE | `/biz/devices/current` | 要→新 | 设备解绑 |

激活码绑店（`/terminal/pay/v1/activation`）走支付网关，不在本域。

---

## 5 连锁

pocket 连锁功能在正式包里接的是 `Unavailable…Repository`，**19 个接口一个都没接**，所以契约以本篇为准，pocket 照改。

### 5.0 URL 规则（2026-12-02 用户定：路径里不放编号）

- **作用域不进路径**：当前连锁 = 头 `X-Chain-No`（可选）→ 没带取当前门店（`X-Store-No`）所在连锁 → 再没有取本人集团里唯一的连锁 → 仍定不下返回 70120。解析只在一处（`ChainScopeResolver`）。门店、主体同理走 `X-Store-No` / `X-Entity-No`（§0.2）。
- **对象编号不进路径**：GET 用查询串，写操作放 JSON body。
- 适用于本次新增的端点与品牌接口（`/biz/management/brands/{brandNo}/*` → `/biz/brands`、`/biz/brand/*`，用户 2026-12-02 定）；pocket 已接的（`/biz/entities/{entityNo}/…`、`/biz/staff/{mchAccountNo}/…` 等）不改。
- 连锁统一前缀：列表与新建用复数 `/biz/chains`，其余对「当前连锁」操作用单数 `/biz/chain/*`。下发统一叫 dispatch（pocket 门店侧原叫 `updates`）。

### 5.1 连锁管理（B 端 web；pocket 不用）

| 方法 | 路径 | 契约 | 权限 |
|---|---|---|---|
| GET | `/biz/chains` | 本人可见的连锁 `[{chainNo, name, brand, chainEntityNo, status, storeCount}]` | 登录即可，按授权过滤 |
| POST | `/biz/chains` | `{name, brandNo, entityNo}`；品牌、主体同集团，主体 ACTIVE + 进件就绪，否则 70122；同单生成结算指定第一版 | `chain.manage`（SPACE） |
| GET / PUT | `/biz/chain` | 当前连锁详情；PUT `{name?, brandNo?}`（不能改主体） | `chain.manage` |
| POST | `/biz/chain/status-changes` | `{status: ACTIVE/INACTIVE}` | `chain.manage` |
| GET | `/biz/chain/stores` | 成员 `[{storeNo, name, entityNo, entityName, ownership, clearingRequired, state, franchise?}]` | `chain.manage` 读 |
| GET | `/biz/chain/entity-candidates` | 同集团、ACTIVE、进件就绪的主体 | `settlement.designate` |
| GET / POST | `/biz/chain/settlement-designations` | 版本列表；POST `{entityNo, effectiveAt?}` → 新版本 DRAFT | `settlement.designate` |
| POST | `/biz/chain/settlement-designations/accept` | `{designationNo}`；被指定主体确认 → 生效时写 `mch_chain.entity_no` | `settlement.accept`（被指定主体） |
| POST | `/biz/store/chain-changes/check` · `/biz/store/chain-changes` | 当前门店（`X-Store-No`）`{action: JOIN/LEAVE/SWITCH, chainNo?}`；check 返回影响，提交生成变更单 | `chain.manage` |
| GET / POST | `/biz/brands` | 品牌列表 / 新建（原 `/biz/management/brands`） | `brand.manage` |
| GET / PUT | `/biz/brand?brandNo=` · `PUT /biz/brand {brandNo, …}` | 品牌详情 / 改资料 | `brand.manage` |
| GET | `/biz/brand/audit-events?brandNo=` · `/biz/brand/commands?brandNo=` | 操作记录 / 命令结果 | `brand.manage` 读 |
| POST | `/biz/brand/status-changes` | `{brandNo, status}` | `brand.manage` |
| PUT / GET | `/biz/brand/legal-entity` · `/legal-entity-candidates?brandNo=` · `/legal-entity/commands?brandNo=` | 商标权利人（原「品牌总部主体」） | `brand.manage` |
| — | ~~`/biz/management/brands/{brandNo}/stores`~~ | 删除：品牌不关联门店，看 `/biz/chain/stores` | — |

### 5.2 门店侧（当前门店所在连锁；pocket）

| 方法 | 路径 | 契约 | 权限 |
|---|---|---|---|
| GET | `/biz/chain/overview` | `{chain(ChainRef), peers[{storeNo, name, state, todaySales?}]}` | 门店成员 |
| GET | `/biz/chain/peer?storeNo=` | 同连锁他店概况：`state`、今日数字、偏低库存数 | 门店成员 |
| POST | `/biz/chain/peer-stock` | `{storeNo, codes[]}` → 他店这些商品库存（调货前） | `biz:goods` |
| GET | `/biz/chain/store-dispatches` | 本店待套用 / 已套用 `[{dispatchNo, kind, title, effectiveAt, status}]` | `biz:goods` |
| GET | `/biz/chain/store-dispatch?dispatchNo=` | 明细：调价、新品、活动、会员规则 | 同上 |
| POST | `/biz/chain/store-dispatches/apply` | `Idempotency-Key`；`{dispatchNo, keep[]}` | 同上 |

### 5.3 总部侧（当前连锁；pocket）

| 方法 | 路径 | 契约 | 权限（CHAIN 资源） |
|---|---|---|---|
| GET | `/biz/chain/stores` | 见 5.1 | `chain.manage` 读 |
| GET / POST | `/biz/chain/dispatches` | 列表；POST `Idempotency-Key`、`{kind: PRICE/PRODUCT/PROMOTION/MEMBER_RULE, payload, scope: ALL/GROUPS/STORES, groupNos[], storeNos[], effectiveAt, keepLocalPrice}` → `dispatchNo` | `chain.goods.release` |
| POST | `/biz/chain/dispatches/preview` | 同上 body，不落库，返回每店影响 | 同上 |
| GET | `/biz/chain/dispatch-progress?dispatchNo=` | `{total, applied, pending, failed, stores[]}` | 同上读 |
| POST | `/biz/chain/dispatches/nudge` · `/withdraw` | `{dispatchNo}` | 同上 |
| GET / PUT | `/biz/chain/store-groups` | `[{groupNo, name, storeNos[], rule: UNIFIED/FLOAT/PROMOTION_ONLY, floatBp?}]`；PUT 整组覆盖，`Idempotency-Key` | `chain.manage` |
| GET / PATCH | `/biz/chain/franchise?storeNo=` · `PATCH /biz/chain/franchise` | 加盟合约；PATCH `{storeNo, feeRule?, billDay?, perm?, on?}` | `chain.manage` |
| POST | `/biz/chain/franchise-invitations` | `{storeNo, franchiseeEntityNo, feeRule, billDay, permissions}` → 合约 `INVITED` | `chain.manage` |
| POST | `/biz/store/chain-invitations/accept` · `/decline` | 加盟主对当前门店（`X-Store-No`）`{franchiseNo}`；接受 = 跨集团授权 + 连锁成员 + 合约 ACTIVE 同单生效 | 门店所在集团所有人 |
| GET | `/biz/chain/hq-roles` | 挂 `CHAIN` / `STORE_GROUP` 资源的授权 | `chain.manage` 读 |
| GET/PATCH/PUT | `/biz/chain/brand-members*` | 品牌会员属会员域，不在本四域 | — |

## 6 员工与角色

pocket 已接 20 个，**路径与动词全部保留**（包括用 POST 表达更新与删除），只改服务端实现：角色只读写 `mch_role` / `mch_role_point` / `mch_grant`（[TDD-B端角色授权单一真源](../../../TDD-B端角色授权单一真源.md)）。

| 方法 | 路径 | 标 | 改动 |
|---|---|---|---|
| GET / POST | `/biz/staff` | 接 | 列表每人 `roles[{storeNo, roleCode}]` 来自 `mch_grant(resource_type=STORE)` |
| POST | `/biz/staff/{mchAccountNo}/status` | 接 | 不动 |
| POST | `/biz/staff/{mchAccountNo}/store` | 接 | `{storeNo, role, granted}` → 增删一条 STORE 级 `mch_grant`；`role` 取预置码或主体自定义码 |
| GET | `/biz/staff/logs` | 接 | 不动 |
| POST | `/biz/staff/{mchAccountNo}/login` | 要 | `Idempotency-Key`；`{loginPhone?, loginEmail?, employeeCode?}` |
| GET / POST | `/biz/roles` | 接 | 列表 = 平台预置（`mch_role.entity_no` 空）+ 本主体自定义 |
| POST | `/biz/role/{roleCode}`、`/biz/role/{roleCode}/delete` | 接 | 预置角色不可改不可删（403）；删除前有授权在用 → 409 |
| GET | `/biz/role-perms` | 要·有 | 可分配权限码；改：只返回 `sys_function_point` 中 B 端、`backend_status=DONE` 的（pocket 要的 `dine.void/gift/merge`、`sale.pay` 先登记功能点） |
| GET | `/biz/stores/{storeNo}/staff-roster` | 要 | `{rosterVersion, issuedAt, revoked[], staff[{staffId, roleCode, pinVerifier}]}`，`X-Device-Id` 必带（pocket 正式包未开） |
| PUT | `/biz/stores/{storeNo}/staff-roster/{staffId}/pin` | 要 | 属登录域 PIN，登记不展开 |
| * | `/biz/auth/pos-pin*`（8 个） | 接 | 不在四域，不动 |
| * | `/biz/personnel*`（3 个） | 接 | 美业技师，不是账号员工，**不在本域** |

---

## 7 运营端（ops-web，pocket 不用）

| 方法 | 路径 | 契约 | 权限 |
|---|---|---|---|
| GET | `/ops/stores` | 加筛选 `lifecycle, businessState, offline, acceptingOrders, chainNo`；行带 `state`、`chain` | `merchant:merchant:read` |
| GET | `/ops/stores/{storeNo}` | 带 `state`、`chain`、下线违规号 | 同上 |
| POST | `/ops/stores/{storeNo}/business-state` | `{state: OPEN/PAUSED, reason}`，留痕 | `merchant:merchant:ban` |
| POST | `/ops/stores/{storeNo}/restore` | 只清 `offline_violation_no` | 同上 |
| POST | `/ops/stores/{storeNo}/close` | 前置检查未完成订单、未结资金；不通过返回清单 | 同上 |
| POST | `/ops/merchants/{merchantNo}/status` | 冻结主体 → 名下 `business_state=OPEN` 的门店级联 `PAUSED(ENTITY_FROZEN)`；解冻只恢复 `pause_reason=ENTITY_FROZEN` 的 | 同上 |
| POST | `/ops/merchants/{merchantNo}/violations` | 下线类违规写 `offline_violation_no` | 同上 |
| GET | `/ops/chains`、`/ops/chains/{chainNo}/stores`、`/ops/brands` | 只读；替代 `/ops/customers/chains` | `merchant:merchant:read` |
| 其余 | 治理、授权协助、运营账号 | 见 07 TSV「新增」 | 见 07 |

---

## 8 对齐结论：要谁改什么

| # | 问题 | 改哪边 | 怎么改 |
|---|---|---|---|
| 1 | 建店上下文字段名不一致 | 两边 | 服务端加别名 `firstStoreSources` 一个版本；pocket 改读 `sources` |
| 2 | 给已有主体加店必失败 | 服务端 | `sourceStoreNo` 改可选；收 `phone`、`hours` |
| 3 | App 内切店不换请求头 | 两边 | 服务端新增 `POST /biz/devices/current/store`；pocket 用返回值 `StoreScopeStore.save` |
| 4 | 已登录不能切身分 | pocket | 服务端已有：`GET /biz/auth/identities/mine` 拿 ticket → `POST /biz/auth/identities/enter`；pocket 接上即可 |
| 5 | 连锁下发两个名字 | pocket | `updates` → `store-dispatches`；HQ 侧 `dispatches` 不变 |
| 6 | 连锁路径 pocket 用 `/biz/chain/*`，07 原用 `/biz/management/chains/{chainNo}/*` | 07 | 全部改到 `/biz/chains` + `/biz/chain/*`；连锁由 `X-Chain-No` / 当前门店解析，编号不进路径（§5.0） |
| 7 | `X-Entity-No` 语义不清 | 服务端 | 只做一致性校验，不作权限依据 |
| 8 | 空串头 | 服务端 | 忽略；pocket 可删可不删 |
| 9 | `operating-context` 与 `context` 重复 | 服务端 | 合并进 `context.chain`，删前者 |
| 10 | `/biz/stores/{s}/plan-status` pocket 在调、服务端没有（403） | 套餐域 | 不在本篇，转套餐域 |

## 9 对 07 清单的回写

- 连锁相关 21 个端点按 §5.0 改路径：`/biz/management/chains/{chainNo}/*` → `/biz/chains`、`/biz/chain/*`；`/biz/stores/{storeNo}/chain-*` → `/biz/store/chain-*`（门店取 `X-Store-No`）；下发、合约、他店的编号改走查询串或 body。
- 新增：切店 2 个、连锁门店侧与总部侧 11 个、加盟邀请 2 个（`franchise-invitations`、`chain-invitations/decline`）。
- 改（8）：`/biz/entities`（GET、POST）、`identities/mine`、`role-perms`、`/biz/auth/session`、`/biz/stores/{storeNo}/context`、`store-creation-context`、`store-openings`。
- 删除：`operating-context`（并入 `context.chain`）。
