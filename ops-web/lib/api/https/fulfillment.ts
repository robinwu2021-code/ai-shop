// 覆盖范围：履约调度（P-5.1）。
import { client } from "../http-client";
import type { FulfillmentApi } from "../contracts/fulfillment";

export const fulfillmentHttp: FulfillmentApi = {
  listArrivalBatches: (q) => client.get("/ops/fulfillment/batches", q),
  setBatchStatus: (batchNo, status) => client.post("/ops/fulfillment/batch/status", { batchNo, status }),
  listSorting: (q) => client.get("/ops/fulfillment/sorting", q),
  listRedeemStats: (q) => client.get("/ops/fulfillment/redeem", q),
  getOverdueRule: () => client.get("/ops/fulfillment/overdue-rule"),
  saveOverdueRule: (rule) => client.post("/ops/fulfillment/overdue-rule", rule),
  listShipments: (q) => client.get("/ops/shipments", q),
  updateWaybill: (v) => client.post("/ops/shipment/waybill", v),
  replayShipment: (v) => client.post("/ops/shipment/replay", { shipmentNo: v.shipmentNo, action: v.action, channel: v.channel }),
  listLogisticsChannels: () => client.get("/ops/logistics/channels"),
  listFreightTemplates: (q) => client.get("/ops/freight-templates", q),
  saveFreightTemplate: (v) => client.post("/ops/freight-templates", v),
  draftFreightTemplate: (v) => client.post("/ops/freight-templates/draft", v),
  archiveFreightTemplate: (templateNo) => client.post("/ops/freight-template/archive", { templateNo }),
  unarchiveFreightTemplate: (templateNo) => client.post("/ops/freight-template/unarchive", { templateNo }),
  listCarriers: () => client.get("/ops/fulfillment/carriers"),
  saveCarrier: (v) => client.post("/ops/fulfillment/carrier/update", v),
  setCarrierEnabled: (carrier, enabled) => client.post("/ops/fulfillment/carrier/enabled", { carrier, enabled }),
};
