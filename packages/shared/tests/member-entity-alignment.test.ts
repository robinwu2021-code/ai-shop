// 会员营销：Java 实体与会员营销库（db/n_member）的表对齐。
//
// 会员营销的表已搬到自己的库，旧单库迁移里那份是搬库前的旧结构，拿它比只会报出一堆假缺列。
// 与 entity-alignment 分成两个文件：那边任何别的业务登记过期都会整文件报错，不该连带盖住这里。
import { describe, expect, it } from "vitest";
import { BACKEND, BASE_FIELDS, ROOT, camel, scanEntities } from "./helpers/java-entities";
// @ts-expect-error -- 生成器是 .mjs，没有类型声明；它是 DDL 解析的唯一真源
import { readSchema, removeHistoricalTables, AUDIT, MEMBER_MIGRATION_DIR } from "../../../scripts/lib/ddl.mjs";

/** 由专用 SQL 读写、实体不映射的列。按表按列登记并写明是谁在读写。 */
const BY_SQL: Record<string, Record<string, string>> = {
  ent_instance: {
    expiryRemindedDays: "到期提醒进度，EntInstanceMapper 用条件更新抢占；映射进实体会被 updateById 写回旧值",
    expiryRemindBatch: "同上，占用中的批次号",
  },
  mbr_store_profile: {
    remark: "本店备注，MemberScopeServiceImpl 用 SQL 读写",
    lastSeenAt: "最近到店时间，MemberScopeServiceImpl 用 SQL 写",
  },
};

/**
 * 目标表结构里先建好、代码还不读写的列。**只减不增**：开始用它时补进实体并从这里删掉；
 * 新加的列不许往这里放，要么映射、要么写进 BY_SQL。
 * 下面有一条测试保证它们都可空，否则插入会因为漏填而失败。
 */
const NOT_USED_YET: Record<string, readonly string[]> = {
  ent_grant: ["activityVersionNo", "actualAmount", "bonusAmount", "cancellationReason", "cancelledAt", "collectionEntityNo", "collectionMethod", "confirmationNote", "expiresAt", "issuerNo", "issuerVersionNo", "paidFactRef", "preparedSnapshot", "principalAmount", "quotaReservationNo", "receiptDigest", "receiptRef", "receivedAt", "receivedBy", "reservationNo", "settlementEntityNo", "sourceDecisionNo", "storeName"],
  ent_instance: ["bonusAmount", "collectionEntityNo", "currency", "heldBonusAmount", "heldPrincipalAmount", "issuerNo", "issuerVersionNo", "principalAmount", "settlementEntityNo", "sourcePaidAt", "storeNo"],
  ent_ledger: ["afterBonusAmount", "afterPrincipalAmount", "bonusDeltaAmount", "bucketKey", "currency", "principalDeltaAmount"],
  ent_template: ["brandNo", "costBearing", "costRatioBp", "costRuleVersionNo", "dailyUnits", "issuerNo", "managementNo", "redemptionScope", "reviewNo"],
  ent_usage: ["afterSaleNo", "legacyInstanceNo", "serviceStaffName", "storeName"],
  ent_use_intent: ["authorizationRef", "serviceDay", "sourceDecisionNo", "sourceSnapshot"],
  mbr_level_rule: ["statPeriodDays"],
  mbr_member: ["hasRecharge", "isFirstStore", "lastConsumeAt", "lastRechargeAt", "sharedProfile"],
  mbr_reach_task: ["audienceFactRef"],
  mbr_store_profile: ["advisorActorNo", "legacyMemberStoreId"],
  mkt_attribution: ["ruleVersionNo"],
  pmt_activity: ["activityType", "convertedCount", "invitedCount", "issuerNo"],
  pmt_activity_scope: ["audienceFactRef"],
  pmt_enrollment: ["reviewNo"],
  pmt_quota: ["enabled", "maxBonusAmount", "maxBonusBps", "maxPaidAmount", "outstandingAmount", "periodKey", "requireReview", "serviceDay", "storeNo"],
  pmt_reservation: ["sourceDecisionNo"],
  rvw_appeal: ["ticketNo"],
  rvw_review: ["targetNo", "targetType"],
};
const NOT_USED_YET_MAX = 86;

