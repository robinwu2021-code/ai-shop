# TDD · 台湾发票 P1 IV1：发票使用类型与开通资格

> 档位：1 · 状态：已实现 · 依据：Pocket 仓库 `docs/NearShop-Pocket台湾进件渠道发票-发票P1技术方案与开发任务-2026-12-06.md`（下称「方案」）§2.3、§6.2、§八 I-S8b / I-O1、§十二、§十四 · 日期：2026-12-06

## §0 需求 → 设计

| 需求（方案） | 落点 |
|---|---|
| IV1 演示：核定免用的主体审核通过后 App 看不到发票入口 | `/biz/store/context` 的 `capabilities.invoiceUsage`、`invoiceEligible`（`HostStoreContext`、`BizFoundationController`） |
| IV1 演示：开通接口被拦截；核定使用的主体正常开通 | `InvoiceEligibilityGuard`，接在 `InvoiceSetupServiceImpl.saveProfile`、`InvoiceChannelServiceImpl.createAccount / submitCredentials / activate`、`InvoiceServiceImpl.issue` |
| 2.1 只在核准修订号增加时回写；个人固定 NONE | `EntityRegistrationProjectionImpl.apply`（已有 `revision <= old → return`）+ `invoiceUsage(person, declared)` |
| 2.3 `Approved` 加字段且 facts hash 不变 | `EntityRegistrationProjection.Approved.invoiceUsage`，`@JsonInclude(NON_NULL)` |
| 2.3 新 SPI 读 `invoice_usage`、`pay_registration_no`、`name`、`pay_onboarding_state` | `spi/invoice/InvoiceEligibilityPort` + `merchant/port/InvoiceEligibilityPortImpl` |
| 2.3 错误 `10400`、`data.reason=INVOICE_NOT_ELIGIBLE`、`data.detail` | `BizDetailedException(BAD_REQUEST, {reason, detail})` |
| IQ3 作废、折让、查询不拦；新开、重开要拦 | 拦截只在 `issue` 私有主流程；`voidInvoice`、折让、查询不经过 |
| 2.4.4 拦截放开关后面，默认 false | `shop.invoice.eligibility.enforce`（`@Value` 默认 false） |
| §十二 n_platform `mch_entity.invoice_usage` | `db/n_platform/V6__mch_entity_invoice_usage.sql`（手工执行，IQ5） |
| 6.2 主体审核详情显示发票使用类型并提示对照税籍登记证明 | ops-web `InvoiceUsageSection`（`entity-review.tsx`）、`invoiceUsageOf`（`_api/tw-onboarding.ts`） |

## §1 契约

- **库表**：n_platform `mch_entity` 加 `invoice_usage VARCHAR(24) NULL`（V6；V5 已是 `pay_merchant_no`）。设计 DDL `01-n_platform.sql`、测试 schema 同步。
- **上游出参**（near-pay I-S8a）：`GET /internal/pay/v2/entity-profiles/{entity}/approved-registration` 在 `available=true` 时带 `invoiceUsage`（字符串或 null）。
- **对外 JSON**：门店上下文 `capabilities` 由 `{onboardingV2, planConfirmation}` 扩为 `{onboardingV2, planConfirmation, invoiceUsage, invoiceEligible}`。示例 `docs/api/examples/b-foundation.json`。
- **错误**：开通 / 新开被拒：`code=10400`，`data={reason:"INVOICE_NOT_ELIGIBLE", detail:"NOT_APPROVED|NOT_DECLARED|EXEMPT_SMALL|NATURAL_PERSON"}`。
- **配置**：`shop.invoice.eligibility.enforce`，默认 false。

## §2 设计

**资格判断（`InvoiceEligibilityPortImpl`）**，按顺序取第一个命中的原因：

1. 主体不存在、从未核准（`pay_approved_revision IS NULL`）或投影判冲突（`pay_onboarding_state='BLOCKED'`）→ `NOT_APPROVED`。
   改资料送审期间状态回到 PENDING，但上一次核准仍有效，不停开发票。
2. `invoice_usage` 为空或非法值 → `NOT_DECLARED`。
3. `EXEMPT_SMALL` → `EXEMPT_SMALL`；`NONE_NATURAL_PERSON` → `NATURAL_PERSON`。
4. `UNIFORM_INVOICE` → `canIssue=true`。

**拦不拦**：`Eligibility.permits(enforce) = !enforce || canIssue`。发票拦截与门店能力位用同一判断，App 显示的入口与服务端放行一致。
开关关闭时恒放行（不查库）；打开后拿不到主体资料（无端口实现）按 `NOT_APPROVED` 拒绝。

**接入方式**：三个发票服务用 `@Autowired(required=false)` 字段注入 `InvoiceEligibilityGuard`，不改构造函数；已完成操作的幂等重放（`submitCredentials`、`activate` 的 replay、同来源已有有效票）不拦。
付款后自动开票（`issueIfAutomatic`）不可开时返回空，与「没开通」同样处理，不抛错。

**投影回写**：沿用 `apply` 的修订号闸门，在最后一条 `UPDATE mch_entity SET pay_*` 里一起写 `invoice_usage`；整列覆盖（新修订没申报写 NULL）。

## §5 验收 → 测试

| 验收 | 测试 | 结果 |
|---|---|---|
| 投影写入、修订号不增不回写、个人 NONE、送审中仍可开、新修订未申报写 NULL | `EntityProfileAccountFlowTest#approvedInvoiceUsageIsProjectedOnlyWhenTheRevisionAdvances`、`#naturalPersonIsCreatedWithoutTaxNumberAndProjectedOnTheirMaskedIdCard`（追加断言） | 18/18 通过（MySQL） |
| 开关开：免用主体 saveProfile / createAccount / issue 返回 10400+reason+detail；自动开票空；作废、查询不拦；核定使用照开 | `InvoiceServiceMysqlTest#enforcedEligibilityRefusesExemptEntityOpeningAndIssuingButNotVoidOrQuery` | 68/68 通过 |
| 开关关不查库；无端口时按未核准拒绝 | `InvoiceEligibilityGuardTest`（4 例） | 4/4 通过 |
| 门店上下文 capabilities 结构 | `FoundationQueryMysqlTest#ownerCreatesSelectsFilesRecoversAndStaffReadsThePinnedFree` | 3/3 通过 |
| ops-web 发票使用类型规则 | `tw-p0.test.ts`「台湾发票 P1 I-O1」 | 24/24 通过；ops-web 全量 1494 过、2 败（已知门店行业 2 例） |

## §6 实现对账与偏差

提交：`bf3ef40a4`（后端）、`8b2f4ea0c`（ops-web）。与 §2 的文件一致。

偏差说明：

- 方案只写「读 `pay_onboarding_state`」。实现以 `pay_approved_revision` 判断是否核准过，`BLOCKED` 才算未核准。原因：改资料送审期间状态是 PENDING，按状态判会让正在开票的主体被停。
- 方案在 `InvoiceChannelServiceImpl` 列了 createAccount、submitCredentials、activate 三处。实现三处都拦，但幂等重放放在拦截之前。
- **演示前提**：`invoiceEligible` 与服务端拦截同一判断，所以要在测试环境配 `shop.invoice.eligibility.enforce=true`，IV1 的「免用看不到入口、开通被拦」才会出现。开关关闭时所有主体都是 `invoiceEligible=true`。
