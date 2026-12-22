import type { ViolationAction, ViolationType } from "@/lib/types";
import type { StatusMap } from "@/components/ui/status-badge";
import type { MerchantsCopy } from "./copy";

export const violationTypeMap = (c: MerchantsCopy): StatusMap<ViolationType> => ({
  FAKE_GOODS: { label: c.vtFake, tone: "danger" },
  BREACH: { label: c.vtBreach, tone: "danger" },
  PRICE_FRAUD: { label: c.vtPrice, tone: "warning" },
  SERVICE: { label: c.vtService, tone: "warning" },
});

export const violationActionMap = (c: MerchantsCopy): StatusMap<ViolationAction> => ({
  WARN: { label: c.vaWarn, tone: "muted" },
  LIMIT: { label: c.vaLimit, tone: "warning" },
  SUSPEND: { label: c.vaSuspend, tone: "danger" },
  // 门店级：只压一家店，不封整个主体。与 SUSPEND 分成两个动作而不是
  // 「SUSPEND + 可选门店号」—— 后者让读处置记录的人分不出封的是谁
  STORE_OFFLINE: { label: c.vaStoreOffline, tone: "danger" },
});
