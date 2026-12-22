// 会员名单与人档共用的会员列。
import { money, fmtTime } from "@/lib/utils";
import type { OpsMember } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import type { Column } from "@/components/ui/data-table";
import type { MembersCopy } from "./copy";

/** 手机号**只有后四位**：「跨商家可见」与「脱敏」是并列的两句，不是前者的例外 */
export const memberColumns = (c: MembersCopy, onOpen?: (personNo: string) => void): Column<OpsMember>[] => [
  { header: c.colMember,
    cell: (m) => {
      const text = <>···{m.phoneTail ?? "----"}{m.status === "LEAD" && <Badge className="ml-2">{c.lead}</Badge>}</>;
      return onOpen
        ? <button type="button" className="focus-ring text-left underline" onClick={() => onOpen(m.personNo)}>{text}</button>
        : <span>{text}</span>;
    } },
  { header: c.colEntity, cell: (m) => m.entityName },
  { header: c.colLevel, cell: (m) => m.level ?? "—" },
  { header: c.colOrders, cell: (m) => m.orderCount },
  { header: c.colSpent, cell: (m) => money(m.totalSpentMinor) },
  { header: c.colReach,
    cell: (m) => (m.reachOptOut ? <Badge tone="muted">{c.reachOff}</Badge> : c.reachOn) },
  { header: c.colJoined, cell: (m) => fmtTime(m.joinedAt) },
];
