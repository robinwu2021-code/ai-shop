// 枚举对账 · **按字段**比对取值域。
//
// ─────────────────────────────────────────────────────────────────────────────
// 为什么需要它，而 check-enums.mjs 不够
// ─────────────────────────────────────────────────────────────────────────────
// check-enums.mjs 的判定是：
//     全集 = 后端出现过的所有大写字面量
//     报错 = 端上声明的值 ∉ 全集
//
// 这只能抓「端上编了一个后端根本没有的词」。它按原理抓不到最伤人的一类：
// **两边都有词，但不是同一个词。**
//
// 实测过两次，形状一模一样：
//   · 端上 FULFILLMENT.PICKUP   = "PICKUP"          库里是 "STORE_PICKUP"
//   · 端上 FULFILLMENT.DELIVERY = "DELIVERY"        库里是 "MERCHANT_DELIVERY"
// 两个词在全集里都存在（因为 STORE_PICKUP / MERCHANT_DELIVERY 本身就在），
// 于是比对通过 —— 而确认订单页把 `fulfillment.MERCHANT_DELIVERY` 原样打给了用户：
// 词条按端上的叫法建，后端下发库里的值，查不到就回退成键名。
//
// 换成按字段比对，同一个问题立刻现形：在 `ord_sub_order.fulfillment` 这**一个字段**
// 上，端上的集合是 {STORE_PICKUP, DELIVERY, ...}、后端是 {STORE_PICKUP,
// MERCHANT_DELIVERY, ...} —— 两个集合根本不相等。
//
// ─────────────────────────────────────────────────────────────────────────────
// 两个方向都要报
// ─────────────────────────────────────────────────────────────────────────────
//   端上有、后端没有 → 端上按它筛必然是空列表（订单状态那次就是这样）
//   后端有、端上没有 → 后端下发时端上落进兜底分支或显示键名（履约那两次）
// 旧工具只查前一个方向。第二个方向才是同物异名的另一半，漏了就只能靠人点开页面。
//
// ─────────────────────────────────────────────────────────────────────────────
// 对应关系必须手写
// ─────────────────────────────────────────────────────────────────────────────
// 「shared 的 FULFILLMENT 对应 ord_sub_order.fulfillment」这件事推断不出来 ——
// 名字不一样、文件也不在一起。所以下面 FIELDS 是一张**显式声明表**。
// 这不是缺陷，是这类工具能成立的前提：不写下来，就没有任何东西知道谁该等于谁。
import { readFileSync, readdirSync, existsSync, statSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
// DDL 解析只有一份 —— 见 ddl.mjs 的文件头「为什么必须只有一份」
import { assertScanScope, backendModules } from "./lib/backend-modules.mjs";
import { readSchema, MIGRATION_DIR, INVENTORY_MIGRATION_DIR } from "./lib/ddl.mjs";

/**
 * 重放后的表结构，**惰性 + 只算一次**：`audit()` 会对每条 FIELDS 查一次列注释，
 * 每次都重放一遍全部迁移的话，200 多个文件要读上十几遍。
 */
let SCHEMA = null;
function schema() {
  if (!SCHEMA) SCHEMA = readSchema(ROOT, [MIGRATION_DIR, INVENTORY_MIGRATION_DIR]);
  return SCHEMA;
}

const ROOT = join(fileURLToPath(new URL(".", import.meta.url)), "..");
/* **目录，不是文件**：那份实体单文件按域拆开了，指向 index.ts 只会读到一份门面 */
const SHARED_TYPES = "packages/shared/src/types";
const SHARED_CONST = "packages/shared/src/utils/constants/index.ts";

/**
 * 一个 wire 字段一条。
 *
 * backend 取值域三种来源，按可靠性排序：
 *   javaConst —— Java 常量类里的 `public static final String X = "..."`，最可靠
 *   ddl       —— 建表语句的列注释里斜杠分隔的取值域
 *   literal   —— 直接写死。**必须给 why**，否则这张表会退化成「报错了就往里加」
 *
 * clients 里 `planned` 指向一个白名单常量：后端还没实现的值列在那里，
 * 不当作缺陷报。**同物异名与「后端未实现」危害完全不同**，混在一起就没法自动判定。
 */
export const FIELDS = [
  // Current DTOs (PersonnelVO/ResourceVO, GuestRegistrationPort, OperatingEntityModels.View and
  // PairedTransferService.View) expose strings; no finite TypeScript declaration exists in any client.
  // Booking/command/schedule domains are server-owned protocols. Register the backend domains without
  // inventing a client type or equating paired transfers to the four-state ordinary TransferStatus.
  // 参与活动的预留状态只在服务端流转，另由 enum-fields 校验 Mapper 的转换条件。
  { concept: "活动额度预留状态", field: "pmt_reservation.status", backend: { ddl: ["pmt_reservation", "status"] }, clients: [] },
  { concept: "跨账本成对调拨状态", field: "inv_paired_transfer.status", backend: { ddl: ["inv_paired_transfer", "status"] }, clients: [] },
  { concept: "访客登记认领状态", field: "mbr_guest_registration.state", backend: { ddl: ["mbr_guest_registration", "state"] }, clients: [] },
  { concept: "资源持有过期协议", field: "mch_booking_hold.expiration_policy", backend: { ddl: ["mch_booking_hold", "expiration_policy"] }, clients: [] },
  { concept: "资源持有生命周期", field: "mch_booking_hold.status", backend: { ddl: ["mch_booking_hold", "status"] }, clients: [] },
  { concept: "经营组织状态", field: "mch_operating_entity.status", backend: { ddl: ["mch_operating_entity", "status"] }, clients: [] },
  { concept: "业务人员状态", field: "mch_personnel.status", backend: { ddl: ["mch_personnel", "status"] }, clients: [] },
  { concept: "业务岗位分配状态", field: "mch_personnel_position.status", backend: { ddl: ["mch_personnel_position", "status"] }, clients: [] },
  { concept: "人员服务资格状态", field: "mch_personnel_skill.status", backend: { ddl: ["mch_personnel_skill", "status"] }, clients: [] },
  { concept: "人员门店任职状态", field: "mch_personnel_store.status", backend: { ddl: ["mch_personnel_store", "status"] }, clients: [] },
  { concept: "规范资源类别", field: "mch_resource.resource_type", backend: { ddl: ["mch_resource", "resource_type"] }, clients: [] },
  { concept: "规范资源状态", field: "mch_resource.status", backend: { ddl: ["mch_resource", "status"] }, clients: [] },
  { concept: "资源持久命令结果", field: "mch_resource_command.status", backend: { ddl: ["mch_resource_command", "status"] }, clients: [] },
  { concept: "资源班表规则状态", field: "mch_schedule_rule.status", backend: { ddl: ["mch_schedule_rule", "status"] }, clients: [] },
  // Frozen column comments are examples/legacy BOOKING values, not the complete current domains.
  { concept: "受控业务岗位", field: "mch_personnel_position.position_code",
    backend: { literal: ["TECHNICIAN", "ASSISTANT", "CONSULTANT", "WAITER", "CHEF", "CASHIER", "RECEPTIONIST"],
      why: "AssignPersonnelReq.POSITIONS is the seven-code input whitelist; the frozen DDL comment only gives WAITER/TECHNICIAN as examples." }, clients: [] },
  { concept: "资源命令动作（按command_kind分族）", field: "mch_resource_command.action",
    backend: { literal: ["RESERVE", "PROTECT", "CONFIRM", "RENEW", "RELEASE", "EXPIRE", "RECONCILE", "REPLACE",
      "START", "SEAL_START", "CHANGE", "END", "COMPLETE_CLEANING", "VALIDATE_WORKFLOW"],
      why: "V621 ck_resource_command_action defines disjoint BOOKING_V1 and OCCUPATION_V1 action domains; the original column comment only describes BOOKING_V1. ResourceCommandService.Action implements the BOOKING subset." }, clients: [] },
  { concept: "门店开业审核来源", field: "mch_store.operational_source", backend: { ddl: ["mch_store", "operational_source"] }, clients: [{ file: "ops-web/lib/types/store.ts", type: "StoreOperationalReviewSource" }] },
  // NULL preserves legacy fulfillment ownership; SERVICE_EXECUTION selects the managed execution owner.
  // This internal routing fact is not exposed as a finite client field.
  { concept: "ord_sub_order.fulfillment_authority（履约权属）", field: "ord_sub_order.fulfillment_authority",
    backend: { javaConst: "shop-core/src/main/java/ai/neargo/shop/trade/entity/OrdSubOrder.java", only: ["SERVICE_EXECUTION"] }, clients: [] },
  { concept: "ord_offline_record.status（外部记账状态）", field: "ord_offline_record.status",
    backend: { javaConst: "shop-core/src/main/java/ai/neargo/shop/trade/entity/OrdOfflineRecord.java" },
    clients: [{ file: "b-app/src/api/pay.ts", type: "OfflineRecordStatus" }] },
  { concept: "ord_offline_record_event.action（外部记账动作）", field: "ord_offline_record_event.action",
    backend: { javaConst: "shop-core/src/main/java/ai/neargo/shop/trade/entity/OrdOfflineRecordEvent.java" },
    clients: [{ file: "b-app/src/api/pay.ts", type: "OfflineRecordAction" }] },
  // 商户问题回报与 App 版本（TDD-商户App问题回报与版本，V638）
  { concept: "notify_ticket.category（回报分类）", field: "notify_ticket.category", backend: { ddl: ["notify_ticket", "category"] }, clients: [{ file: "packages/shared/src/types/message.ts", type: "FeedbackCategory" }] },
  { concept: "notify_ticket.source（工单来源）", field: "notify_ticket.source", backend: { ddl: ["notify_ticket", "source"] }, clients: [{ file: "ops-web/lib/types/message.ts", type: "TicketSource" }] },
  { concept: "notify_ticket.client_platform（回报平台）", field: "notify_ticket.client_platform", backend: { ddl: ["notify_ticket", "client_platform"] }, clients: [] },
  // 网关接口资源（TDD-网关层与统一权限，V679）：运营端「接口资源」页的三个取值域，与 ops-web/lib/types/system.ts 逐字对齐
  { concept: "sys_api_resource.access（接口权限类别）", field: "sys_api_resource.access", backend: { ddl: ["sys_api_resource", "access"] }, clients: [{ file: "ops-web/lib/types/system.ts", type: "ApiResourceAccess" }] },
  { concept: "sys_api_resource.source（接口资源来源）", field: "sys_api_resource.source", backend: { ddl: ["sys_api_resource", "source"] }, clients: [{ file: "ops-web/lib/types/system.ts", type: "ApiResourceSource" }] },
  { concept: "sys_api_resource.status（接口资源状态）", field: "sys_api_resource.status", backend: { ddl: ["sys_api_resource", "status"] }, clients: [{ file: "ops-web/lib/types/system.ts", type: "ApiResourceStatus" }] },
  { concept: "sys_app_version.platform（版本策略平台）", field: "sys_app_version.platform", backend: { ddl: ["sys_app_version", "platform"] }, clients: [{ file: "packages/shared/src/types/message.ts", type: "AppPlatform" }, { file: "ops-web/lib/types/system.ts", type: "AppVersionPlatform" }] },
  // Business owner attachments expose the same closed printability domain as paid-order facts.
  { concept: "biz_print_fact.printability（打印取值域）", field: "biz_print_fact.printability", backend: { ddl: ["biz_print_fact", "printability"] }, clients: [] },
  // Print API status fields are open strings except PrintOperation.status; keep each DDL domain explicit.
  { concept: "ord_print_fact.printability（打印取值域）", field: "ord_print_fact.printability", backend: { ddl: ["ord_print_fact", "printability"] }, clients: [] },
  { concept: "prn_agent.platform（打印取值域）", field: "prn_agent.platform", backend: { ddl: ["prn_agent", "platform"] }, clients: [] },
  { concept: "prn_agent.status（打印取值域）", field: "prn_agent.status", backend: { ddl: ["prn_agent", "status"] }, clients: [] },
  { concept: "prn_batch.batch_kind（打印取值域）", field: "prn_batch.batch_kind", backend: { ddl: ["prn_batch", "batch_kind"] }, clients: [] },
  { concept: "prn_batch.resolved_status（打印取值域）", field: "prn_batch.resolved_status", backend: { ddl: ["prn_batch", "resolved_status"] }, clients: [] },
  { concept: "prn_batch.status（打印取值域）", field: "prn_batch.status", backend: { ddl: ["prn_batch", "status"] }, clients: [] },
  { concept: "prn_credential_version.status（打印取值域）", field: "prn_credential_version.status", backend: { ddl: ["prn_credential_version", "status"] }, clients: [] },
  { concept: "prn_export_task.artifact_kind（打印取值域）", field: "prn_export_task.artifact_kind", backend: { ddl: ["prn_export_task", "artifact_kind"] }, clients: [] },
  { concept: "prn_export_task.output_profile（打印取值域）", field: "prn_export_task.output_profile", backend: { ddl: ["prn_export_task", "output_profile"] }, clients: [] },
  { concept: "prn_export_task.source_type（打印取值域）", field: "prn_export_task.source_type", backend: { ddl: ["prn_export_task", "source_type"] }, clients: [] },
  { concept: "prn_export_task.status（打印取值域）", field: "prn_export_task.status", backend: { ddl: ["prn_export_task", "status"] }, clients: [] },
  { concept: "prn_incident.status（打印取值域）", field: "prn_incident.status", backend: { ddl: ["prn_incident", "status"] }, clients: [] },
  { concept: "prn_job.job_kind（打印取值域）", field: "prn_job.job_kind", backend: { ddl: ["prn_job", "job_kind"] }, clients: [] },
  { concept: "prn_job.result_evidence（打印取值域）", field: "prn_job.result_evidence", backend: { ddl: ["prn_job", "result_evidence"] }, clients: [] },
  { concept: "prn_operation.status（打印取值域）", field: "prn_operation.status", backend: { ddl: ["prn_operation", "status"] }, clients: [{ file: "b-app/src/api/print.ts", type: "PrintOperation", property: "status" }] },
  { concept: "prn_printer.connection_type（打印取值域）", field: "prn_printer.connection_type", backend: { ddl: ["prn_printer", "connection_type"] }, clients: [] },
  { concept: "prn_printer.status（打印取值域）", field: "prn_printer.status", backend: { ddl: ["prn_printer", "status"] }, clients: [] },
  { concept: "prn_receipt.source_type（打印取值域）", field: "prn_receipt.source_type", backend: { ddl: ["prn_receipt", "source_type"] }, clients: [] },
  { concept: "prn_receipt.status（打印取值域）", field: "prn_receipt.status", backend: { ddl: ["prn_receipt", "status"] }, clients: [] },
  { concept: "prn_request.status（打印取值域）", field: "prn_request.status", backend: { ddl: ["prn_request", "status"] }, clients: [] },
  { concept: "prn_route_catalog.status（打印取值域）", field: "prn_route_catalog.status", backend: { ddl: ["prn_route_catalog", "status"] }, clients: [] },
  { concept: "prn_route_version.status（打印取值域）", field: "prn_route_version.status", backend: { ddl: ["prn_route_version", "status"] }, clients: [] },
  { concept: "prn_simulation_run.source_type（打印取值域）", field: "prn_simulation_run.source_type", backend: { ddl: ["prn_simulation_run", "source_type"] }, clients: [] },
  { concept: "prn_simulation_run.status（打印取值域）", field: "prn_simulation_run.status", backend: { ddl: ["prn_simulation_run", "status"] }, clients: [] },
  { concept: "prn_template_catalog.scope_key（打印取值域）", field: "prn_template_catalog.scope_key", backend: { ddl: ["prn_template_catalog", "scope_key"] }, clients: [] },
  { concept: "prn_template_catalog.status（打印取值域）", field: "prn_template_catalog.status", backend: { ddl: ["prn_template_catalog", "status"] }, clients: [] },
  { concept: "prn_template_catalog.variant_code（打印取值域）", field: "prn_template_catalog.variant_code", backend: { ddl: ["prn_template_catalog", "variant_code"] }, clients: [] },
  { concept: "prn_template_version.status（打印取值域）", field: "prn_template_version.status", backend: { ddl: ["prn_template_version", "status"] }, clients: [] },
  // JDBC-backed business domains; current client DTOs use open strings, so no finite client parity is claimed.
  {"concept": "inv_return_receipt.quality（数据库取值域）", "field": "inv_return_receipt.quality", "backend": {"ddl": ["inv_return_receipt", "quality"]}, "clients": []},
  {"concept": "mbr_scope_legacy_link.status（数据库取值域）", "field": "mbr_scope_legacy_link.status", "backend": {"ddl": ["mbr_scope_legacy_link", "status"]}, "clients": []},
  {"concept": "mbr_scope_member.scope_type（数据库取值域）", "field": "mbr_scope_member.scope_type", "backend": {"ddl": ["mbr_scope_member", "scope_type"]}, "clients": []},
  {"concept": "mbr_scope_member.status（数据库取值域）", "field": "mbr_scope_member.status", "backend": {"ddl": ["mbr_scope_member", "status"]}, "clients": []},
  {"concept": "mch_brand.status（数据库取值域）", "field": "mch_brand.status", "backend": {"ddl": ["mch_brand", "status"]}, "clients": []},
  {"concept": "mch_brand_change.decision（数据库取值域）", "field": "mch_brand_change.decision", "backend": {"ddl": ["mch_brand_change", "decision"]}, "clients": []},
  {"concept": "mch_brand_change.status（数据库取值域）", "field": "mch_brand_change.status", "backend": {"ddl": ["mch_brand_change", "status"]}, "clients": []},
  {"concept": "mch_brand_store_binding.status（数据库取值域）", "field": "mch_brand_store_binding.status", "backend": {"ddl": ["mch_brand_store_binding", "status"]}, "clients": []},
  {"concept": "mch_management_grant.authority_source_type（数据库取值域）", "field": "mch_management_grant.authority_source_type", "backend": {"ddl": ["mch_management_grant", "authority_source_type"]}, "clients": []},
  {"concept": "mch_management_grant.resource_type（数据库取值域）", "field": "mch_management_grant.resource_type", "backend": {"ddl": ["mch_management_grant", "resource_type"]}, "clients": []},
  {"concept": "mch_management_grant.status（数据库取值域）", "field": "mch_management_grant.status", "backend": {"ddl": ["mch_management_grant", "status"]}, "clients": []},
  {"concept": "mch_management_space.status（数据库取值域）", "field": "mch_management_space.status", "backend": {"ddl": ["mch_management_space", "status"]}, "clients": []},
  {"concept": "prd_stock_alignment_batch.status（数据库取值域）", "field": "prd_stock_alignment_batch.status", "backend": {"ddl": ["prd_stock_alignment_batch", "status"]}, "clients": [{"file": "packages/shared/src/types/inventory.ts", "type": "StockAlignmentBatchState"}]},
  {"concept": "prd_stock_alignment_line.status（数据库取值域）", "field": "prd_stock_alignment_line.status", "backend": {"ddl": ["prd_stock_alignment_line", "status"]}, "clients": []},
  {"concept": "prd_stock_sync_operation.status（数据库取值域）", "field": "prd_stock_sync_operation.status", "backend": {"ddl": ["prd_stock_sync_operation", "status"]}, "clients": [{"file": "packages/shared/src/types/inventory.ts", "type": "StockSyncOperationState"}]},
  {"concept": "sv_issue_quota_reservation.status（数据库取值域）", "field": "sv_issue_quota_reservation.status", "backend": {"ddl": ["sv_issue_quota_reservation", "status"]}, "clients": []},
  {"concept": "sv_issuer.scope_type（数据库取值域）", "field": "sv_issuer.scope_type", "backend": {"ddl": ["sv_issuer", "scope_type"]}, "clients": []},
  {"concept": "sv_issuer.status（数据库取值域）", "field": "sv_issuer.status", "backend": {"ddl": ["sv_issuer", "status"]}, "clients": []},
  {"concept": "sv_issuer_store_access.status（数据库取值域）", "field": "sv_issuer_store_access.status", "backend": {"ddl": ["sv_issuer_store_access", "status"]}, "clients": []},
  {"concept": "sv_issuer_version.clearing_mode（数据库取值域）", "field": "sv_issuer_version.clearing_mode", "backend": {"ddl": ["sv_issuer_version", "clearing_mode"]}, "clients": []},
  {"concept": "sv_issuer_version.collection_mode（数据库取值域）", "field": "sv_issuer_version.collection_mode", "backend": {"ddl": ["sv_issuer_version", "collection_mode"]}, "clients": []},
  {"concept": "sv_issuer_version.debit_allocation_mode（数据库取值域）", "field": "sv_issuer_version.debit_allocation_mode", "backend": {"ddl": ["sv_issuer_version", "debit_allocation_mode"]}, "clients": []},
  {"concept": "sv_recharge.source_kind（数据库取值域）", "field": "sv_recharge.source_kind", "backend": {"ddl": ["sv_recharge", "source_kind"]}, "clients": []},
  {"concept": "sv_release.redemption_scope_mode（数据库取值域）", "field": "sv_release.redemption_scope_mode", "backend": {"ddl": ["sv_release", "redemption_scope_mode"]}, "clients": []},
  {"concept": "sv_release.source_kind（数据库取值域）", "field": "sv_release.source_kind", "backend": {"ddl": ["sv_release", "source_kind"]}, "clients": []},
  {"concept": "sv_release.state（数据库取值域）", "field": "sv_release.state", "backend": {"ddl": ["sv_release", "state"]}, "clients": []},
  // 活动/权益后端已判定字段。新版端上页面后置；生成DTO仍保留Java实际string/enum形状。
  // clients为空表示尚无独立页面枚举，不是驳回取值域；接入页面时须在此绑定其声明。
  {"concept": "ent_code_token · status（数据库取值域）", "field": "ent_code_token.status", "backend": {"ddl": ["ent_code_token", "status"]}, "clients": []},
  {"concept": "ent_grant · status（数据库取值域）", "field": "ent_grant.status", "backend": {"ddl": ["ent_grant", "status"]}, "clients": []},
  {"concept": "ent_instance · status（数据库取值域）", "field": "ent_instance.status", "backend": {"ddl": ["ent_instance", "status"]}, "clients": []},
  {"concept": "ent_issue_batch · status（数据库取值域）", "field": "ent_issue_batch.status", "backend": {"ddl": ["ent_issue_batch", "status"]}, "clients": []},
  {"concept": "ent_ledger · biz_type（数据库取值域）", "field": "ent_ledger.biz_type", "backend": {"ddl": ["ent_ledger", "biz_type"]}, "clients": []},
  {"concept": "ent_owner_registry · owner_system（数据库取值域）", "field": "ent_owner_registry.owner_system", "backend": {"ddl": ["ent_owner_registry", "owner_system"]}, "clients": []},
  {"concept": "ent_owner_registry · source_kind（数据库取值域）", "field": "ent_owner_registry.source_kind", "backend": {"ddl": ["ent_owner_registry", "source_kind"]}, "clients": []},
  {"concept": "ent_owner_registry · source_system（数据库取值域）", "field": "ent_owner_registry.source_system", "backend": {"ddl": ["ent_owner_registry", "source_system"]}, "clients": []},
  {"concept": "ent_owner_registry · status（数据库取值域）", "field": "ent_owner_registry.status", "backend": {"ddl": ["ent_owner_registry", "status"]}, "clients": []},
  {"concept": "ent_sale_reservation · status（数据库取值域）", "field": "ent_sale_reservation.status", "backend": {"ddl": ["ent_sale_reservation", "status"]}, "clients": []},
  {"concept": "ent_template · funder（数据库取值域）", "field": "ent_template.funder", "backend": {"ddl": ["ent_template", "funder"]}, "clients": []},
  {"concept": "ent_template · kind（数据库取值域）", "field": "ent_template.kind", "backend": {"ddl": ["ent_template", "kind"]}, "clients": []},
  {"concept": "ent_template · status（数据库取值域）", "field": "ent_template.status", "backend": {"ddl": ["ent_template", "status"]}, "clients": []},
  {"concept": "ent_template_version · allowed_issue_modes（数据库取值域）", "field": "ent_template_version.allowed_issue_modes", "backend": {"ddl": ["ent_template_version", "allowed_issue_modes"]}, "clients": []},
  {"concept": "ent_template_version · benefit_mode（数据库取值域）", "field": "ent_template_version.benefit_mode", "backend": {"ddl": ["ent_template_version", "benefit_mode"]}, "clients": []},
  {"concept": "ent_template_version · period_basis（数据库取值域）", "field": "ent_template_version.period_basis", "backend": {"ddl": ["ent_template_version", "period_basis"]}, "clients": []},
  {"concept": "ent_template_version · start_basis（数据库取值域）", "field": "ent_template_version.start_basis", "backend": {"ddl": ["ent_template_version", "start_basis"]}, "clients": []},
  {"concept": "ent_template_version · usage_model（数据库取值域）", "field": "ent_template_version.usage_model", "backend": {"ddl": ["ent_template_version", "usage_model"]}, "clients": []},
  {"concept": "ent_template_version · validity_mode（数据库取值域）", "field": "ent_template_version.validity_mode", "backend": {"ddl": ["ent_template_version", "validity_mode"]}, "clients": []},
  {"concept": "ent_usage · protocol（数据库取值域）", "field": "ent_usage.protocol", "backend": {"literal": ["STANDARD", "LEGACY", "MIGRATED"]}, "clients": []},
  {"concept": "ent_use_intent · asset_kind（数据库取值域）", "field": "ent_use_intent.asset_kind", "backend": {"ddl": ["ent_use_intent", "asset_kind"]}, "clients": []},
  {"concept": "ent_use_intent · status（数据库取值域）", "field": "ent_use_intent.status", "backend": {"ddl": ["ent_use_intent", "status"]}, "clients": []},
  {"concept": "ent_use_proposal · proposal_kind（数据库取值域）", "field": "ent_use_proposal.proposal_kind", "backend": {"ddl": ["ent_use_proposal", "proposal_kind"]}, "clients": []},
  {"concept": "mbr_identity_ticket · purpose（数据库取值域）", "field": "mbr_identity_ticket.purpose", "backend": {"ddl": ["mbr_identity_ticket", "purpose"]}, "clients": []},
  {"concept": "mch_debt_txn · txn_type（数据库取值域）", "field": "mch_debt_txn.txn_type", "backend": {"ddl": ["mch_debt_txn", "txn_type"]}, "clients": [{"file": "packages/shared/src/types/merchant.ts", "type": "DebtTxnType"}, {"file": "ops-web/lib/types/finance.ts", "type": "DebtTxnType"}]},
  {"concept": "mch_deposit_txn · txn_type（数据库取值域）", "field": "mch_deposit_txn.txn_type", "backend": {"ddl": ["mch_deposit_txn", "txn_type"]}, "clients": [{"file": "ops-web/lib/types/merchant.ts", "type": "DepositTxnType"}]},
  {"concept": "mch_qualification · qual_type（数据库取值域）", "field": "mch_qualification.qual_type", "backend": {"ddl": ["mch_qualification", "qual_type"]}, "clients": []},
  {"concept": "mch_qualification · status（数据库取值域）", "field": "mch_qualification.status", "backend": {"ddl": ["mch_qualification", "status"]}, "clients": []},
  {"concept": "ord_card_sale_snapshot · delivery_status（数据库取值域）", "field": "ord_card_sale_snapshot.delivery_status", "backend": {"ddl": ["ord_card_sale_snapshot", "delivery_status"]}, "clients": []},
  {"concept": "ord_ent_authorization · status（数据库取值域）", "field": "ord_ent_authorization.status", "backend": {"ddl": ["ord_ent_authorization", "status"]}, "clients": []},
  {"concept": "ord_ent_order_use · status（数据库取值域）", "field": "ord_ent_order_use.status", "backend": {"ddl": ["ord_ent_order_use", "status"]}, "clients": []},
  {"concept": "ord_ent_service_order · status（数据库取值域）", "field": "ord_ent_service_order.status", "backend": {"ddl": ["ord_ent_service_order", "status"]}, "clients": []},
  {"concept": "ord_ent_source_decision · purpose（数据库取值域）", "field": "ord_ent_source_decision.purpose", "backend": {"ddl": ["ord_ent_source_decision", "purpose"]}, "clients": []},
  {"concept": "ord_ent_source_decision · status（数据库取值域）", "field": "ord_ent_source_decision.status", "backend": {"ddl": ["ord_ent_source_decision", "status"]}, "clients": []},
  {"concept": "pay_ent_command_dedup · result_status（数据库取值域）", "field": "pay_ent_command_dedup.result_status", "backend": {"ddl": ["pay_ent_command_dedup", "result_status"]}, "clients": []},
  {"concept": "pay_ent_exception · status（数据库取值域）", "field": "pay_ent_exception.status", "backend": {"ddl": ["pay_ent_exception", "status"]}, "clients": []},
  {"concept": "pay_ent_exception_action · operation_kind（数据库取值域）", "field": "pay_ent_exception_action.operation_kind", "backend": {"ddl": ["pay_ent_exception_action", "operation_kind"]}, "clients": []},
  {"concept": "pay_ent_outbox · status（数据库取值域）", "field": "pay_ent_outbox.status", "backend": {"ddl": ["pay_ent_outbox", "status"]}, "clients": []},
  {"concept": "pay_ent_recon_diff · status（数据库取值域）", "field": "pay_ent_recon_diff.status", "backend": {"ddl": ["pay_ent_recon_diff", "status"]}, "clients": []},
  {"concept": "pay_ent_recon_run · axis（数据库取值域）", "field": "pay_ent_recon_run.axis", "backend": {"ddl": ["pay_ent_recon_run", "axis"]}, "clients": []},
  {"concept": "pay_ent_recon_run · status（数据库取值域）", "field": "pay_ent_recon_run.status", "backend": {"ddl": ["pay_ent_recon_run", "status"]}, "clients": []},
  {"concept": "pay_ent_source_fence · purpose（数据库取值域）", "field": "pay_ent_source_fence.purpose", "backend": {"ddl": ["pay_ent_source_fence", "purpose"]}, "clients": []},
  {"concept": "pay_ent_source_fence · status（数据库取值域）", "field": "pay_ent_source_fence.status", "backend": {"ddl": ["pay_ent_source_fence", "status"]}, "clients": []},
  {"concept": "pmt_activity · scene（数据库取值域）", "field": "pmt_activity.scene", "backend": {"ddl": ["pmt_activity", "scene"]}, "clients": []},
  {"concept": "pmt_activity_reservation · status（数据库取值域）", "field": "pmt_activity_reservation.status", "backend": {"ddl": ["pmt_activity_reservation", "status"]}, "clients": []},
  {"concept": "pmt_activity_scope · scope_kind（数据库取值域）", "field": "pmt_activity_scope.scope_kind", "backend": {"ddl": ["pmt_activity_scope", "scope_kind"]}, "clients": []},
  {"concept": "pmt_activity_version · schedule_type（数据库取值域）", "field": "pmt_activity_version.schedule_type", "backend": {"ddl": ["pmt_activity_version", "schedule_type"]}, "clients": []},
  {"concept": "pmt_benefit_intent · status（数据库取值域）", "field": "pmt_benefit_intent.status", "backend": {"ddl": ["pmt_benefit_intent", "status"]}, "clients": []},
  {"concept": "pmt_command_dedup · result_status（数据库取值域）", "field": "pmt_command_dedup.result_status", "backend": {"ddl": ["pmt_command_dedup", "result_status"]}, "clients": []},
  {"concept": "pmt_effect_projection · effect_kind（数据库取值域）", "field": "pmt_effect_projection.effect_kind", "backend": {"ddl": ["pmt_effect_projection", "effect_kind"]}, "clients": []},
  {"concept": "pmt_preset_template · catalog_kind（数据库取值域）", "field": "pmt_preset_template.catalog_kind", "backend": {"ddl": ["pmt_preset_template", "catalog_kind"]}, "clients": []},
  {"concept": "pmt_recharge_intent · status（数据库取值域）", "field": "pmt_recharge_intent.status", "backend": {"ddl": ["pmt_recharge_intent", "status"]}, "clients": []},
  {"concept": "prd_ent_binding_command · status（数据库取值域）", "field": "prd_ent_binding_command.status", "backend": {"ddl": ["prd_ent_binding_command", "status"]}, "clients": []},
  {"concept": "prd_entitlement_binding · status（数据库取值域）", "field": "prd_entitlement_binding.status", "backend": {"ddl": ["prd_entitlement_binding", "status"]}, "clients": []},
  {"concept": "stl_purchase_invoice · invoice_type（数据库取值域）", "field": "stl_purchase_invoice.invoice_type", "backend": {"ddl": ["stl_purchase_invoice", "invoice_type"]}, "clients": []},
  {"concept": "stl_purchase_invoice · status（数据库取值域）", "field": "stl_purchase_invoice.status", "backend": {"ddl": ["stl_purchase_invoice", "status"]}, "clients": []},
  {"concept": "sv_account · status（数据库取值域）", "field": "sv_account.status", "backend": {"ddl": ["sv_account", "status"]}, "clients": []},
  {"concept": "sv_posting_line · book（数据库取值域）", "field": "sv_posting_line.book", "backend": {"ddl": ["sv_posting_line", "book"]}, "clients": []},
  {"concept": "sv_posting_line · pool（数据库取值域）", "field": "sv_posting_line.pool", "backend": {"ddl": ["sv_posting_line", "pool"]}, "clients": []},
  {"concept": "sv_posting_line · side（数据库取值域）", "field": "sv_posting_line.side", "backend": {"ddl": ["sv_posting_line", "side"]}, "clients": []},
  {"concept": "sv_recharge · collection_method（数据库取值域）", "field": "sv_recharge.collection_method", "backend": {"ddl": ["sv_recharge", "collection_method"]}, "clients": []},
  {"concept": "sv_recharge · status（数据库取值域）", "field": "sv_recharge.status", "backend": {"ddl": ["sv_recharge", "status"]}, "clients": []},
  {"concept": "sv_user_store_index · last_activity_type（数据库取值域）", "field": "sv_user_store_index.last_activity_type", "backend": {"ddl": ["sv_user_store_index", "last_activity_type"]}, "clients": []},
  {"concept": "sv_voucher · biz_type（数据库取值域）", "field": "sv_voucher.biz_type", "backend": {"ddl": ["sv_voucher", "biz_type"]}, "clients": []},
  {"concept": "sys_media_asset · status（数据库取值域）", "field": "sys_media_asset.status", "backend": {"ddl": ["sys_media_asset", "status"]}, "clients": []},

  { concept: "收件人显式称呼", field: "usr_address.salutation",
    backend: { ddl: ["usr_address", "salutation"] },
    clients: [{ file: "packages/shared/src/types/user.ts", type: "RecipientSalutation" }] },
  {
    concept: "收件人称呼",
    field: "usr_address.salutation",
    backend: { ddl: ["usr_address", "salutation"] },
    clients: [{ file: "packages/shared/src/types/user.ts", type: "RecipientSalutation" }],
  },
  {
    concept: "门店怎么进入买家的「我的店」",
    field: "usr_store_view.first_source",
    backend: {
      javaConst: "shop-core/src/main/java/ai/neargo/shop/user/entity/UsrStoreView.java",
      only: ["SHARE", "SCAN", "LIST", "SEARCH", "GOODS"],
    },
    clients: [
      { file: SHARED_TYPES, type: "StoreVisitSource" },
    ],
  },
  {
    /*
     * 商家能自己开关的四条通道（TDD-来单四渠道与商家通知设置）。
     *
     * **只登记 channel 不登记 scene**：scene 那一列的取值是 NotifyScene 的全集
     * （十几个场景码，还会继续加），端上从来不枚举它 —— 页面渲染的是后端回的
     * scenes 数组。把它登记成取值域只会制造一份必然漂移的名单。
     */
    concept: "商家能自己开关的通知通道",
    field: "mch_notify_pref.channel",
    /*
     * **从 DDL 抽而不是从 Java 常量抽**：MchNotifyPref 里那四个常量写的是
     * `CH_WXSUB = MsgSceneChannel.CH_WXSUB`（引用而不是字面量，为的是别让
     * 同一个通道码在两处各拼一遍），抽取器读不到字面量就判「取值域为空」。
     * 建表注释里是实打实的四个词，那才是这一列的真源。
     */
    backend: { ddl: ["mch_notify_pref", "channel"] },
    clients: [
      { file: "b-app/src/api/contract.ts", type: "NotifyChannelCode" },
    ],
  },
  {
    concept: "供应商收款账户的状态",
    field: "mch_payout_account.status",
    backend: {
      javaConst: "shop-merchant/src/main/java/ai/neargo/shop/merchant/paymerchant/entity/MchPayoutAccount.java",
      only: ["PENDING", "ACTIVE", "REJECTED", "DISABLED"],
    },
    clients: [
      { file: "b-app/src/api/contract.ts", type: "PayoutAccountStatus" },
    ],
  },
  {
    concept: "供应商收款账户的形态",
    field: "mch_payout_account.account_type",
    backend: {
      javaConst: "shop-merchant/src/main/java/ai/neargo/shop/merchant/paymerchant/entity/MchPayoutAccount.java",
      only: ["PERSONAL_BANK_CARD", "CORPORATE"],
    },
    clients: [
      { file: "b-app/src/api/contract.ts", type: "PayoutAccountType" },
    ],
  },
  {
    concept: "快递代下单取件单的状态",
    field: "ord_express_pickup.status",
    backend: {
      javaConst: "shop-core/src/main/java/ai/neargo/shop/trade/entity/OrdExpressPickup.java",
      only: ["CREATED", "ACCEPTED", "PICKED", "DONE", "CANCELLED", "FAILED"],
    },
    clients: [
      { file: "b-app/src/api/contract.ts", type: "ExpressPickupStatus" },
    ],
  },
  {
    concept: "门店线上可售规则",
    field: "prd_sell_rule.rule_type",
    backend: {
      javaConst: "shop-core/src/main/java/ai/neargo/shop/product/entity/PrdSellRule.java",
      only: ["ALL", "RESERVE", "RATIO", "CAP", "MANUAL", "INHERIT"],
    },
    clients: [
      { file: SHARED_TYPES, type: "SellRuleType" },
    ],
  },
  {
    concept: "线上可售规则的作用范围",
    field: "prd_sell_rule.scope_type",
    backend: {
      javaConst: "shop-core/src/main/java/ai/neargo/shop/product/entity/PrdSellRule.java",
      only: ["STORE", "CATEGORY", "GOODS"],
    },
    clients: [
      { file: SHARED_TYPES, type: "SellRuleScope" },
    ],
  },
  {
    concept: "期初对齐方式",
    field: "prd_store_stock_sync.align_mode",
    backend: {
      javaConst: "shop-core/src/main/java/ai/neargo/shop/product/entity/PrdStoreStockSync.java",
      only: ["MALL", "COUNT"],
    },
    clients: [
      { file: SHARED_TYPES, type: "StockAlignMode" },
    ],
  },
  {
    concept: "会员触达场景（明细）",
    field: "mbr_reach_log.scene",
    backend: {
      javaConst: "shop-core/src/main/java/ai/neargo/shop/member/entity/MbrReachLog.java",
      only: ["NOTICE", "WAKEUP", "COUPON"],
    },
    clients: [
      { file: SHARED_TYPES, type: "ReachScene" },
    ],
  },
  {
    // 批次头与明细同一个取值域：频次闸按明细判，「发出去的」列表按批次头显示
    concept: "会员触达场景（批次头）",
    field: "mbr_reach_task.scene",
    backend: {
      javaConst: "shop-core/src/main/java/ai/neargo/shop/member/entity/MbrReachLog.java",
      only: ["NOTICE", "WAKEUP", "COUPON"],
    },
    clients: [
      { file: SHARED_TYPES, type: "ReachScene" },
    ],
  },
  {
    concept: "平台活动报名单的状态",
    field: "pmt_enrollment.status",
    backend: {
      javaConst: "shop-core/src/main/java/ai/neargo/shop/promotion/entity/PmtEnrollment.java",
      only: ["SUBMITTED", "APPROVED", "REJECTED", "WITHDRAWN"],
    },
    clients: [
      { file: SHARED_TYPES, type: "EnrollmentStatus" },
    ],
  },
  {
    concept: "社区集单一期的状态",
    field: "pmt_period.status",
    backend: {
      javaConst: "shop-core/src/main/java/ai/neargo/shop/promotion/entity/PmtPeriod.java",
      // 同一个类里还有 BY_SYSTEM（decided_by 的取值），按名字排掉
      only: ["OPEN", "SHORT", "CONFIRMED", "CANCELLED"],
    },
    clients: [
      { file: SHARED_TYPES, type: "BatchPeriodStatus" },
    ],
  },
  {
    concept: "订单状态（下发口径）",
    field: "ord_sub_order.status → OrderStatusView",
    backend: { javaConst: "shop-core/src/main/java/ai/neargo/shop/trade/order/contract/ContractOrderStatus.java" },
    clients: [
      { file: SHARED_TYPES, type: "OrderStatus" },
      { file: "ops-web/lib/types/order.ts", type: "OrderStatus" },
    ],
  },
  {
    concept: "售后单状态",
    field: "ord_after_sale.status",
    backend: {
      javaConst: "shop-core/src/main/java/ai/neargo/shop/trade/entity/OrdAfterSale.java",
      // 同一个类里还放着 type 列的取值（REFUND_ONLY 等），按名字排掉
      only: ["APPLIED", "WAIT_RETURN", "RETURNING", "REFUNDING", "WAIT_RECEIPT", "REFUNDED", "REJECTED",
        "ARBITRATING", "CLOSED"],
    },
    clients: [
      { file: SHARED_TYPES, type: "AfterSaleStatus" },
      { file: "ops-web/lib/types/aftersale.ts", type: "AfterSaleStatus" },
    ],
  },
  {
    concept: "履约方式",
    field: "ord_sub_order.fulfillment",
    backend: {
      // 取值域搬到了 base：商品域与交易域都要用它，而商品域不能依赖交易域。
      // OrdSubOrder 那四个常量现在只是引用（= Fulfillments.X），
      // 继续指着它会**提不出任何字面量** —— 那正是这条 fatal 断言拦下来的情况。
      javaConst: "shop-base/src/main/java/ai/neargo/shop/common/Fulfillments.java",
      // STORE_VERIFY / APPOINTMENT 于 2026-08-17 接通（服务履约一、二期）。
      // INSTANT 未接，由端上的 PLANNED_FULFILLMENTS 申报，不在这里列
      only: ["STORE_PICKUP", "NEIGHBOR_PICKUP", "MERCHANT_DELIVERY", "EXPRESS",
        "STORE_VERIFY", "APPOINTMENT"],
    },
    clients: [
      { file: SHARED_CONST, const: "FULFILLMENT", planned: "PLANNED_FULFILLMENTS" },
      // 漏登过一次：ops-web 因此多了一个后端没有的 SERVICE，而对账一路绿灯
      { file: "ops-web/lib/types/order.ts", type: "FulfillmentType", plannedValues: [] },
    ],
  },
  {
    concept: "五品类（商品形态）",
    field: "prd_goods.type",
    backend: { ddl: ["prd_goods", "type"] },
    clients: [{ file: SHARED_CONST, const: "CATEGORY_TYPE" }],
  },
  {
    /*
     * 登记这一条是**为了钉住上面 ddlValues 那段注释里的教训**：
     * 它曾经读的是建表时那份旧注释 `PENDING/RECEIVED`，而这一列早被
     * `MODIFY COLUMN` 改成了 PLANNED/DISPATCHED/ARRIVED/SIGNED，两套词零重合。
     * 端上（ops-web 的 BatchStatus）一直是对的四个。
     * 也就是说：在解析器修好之前，谁登记这一列，谁就会拿到四条方向全反的「差异」。
     * 现在两侧逐字相等 —— 这条既是登记，也是那次修复的回归用例。
     */
    concept: "履约批次状态",
    field: "ful_batch.status",
    backend: { ddl: ["ful_batch", "status"] },
    clients: [{ file: "ops-web/lib/types/fulfillment.ts", type: "BatchStatus" }],
  },
  {
    concept: "售后原因",
    field: "ord_after_sale.reason",
    /*
     * 走 javaConst 不走 ddl：`ord_after_sale.reason` 那一列**没有列注释**，
     * 取值域只存在于 Java 侧。收编前它是 AfterSaleServiceImpl 里的裸 `List.of`，
     * 正因为不是 `static final String` 才登记不进来 —— 2026-09-06 提成
     * OrdAfterSale.REASON_* 之后才登得上。
     *
     * only 是必须的：这个实体上并排放着三组取值域（status / type / reason），
     * 不筛的话三组会混成一堆，与端上任何一个类型都对不上。
     */
    backend: {
      javaConst: "shop-core/src/main/java/ai/neargo/shop/trade/entity/OrdAfterSale.java",
      only: ["NOT_WANTED", "DAMAGED", "MISSING", "WRONG_ITEM", "QUALITY", "EXPIRED", "OTHER"],
    },
    clients: [{ file: SHARED_TYPES, type: "AfterSaleReason" }],
  },
  {
    concept: "商家经营状态",
    field: "mch_entity.status",
    // Frozen DDL documents ACTIVE/SUSPENDED/FROZEN; MchEntity.PENDING_LICENSE adds the live pre-license state.
    backend: { literal: ["PENDING_LICENSE", "ACTIVE", "SUSPENDED", "FROZEN"] },
    clients: [{ file: "ops-web/lib/types/merchant.ts", type: "MerchantStatus" }],
    // shared 的 MerchantStatus 是 B 端的**合并视图**（经营 × 审核 两张表合成一个
    // 「我现在能不能做生意」），不是这个字段的镜像 —— 见 skip 注释
  },
  {
    concept: "入驻审核状态",
    field: "mch_entity_apply.status",
    backend: { ddl: ["mch_entity_apply", "status"] },
    clients: [{ file: "ops-web/lib/types/merchant.ts", type: "ApplyStatus" }],
  },
  {
    concept: "营销活动类型",
    field: "mkt_campaign.type",
    backend: {
      javaConst: "shop-core/src/main/java/ai/neargo/shop/marketing/campaign/entity/MktCampaign.java",
      only: ["COUPON", "FULL_CUT", "FLASH", "BUY_GIFT"],
    },
    clients: [
      { file: SHARED_TYPES, type: "CampaignType" },
      { file: "ops-web/lib/types/marketing.ts", type: "CampaignType" },
    ],
  },
  {
    concept: "自提点类型",
    field: "cmt_pickup_point.type",
    backend: { ddl: ["cmt_pickup_point", "type"] },
    clients: [
      { file: SHARED_TYPES, type: "PickupPointType" },
      { file: "ops-web/lib/types/community.ts", type: "PickupPointType" },
    ],
  },
  {
    /*
     * 2026-09-09 从 known-unregistered-value-domains.txt 摘下来的第一条。
     *
     * 后端一直有正经的 `InvEnums.TransferStatus`（四个常量），端上却是
     * `status: string` + 一句注释写取值 —— 而注释里只写了三个，漏了 VOIDED，
     * 页面却已经在比较它。裸字面量比较有 7 处（在途角标、数量、操作条都挂在
     * SHIPPED 上），拼错一个字母不报错，那个分支从此不进。
     *
     * ops-web 侧没有调拨页面，所以 clients 只有一条 —— 不是漏登。
     */
    concept: "调拨单状态",
    field: "inv_transfer_order.status",
    backend: {
      javaConst: "inventory/inventory-domain/src/main/java/ai/neargo/inventory/domain/support/InvEnums.java",
      // InvEnums 是一个装了十几个取值域的壳（ReservationStatus / MasterStatus / …），
      // 不按名字排掉的话会把整个文件的常量都当成这一列的取值域
      only: ["DRAFT", "SHIPPED", "RECEIVED", "VOIDED"],
    },
    clients: [{ file: SHARED_TYPES, type: "TransferStatus" }],
  },
  /*
   * ── 2026-09-09 一批 22 条，从 known-unregistered-value-domains.txt 摘下来 ──
   *
   * 挑选口径**不是名字像**：先按「表名去域前缀 + 列名」找同名的端上类型（47 条命中），
   * 再把库列注释里的取值与端上联合体/常量对象的取值**排序后逐字比**，
   * 只有完全相同的才进来。
   *
   * 名字对得上而取值不同的 18 条一条没收。举一个说明为什么：
   * mch_payment_merchant.apply_status 对上的 ApplyStatus 是**入驻申请**的状态
   * （APPROVED/PENDING/REVIEWING/REJECTED），而这一列是**进件**状态
   * （ACTIVE/APPLYING/FROZEN/NONE/REJECTED）—— 同名不同物。
   * 收进来的后果不是多一条记录，是对账每轮报一次假差异，
   * 而假差异一多，这张表就没人看了。那 18 条要逐条判，是另一批的事。
   *
   * **有 4 条查出来了但没收**，它们不是名字问题，是端上多出后端没有的值：
   *   mkt_coupon.type        ops-web 多 NEWCOMER / TARGETED
   *   ord_sub_order.traffic_source  ops-web 多 INVITE / CHANNEL
   *   pmt_coupon.status      shared 多 ENDED；ops-web 多 DRAFT / ENDED
   *   rvw_appeal.status      ops-web 多 REJECTED
   * 后果是「端上按它筛，筛出来必然是空列表且不报错」。收进来会让这道闸当场变红，
   * 而**用 DISMISSED 豁免掉等于把真差异藏了**；它们也可能是 plannedValues
   * （计划中、后端还没上），但那要有依据，我没有。所以留在棘轮上，逐条判是下一批的事。
   */
  {
    concept: "社区提报单状态",
    field: "cmt_community_apply.status",
    backend: { ddl: ["cmt_community_apply", "status"] },
    clients: [
      // shared 侧是「常量对象 + 派生类型」，取值在 COMMUNITY_APPLY_STATUS 上，
      // 写 type: 会报「找不到声明」—— 那不是代码的问题，是登记写错了
      { file: SHARED_CONST, const: "COMMUNITY_APPLY_STATUS" },
      { file: "ops-web/lib/types/community.ts", type: "CommunityApplyStatus" },
    ],
  },
  {
    concept: "分享素材类型",
    field: "cnt_material.kind",
    backend: { ddl: ["cnt_material", "kind"] },
    clients: [{ file: "ops-web/lib/types/content.ts", type: "MaterialKind" }],
  },
  {
    concept: "分享素材可见范围",
    field: "cnt_material.scope",
    backend: { ddl: ["cnt_material", "scope"] },
    clients: [{ file: "ops-web/lib/types/content.ts", type: "MaterialScope" }],
  },
  {
    concept: "种草内容作者类型",
    field: "cnt_post.author_type",
    backend: { ddl: ["cnt_post", "author_type"] },
    clients: [{ file: "ops-web/lib/types/content.ts", type: "PostAuthorType" }],
  },
  {
    concept: "种草内容状态",
    field: "cnt_post.status",
    backend: { ddl: ["cnt_post", "status"] },
    clients: [{ file: "ops-web/lib/types/content.ts", type: "PostStatus" }],
  },
  {
    concept: "运单状态",
    field: "lgs_waybill.status",
    backend: { ddl: ["lgs_waybill", "status"] },
    clients: [{ file: "ops-web/lib/types/fulfillment.ts", type: "ShipmentStatus" }],
  },
  {
    concept: "门店审核状态",
    field: "mch_store_audit.status",
    backend: { ddl: ["mch_store_audit", "status"] },
    clients: [{ file: "ops-web/lib/types/store.ts", type: "StoreAuditStatus" }],
  },
  {
    concept: "违规类型",
    field: "mch_violation.type",
    backend: { ddl: ["mch_violation", "type"] },
    clients: [{ file: "ops-web/lib/types/merchant.ts", type: "ViolationType" }],
  },
  {
    concept: "归因冲突策略",
    field: "mkt_attribution_rule.conflict_policy",
    backend: { ddl: ["mkt_attribution_rule", "conflict_policy"] },
    clients: [{ file: "ops-web/lib/types/growth.ts", type: "ConflictPolicy" }],
  },
  {
    concept: "营销活动状态（老模型）",
    field: "mkt_campaign.status",
    backend: { ddl: ["mkt_campaign", "status"] },
    clients: [{ file: SHARED_TYPES, type: "CampaignStatus" }],
  },
  {
    concept: "售后责任方",
    field: "ord_after_sale.liability",
    backend: { ddl: ["ord_after_sale", "liability"] },
    clients: [{ file: "ops-web/lib/types/aftersale.ts", type: "Liability" }],
  },
  {
    /*
     * 2026-09-09 从上面那 4 条「查到但没收」里摘下来的第一条。
     * ops-web 的 CouponType 曾经多出 NEWCOMER / TARGETED —— 三条证据都指向删：
     * 库列注释是 `FULL_CUT 满减 / DISCOUNT 折扣`；`discountFor` 从未处理过它们
     * （ops-web 自己的注释就写着「没有折扣算法撑着，建券表单不给选」）；
     * 而 TARGETED 在后端是**另一个字段**的值（PmtCoupon.ISSUE_TARGETED 是发放方式）。
     * 它们却有三语标签、mock 数据和「按券类型筛选」——筛「新人」永远空列表且不报错。
     */
    concept: "券类型（老模型）",
    field: "mkt_coupon.type",
    backend: { ddl: ["mkt_coupon", "type"] },
    clients: [
      { file: SHARED_TYPES, type: "CouponType" },
      { file: "ops-web/lib/types/marketing.ts", type: "CouponType" },
    ],
  },
  {
    concept: "券状态（新模型）",
    field: "pmt_coupon.status",
    backend: { ddl: ["pmt_coupon", "status"] },
    clients: [{ file: SHARED_TYPES, type: "CouponStatus" }],
  },
  {
    /*
     * 2026-09-09 那批「查到但没收」的 4 条里，这一条与 pmt_coupon.status
     * 都是**量具造的假阳性** —— 注释 `PENDING/UPHELD(差评下架)/REJECTED(评价保留)`
     * 在第一个括号处被截断，REJECTED 丢掉，于是报成「端上多出来的值」。
     * 解析器修好之后两侧逐字相等。这条既是登记，也是那次修复的回归用例。
     */
    concept: "评价申诉状态",
    field: "rvw_appeal.status",
    backend: { ddl: ["rvw_appeal", "status"] },
    clients: [{ file: "ops-web/lib/types/review.ts", type: "AppealStatus" }],
  },
  {
    /*
     * 2026-09-10：那批 4 条「查到但没收」的最后一条。前两条（pmt_coupon.status /
     * rvw_appeal.status）是量具造的假阳性，这一条是真的 ——
     * 它的库列注释没有括号，不受那个截断 bug 影响。
     *
     * ops-web 的 TrafficSource 曾多出 INVITE / CHANNEL，已删：后端那一列只有两个值
     * 且「下单时固化」；shared 同名类型也只有两个；而 **ops-web 自己就在绕开它** ——
     * finance.ts 专门定义了 FeeTrafficSource，注释写着「只有两档，比订单上的
     * TrafficSource（还有 INVITE / CHANNEL）窄」。多出的两个更像归因来源
     * （本端另有 AttrSource = STORE_CODE | INVITER | CHANNEL），是两个域串了。
     */
    concept: "客流来源（订单）",
    field: "ord_sub_order.traffic_source",
    backend: { ddl: ["ord_sub_order", "traffic_source"] },
    clients: [
      { file: SHARED_TYPES, type: "TrafficSource" },
      { file: "ops-web/lib/types/order.ts", type: "TrafficSource" },
    ],
  },
  {
    /*
     * ── 2026-09-10：valuesInComment 修准之后新看见的 13 个取值域，能收的 4 条 ──
     *
     * 另外 9 条没收，两类原因：
     *   ① 端上根本没有对应类型（mbr_member.status / prd_goods.audit_status /
     *      sys_region.source 等 8 条）—— 为登记而造一个没人用的类型比不登记更糟；
     *   ② **取值撞了但不是同一件事**：sys_region.audit_status 的
     *      PENDING/APPROVED/REJECTED 与 CommunityApplyStatus 逐字相同，
     *      但那是「商家提报社区」的单据状态，这是「区划条目」的审核状态；
     *      prd_spec_template.scope 的 PLATFORM/MERCHANT 也撞上了 CouponFunder。
     *      按取值相同就连线，等于把两个概念焊死 —— 这正是本工具要防的那一型。
     */
    concept: "经营模式（门店）",
    field: "mch_store.business_mode",
    backend: { ddl: ["mch_store", "business_mode"] },
    clients: [{ file: "ops-web/lib/types/finance.ts", type: "BusinessMode" }],
  },
  {
    concept: "经营模式（费率规则）",
    field: "stl_fee_rule.business_mode",
    backend: { ddl: ["stl_fee_rule", "business_mode"] },
    clients: [{ file: "ops-web/lib/types/finance.ts", type: "BusinessMode" }],
  },
  {
    concept: "规格模板适用范围",
    field: "prd_spec_template.scope",
    backend: { ddl: ["prd_spec_template", "scope"] },
    clients: [{ file: SHARED_TYPES, type: "SpecTemplateScope" }],
  },
  {
    concept: "对账差异类型",
    field: "stl_recon_diff.diff_type",
    backend: {
      javaConst: "pay/pay-domain/src/main/java/ai/neargo/shop/pay/entity/StlReconDiff.java",
      only: ["CHANNEL_ONLY", "PLATFORM_ONLY", "AMOUNT_DIFF", "REFUND_ABNORMAL", "REFUND_LATE_SUCCESS", "REFUND_CLOSED"],
    },
    clients: [{ file: "ops-web/lib/types/payment.ts", type: "ReconDiffType" }],
  },
  {
    concept: "券出资方",
    field: "pmt_coupon.funder",
    backend: { ddl: ["pmt_coupon", "funder"] },
    clients: [{ file: SHARED_TYPES, type: "CouponFunder" }],
  },
  {
    concept: "风控主体类型（黑名单）",
    field: "risk_blacklist.subject_type",
    backend: { ddl: ["risk_blacklist", "subject_type"] },
    clients: [{ file: "ops-web/lib/types/risk.ts", type: "SubjectType" }],
  },
  {
    concept: "风控主体类型（事件）",
    field: "risk_event.subject_type",
    backend: { ddl: ["risk_event", "subject_type"] },
    clients: [{ file: "ops-web/lib/types/risk.ts", type: "SubjectType" }],
  },
  {
    concept: "评价状态",
    field: "rvw_review.status",
    backend: { ddl: ["rvw_review", "status"] },
    clients: [{ file: "ops-web/lib/types/review.ts", type: "ReviewStatus" }],
  },
  {
    concept: "客流来源（费率规则）",
    field: "stl_fee_rule.traffic_source",
    backend: { ddl: ["stl_fee_rule", "traffic_source"] },
    clients: [{ file: SHARED_TYPES, type: "TrafficSource" }],
  },
  {
    concept: "对账范围",
    field: "stl_settle_batch.recon_scope",
    backend: { ddl: ["stl_settle_batch", "recon_scope"] },
    clients: [{ file: "ops-web/lib/types/finance.ts", type: "ReconScope" }],
  },
  {
    concept: "放款记录状态",
    field: "stl_payout.status",
    backend: { ddl: ["stl_payout", "status"] },
    clients: [{ file: "ops-web/lib/types/finance.ts", type: "PayoutStatus" }],
  },
  {
    concept: "放款通道",
    field: "stl_payout.channel",
    backend: { ddl: ["stl_payout", "channel"] },
    clients: [{ file: "ops-web/lib/types/finance.ts", type: "PayoutChannel" }],
  },
  {
    concept: "结算批次状态",
    field: "stl_settle_batch.status",
    backend: { ddl: ["stl_settle_batch", "status"] },
    clients: [
      { file: SHARED_TYPES, type: "SettleBatchStatus" },
      { file: "ops-web/lib/types/finance.ts", type: "SettleBatchStatus" },
    ],
  },
  {
    concept: "商品提交历史里一个版本的状态",
    field: "prd_goods_revision.status",
    backend: { ddl: ["prd_goods_revision", "status"] },
    clients: [
      { file: "b-app/src/api/contract.ts", type: "GoodsRevisionStatus" },
    ],
  },
  {
    concept: "商品提交历史里一个版本怎么录的",
    field: "prd_goods_revision.entry_source",
    backend: { ddl: ["prd_goods_revision", "entry_source"] },
    clients: [
      { file: "b-app/src/api/contract.ts", type: "GoodsEntrySource" },
    ],
  },
  /*
   * ── 元器件（独立服务 elec-svc · 独立库 ai_shop_elec）──
   *
   * **clients 暂时是空的**，而不是把这些列 DISMISSED 掉：端上契约还没建
   * （小程序分包是 P2 的事），今天没有第二份取值可对。空 clients 的含义是
   * 「这一列已经判过：它确实是取值域，端上还没有对应声明」——
   * 与「没人看过」在数据里分得开，这正是这张表存在的理由。
   *
   * ⚠️ **建端上契约那天要回来把 clients 填上**，否则两边的取值会各走各的，
   * 而症状是「按状态筛，筛出来永远是空列表且不报错」。
   */
];

/**
 * 显式不比对的项。每条都要写清楚**为什么这个差异是对的**，
 * 而不是「暂时先放过」—— 后者会让这张表变成垃圾场（豁免名单静音过一次真 bug，
 * 见 docs/technical/design/枚举统一方案.md §0）。
 */
const INTENTIONAL = new Map([
  [
    "ops-web:CampaignType",
    "**重名但不是同一个东西**：ops-web 的 Campaign 是平台投放场次（带 position，" +
      "秒杀场按投放位置分组做重叠校验），由运营建；mkt_campaign 是店铺级活动" +
      "（entity_no NOT NULL，不跨店），由商家建。后端确无对应表。" +
      "按 mkt_campaign 那套改名等于把两个概念合并成一个 —— 见 " +
      "ops-web/lib/types/marketing.ts 的注释与 docs/technical/archive/营销枚举对账报告.md §1③。",
  ],
  [
    "shared:MerchantStatus",
    "B 端的合并视图：库里坚持把经营(mch_entity.status)与审核(mch_entity_apply.status)" +
      "分成两张表（驳回一份申请 ≠ 封禁一家店，操作人、审计口径、可逆性全不同），" +
      "而 B 端首页要在一个地方回答「我现在能不能做生意」。NONE/APPLYING 是端上派生的词。" +
      "**这个映射本身该有名字有测试**（阶段三 3.1），而不是靠调用方自己 switch。",
  ],
]);

// ─────────────────────────────────────────────────────────────────────────────

/** 取 Java 常量类里的 `public static final String X = "值";` */
function javaConstValues(rel, only) {
  const src = readFileSync(join(ROOT, "backend", rel), "utf8");
  const out = [];
  for (const m of src.matchAll(/static final String \w+\s*=\s*"([A-Z][A-Z0-9_]*)"/g)) {
    out.push(m[1]);
  }
  // 契约可以直接引用另一模块的实体或接口常量，按全限定类名解析真实值。
  const references = /static final String \w+\s*=\s*((?:\w+\.)+\w+)\.(\w+)\s*;/g;
  for (const [, owner, name] of src.matchAll(references)) {
    const backend = join(ROOT, "backend");
    const sources = assertScanScope(backendModules(backend))
      .map((mod) => join(backend, mod, "src/main/java", ...owner.split(".")) + ".java")
      .filter(existsSync);
    if (sources.length !== 1) throw new Error("不能唯一定位常量类 " + owner);
    const constant = new RegExp('\\bString\\s+' + name + '\\s*=\\s*"([A-Z][A-Z0-9_]*)"\\s*;');
    const value = readFileSync(sources[0], "utf8").match(constant)?.[1];
    if (!value) throw new Error("不能解析常量 " + owner + "." + name);
    out.push(value);
  }
  return only ? out.filter((v) => only.includes(v)) : out;
}

/**
 * 取某一列的取值域（来自它**当前**的列注释）。
 *
 * <p><b>解析走 `scripts/lib/ddl.mjs`，不自己写。</b>2026-09-06 这里曾手写一份
 * CREATE TABLE 解析，与 {@link surface} 那份是同一天被换掉的第二处 ——
 * 换 surface 时漏了它，而它是**活路径**：`FIELDS` 里 `backend: { ddl: [...] }`
 * 那几条走的就是它。三个缺陷同样在：
 *
 * <ul>
 *   <li>收尾写死 `) ENGINE` —— 195 张表里有 67 张找不到（合法的 `) COMMENT='…';`）；</li>
 *   <li>只扫平台迁移目录 —— 进销存那条独立 Flyway 历史读不到；</li>
 *   <li><b>不重放 `ALTER`</b> —— 这一条最要紧，因为它**不报错、直接给错答案**：
 *       列注释被后续 `MODIFY COLUMN` 改过时读到的是建表时那份旧的。
 *       实测 `ful_batch.status`：旧注释 `PENDING/RECEIVED`，实际
 *       `PLANNED/DISPATCHED/ARRIVED/SIGNED` —— <b>两套词零重合</b>。
 *       而 ops-web 的 `BatchStatus` 正是后面这四个，也就是端上对、判据错。
 *       谁要是登记了这一列，这道闸门会把端上四个全报成「后端不认的词」、
 *       把旧的两个报成「端上缺的」，四条全反，而且报得很确定 ——
 *       一个会给出确定错答案的工具，比没有这个工具更糟。</li>
 * </ul>
 */
function ddlValues(table, column) {
  const def = schema().get(table);
  if (!def) {
    return { error: `找不到 ${table} 的建表语句（重放全部迁移之后仍然没有这张表）` };
  }
  const col = (def.cols ?? []).find((c) => c.name === column);
  if (!col) {
    return { error: `${table} 里没有 ${column} 这一列` };
  }
  if (!col.comment) {
    return { error: `${table}.${column} 没有列注释，取值域无处可查` };
  }
  const vals = valuesInComment(col.comment);
  if (!vals.length) {
    return { error: `${table}.${column} 的注释里没有取值域：${col.comment}` };
  }
  return { values: vals };
}

/** 端上：字面量联合类型 `export type X = "A" | "B";` */
function unionValues(src, name) {
  const m = src.match(new RegExp(`export type ${name}\\s*=\\s*((?:[^;]*?"[^"]+"[^;]*?)+);`));
  if (!m) return null;
  return [...m[1].matchAll(/"([^"]+)"/g)].map((x) => x[1]);
}

/** Closed union declared on a DTO field, including the print operation response. */
function interfaceUnionValues(src, type, property) {
  const body = src.match(new RegExp(`export\\s+interface\\s+${type}\\s*\\{([\\s\\S]*?)\\}`))?.[1];
  const value = body?.match(new RegExp(`\\b${property}\\s*:\\s*((?:["'][^"']+["']\\s*\\|?\\s*)+)(?:;|$)`))?.[1];
  return value ? [...value.matchAll(/["']([^"']+)["']/g)].map((m) => m[1]) : null;
}

/** 端上：常量对象 `export const X = { A: "a" } as const;` */
function constValues(src, name) {
  const m = src.match(new RegExp(`export const ${name} = \\{([^}]*)\\} as const;`));
  if (!m) return null;
  return [...m[1].matchAll(/:\s*"([^"]+)"/g)].map((x) => x[1]);
}

/** 白名单数组 `export const X: readonly string[] = [A.B, ...];` —— 取引用到的常量值 */
function plannedValues(src, name, ownerConst) {
  const m = src.match(new RegExp(`export const ${name}[^=]*=\\s*\\[([^\\]]*)\\]`));
  if (!m) return [];
  const owner = new Map();
  const om = src.match(new RegExp(`export const ${ownerConst} = \\{([^}]*)\\} as const;`));
  if (om) for (const e of om[1].matchAll(/(\w+):\s*"([^"]+)"/g)) owner.set(e[1], e[2]);
  return [...m[1].matchAll(new RegExp(`${ownerConst}\\.(\\w+)`, "g"))]
    .map((x) => owner.get(x[1]))
    .filter(Boolean);
}

/**
 * 显式驳回：看过了，这一列<b>不是</b>受限取值域。
 *
 * <p>与「还没人看过」必须在数据里分得开 —— 把没看过的显示成没问题，
 * 比没有登记表更危险（同 `enum-registry.ts` 的 `UNREVIEWED` 那条教训）。
 *
 * <p>今天这里只有一类：**候选启发式自己的误报**。列注释里出现斜杠分隔的大写词
 * 不一定是取值域，日期格式（`YYYY/MM/DD`）长得一模一样。
 * 业务层面的「这一列不是受限取值域」要由做登记的人写，不要替他判 ——
 * 那是 §3 待业务拍板的第 4 条（驳回理由谁把关）。
 */
export const DISMISSED = [
  { key: "mbr_guest_registration.contact_cipher", why: "AES-GCM names the encryption algorithm for opaque contact ciphertext, not stored enum alternatives; member credentials are never exposed as a customer fact." },
  { key: "mbr_guest_registration.claim_token_cipher", why: "AES-GCM names the encryption algorithm for opaque claim-token ciphertext, not stored enum alternatives; this credential is internal to the member owner." },
  // 测试身份白名单（TDD-测试身份白名单登录）：只在运营端「测试号」页签维护，端上类型 ops-web TestIdentityType 已登记
  { key: "usr_test_identity.identity_type", why: "测试白名单身份类型（PHONE / EMAIL），只有运营端一页使用，具名类型 TestIdentityType 已进枚举登记表" },
  // 进销存独立服务平台层（V16，TDD-进销存独立服务与多业态 §2.4）：服务间内部取值，没有任何端上类型
  { key: "inv_client_system.status", why: "进销存独立服务的调用系统登记状态（ACTIVE / DISABLED），只给服务自己判是否放行，端上不展示" },
  { key: "inv_client_system.system_code", why: "调用系统码（SHOP / SHAREHUB / CHARGING）是开放集合，靠登记表管理而不是枚举；端上不展示" },
  // V17：独立服务接口返回这些值给宿主后端（ShareHub / 充电桩），宿主自己展示；ai-shop 三端都不消费。
  // 宿主前端接入后由宿主的契约对账，不在本仓库的端上类型里
  { key: "inv_item.tracking_mode", why: "进销存独立服务的物料跟踪方式（QUANTITY / SERIAL），只经 /api/inventory/v1 给宿主后端，ai-shop 三端不展示" },
  { key: "inv_item.gate_policy", why: "入库放行策略（NONE / REF_REQUIRED），同上，只给宿主后端" },
  { key: "inv_stock_hold.reason", why: "冻结原因（COUNT / RETURN_PENDING / MANUAL），独立服务内部与宿主后端用，ai-shop 三端不展示" },
  { key: "inv_stock_hold.status", why: "冻结状态（ACTIVE / RELEASED），同上" },
  { key: "inv_document_serial.doc_kind", why: "单据方向（IN / OUT），与 inv_ledger.doc_kind 同一取值，独立服务内部关联用，端上不展示" },
  { key: "inv_stock_episode.status", why: "在库周期状态（OPEN / CLOSED），只在独立服务内判「在不在仓」，宿主看到的是在仓 SN 列表，端上不展示" },
  // V19 出库池：经 /api/inventory/v1/dispatch-pool 回给宿主后端（ShareHub 的出库池页由宿主自己展示），ai-shop 三端不消费
  { key: "inv_dispatch_item.status", why: "出库池状态（AVAILABLE / CLAIMED / REVOKED / RETURNED），只给宿主后端，ai-shop 三端不展示" },
  { key: "inv_dispatch_claim.status", why: "领取状态（ACTIVE / RELEASED / CLOSED），独立服务内部，生成列唯一索引靠它" },
  { key: "inv_dispatch_adjust.action", why: "出库池调整动作（REDIRECT / REVOKE），只追加的审计快照，端上不展示" },
  { key: "inv_count_scan.verdict", why: "盘点扫码判定（IN_SCOPE / OUT_OF_SCOPE / NOT_IN_STOCK / UNKNOWN），经独立服务接口给宿主后端，ai-shop 三端不展示" },
  { key: "inv_target_ref.status", why: "外部目标状态（ACTIVE / DISABLED），由宿主同步来、回给宿主，ai-shop 三端不展示" },
  { key: "inv_owner.write_authority", why: "一本账的写入方（EMBEDDED / SVC），商城切流按业主翻转用的内部开关，只在服务入口判定，端上不展示" },
  { key: "sv_release.activity_no", why: "Core活动业务编号；注释中的V2、PLAN、NULL说明来源与历史可空性，不是有限取值域。" },
  { key: "sv_release.draft_revision_no", why: "活动草稿修订业务编号；注释中的V2、PLAN、NULL说明来源与历史可空性，不是有限取值域。" },
  { key: "pmt_preset_template.template_code", why: "AP/EP是活动/付费产品编号前缀，实际AP001等为业务键，不是二值枚举。" },
  {
    key: "ord_shipment.status",
    why: "订单服务 2.0 发货单（V401）的内部状态（CREATED / SHIPPED / DELIVERED / RECEIVED / VOIDED）。"
      + "新内核尚未接线、**不下发给任何端** —— 对外只有订单的 7 个契约状态。接线下发包裹状态那天改登记 FIELDS",
  },
  {
    key: "ord_shipment.fulfillment",
    why: "与 ord_sub_order.fulfillment 同一取值域（已在 FIELDS 登记、三端对过），这里是发货单上的快照。"
      + "新内核尚未接线、不下发；接线时随 ord_sub_order.fulfillment 一起对账",
  },
  { key: "prd_sell_rule.param", why: "数字列（件数或百分比）。注释里点名了 RESERVE / CAP / MANUAL 是在说「哪几种规则用件数」，不是取值域 —— 候选启发式的误报" },
  { key: "stl_settle_invoice.period", why: "日期格式 YYYY/MM，不是取值域 —— 候选启发式的误报" },
  { key: "ful_batch.arrive_date", why: "日期格式 YYYY/MM/DD，同上" },
  { key: "lgs_waybill.profile", why: "物流内部取值（WX / SELF：能不能调微信物流接口），端上不展示、没有对应的前端类型（TDD-物流模块 §2.2）" },
  { key: "lgs_waybill_node.mode", why: "物流内部取值（PUSH / QUERY：节点怎么来的），只给排查看，端上不展示" },
  { key: "lgs_waybill.receiver_phone_enc", why: "注释里的 AES-GCM 是加密算法名，不是取值域 —— 候选启发式的误报" },
  { key: "stl_recon_diff.bill_date", why: "日期格式 YYYY/MM/DD，同上" },
  { key: "pmt_period.period_date", why: "日期格式 YYYY/MM/DD，同上" },
  { key: "pmt_period.pickup_date", why: "日期格式 YYYY/MM/DD，同上" },
  { key: "pmt_activity.owner", why: "服务端内部的归属标记（MERCHANT / PLATFORM），不下发给任何端 —— 平台活动走单独的端点与类型" },
  {
    key: "stl_bank_flow.direction",
    why: "银行流水的收支方向（OUT / IN），**不下发给任何端**：一期只有导入，"
      + "运营端拿到的是「入库/跳过/失败」三个计数，没有流水明细页。"
      + "方向的取值域实际住在 BankFlowCsvParser 里（各家银行的借/贷/支出/收入都归一化成这两个），"
      + "端上没有对应类型。**将来做流水列表页时改成登记 FIELDS** —— "
      + "现在为了让闸门有东西可比而造一个没人用的端上类型，是拿假接线换绿",
  },
  {
    key: "stl_bill.freight_ship_mode",
    why: "结算单上这一单的发货方式（PLATFORM_CALL 平台代寄 / MERCHANT_SELF 商家自寄；非快递单为 NULL），"
      + "**不下发给任何端**：它在 SettleServiceImpl 里只做一件事 —— 判断这一单的运费该不该算进佣金基数"
      + "（平台代寄时平台已付快递费，再抽一次就是收两遍）。"
      + "三端零处引用（`grep -rn freightShipMode packages/shared/src c-app/src b-app/src ops-web` 为空）。"
      + "**将来做运费对账页时改成登记 FIELDS** —— V367 建的 idx_stl_bill_freight 就是为那一页留的，"
      + "但现在为了让闸门有东西可比而造一个没人用的端上类型，是拿假接线换绿",
  },
  { key: "pmt_activity_rule.kind", why: "自己组合的行类型（CONDITION / BENEFIT），只在服务端读写，端上拿到的是拼好的一句话" },
  {
    key: "geo_place.kind",
    why: "端上 PLACE_KIND 的**真子集**，不是同一个取值域。"
      + "PLACE_KIND 多一档 COMMUNITY（「落进了我们自己的聚落围栏」），"
      + "而那一档按定义永远不会落到这张表里 —— 一个 geo_place 行不是聚落。"
      + "登记成同一个字段会逐字比对出一个必然的差异，"
      + "而把 COMMUNITY 加进建表注释才是真的错：那会让人以为这张表里存得下它",
  },
];

/**
 * 代码侧可见面：建表注释里枚举了取值的列。
 *
 * <p>⚠️ **这不是覆盖率的分母。** 分母应当是需求端定义的领域对象及其取值域
 * （见 TDD-取值域按字段对账-补全登记 §2.2），而那份定义今天基本不存在
 * （17 个 L2 域里只有三处写全）。这里扫出来的是**另一半** ——
 * 「代码里实际有什么」。拿它当分母会得到一个自证的覆盖率：
 * 分母是自己扫出来的，需求里有、代码没实现的那一类永远不在里面。
 *
 * <p>那它有什么用：让「已登记 N 个」旁边有一个可点名的清单，
 * 而不是一个谁都不知道有多大的空白。
 * （这里不写具体数字：CLI 里那句刚从写死的 8 改成 `FIELDS.length`，
 *   而这条注释还停在 8 —— 手抄的数字在注释里一样会漂，只是没人跑它。）
 *
 * <p><b>解析走 `scripts/lib/ddl.mjs`，不自己写。</b>2026-09-06 第一版在这里手写了
 * 第四份 CREATE TABLE 解析，把那份共用解析器早就修好的三个缺陷原样重现了一遍：
 * 收尾写死 `) ENGINE`（14 张表用的是合法的 `) COMMENT='…';`，整张匹配不上）、
 * 只扫平台迁移目录（进销存是另一条 Flyway 历史）、只读建表体不重放
 * `ADD COLUMN` / `MODIFY COLUMN`（后加的列与改过的列注释全看不见）。
 * 后果不是报错是**静默少数**：可见面报 134，实际 206，少 39%，
 * 而这个数正是下面棘轮与 `known-unregistered-value-domains.txt` 的依据。
 * ddl.mjs 的文件头写着这套逻辑曾在三个脚本里各写一遍、「修一处等于漏两处」——
 * 那一版是第四份。
 */
export function surface() {
  const tables = schema();

  /*
   * 扫描面的下界。**没有这一条，解析器哪天读不到东西，这里会安静地返回空 Map** ——
   * 未判定面变成 0、棘轮里每一行都成了「已判定完」，一片绿。
   * 这就是本仓库反复付过代价的形状：「找出违规」型判据，少扫等于全绿。
   */
  if (tables.size < 150) {
    throw new Error(
      `DDL 只解析出 ${tables.size} 张表（下界 150）—— 解析器或迁移目录出问题了。`
        + "不抛的话可见面会静默变空，未判定面跟着归零，而那看起来像是活干完了。",
    );
  }

  const out = new Map();
  for (const [table, def] of tables) {
    for (const col of def.cols ?? []) {
      const vals = valuesInComment(col.comment ?? "");
      if (vals.length >= 2) out.set(`${table}.${col.name}`, vals);
    }
  }
  return out;
}

/**
 * 列注释里的取值域。两种写法都要认（与 {@link ddlValues} 同一套判据）：
 *   `A/B/C：说明`      —— 取值挤在开头
 *   `A=说明 / B=说明`  —— 每个取值自带说明
 */
function valuesInComment(comment) {
  const eq = [...comment.matchAll(/\b([A-Z][A-Z0-9_]+)\s*=/g)].map((x) => x[1]);
  if (eq.length) return eq;
  /*
   * ⚠️ **括号是插在取值中间的说明，不是取值域的结尾。**
   *
   * 这里原来是 `comment.split(/[：:，,（(]/)[0]` —— 在第一个括号处截断。
   * 于是 `ACTIVE / PAUSED 暂停发放（已领的不受影响）/ ENDED` 只抽出前两个，
   * **ENDED 被静默丢掉**，然后报成「端上多出来的值，按它筛必然是空列表」——
   * 一个方向完全相反的假结论。2026-09-09 量过：24 个列受影响，
   * 最重的是 `prd_goods.audit_status`（四个值只抽出 DRAFT 一个）
   * 与 `stl_payment.direction`（丢掉 SUBSIDY_REVERSE 与 PAYOUT）。
   *
   * 改法两步，缺一不可：
   *   ① 先**剥掉成对括号**里的内容 —— 那是说明，不是值；
   *   ② 再在 `。` 或 `：，` 处截断 —— 句号之后是散文。
   * 只做 ① 会从散文里抽出假值（`kind=NOTICE 才有意义` 抽出 NOTICE、
   * 布尔列 `stock_restored` 抽出 RETURN_REFUND）；只做 ② 修不了本来的漏抽。
   * 两步一起：18 个列多抽出真取值，23 个列去掉误抽的假值，两个方向都变准。
   */
  const noParen = comment.replace(/（[^）]*）/g, " ").replace(/\([^)]*\)/g, " ");
  return [...noParen.split(/[。：:，,]/)[0].matchAll(/([A-Z][A-Z0-9_]{1,})/g)].map((x) => x[1]);
}

