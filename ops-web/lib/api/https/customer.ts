import { client } from "../http-client";
import type { CustomerApi } from "../contracts/customer";
export const customerHttp: CustomerApi = {
  customerRegistrations: q => client.get("/ops/customers/users", q),
  customerRegistrationStores: userNo => client.get(`/ops/customers/users/${encodeURIComponent(userNo)}/stores`),
  // 路径不带编号（09 §0.6）：单个连锁的编号走查询串
  opsChains: q => client.get("/ops/chains", q),
  opsChain: chainNo => client.get("/ops/chain", { chainNo }),
  opsChainStores: chainNo => client.get("/ops/chain/stores", { chainNo }),
  opsBrands: q => client.get("/ops/brands", q),
  platformMembers: q => client.get("/ops/customers/members", q),
  platformMember: personNo => client.get(`/ops/customers/members/${encodeURIComponent(personNo)}`),
};
