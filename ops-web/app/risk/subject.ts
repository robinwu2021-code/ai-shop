import type { SubjectType } from "@/lib/types";
import type { RiskCopy } from "./copy";

/** 主体类型的展示名：事件与黑名单两张表共用 */
export const subjectLabels = (c: RiskCopy): Record<SubjectType, string> => ({
  USER: c.subjectUser, MERCHANT: c.subjectMerchant, DEVICE: c.subjectDevice,
});

export const subjectOptions = (c: RiskCopy) => {
  const labels = subjectLabels(c);
  return (Object.keys(labels) as SubjectType[]).map((v) => ({ value: v, label: labels[v] }));
};