/** 已判定 = 登记进 FIELDS ∪ 显式驳回 */
function judged() {
  const out = new Set(DISMISSED.map((d) => d.key));
  for (const f of FIELDS) out.add(f.field.split(/\s*(?:→|@)\s*/)[0].trim());
  return out;
}

/**
 * 未判定：代码侧可见、既没登记也没驳回的列。**点名，不只给个数。**
 *
 * <p>只给总数的话，「126 个未判定」这句话没有任何人能据它做下一步 ——
 * 而点名之后它就是一份可以逐条消化的清单。
 */
export function uncovered() {
  const seen = judged();
  return [...surface().entries()]
    .filter(([key]) => !seen.has(key))
    .map(([key, values]) => ({ key, values }))
    .sort((a, b) => (a.key < b.key ? -1 : 1));
}

/** 未判定清单的棘轮基线：只准变短。文件头写着它为什么不是分母。 */
export const RATCHET_FILE = "known-unregistered-value-domains.txt";

/**
 * 与基线比对。
 *
 * <p>比「数变大就红」更严一档：**按 key 比**。只盯数量的话，
 * 判定掉一条、又新加一列带取值注释的表，数字不变而新的那条溜进来了。
 */
export function ratchet(un = uncovered()) {
  const path = join(ROOT, RATCHET_FILE);
  const base = new Set(
    (existsSync(path) ? readFileSync(path, "utf8") : "")
      .split("\n")
      .map((l) => l.trim())
      .filter((l) => l && !l.startsWith("#")),
  );
  const now = new Set(un.map((u) => u.key));
  return {
    added: un.filter((u) => !base.has(u.key)),
    fixed: [...base].filter((k) => !now.has(k)).sort(),
  };
}

