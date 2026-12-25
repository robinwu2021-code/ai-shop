// 覆盖范围：商家团（P-8.1）与求团撮合（P-8.2）。
import type { DemandOrder, GroupCampaign, GroupStatus, Page, Quote } from "@/lib/types";
import type { DemandQ, GroupQ, PageQ } from "../query";

export interface GroupApi {
  listGroupCampaigns(q?: GroupQ): Promise<Page<GroupCampaign>>;
  /** 团模板审核（P-8.1.1）：起团人数 ≥2、团购价必须低于原价。 */
  auditGroupCampaign(groupNo: string, pass: boolean, reason?: string): Promise<GroupCampaign>;
  setGroupStatus(groupNo: string, status: GroupStatus): Promise<GroupCampaign>;

  listDemands(q?: DemandQ): Promise<Page<DemandOrder>>;
  listQuotes(q?: PageQ & { demandNo?: string }): Promise<Page<Quote>>;
  /**
   * 人肉指派商家报价（P-8.2.2，初期靠运营撮合）。
   * `validDays` 报价有效天数，从提交那一刻算。
   * 同一需求同一商家只有一条报价：再报一次等于改价并留痕；毁约 ≥3 次的商家禁止报价（ADR-003 信用约束）。
   */
  assignQuote(v: { demandNo: string; merchantNo: string; price: number; minQty: number; validDays: number }): Promise<void>;
  /**
   * 改价（P-8.2.4）：留痕并公示，超过阈值禁止再改。
   *
   * **理由必填**（后端空理由返回 10400）—— 平台改的是商家对买家的报价，
   * 改价历史是公示给用户看的，一笔没有说明的平台改价解释不了。
   */
  changeQuotePrice(quoteNo: string, price: number, reason: string): Promise<Quote>;
  /** 标记毁约（P-8.2.5）：累计进商家信用档案。`detail` 写事实，必填（后端空值返回 10400）。 */
  markQuoteBreached(quoteNo: string, detail: string): Promise<Quote>;
}
