// 后端还没有的功能：菜单收起，页面代码留着（会员营销 功能-23）。
//
// **恢复 = 删掉下面对应的一行**，别处不用动：菜单、完整功能目录、⌘K 搜索、页签、直达网址都读这一份。
//
// 为什么不用 nav.ts 的 `soon`：那是「灰显 + 待建」，菜单里仍占一行；这里要的是不出现。
// 为什么不删叶子：权限种子与 point_code 从 nav.ts 生成，删了会牵动库里的角色授权。
//
// 值是这一页要用、而后端没有的接口，写法同 known-mock-endpoints.txt。
// `backend-pending.test.ts` 拿两边对账：后端补上接口、那份清单删行之后，这里会红，提醒恢复菜单。
export const BACKEND_PENDING: Readonly<Record<string, readonly string[]>> = {
  "/marketing?tab=member": [
    "GET /ops/marketing/member-cards", "POST /ops/marketing/member-cards", "POST /ops/marketing/member-cards/*/status",
    "POST /ops/marketing/member-cards/*/archive", "POST /ops/marketing/member-cards/*/unarchive",
  ],
  "/points/types": [
    "GET /ops/points/types", "POST /ops/points/types", "POST /ops/points/type-state", "POST /ops/points/type-name",
  ],
  "/points/earning-rules": [
    "GET /ops/points/earning-context", "GET /ops/points/earning-rules", "POST /ops/points/earning-rules",
    "GET /ops/points/earning-rule-history", "POST /ops/points/earning-preview",
  ],
  "/points/budget": [
    "GET /ops/points/types", "GET /ops/points/overview", "GET /ops/points/requests", "POST /ops/points/requests",
    "POST /ops/points/request-review", "GET /ops/points/statements", "POST /ops/points/statement-draft",
    "POST /ops/points/statement-change", "GET /ops/points/receivables", "POST /ops/points/receivable-recovery",
    "GET /ops/points/refund", "POST /ops/points/refund-revise", "GET /ops/points/funds", "POST /ops/points/funds-recovery",
  ],
  "/points/accounts": [
    "GET /ops/points/types", "GET /ops/points/accounts", "GET /ops/points/entries",
    "GET /ops/points/adjustments", "POST /ops/points/adjustments", "POST /ops/points/adjustment-review",
  ],
  // 「发放核销」不收菜单：同一页的「退款人工处理」有后端，而且这里是它唯一的入口。只收流水这半页。
  "/points/transactions#ledger": [
    "GET /ops/points/types", "GET /ops/points/transactions", "GET /ops/points/transactions/*", "GET /ops/points/stats-period",
    "GET /ops/points/events", "POST /ops/points/event-retry", "GET /ops/points/order-earning",
  ],
};

/** @param key 菜单叶子的 href，或 `路径#页内一块` */
export const isBackendPending = (key: string): boolean => Object.hasOwn(BACKEND_PENDING, key);