export function audit() {
  const problems = [];
  const skipped = [];

  for (const f of FIELDS) {
    let backend, err;
    if (f.backend.javaConst) backend = javaConstValues(f.backend.javaConst, f.backend.only);
    else if (f.backend.ddl) {
      const r = ddlValues(...f.backend.ddl);
      if (r.error) err = r.error;
      else backend = f.backend.only ? r.values.filter((v) => f.backend.only.includes(v)) : r.values;
    } else backend = f.backend.literal;

    if (err || !backend?.length) {
      problems.push({ concept: f.concept, field: f.field, fatal: err || "后端取值域为空" });
      continue;
    }

    for (const c of f.clients) {
      const label = c.file.startsWith("ops-web") ? "ops-web" : "shared";
      const key = `${label}:${c.type || c.const}`;
      if (INTENTIONAL.has(key)) {
        skipped.push({ key, why: INTENTIONAL.get(key) });
        continue;
      }
      const path = join(ROOT, c.file);
      if (!existsSync(path)) continue;
      // 目录（shared 的 types/）整份读进来；文件照旧
      const src = statSync(path).isDirectory()
        ? readdirSync(path).filter((f) => f.endsWith(".ts"))
          .map((f) => readFileSync(join(path, f), "utf8")).join("\n")
        : readFileSync(path, "utf8");
      const declared = c.property
        ? interfaceUnionValues(src, c.type, c.property)
        : c.type ? unionValues(src, c.type) : constValues(src, c.const);
      if (!declared) {
        problems.push({
          concept: f.concept, field: f.field, client: key,
          fatal: `端上找不到 ${c.type || c.const} 的声明（改名了？还是内联成字面量了？）`,
        });
        continue;
      }
      const planned = c.plannedValues ?? (c.planned ? plannedValues(src, c.planned, c.const) : []);
      const b = new Set(backend);
      const d = new Set(declared);
      const clientOnly = declared.filter((v) => !b.has(v) && !planned.includes(v));
      const backendOnly = backend.filter((v) => !d.has(v));
      if (clientOnly.length || backendOnly.length) {
        problems.push({
          concept: f.concept, field: f.field, client: key,
          clientOnly, backendOnly,
          planned: planned.filter((v) => !b.has(v)),
        });
      }
    }
  }
  return { problems, skipped };
}

