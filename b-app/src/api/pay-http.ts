import { http } from "@shared/net/http-client";
import { ENDPOINTS as E, buildPath } from "./endpoints";
import type { PayApi } from "./pay";
import type { QrCodeRefReq, OfflineRecordCreateReq, OfflineRecordListQuery, OfflineRecordSummaryQuery, PayStoreMethodPreferencesReq, PayStoreMethodReq } from "./requests";

export const payHttp: PayApi = {
  mPayServiceStatus: () => http.get(E.mPayServiceStatus.path),
  mPayCollect: (v) => http.post(E.mPayCollect.path, v),
  mPayRefunds: () => http.get(E.mPayRefunds.path),
  mPayRefund: (v) => http.post(E.mPayRefund.path, v),
  mOrderRefundPreview: (v) => http.post(E.mOrderRefundPreview.path, v),
  mOrderRefund: (v) => http.post(E.mOrderRefund.path, v),
  mPayStatement: (day) => http.get(E.mPayStatement.path, day ? { day } : undefined),
  mPayQrCodes: () => http.get(E.mPayQrCodes.path),
  mPayCreateQrCode: (v) => http.post(E.mPayCreateQrCode.path, v),
  mPayDisableQrCode: (qrCode, voidUnpaid) => http.put(E.mPayDisableQrCode.path, { qrCode, voidUnpaid } satisfies QrCodeRefReq),
  mPayAppGrants: () => http.get(E.mPayAppGrants.path),
  mPayGrantApp: (v) => http.post(E.mPayGrantApp.path, v),
  mPayRevokeGrant: (appNo) => http.del(buildPath(E.mPayRevokeGrant.path, { appNo })),
  mPayRecordOffline: (body, key) =>
    http.post(E.mPayRecordOffline.path, body satisfies OfflineRecordCreateReq, { "Idempotency-Key": key }),
  mPayOfflineRecords: (query) => http.get(E.mPayOfflineRecords.path, query satisfies OfflineRecordListQuery | undefined),
  mPayOfflineSummary: (query) => http.get(E.mPayOfflineSummary.path, query satisfies OfflineRecordSummaryQuery | undefined),
  mPayStoreMethods: () => http.get(E.mPayStoreMethods.path),
  mPaySaveStoreMethods: (body) => http.put(E.mPaySaveStoreMethods.path, body satisfies PayStoreMethodReq),
  mPayStoreMethodPreferences: () => http.get(E.mPayStoreMethodPreferences.path),
  mPaySaveStoreMethodPreferences: (body) => http.put(E.mPaySaveStoreMethodPreferences.path, body satisfies PayStoreMethodPreferencesReq),
};
