import type { ChainOwnership, Page, StoreState } from "@/lib/types";
export interface CustomerFilter { keyword?: string; storeNo?: string; brandNo?: string; page?: number; size?: number }
export interface CustomerStore { storeNo: string; name: string | null; entityNo: string; brandNo: string | null; brandName: string | null }
export interface CustomerRegistration { userNo: string; nickname: string | null; status: string; market: string | null; registeredAt: number; entityCount: number; storeCount: number }
export interface CustomerRegistrations { page: Page<CustomerRegistration>; total: number; withoutStores: number; newLast30Days: number; trend: { date: string; count: number }[] }
/** 连锁列表筛选（`GET /ops/chains`）；空值不筛 */
export interface ChainFilter { keyword?: string; managementNo?: string; brandNo?: string; status?: string; page?: number; size?: number }
export interface BrandFilter { keyword?: string; managementNo?: string; page?: number; size?: number }
export interface OpsChain { chainNo: string; name: string; managementNo: string; managementName: string | null; brand: { brandNo: string; name: string | null }; chainEntity: { entityNo: string; name: string | null }; status: string; storeCount: number; storedValueStatus: string }
/** 结算指定：连锁以哪个主体的名义收款结算 */
export interface ChainDesignation { designationNo: string; entityNo: string; entityName: string | null; versionIndex: number; status: string; effectiveAt: number | null }
export interface OpsChainDetail extends OpsChain { version: number; settlement: ChainDesignation | null; pendingSettlement: ChainDesignation | null }
/** 成员门店：直营 / 加盟按集团判，是否清分按主体判，都由后端给 */
export interface OpsChainMember { storeNo: string; name: string; entityNo: string; entityName: string | null; ownership: ChainOwnership; clearingRequired: boolean; state: StoreState; joinedAt: number | null }
export interface OpsBrand { brandNo: string; name: string; managementNo: string; managementName: string | null; trademarkHolderEntityNo: string | null; status: string; chainCount: number }
export interface PlatformMember { personNo: string; userNo: string | null; phoneTail: string | null; status: string; joinedAt: number; membershipCount: number; sourceType: string | null; sourceStoreNo: string | null; sourceStoreName: string | null }
export interface CustomerMembership { memberNo: string; entityNo: string; entityName: string | null; status: string; joinedAt: number; sourceType: string; sourceStoreNo: string | null; sourceStoreName: string | null }
export interface CustomerMemberSource { sourceNo: string; memberNo: string; sourceType: string; storeNo: string | null; storeName: string | null; occurredAt: number; first: boolean }
export interface PlatformMemberDetail { person: PlatformMember; memberships: CustomerMembership[]; sources: CustomerMemberSource[]; stores: CustomerStore[] }
export interface CustomerApi {
  customerRegistrations(q?: CustomerFilter): Promise<CustomerRegistrations>;
  customerRegistrationStores(userNo: string): Promise<CustomerStore[]>;
  /** 连锁列表（替代已退役的 `/ops/customers/chains`） */
  opsChains(q?: ChainFilter): Promise<Page<OpsChain>>;
  opsChain(chainNo: string): Promise<OpsChainDetail>;
  opsChainStores(chainNo: string): Promise<OpsChainMember[]>;
  opsBrands(q?: BrandFilter): Promise<Page<OpsBrand>>;
  platformMembers(q?: CustomerFilter): Promise<Page<PlatformMember>>;
  platformMember(personNo: string): Promise<PlatformMemberDetail>;
}