// ─────────────────────────────────────────────────────────────────────────────

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const { problems, skipped } = audit();

  console.log("枚举对账 · 按字段比对取值域\n");
  console.log(`已登记 ${FIELDS.length} 个 wire 字段、显式驳回 ${DISMISSED.length} 列。\n`);

  const un = uncovered();
  const { added, fixed } = ratchet(un);
  console.log(`代码侧可见面 ${surface().size} 列，其中 ${un.length} 列还没有人判定过。`);
  console.log("（这不是覆盖率的分母 —— 分母应当是需求端定义的取值域，见 TDD §2.2。");
  console.log(`  这里只是让「已登记 ${FIELDS.length} 个」旁边有一份点得出名字的清单。）\n`);
  if (added.length) {
    console.log(`❌ 新出现 ${added.length} 列未判定的取值域（不在 ${RATCHET_FILE} 里）：`);
    for (const u of added) console.log(`   ${u.key}  ${u.values.join("/")}`);
    console.log("   → 登记进 FIELDS，或写进 DISMISSED 并给理由；两者都不做就把它加进基线并说明为什么\n");
  }
  if (fixed.length) {
    console.log(`🎉 这 ${fixed.length} 列已经判定完了，从 ${RATCHET_FILE} 里删掉（清单只准变短）：`);
    for (const k of fixed) console.log(`   ${k}`);
    console.log("");
  }

  if (!problems.length) {
    console.log("✅ 每个字段两侧的取值域完全一致\n");
  } else {
    for (const p of problems) {
      console.log(`── ${p.concept}  (${p.field})`);
      if (p.client) console.log(`   端：${p.client}`);
      if (p.fatal) {
        console.log(`   ❌ ${p.fatal}`);
      } else {
        if (p.clientOnly.length) {
          console.log(`   端上有、后端没有：${p.clientOnly.join(", ")}`);
          console.log(`     → 端上按它筛，筛出来的必然是空列表（不报错）`);
        }
        if (p.backendOnly.length) {
          console.log(`   后端有、端上没有：${p.backendOnly.join(", ")}`);
          console.log(`     → 后端下发时端上落进兜底分支，或把 i18n 键原样显示给用户`);
        }
        if (p.planned?.length) console.log(`   （已知待实现，不计入：${p.planned.join(", ")}）`);
      }
      console.log("");
    }
  }

  if (skipped.length) {
    console.log("── 显式豁免（差异是有意的）──");
    for (const s of skipped) console.log(`   ${s.key}\n     ${s.why}\n`);
  }

  console.log(
    "两侧都要看：端上多出来的值 → 筛不出东西；后端多出来的值 → 显示成键名或兜底。\n" +
      "同物异名（两边都有词但不是同一个词）只有按字段比对才抓得到 —— 这正是本工具存在的理由。",
  );
  if (problems.length || added.length) process.exitCode = 1;
}
