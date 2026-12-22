"use client";

import { fill } from "@/lib/use-copy";
import type { Merchant } from "@/lib/types";
import { Field, FieldGrid } from "@/components/ui/drawer";
import type { MerchantsCopy } from "./copy";

/** 信用档案与违规处置都要用的「商家概况」块，抽出来免得两处各写各的字段顺序。 */
export function MerchantBrief({ c, m }: { c: MerchantsCopy; m: Merchant }) {
  return (
    <FieldGrid>
      <Field className="mb-3" label={c.colNo}>{m.merchantNo}</Field>
      <Field className="mb-3" label={c.colCommunity}>{m.communityNos.join("、")}</Field>
      <Field className="mb-3" label={c.colVerified}>{m.verified ? c.badgeVerified : c.badgeUnverified}</Field>
      <Field className="mb-3" label={c.colBreach}>{fill(c.breachTimes, { n: m.breachCount })}</Field>
    </FieldGrid>
  );
}
