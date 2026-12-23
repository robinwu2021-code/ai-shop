// 覆盖范围：门店主页治理（P-10.1）。
import { client } from "../http-client";
import type { StoreApi } from "../contracts/store";

export const storeHttp: StoreApi = {
  getStoreOperationalReview: (storeNo) => client.get("/ops/store/operational-review", { storeNo }),
  submitStoreOperationalReview: (storeNo) => client.post("/ops/store/operational-review/submit", { storeNo }),
  decideStoreOperationalReview: (storeNo, approved, reason) => client.post("/ops/store/operational-review/decide", { storeNo, approved, reason }),
  getFoodStoreCapability: (entityNo, storeNo) => client.post("/ops/x/food/store-capability/get", { entityNo, storeNo }),
  saveFoodStoreCapability: (v, idempotencyKey) =>
    client.post("/ops/x/food/store-capability/update", v, undefined, { "Idempotency-Key": idempotencyKey }),
  // 门店档案（P-11.2.1）。单店的读写路径不带编号（09 §0.6）：门店号走查询串 / 请求体。
  listStores: (q) => client.get("/ops/stores", q),
  getStore: (storeNo) => client.get("/ops/store", { storeNo }),
  getStoreStats: (storeNo) => client.get("/ops/store/stats", { storeNo }),
  restoreStore: (storeNo) => client.post("/ops/store/restore", { storeNo }),
  setStoreBusinessState: (storeNo, state, reason) =>
    client.post("/ops/store/business-state", { storeNo, state, reason }),
  closeStore: (storeNo, reason) => client.post("/ops/store/close", { storeNo, reason }),

  listStoreAudits: (q) => client.get("/ops/stores/audits", q),
  decideStoreAudit: (auditNo, pass, reason) => client.post("/ops/stores/audit/decide", { auditNo, pass, reason }),
  listStoreQrcodes: (q) => client.get("/ops/stores/qrcodes", q),
  issueStoreQrcode: ({ merchantNo, storeNo }) =>
    client.post("/ops/store/qrcode/issue", { merchantNo, storeNo }),
  reissueStoreQrcode: (v) => client.post("/ops/store/qrcode/reissue", v),
  exportStoreQrcodes: (q) => client.get("/ops/stores/qrcodes/export", q),
  recordQrcodePrint: (v) => client.post("/ops/store/qrcode/print", v),
  listStoreAcquisition: (q) => client.get("/ops/stores/acquisition", q),
  listStoreTemplates: () => client.get("/ops/stores/templates"),
  saveStoreTemplate: (v) => client.post("/ops/stores/templates", v),
  setStoreTemplateEnabled: (templateNo, enabled) => client.post(`/ops/stores/templates/${templateNo}/enabled`, { enabled }),
};
