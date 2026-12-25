// 覆盖范围：团购与求团（P-8）。
import { client } from "../http-client";
import type { DemandOrder, DemandStatus, Page } from "@/lib/types";
import type { GroupApi } from "../contracts/group";

/** 后端 `RequestVO` 与 C 端同一份，字段名是 C 端的叫法；这里只取运营端用到的几个 */
interface RequestDto {
  requestNo: string; title: string; initiatorNickname: string; pickupNo: string; pickupName: string;
  interestedCount: number; status: DemandStatus; quotes?: unknown[] | null; createdAt: number;
}
const toDemand = (r: RequestDto): DemandOrder => ({
  demandNo: r.requestNo, title: r.title, initiatorNickname: r.initiatorNickname,
  pickupNo: r.pickupNo, pickupName: r.pickupName, plusOneCount: r.interestedCount,
  status: r.status, quoteCount: r.quotes?.length ?? 0, createdAt: r.createdAt,
});

export const groupHttp: GroupApi = {
  listGroupCampaigns: (q) => client.get("/ops/groups", q),
  auditGroupCampaign: (no, pass, reason) => client.post("/ops/group/audit", { groupNo: no, pass, reason }),
  setGroupStatus: (no, status) => client.post("/ops/group/status", { groupNo: no, status }),
  listDemands: async (q) => {
    const p = await client.get<Page<RequestDto>>("/ops/demands", q);
    return { ...p, records: p.records.map(toDemand) };
  },
  listQuotes: (q) => client.get("/ops/quotes", q),
  assignQuote: (v) => client.post("/ops/demand/quotes", v),
  // 后端字段是 unitPriceMinor，不是 price —— 名字不对时后端收到的是 0，
  // 而 0 会被「改价必须 > 0」挡下，表现为一个说不通的「参数有误」
  changeQuotePrice: (no, price, reason) =>
    client.post("/ops/quote/price", { quoteNo: no, unitPriceMinor: price, reason }),
  markQuoteBreached: (no, detail) => client.post("/ops/quote/breach", { quoteNo: no, detail }),
};
