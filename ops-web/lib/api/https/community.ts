// 覆盖范围：社区网格与自提点（P-2.1 / P-2.2）。
import { client } from "../http-client";
import type { CommunityApi } from "../contracts/community";

export const communityHttp: CommunityApi = {
  coverageHealth: () => client.get("/ops/coverage/health"),
  coverageDistribution: () => client.get("/ops/coverage/distribution"),
  distributionCommunities: (regionCode, page, size) =>
    client.get("/ops/coverage/distribution/communities", { regionCode, page, size }),
  openMapCommunities: (regionPrefix) => client.post("/ops/communities/open-map", undefined, { regionPrefix }),
  listCommunities: (q) => client.get("/ops/communities", q),
  setCommunityOpen: (no, opened) => client.post("/ops/community/open", { communityNo: no, opened }),
  setCommunityFence: (no, fenceRadius) => client.post("/ops/community/fence", { communityNo: no, fenceRadius }),
  fenceImpact: (no, radiusM) => client.get("/ops/community/fence-impact", { communityNo: no, radiusM }),
  createBuilding: (draft) => client.post("/ops/communities/buildings", draft),
  setCommunityRegion: (no, regionCode) => client.post("/ops/community/region", { communityNo: no, regionCode }),
  listCommunityApplies: (q) => client.get("/ops/communities/applies", q),
  decideCommunityApply: (applyNo, pass, opts) =>
    client.post("/ops/communities/apply/decide",
      { applyNo, pass, regionCode: opts?.regionCode, reason: opts?.reason }),
  listRegions: (parent, enabledOnly) => client.get("/ops/regions", { parent, enabledOnly }),
  regionPath: (code) => client.get("/ops/regions/path", { code }),
  resolveRegion: (q) => client.get("/ops/regions/resolve", q),
  communitiesNear: (latE6, lngE6, radiusM) => client.get("/ops/communities/near", { latE6, lngE6, radiusM }),
  listGeoPlaces: (q) => client.get("/ops/geo/places", q),
  promoteGeoPlaces: (req) => client.post("/ops/geo/places/promote", req),
  duplicateCommunities: (limit) => client.get("/ops/communities/duplicates", { limit }),
  mergeCommunities: (fromNo, intoNo) => client.post("/ops/communities/merge", { fromNo, intoNo }),
  createRegion: (parent, name) => client.post("/ops/regions", { parent, name }),
  toggleRegion: (code, enabled) => client.post("/ops/region/toggle", { regionCode: code, enabled }),
  renameRegion: (code, name) => client.post("/ops/region/rename", { regionCode: code, name }),
  archiveCommunity: (no) => client.post("/ops/community/archive", { communityNo: no }),
  unarchiveCommunity: (no) => client.post("/ops/community/unarchive", { communityNo: no }),

  listPickups: (q) => client.get("/ops/pickups", q),
  createPickup: (draft) => client.post("/ops/pickups", draft),
  setPickupStatus: (no, status) => client.post("/ops/pickup/status", { pickupNo: no, status }),
  decidePickup: (no, pass, reason) => client.post("/ops/pickup/decide", { pickupNo: no, pass, reason }),
  setPickupServiceFee: (no, serviceFeeRate) => client.post("/ops/pickup/service-fee", { pickupNo: no, serviceFeeRate }),
  listRiskyNeighborPickups: (q) => client.get("/ops/pickups/risky", q),
  archivePickup: (no) => client.post("/ops/pickup/archive", { pickupNo: no }),
  unarchivePickup: (no) => client.post("/ops/pickup/unarchive", { pickupNo: no }),
};