/** 没有实体的表，写明为什么。补上实体后要删掉。 */
const NO_ENTITY: Record<string, string> = {
  mbr_brand_audience_snapshot: "品牌受众快照，由 BrandAudienceSnapshotServiceImpl 用 SQL 读写",
  pmt_brand_cost_rule: "品牌费用分摊规则，由 BrandPromotionCostServiceImpl 用 SQL 读写",
  pmt_brand_cost_source: "品牌费用来源，由 BrandPromotionCostServiceImpl 用 SQL 读写",
  sv_issuer: "储值发行方预留，第一期不读写",
  sv_issuer_store_access: "储值发行方与门店的可用关系预留",
};

const schema: Map<string, { cols: { name: string; nullable: boolean }[] }> = readSchema(ROOT, [MEMBER_MIGRATION_DIR]);
// 专题两张表的 mapper 走商品库（ProductTableMapper），这里那份只是副本，归商品
for (const t of ["prd_topic", "prd_topic_goods"]) schema.delete(t);
const entities = scanEntities(BACKEND);
removeHistoricalTables(ROOT, "n_member", schema, entities);
const mapped = [...schema.keys()].filter((t) => entities.has(t));
const columns = (t: string) => schema.get(t)!.cols.filter((c) => !AUDIT.has(c.name)).map((c) => camel(c.name));

describe("会员营销：实体与会员营销库对齐", () => {
  it("扫描面没塌：表、实体都解析到了，改名与加列也跟上了", () => {
    expect(schema.size).toBeGreaterThan(40);
    expect(mapped.length).toBeGreaterThan(35);
    // V10 加列、V14 改名：解析器跟不上时先在这里报，而不是下面报一堆假差异
    expect(columns("mbr_member")).toEqual(expect.arrayContaining(["birthday", "totalSpentAmount"]));
    expect(columns("mbr_member")).not.toContain("totalSpentMinor");
  });

  it("实体不缺列：少一个字段不报错，只是读不出那一列", () => {
    const drift = mapped.flatMap((t) => columns(t)
      .filter((c) => !entities.get(t)!.fields.has(c) && !BY_SQL[t]?.[c] && !NOT_USED_YET[t]?.includes(c)).map((c) => `${t}.${c}（${entities.get(t)!.file}）`));
    expect(drift).toEqual([]);
  });

  it("实体没有库里不存在的列：那种读写到运行时才炸", () => {
    const ghost = mapped.flatMap((t) => {
      const { fields, source, file } = entities.get(t)!;
      const cols = new Set(columns(t));
      return [...fields].filter((f) => !cols.has(f) && !BASE_FIELDS.has(f)
        && !new RegExp(`exist\\s*=\\s*false[^;]*?\\b${f}\\b`).test(source)).map((f) => `${t}.${f}（${file}）`);
    });
    expect(ghost).toEqual([]);
  });

  it("每张表都有实体，或登记了为什么没有", () => {
    expect([...schema.keys()].filter((t) => !entities.has(t) && !NO_ENTITY[t])).toEqual([]);
  });

  it("登记没有过期", () => {
    expect(Object.keys(NO_ENTITY).filter((t) => !schema.has(t) || entities.has(t))).toEqual([]);
    const listed = [...Object.entries(BY_SQL).map(([t, cs]) => [t, Object.keys(cs)] as const), ...Object.entries(NOT_USED_YET)];
    expect(listed.flatMap(([t, cs]) => cs
      .filter((c) => !schema.has(t) || !columns(t).includes(c) || entities.get(t)?.fields.has(c)).map((c) => `${t}.${c}`))).toEqual([]);
  });

  it("没用上的列只减不增，而且都可空：插入时没人填它", () => {
    expect(Object.values(NOT_USED_YET).flat().length).toBeLessThanOrEqual(NOT_USED_YET_MAX);
    const required = Object.entries(NOT_USED_YET).flatMap(([t, cs]) => schema.get(t)!.cols
      .filter((c) => cs.includes(camel(c.name)) && !c.nullable).map((c) => `${t}.${c.name}`));
    expect(required).toEqual([]);
  });
});
