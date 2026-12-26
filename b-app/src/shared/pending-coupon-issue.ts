// 发放页发出去、还没弄清结果的发放。按「发给谁」分条：换了人群就是另一次发放，用另一个号；
// 换回来还是原来那个号，不会给同一批人发两次。
import { REJECTED_CODES } from "@ai-shop/core/pending-command";
import type { AudienceItem } from "@shared/types";
import { pendingEntries } from "./pending-entries";

export interface PendingIssue {
  /** 发放号，后端按它认同一次发放 */
  key: string;
  audiences: AudienceItem[];
  reachableOnly: boolean;
  /** 当时确认要发给几个人、什么时候发的，只给人看 */
  count: number;
  at: number;
}
export type PendingIssues = Record<string, PendingIssue>;

export function issueId(audiences: AudienceItem[], reachableOnly: boolean): string {
  return JSON.stringify([audiences.map((a) => `${a.type}:${a.value}`).sort(), reachableOnly]);
}

/** @param cell 页面据此显示待确认的发放 */
export function pendingIssues(cell: { value: PendingIssues }, merchantNo: string, actor: string, couponNo: string) {
  return pendingEntries(cell, ["coupon-issue", merchantNo, actor, couponNo].map(encodeURIComponent).join(":"), {
    // 券或人群不存在、已领完、券已停、超预算：后端先按发放号找原批次，找不到才判这些
    afterLookup: [10404, 40001, 40014, 40015],
    // 冲突（10409）是这个号已经用过，不算没发
    beforeLookup: [...REJECTED_CODES.filter((code) => code !== 10409), 70006],
  });
}
