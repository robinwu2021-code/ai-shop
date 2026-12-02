import type { ScheduledReachReq } from "./requests";
import type { ScheduledReachResult } from "./response-types";
import {salesInvoiceHttp} from "./sales-invoice-http";
import {storedValueFinanceHttp} from "./stored-value-finance-http";
import { payHttp } from "./pay-http";
import { mallHttp } from "./mall-http";
import {storedValueGovernanceHttp} from "./stored-value-governance-http";
import {issuerHttpApi} from "./stored-value-issuer-http";
import {managementHttpApi} from "./management-http";
import { requirePointsNames } from "@shared/utils/points-name";
import type { OrderPointsEarning } from "@shared/types";
import type { AppVersionInfo, FeedbackReceipt, MerchantFeedback } from "@shared/types";
import type * as SV from './stored-value-types';
import type { StorePointStatementPage, StorePointStatementChange, StorePointStatement, StorePointStatementLinePage, StorePointStatementReceipt } from "@shared/types";
// 真实后端实现 —— **不手写 URL**，全部从 endpoints.ts 取。
// 迁移时这个文件基本不用改，改的是 .env 里的开关。
import { http } from "@shared/net/http-client";
import { buildPath, ENDPOINTS as E } from "./endpoints";

/** 门店号不进路径（09-API设计 §0.6）：没给或给 "default" 就不传，后端取所选门店（X-Store-No）。 */
const selectedOr = (storeNo?: string) => (storeNo && storeNo !== "default" ? { storeNo } : {});
import type { AutomationSession, GoodsPayMode, PayMode, StorePaySetting, EstateList, GoodsDraft, GoodsGuess, MerchantApi, PublishPreview,
  GoodsRevision,
  DepositAccount, DepositTxn, PendingInvoice, PlatformInvoiceTitle,
  PayoutAccount,
  PurchaseInvoice, Statement, ExpressQuote, ExpressCompanyList, ExpressPickup, ShipSetting, StoreFreightTemplate,
  NotifySetting } from "./contract";
// 入参的 wire 契约。`satisfies` 让「实际发出去的 body」在编译期受检 ——
// 字段写错、少传、多传都编译不过，而不是等联调才发现（与 C 端同一套做法）
import type {
  AppVersionQuery,
  CouponIssueReq,
  SubmitFeedbackReq,
  AddStaffReq,
  AppealReviewReq,
  AppointmentSlotOpenReq,
  BookExpressReq,
  CreateGroupReq,
  CrossStoreCompareQuery,
  DescribeGoodsReq,
  DescribeGoodsRes,
  GoodsTextParse,
  ZipPlan,
  ZipPlanReq,
  ZipImported,
  ParseTextReq,
  DissolveGroupReq,
  EnrollReq,
  ExpressQuotesQuery,
  GoodsListQuery,
  GrantStoreReq,
  HandleAfterSaleReq,
  ApproveAfterSaleReq,
  MarkArrivedReq,
  MerchantLoginReqBody,
  OpenFromMapReq,
  OrderListQuery,
  PickupSelfBuildReq,
  QuoteReq,
  RecognizeGoodsReq,
  ReplyReviewReq,
  ReportShortageReq,
  ResolveMemberCodeReq,
  SaveGoodsReqBody,
  SaveShipSettingReq,
  SaveSpecTemplateReq,
  SaveStockReq,
  SetStaffStatusReq,
  StoreScopeQuery,
  EntityDetailQuery,
  StoreRefReq,
  StoreCategoriesSaveReq,
  RoleUpdateReq,
  RoleRefReq,
  StorePaySettingReq,
  SetStoreLifecycleReq,
  SetStorePaymentReq,
  SetStoreSlugReq,
  ShareKitQuery,
  ShipReq,
  SpecTemplatesQuery,
  StaffLoginReq,
  StoreEditReq,
  StoreFulfillmentSaveReq,
  SubmitPaymentReq,
  ToggleCampaignReq,
  ToggleGoodsReq,
  VerifyBatchReq,
  VerifyReq,
} from "./requests";
import type {
  ActivityConflict,
  AfterSale,
  AppointmentSlot,
  AudiencePreview,
  BatchPeriod,
  BatchPeriodDetail,
  BatchPurchaseLine,
  BatchTagResult,
  BizScope,
  CampaignDraft,
  Carrier,
  Category,
  CertRecognition,
  Community,
  CommunityApply,
  CommunityApplyReq,
  CouponIssueBatch,
  CouponRedeemResult,
  CouponRedeemView,
  CrossStoreCompare,
  CrossStoreOverview,
  CustomerReference,
  DailyFlowPage,
  DailyReport,
  DeliveryRule,
  Entity,
  EntityStores,
  GeoReverseResult,
  GeoTip,
  Goods,
  GoodsInvMode,
  GoodsRank,
  GroupBuy,
  GroupPickupOption,
  GroupRequest,
  I18nText,
  IncomeSummary,
  InvCategorySetting,
  InvModeChange,
  LoginReq,
  MarketingCampaign,
  MarketingSummary,
  MasterData,
  Member,
  MemberDetail,
  MemberMergePreview,
  MemberSegment,
  MemberSegmentDetail,
  MemberSegmentPreview,
  MemberSetting,
  MemberStats,
  MemberTag,
  MemberTagUsage,
  MerchantApplyReq,
  MerchantApplyStatus,
  MerchantCoupon,
  MerchantCustomer,
  MerchantLoginResp,
  MerchantPlan,
  StorePointType,
  StorePointAccount,
  StorePointEntryPage,
  StorePointTerms,
  StorePointAgreement,
  MerchantProfile,
  MerchantRole,
  MerchantSpecDim,
  MerchantStaff,
  MerchantStats,
  MerchantTodo,
  Message,
  MonthlyReport,
  MyDebt,
  MyQualifications,
  MySettleBatch,
  OfflineSaleRow,
  Order,
  ShipmentTrace,
  PageResult,
  PaymentApplyment,
  PermOption,
  PickingRow,
  PickupCandidate,
  PickupOrder,
  PickupOverview,
  PlatformActivity,
  PlatformEnrollment,
  Poster,
  Qualification,
  Quote,
  RateCard,
  ReachPlan,
  ReachResult,
  ReachTask,
  Region,
  RegionSearchResult,
  ScopeParseResult,
  Review,
  ScopePreview,
  SellRule,
  SettleBill,
  ShareKit,
  SkuIdentityReport,
  SpecOption,
  SpecOverride,
  SpecTemplate,
  SpuStd,
  StaffLog,
  StockAlignRow,
  StockAlignmentBatch,
  StockBalance,
  StockCount,
  StockCountFilled,
  StockCrossStoreRow,
  StockDocument,
  StockItemDetail,
  StockLedgerPage,
  StockLineReq,
  StockLocation,
  StockMonthly,
  StockRank,
  StockOverview,
  StockSummary,
  StockSyncOperationRecord,
  StockSyncState,
  StockTransfer,
  Store,
  StoreActivity,
  StoreCategory,
  StoreCategorySpecs,
  StoreFulfillment,
  StoreProfile,
  StoreQrcode,
  Supplier,
  VerifyBatchResult,
  VerifyResult,
} from "@shared/types";

export const httpApi: MerchantApi = {
  ...managementHttpApi,
  ...salesInvoiceHttp,
  ...issuerHttpApi,
  ...storedValueFinanceHttp,
  ...payHttp,
  ...mallHttp,
  ...storedValueGovernanceHttp,
  mScopeCandidates:(store,q)=>http.get(buildPath(E.mScopeCandidates.path,{store}),q),
  mScopeSelectCustomer:(store,body)=>http.post(buildPath(E.mScopeSelectCustomer.path,{store}),body),
  mScopeEnrollMember:(store,body)=>http.post(buildPath(E.mScopeEnrollMember.path,{store}),body),
  mSvCandidates:(q)=>http.get<PageResult<SV.SvCandidate>>(E.mSvCandidates.path,q),
  mSvSelectCustomer:(body)=>http.post<SV.SvSelectedCustomer>(E.mSvSelectCustomer.path,body),
  mSvConfirmOffline:(body,key)=>http.post<SV.SvProgress>(buildPath(E.mSvConfirmOffline.path,{storeNo:body.storeNo}),body,{'Idempotency-Key':key}),
  mSvContext:(storeNo)=>http.get<SV.SvContext>(E.mSvContext.path,{storeNo}),
  mSvPlans:(q)=>http.get<SV.SvPage<SV.SvPlan>>(E.mSvPlans.path,q),
  mSvPlan:(planNo,storeNo)=>http.get<SV.SvPlan>(buildPath(E.mSvPlan.path,{planNo}),{storeNo}),
  mSvCreatePlan:(body,key)=>http.post<SV.SvPlan>(E.mSvCreatePlan.path,body,{'Idempotency-Key':key}),
  mSvPlanStatus:(planNo,body,key)=>http.put<SV.SvPlan>(buildPath(E.mSvPlanStatus.path,{planNo}),body,{'Idempotency-Key':key}),
  mSvAccounts:(q)=>http.get<SV.SvPage<SV.SvAccount>>(E.mSvAccounts.path,q),
  mSvAccount:(accountRef,storeNo)=>http.get<SV.SvAccount>(buildPath(E.mSvAccount.path,{accountRef}),{storeNo}),
  mSvRecords:(q)=>http.get<SV.SvPage<SV.SvRecord>>(buildPath(E.mSvRecords.path,{storeNo:q.storeNo}),q),
  mSvRecord:(recordNo,storeNo)=>http.get<SV.SvRecord>(buildPath(E.mSvRecord.path,{recordNo,storeNo}),{storeNo}),
  mSvResolveRecharge:(body,key)=>http.post<{found:boolean;recharge:SV.SvProgress|null}>(buildPath(E.mSvResolveRecharge.path,{storeNo:body.storeNo}),body,{"Idempotency-Key":key}),
  mSvCancelCreate:(body,key)=>http.post<SV.SvProgress>(buildPath(E.mSvCancelCreate.path,{storeNo:body.storeNo}),body,{"Idempotency-Key":key}),
  mSvCreateRecharge:(body,key)=>http.post<SV.SvProgress>(E.mSvCreateRecharge.path,body,{'Idempotency-Key':key}),
  mSvRecharge:(rechargeNo)=>http.get<SV.SvProgress>(buildPath(E.mSvRecharge.path,{rechargeNo})),
  mSvSubmit:(rechargeNo,body,key)=>http.post<SV.SvProgress>(buildPath(E.mSvSubmit.path,{rechargeNo}),body,{'Idempotency-Key':key}),
  mSvReceive:(rechargeNo,body,key)=>http.post<SV.SvProgress>(buildPath(E.mSvReceive.path,{rechargeNo}),body,{'Idempotency-Key':key}),
  mSvCancel:(rechargeNo,body,key)=>http.post<SV.SvProgress>(buildPath(E.mSvCancel.path,{rechargeNo}),body,{'Idempotency-Key':key}),

  mSendOtp: (phone) => http.post<void>(E.mSendOtp.path, { phone }),
  mSetPassword: (password) => http.post<void>(E.mSetPassword.path, { password }),
  mSetDisplayName: (displayName) => http.post<void>(E.mSetDisplayName.path, { displayName }),
  mHasPassword: () => http.get<{ hasPassword: boolean }>(E.mHasPassword.path),
  mLogin: (req: LoginReq) =>
    http.post<MerchantLoginResp>(E.mLogin.path, { ...req } satisfies MerchantLoginReqBody),
  mStaffLogin: (payload) =>
    http.post<MerchantLoginResp>(E.mStaffLogin.path, payload satisfies StaffLoginReq),

  mProfile: () => http.get<MerchantProfile>(E.mProfile.path),

  mApply: (payload: MerchantApplyReq) => http.post<MerchantProfile>(E.mApply.path, payload),
  mQuickStart: (payload) => http.post<MerchantProfile>(E.mQuickStart.path, payload),
  mAutomationLogin: (ticket) => http.post<AutomationSession>(E.mAutomationLogin.path, { ticket }),
  mApplyDraft: () => http.get<MerchantApplyStatus | null>(E.mApplyDraft.path),
  mAcceptAgreement: () => http.post<number>(E.mAcceptAgreement.path, {}),
  mMasterData: () => http.get<MasterData>(E.mMasterData.path),

  mPayments: (entityNo) =>
    http.get<PaymentApplyment[]>(E.mPayments.path, entityNo ? { entityNo } : undefined),
  mPayChannels: (entityNo) =>
    http.get<PaymentApplyment[]>(E.mPayChannels.path, entityNo ? { entityNo } : undefined),
  mSubmitPayment: (payload) =>
    http.post<PaymentApplyment>(E.mSubmitPayment.path, payload satisfies SubmitPaymentReq),
  mRefreshPayment: (payChannel) =>
    http.post<PaymentApplyment>(buildPath(E.mRefreshPayment.path, { payChannel })),
  mOpenStorePayment: (storeNo, payChannel) =>
    http.post<PaymentApplyment>(buildPath(E.mOpenStorePayment.path, { storeNo }),
      payChannel ? { payChannel } : {}),

  mStore: () => http.get<StoreProfile>(E.mStore.path),
  mCommunities: () => http.get<Community[]>(E.mCommunities.path),
  mRegions: (parent) =>
    http.get<Region[]>(E.mRegions.path, parent ? { parent } : undefined),

  mVillageDict: (street, keyword) =>
    http.get<Region[]>(E.mVillageDict.path, { street, keyword }),
  mOpenCommunityFromMap: (payload) =>
    http.post<Community>(E.mOpenCommunityFromMap.path, payload satisfies OpenFromMapReq),
  mApplyCommunity: (payload) =>
    http.post<CommunityApply>(E.mApplyCommunity.path, payload satisfies CommunityApplyReq),
  mMyCommunityApplies: () => http.get<CommunityApply[]>(E.mMyCommunityApplies.path),
  mSaveStore: (payload) => http.post<StoreProfile>(E.mSaveStore.path, payload),
  mScopePreview: (areas) => http.post<ScopePreview>(E.mScopePreview.path, { areas }),
  mSaveAnnouncement: (payload) => http.post<StoreProfile>(E.mSaveAnnouncement.path, payload),
  mDropNoticeRecent: (text) => http.post<StoreProfile>(E.mDropNoticeRecent.path, { text }),
  mStoreFulfillment: (storeNo) =>
    http.get<StoreFulfillment>(E.mStoreFulfillment.path, { storeNo } satisfies StoreScopeQuery),
  mSaveStoreFulfillment: (storeNo, payload) =>
    http.put<StoreFulfillment>(E.mSaveStoreFulfillment.path, {
      storeNo,
      ...(payload satisfies StoreFulfillmentSaveReq),
    }),
  mFulfillmentImpact: (storeNo, channel) =>
    http.get<Array<{ goodsNo: string; title: string }>>(
      buildPath(E.mFulfillmentImpact.path, { storeNo, channel }),
    ),
  mPickupCandidates: (storeNo) =>
    http.get<PickupCandidate[]>(E.mPickupCandidates.path, { storeNo }),
  mSelfBuildPickup: (payload) =>
    http.post<PickupCandidate>(E.mSelfBuildPickup.path, payload satisfies PickupSelfBuildReq),
  mRegionSearch: (kw, near) =>
    http.get<RegionSearchResult>(E.mRegionSearch.path,
      near ? { kw, latE6: near.latE6, lngE6: near.lngE6 } : { kw }),
  mRegionPath: (code) => http.get<Region[]>(E.mRegionPath.path, { code }),
  mRegionParse: (text, near) =>
    http.post<ScopeParseResult>(E.mRegionParse.path, near ? { text, latE6: near.latE6, lngE6: near.lngE6 } : { text }),
  mGeoReverse: (lat, lng) => http.get<GeoReverseResult>(E.mGeoReverse.path, { lat, lng }),
  mGeoTips: (kw, city) => http.get<GeoTip[]>(E.mGeoTips.path, city ? { kw, city } : { kw }),
  mEstates: (regionCode, opts) => http.get<EstateList>(E.mEstates.path, { regionCode, ...opts }),
  mEstateCounts: (parentCode) => http.get<Record<string, number>>(E.mEstateCounts.path, { parentCode }),
  mStoreList: () => http.get<Store[]>(E.mStoreList.path),
  mMyStores: () => http.get<EntityStores[]>(E.mMyStores.path),
  mEntities: () => http.get<Entity[]>(E.mEntities.path),
  mEntity: (entityNo) => http.get<EntityStores>(E.mEntity.path, { entityNo } satisfies EntityDetailQuery),
  mCreateStore: (payload) =>
    http.post<Store>(E.mCreateStore.path, payload satisfies StoreEditReq),
  mRenameStore: (storeNo, payload) =>
    http.post<Store>(E.mRenameStore.path, { storeNo, ...(payload satisfies StoreEditReq) }),
  mSetStoreStatus: (storeNo, lifecycle) =>
    http.post<Store>(E.mSetStoreStatus.path, { storeNo, lifecycle } satisfies SetStoreLifecycleReq),
  mSetDefaultStore: (storeNo) =>
    http.post<Store>(E.mSetDefaultStore.path, { storeNo } satisfies StoreRefReq),
  mSetStoreSlug: (storeNo, slug) =>
    http.post<Store>(E.mSetStoreSlug.path, { storeNo, slug } satisfies SetStoreSlugReq),
  mSetStorePayment: (storeNo, payMerchantNo) =>
    http.post<Store>(E.mSetStorePayment.path, { storeNo, payMerchantNo } satisfies SetStorePaymentReq),
  mQualifications: (entityNo) =>
    http.get<MyQualifications>(E.mQualifications.path, entityNo ? { entityNo } : undefined),
  mSaveQualification: (payload) =>
    http.post<Qualification>(E.mSaveQualification.path, { ...payload }),
  mStoreCategories: (storeNo) =>
    http.get<StoreCategory[]>(E.mStoreCategories.path, { storeNo } satisfies StoreScopeQuery),
  mSaveStoreCategories: (storeNo, items) =>
    http.post<StoreCategory[]>(E.mSaveStoreCategories.path, { storeNo, items } satisfies StoreCategoriesSaveReq),

  mStaffList: () => http.get<MerchantStaff[]>(E.mStaffList.path),
  mAddStaff: (loginPhone, displayName) =>
    http.post<MerchantStaff>(E.mAddStaff.path,
      { loginPhone, displayName } satisfies AddStaffReq),
  mSetStaffStatus: (mchAccountNo, active) =>
    http.post<MerchantStaff>(E.mSetStaffStatus.path, { mchAccountNo, active } satisfies SetStaffStatusReq),
  mBizScope: () => http.get<BizScope>(E.mBizScope.path),
  mGrantStore: (mchAccountNo, storeNo, role, granted) =>
    http.post<MerchantStaff>(E.mGrantStore.path, { mchAccountNo, storeNo, role, granted } satisfies GrantStoreReq),
  // 只看某个人的时候才带参数：后端把空串当成「全部」也行，但少发一个空参数少一处歧义
  mStaffLogs: (mchAccountNo) =>
    http.get<StaffLog[]>(E.mStaffLogs.path, mchAccountNo ? { mchAccountNo } : undefined),

  mRoles: () => http.get<MerchantRole[]>(E.mRoles.path),
  mRolePerms: () => http.get<PermOption[]>(E.mRolePerms.path),
  mCreateRole: (payload) => http.post<MerchantRole>(E.mCreateRole.path, payload),
  mUpdateRole: (roleCode, payload) =>
    http.post<MerchantRole>(E.mUpdateRole.path, { roleCode, ...payload } satisfies RoleUpdateReq),
  mDeleteRole: (roleCode) =>
    http.post<void>(E.mDeleteRole.path, { roleCode } satisfies RoleRefReq),

  mStoreQrcode: () => http.get<StoreQrcode>(E.mStoreQrcode.path),
  mShareKit: (goodsNo) =>
    http.get<ShareKit>(E.mShareKit.path, { goodsNo } satisfies ShareKitQuery),
  mPoster: (goodsNo) =>
    http.get<Poster>(E.mPoster.path, { goodsNo } satisfies ShareKitQuery),

  mTodo: () => http.get<MerchantTodo>(E.mTodo.path),
  mStats: () => http.get<MerchantStats>(E.mStats.path),
  mDailyReport: (days) => http.get<DailyReport>(E.mDailyReport.path, days ? { days } : undefined),
  mGoodsRank: (q) => http.get<GoodsRank>(E.mGoodsRank.path, q),
  mMonthlyReport: (months) => http.get<MonthlyReport>(E.mMonthlyReport.path, months ? { months } : undefined),

  mCrossStoreOverview: () => http.get<CrossStoreOverview>(E.mCrossStoreOverview.path),
  /*
   * days 不传就不发这个参数：后端的默认值是 30，端上再抄一遍就是两处默认值，
   * 改一处另一处静默不动。
   */
  mCrossStoreCompare: (days) =>
    http.get<CrossStoreCompare>(
      E.mCrossStoreCompare.path,
      (days === undefined ? {} : { days }) satisfies CrossStoreCompareQuery,
    ),

  mMyPlan: () => http.get<MerchantPlan>(E.mMyPlan.path),
  // 无 body：试用的目标档位由后端按「可试用且在售、sort 最小」选 ——
  // 端上传档位码等于把定价逻辑抄到端上，而它会与后端各自演进
  mStartTrial: () => http.post<MerchantPlan>(E.mStartTrial.path),

  mGoodsList: (q) => http.get<PageResult<Goods>>(E.mGoodsList.path, { ...q } satisfies GoodsListQuery),
  mGoodsDetail: (goodsNo) => http.get<Goods>(buildPath(E.mGoodsDetail.path, { goodsNo })),
  /*
   * 拍平三语：页面拿 I18nText（一个对象）编辑，后端要的是
   * 「基准语言那一份 + 三语 map」。这层转换放在这里而不是页面里 ——
   * 页面不该知道线上格式，而后端也不该被迫接受两种形状。
   */
  mSaveGoods: (payload: GoodsDraft) =>
    http.post<Goods>(E.mSaveGoods.path, {
      goodsNo: payload.goodsNo,
      title: payload.title["zh-CN"] ?? "",
      subtitle: payload.subtitle["zh-CN"] ?? "",
      titleI18n: { ...payload.title },
      subtitleI18n: { ...payload.subtitle },
      // type 不发：五品类由 categoryNo 派生，后端拿到也会忽略（P1-1）
      categoryNo: payload.categoryNo,
      cover: payload.cover,
      images: payload.images,
      // 详情图：空数组也要发，理由同 images
      detailImages: payload.detailImages,
      // 图文详情：空串也要发 —— 后端「不传 = 不改」，删光了不发就删不掉
      detail: payload.detail,
      // 商品参数：同上，**空数组也要发**。漏发这一行的代价是编辑页那一栏白填 ——
      // 商家填完保存、参数原地消失，而页面、后端、日志都不报错
      params: payload.params,
      specGroups: payload.specGroups,
      skus: payload.skus,
      // 溯源。不传 = 自建品 / 脱离标准品（后端据此清空 std_no）
      stdNo: payload.stdNo,
      limitPerUser: payload.limitPerUser,
      fresh: payload.fresh,
      service: payload.service,
      groupBuy: payload.groupBuy,
      fulfillments: payload.fulfillments,
      saleMode: payload.saleMode,
      // 这两行 2026-10-07 才补上：页面一直在交，到这里被逐字段重建丢掉 ——
      // 限购地区在生产上一件都没存下来，mock 收整个对象所以看不出（wire-alignment 守卫抓到的）
      restrictedRegions: payload.restrictedRegions,
      // 逐字段重建：漏写一行就是「页面在交、到这一层被丢掉」（限购地区 2026-10-07 那次）
      freightTemplateNo: payload.freightTemplateNo,
      entrySource: payload.entrySource,
    } satisfies SaveGoodsReqBody),
  mToggleGoods: (goodsNo, onSale) =>
    http.post<Goods>(buildPath(E.mToggleGoods.path, { goodsNo }), { onSale } satisfies ToggleGoodsReq),
  mSaveStock: (goodsNo, skuNo, stock) =>
    http.post<Goods>(buildPath(E.mSaveStock.path, { goodsNo }), { skuNo, stock } satisfies SaveStockReq),
  mSaveStoreStock: (goodsNo, skuNo, stock) =>
    http.post<Goods>(buildPath(E.mSaveStoreStock.path, { goodsNo }), { skuNo, stock } satisfies SaveStockReq),
  mSaveStorePrice: (goodsNo, skuNo, price) =>
    http.post<Goods>(buildPath(E.mSaveStorePrice.path, { goodsNo }), { skuNo, price }),
  mSubmitGoods: (goodsNo) => http.post<Goods>(buildPath(E.mSubmitGoods.path, { goodsNo })),
  /*
   * 草稿回读：线上存的是 mSaveGoods 拍平后的那份（title 是基准语言字符串 +
   * titleI18n 三语 map），这里做**逆转换**回页面的三语对象 —— 与 mSaveGoods
   * 的拍平同一个边界：页面不该知道线上格式。老草稿缺 titleI18n 时回落单语。
   */
  mGoodsDraft: async (goodsNo) => {
    const d = await http.get<SaveGoodsReqBody | null>(buildPath(E.mGoodsDraft.path, { goodsNo }));
    if (!d) return null;
    // I18nText 三键齐全：老草稿缺三语 map 时用基准语言兜底，缺译的语言留空
    // （空 = 未翻译，与编辑页三格的初始态同义；渲染端按 R9 回落中文）
    const langs = (base: string, m?: Record<string, string>): I18nText => ({
      "zh-CN": m?.["zh-CN"] ?? base,
      en: m?.en ?? "",
      ar: m?.ar ?? "",
    });
    return {
      ...d,
      title: langs(d.title, d.titleI18n),
      subtitle: langs(d.subtitle, d.subtitleI18n),
    };
  },
  mPublishPreview: (goodsNo) =>
    http.get<PublishPreview>(buildPath(E.mPublishPreview.path, { goodsNo })),
  mGoodsRevisions: (goodsNo) =>
    http.get<GoodsRevision[]>(buildPath(E.mGoodsRevisions.path, { goodsNo })),
  mGoodsRevision: (goodsNo, revisionNo) =>
    http.get<GoodsRevision>(buildPath(E.mGoodsRevision.path, { goodsNo, revisionNo: String(revisionNo) })),
  mForkRevision: (goodsNo, revisionNo) =>
    http.post<GoodsRevision>(buildPath(E.mForkRevision.path, { goodsNo, revisionNo: String(revisionNo) })),
  // confirmVersion 不传就不发 body：后端 @RequestBody(required=false)，正常发布无需确认
  mPublishGoods: (goodsNo, confirmVersion) =>
    http.post<Goods>(buildPath(E.mPublishGoods.path, { goodsNo }),
      confirmVersion === undefined ? undefined : { confirmVersion }),
  mDiscardGoodsDraft: (goodsNo) =>
    http.post<Goods>(buildPath(E.mDiscardGoodsDraft.path, { goodsNo })),
  mSavePresale: (goodsNo, cutoffAt, arrivalDesc) =>
    http.post<Goods>(buildPath(E.mSavePresale.path, { goodsNo }), { cutoffAt, arrivalDesc }),

  // 真上传文件字节（multipart），不是把本地路径当 JSON 发 —— 后端要 MultipartFile
  mUploadImage: (tempPath) =>
    http.uploadFile<{ url: string }>(E.mUploadImage.path, tempPath, undefined,
      "这张图太大了，换一张小一点的（最大 5MB）"),
  // 整包传上去由服务端拆开：小程序没有本地解压能力（plus.zip 是 App 的）
  // 413 的提示要说压缩包，别说图片：空包体的 413 里端上只有这一句能说话
  mZipImport: (tempPath) =>
    http.uploadFile<ZipImported>(E.mZipImport.path, tempPath, undefined,
      "压缩包太大了，拆成几个小包分次导入"),
  // 同样走 multipart：证照识别要的是字节，不是一个 URL ——
  // 后端刻意不接受「先传图拿 URL 再识别」，那会让身份证在桶里留一份
  mRecognizeQualification: (tempPath) =>
    http.uploadFile<CertRecognition>(E.mRecognizeQualification.path, tempPath, undefined,
      "这张证照图太大了，换一张小一点的（最大 5MB）"),
  mRecognizeGoods: (imageUrl) =>
    http.post<GoodsGuess>(E.mRecognizeGoods.path, { imageUrl } satisfies RecognizeGoodsReq),

  mDescribeGoods: (req) =>
    http.post<DescribeGoodsRes>(E.mDescribeGoods.path, req satisfies DescribeGoodsReq),
  mParseText: (text, categoryNo) =>
    http.post<GoodsTextParse>(E.mParseText.path, { text, categoryNo } satisfies ParseTextReq),
  // 原样转发：请求体就是 ZipPlanReq，没有逐字段重建这一层（不会再丢字段）
  mZipPlan: (req) => http.post<ZipPlan>(E.mZipPlan.path, req satisfies ZipPlanReq),

  mCategoryTree: () => http.get<Category[]>(E.mCategoryTree.path),
  mSpuStdSearch: (q) => http.get<SpuStd[]>(E.mSpuStdSearch.path, { ...q }),

  mSpecTemplates: (categoryType, categoryNo) =>
    http.get<SpecTemplate[]>(E.mSpecTemplates.path, { categoryType, categoryNo } satisfies SpecTemplatesQuery),
  mPickableDims: (categoryNo) => http.get<SpecTemplate[]>(E.mPickableDims.path, { categoryNo }),
  mSpecProps: (categoryNo) => http.get<SpecTemplate[]>(E.mSpecProps.path, { categoryNo }),
  mPickableProps: (categoryNo) => http.get<SpecTemplate[]>(E.mPickableProps.path, { categoryNo }),
  mAddSpecValue: (dimNo, label) =>
    http.post<{ valueNo: string; code: string; label: string }>(E.mAddSpecValue.path, { dimNo, label }),
  mSkuIdentityExport: () => http.get<{ csv: string }>(E.mSkuIdentityExport.path),
  mSkuIdentityPlan: (csv) => http.post<SkuIdentityReport>(E.mSkuIdentityPlan.path, { csv }),
  mSkuIdentityImport: (csv) => http.post<SkuIdentityReport>(E.mSkuIdentityImport.path, { csv }),
  mAddSpecDim: (name, labels, usageType) =>
    http.post<SpecTemplate>(E.mAddSpecDim.path, { name, labels, usageType }),
  mMySpecDims: () => http.get<MerchantSpecDim[]>(E.mMySpecDims.path),
  mStoreSpecDims: (storeNo) => http.get<StoreCategorySpecs[]>(E.mStoreSpecDims.path, { storeNo }),
  mDimValues: (dimNo) => http.get<SpecOption[]>(E.mDimValues.path.replace("{dimNo}", dimNo)),
  mSaveSpecOverride: (categoryNo, dims) =>
    http.post<SpecTemplate[]>(E.mSaveSpecOverride.path.replace("{categoryNo}", categoryNo), { dims }),
  mRenameSpecDim: (dimNo, name) =>
    http.post<void>(E.mRenameSpecDim.path.replace("{dimNo}", dimNo), { name }),
  mArchiveSpecDim: (dimNo, archived) =>
    http.post<void>(E.mArchiveSpecDim.path.replace("{dimNo}", dimNo), { archived }),
  mSaveSpecTemplate: (payload) =>
    http.post<SpecTemplate>(E.mSaveSpecTemplate.path, { ...payload } satisfies SaveSpecTemplateReq),

  mOrderList: (q) => http.get<PageResult<Order>>(E.mOrderList.path, { ...q } satisfies OrderListQuery),
  mOrderWorklist: (q) => http.get<PageResult<{
    order: Order; actionKind: "AFTER_SALE" | "RECEIVE_PAYMENT" | "FULFILL" | "VERIFY";
    priority: number; afterSaleNo: string | null; afterSaleStatus: string | null;
  }>>(E.mOrderWorklist.path, q),
  mOrderPointsEarning: (orderNo) => http.get<OrderPointsEarning[]>(buildPath(E.mOrderPointsEarning.path, { orderNo })),
  mOrderDetail: (orderNo) => http.get<Order>(buildPath(E.mOrderDetail.path, { orderNo })),
  mOrderInventoryTrace: (orderNo) => http.get<Awaited<ReturnType<MerchantApi["mOrderInventoryTrace"]>>>(
    buildPath(E.mOrderInventoryTrace.path, { orderNo })),
  mFulfillmentOptions: (orderNo) => http.get<Awaited<ReturnType<MerchantApi["mFulfillmentOptions"]>>>(
    buildPath(E.mFulfillmentOptions.path, { orderNo })),
  mChangeFulfillment: (orderNo, req) => http.post<Awaited<ReturnType<MerchantApi["mChangeFulfillment"]>>>(
    buildPath(E.mChangeFulfillment.path, { orderNo }), req),
  mOrderTrace: (orderNo, refresh) =>
    http.get<ShipmentTrace | null>(buildPath(E.mOrderTrace.path, { orderNo }), refresh ? { refresh: true } : undefined),
  mOrderUpdates: (orderNo) =>
    http.get<Awaited<ReturnType<MerchantApi["mOrderUpdates"]>>>(buildPath(E.mOrderUpdates.path, { orderNo })),
  mShipPrecheck: (orderNo, expressNo, expressCompany) =>
    http.post<Awaited<ReturnType<MerchantApi["mShipPrecheck"]>>>(
      buildPath(E.mShipPrecheck.path, { orderNo }), { expressNo, expressCompany } satisfies ShipReq),
  mShip: (orderNo, expressNo, expressCompany, confirmExistingTrace) =>
    http.post<Order>(buildPath(E.mShip.path, { orderNo }),
      { expressNo, expressCompany, confirmExistingTrace } satisfies ShipReq),
  mCorrectWaybill: (orderNo, expressNo, expressCompany, reason) =>
    http.post<Order>(buildPath(E.mCorrectWaybill.path, { orderNo }),
      { expressNo, expressCompany, reason }),
  mDelivered: (orderNo) => http.post<Order>(buildPath(E.mDelivered.path, { orderNo }), {}),
  mPrepare: (orderNo) => http.post<Order>(buildPath(E.mPrepare.path, { orderNo }), {}),
  mConfirmOfflinePay: (subOrderNo) =>
    http.post<Order>(buildPath(E.mConfirmOfflinePay.path, { orderNo: subOrderNo }), {}),
  mExpressCompanies: () => http.get<ExpressCompanyList>(E.mExpressCompanies.path),
  mExpressQuotes: (orderNo, weightKg) =>
    http.get<ExpressQuote[]>(buildPath(E.mExpressQuotes.path, { orderNo }), { weightKg } satisfies ExpressQuotesQuery),
  mBookExpress: (orderNo, carrier, weightKg) =>
    http.post<ExpressPickup>(buildPath(E.mBookExpress.path, { orderNo }),
      { carrier, weightKg } satisfies BookExpressReq),
  mExpressPickup: (orderNo) => http.get<ExpressPickup | null>(buildPath(E.mExpressPickup.path, { orderNo })),
  mCancelExpress: (orderNo) => http.post<ExpressPickup>(buildPath(E.mCancelExpress.path, { orderNo }), {}),
  mShipSetting: (storeNo) => http.get<ShipSetting>(buildPath(E.mShipSetting.path, { storeNo })),
  mFreightTemplate: (storeNo) =>
    http.get<StoreFreightTemplate | null>(buildPath(E.mFreightTemplate.path, { storeNo })),
  mFreightTemplates: () => http.get<StoreFreightTemplate[]>(E.mFreightTemplates.path),
  mSaveShipSetting: (storeNo, body) =>
    http.put<ShipSetting>(E.mSaveShipSetting.path, { storeNo, ...(body satisfies SaveShipSettingReq) }),
  mAppointmentSlots: (storeNo, from, to) =>
    http.get<AppointmentSlot[]>(buildPath(E.mAppointmentSlots.path, { storeNo }), { from, to }),
  mOpenAppointmentSlot: (storeNo, slot) =>
    http.post<AppointmentSlot>(
      buildPath(E.mOpenAppointmentSlot.path, { storeNo }),
      slot satisfies AppointmentSlotOpenReq,
    ),
  mCloseAppointmentSlot: (slotNo) =>
    http.post<AppointmentSlot>(buildPath(E.mCloseAppointmentSlot.path, { slotNo }), {}),
  mDeliveryRule: () => http.get<DeliveryRule>(E.mDeliveryRule.path),
  mSaveDeliveryRule: (rule) => http.post<DeliveryRule>(E.mSaveDeliveryRule.path, rule),

  mPickupOverview: () => http.get<PickupOverview>(E.mPickupOverview.path),
  mPickupOrders: () => http.get<PickupOrder[]>(E.mPickupOrders.path),
  mPickingList: () => http.get<PickingRow[]>(E.mPickingList.path),
  mMarkArrived: (orderNos, pickupNo) =>
    http.post<PickupOrder[]>(E.mMarkArrived.path, { orderNos, pickupNo } satisfies MarkArrivedReq),
  mVerify: (code) =>
    http.post<VerifyResult>(E.mVerify.path, { verifyCode: code } satisfies VerifyReq),
  mVerifyBatch: (codes) =>
    http.post<VerifyBatchResult>(E.mVerifyBatch.path, { verifyCodes: codes } satisfies VerifyBatchReq),
  // 按码片段搜单：输码核销失败后的兜底，keyword 走 query
  mVerifySearch: (keyword) =>
    http.get<PickupOrder[]>(E.mVerifySearch.path, { keyword }),

  mDeposit: () => http.get<DepositAccount>(E.mDeposit.path),
  mDepositTxns: () => http.get<DepositTxn[]>(E.mDepositTxns.path),
  mPendingInvoice: () => http.get<PendingInvoice>(E.mPendingInvoice.path),
  mInvoiceTitle: () => http.get<PlatformInvoiceTitle>(E.mInvoiceTitle.path),
  mMyInvoices: () => http.get<PurchaseInvoice[]>(E.mMyInvoices.path),
  mStatement: (period) => http.get<Statement>(E.mStatement.path, period ? { period } : undefined),
  mSubmitInvoice: (v) => http.post<PurchaseInvoice>(E.mSubmitInvoice.path, v),
  mPayoutAccounts: () => http.get<PayoutAccount[]>(E.mPayoutAccounts.path),
  mSubmitPayoutAccount: (v) => http.post<PayoutAccount>(E.mSubmitPayoutAccount.path, v),
  mAfterSaleList: () => http.get<AfterSale[]>(E.mAfterSaleList.path),
  mAfterSaleWorklist: (q) => http.get<PageResult<{ afterSale: AfterSale; order: Order }>>(
    E.mAfterSaleWorklist.path, q ?? { pending: true, page: 1, size: 20 }),
  mActiveAfterSaleForOrder: (orderNo) => http.get<AfterSale | null>(
    buildPath(E.mActiveAfterSaleForOrder.path, { orderNo })),
  mAfterSaleDetail: (afterSaleNo) => http.get<{ afterSale: AfterSale; order: Order }>(
    buildPath(E.mAfterSaleDetail.path, { afterSaleNo })),
  mApproveAfterSale: (afterSaleNo, reply, refundMinor, refundMode) =>
    http.post<AfterSale>(buildPath(E.mApproveAfterSale.path, { afterSaleNo }), {
      remark: reply, refundMinor, refundMode,
    } satisfies ApproveAfterSaleReq),
  mRejectAfterSale: (afterSaleNo, reply) =>
    http.post<AfterSale>(buildPath(E.mRejectAfterSale.path, { afterSaleNo }), {
      remark: reply,
    } satisfies HandleAfterSaleReq),

  mConfirmReturn: (afterSaleNo, request) =>
    http.post<AfterSale>(buildPath(E.mConfirmReturn.path, { afterSaleNo }), request),
  mConfirmRefund: (afterSaleNo, reason) =>
    http.post<AfterSale>(buildPath(E.mConfirmRefund.path, { afterSaleNo }), { reason }),

  mGroupList: (status) => http.get<GroupBuy[]>(E.mGroupList.path, status ? { status } : undefined),
  mCreateGroup: (req) => http.post<GroupBuy>(E.mCreateGroup.path, req satisfies CreateGroupReq),
  mGroup: (groupNo) => http.get<GroupBuy>(buildPath(E.mGroup.path, { groupNo })),
  mDissolveGroup: (groupNo, reason) =>
    http.post<GroupBuy>(buildPath(E.mDissolveGroup.path, { groupNo }), { reason } satisfies DissolveGroupReq),
  mGroupPickups: () => http.get<GroupPickupOption[]>(E.mGroupPickups.path),
  mPlatformActivities: (tab) => http.get<PlatformActivity[]>(E.mPlatformActivities.path, tab ? { tab } : undefined),
  mPlatformActivity: (activityNo) => http.get<PlatformActivity>(buildPath(E.mPlatformActivity.path, { activityNo })),
  mEnroll: (activityNo, req) =>
    http.post<PlatformEnrollment>(buildPath(E.mEnroll.path, { activityNo }), req satisfies EnrollReq),
  mWithdrawEnrollment: (activityNo) =>
    http.post<PlatformEnrollment>(buildPath(E.mWithdrawEnrollment.path, { activityNo }), {}),
  mRequestList: () => http.get<GroupRequest[]>(E.mRequestList.path),
  mQuote: (requestNo, payload) =>
    http.post<Quote>(buildPath(E.mQuote.path, { requestNo }), {
      // 契约方法的参数名是前端语义（priceMinor/minCount/desc），
      // 发到线上的字段名必须是后端那套 —— 这一层就是干这个的
      unitPriceMinor: payload.priceMinor,
      minQty: payload.minCount,
      note: payload.desc,
    } satisfies QuoteReq),

  mReviewList: () => http.get<Review[]>(E.mReviewList.path),
  mReplyReview: (reviewNo, reply) =>
    http.post<Review>(buildPath(E.mReplyReview.path, { reviewNo }), { reply } satisfies ReplyReviewReq),
  mAppealReview: (reviewNo, reason, images) =>
    http.post<Review>(buildPath(E.mAppealReview.path, { reviewNo }), {
      reason,
      images,
    } satisfies AppealReviewReq),

  mCampaignList: () => http.get<MarketingCampaign[]>(E.mCampaignList.path),
  mSaveCampaign: (payload) => http.post<MarketingCampaign>(E.mSaveCampaign.path, payload),
  mToggleCampaign: (campaignNo, running) =>
    http.post<MarketingCampaign>(buildPath(E.mToggleCampaign.path, { campaignNo }), {
      running,
    } satisfies ToggleCampaignReq),

  mCustomers: () => http.get<MerchantCustomer[]>(E.mCustomers.path),
  mResolveMemberCode: (payload) =>
    http.post<CustomerReference>(E.mResolveMemberCode.path, {
      memberCode: payload.memberCode,
      storeNo: payload.storeNo,
    } satisfies ResolveMemberCodeReq),
  mMembers: (q) => http.get<PageResult<Member>>(E.mMembers.path, { ...(q ?? {}) }),
  mMemberStats: (storeNo) => http.get<MemberStats>(E.mMemberStats.path, { storeNo }),
  mMemberDetail: (memberNo) =>
    http.get<MemberDetail>(buildPath(E.mMemberDetail.path, { memberNo })),
  mEnrollMember: (payload) => http.post<Member>(E.mEnrollMember.path, payload),
  mPatchMember: (memberNo, payload) =>
    http.put<Member>(buildPath(E.mPatchMember.path, { memberNo }), payload),
  mTagMembers: (payload) => http.post<void>(E.mTagMembers.path, payload),
  mBatchTagMembers: (payload) => http.post<BatchTagResult>(E.mBatchTagMembers.path, payload),
  mAudiencePreview: (payload) => http.post<AudiencePreview>(E.mAudiencePreview.path, payload),
  mMemberTagUsage: (tagNo) => http.get<MemberTagUsage>(buildPath(E.mMemberTagUsage.path, { tagNo })),
  mMemberSegmentDetail: (segmentNo) =>
    http.get<MemberSegmentDetail>(buildPath(E.mMemberSegmentDetail.path, { segmentNo })),
  mMemberTags: () => http.get<MemberTag[]>(E.mMemberTags.path),
  mCreateMemberTag: (name) => http.post<MemberTag>(E.mCreateMemberTag.path, { name }),
  mEditMemberTag: (tagNo, payload) =>
    http.put<MemberTag>(buildPath(E.mEditMemberTag.path, { tagNo }), payload),
  mMergeMemberTag: (tagNo, payload) =>
    http.post<MemberMergePreview>(buildPath(E.mMergeMemberTag.path, { tagNo }), payload),

  mMemberSettings: () => http.get<MemberSetting>(E.mMemberSettings.path),
  mSaveMemberSettings: (payload) =>
    http.put<MemberSetting>(E.mSaveMemberSettings.path, payload),
  mMemberSegments: () => http.get<MemberSegment[]>(E.mMemberSegments.path),
  mSaveMemberSegment: (payload) =>
    http.post<MemberSegment>(E.mSaveMemberSegment.path, payload),
  mRemoveMemberSegment: (segmentNo) =>
    http.post<void>(buildPath(E.mRemoveMemberSegment.path, { segmentNo })),
  mPreviewMemberSegment: (payload) =>
    http.post<MemberSegmentPreview>(E.mPreviewMemberSegment.path, payload),

  mCoupons: (includeEnded) =>
    http.get<MerchantCoupon[]>(E.mCoupons.path, includeEnded ? { includeEnded: true } : undefined),
  mCoupon: (couponNo) => http.get<MerchantCoupon>(buildPath(E.mCoupon.path, { couponNo })),
  mSaveCoupon: (payload) => http.post<MerchantCoupon>(E.mSaveCoupon.path, payload),
  mSetCouponStatus: (couponNo, status) =>
    http.put<MerchantCoupon>(buildPath(E.mSetCouponStatus.path, { couponNo }), { status }),
  mIssueCoupon: (couponNo, segmentNo, audiences, requestKey, reachableOnly = false) =>
    http.post<CouponIssueBatch>(buildPath(E.mIssueCoupon.path, { couponNo }),
      { ...(audiences ? { audiences } : { segmentNo }), reachableOnly } satisfies CouponIssueReq, requestKey ? { "Idempotency-Key": requestKey } : undefined),
  mCouponIssues: (couponNo) =>
    http.get<CouponIssueBatch[]>(E.mCouponIssues.path, couponNo ? { couponNo } : undefined),
  mPeekCouponCode: (code) =>
    http.get<CouponRedeemView>(buildPath(E.mPeekCouponCode.path, { code })),
  mRedeemCoupon: (code) => http.post<CouponRedeemResult>(E.mRedeemCoupon.path, { code }),

  mActivities: (includeEnded) =>
    http.get<StoreActivity[]>(E.mActivities.path, includeEnded ? { includeEnded: true } : undefined),
  mActivity: (activityNo) => http.get<StoreActivity>(buildPath(E.mActivity.path, { activityNo })),
  mSaveActivity: (payload, opts) => http.post<StoreActivity>(
    E.mSaveActivity.path + (opts?.riskConfirmed ? "?riskConfirmed=true" : ""), payload),
  mSetActivityStatus: (activityNo, status) =>
    http.put<StoreActivity>(buildPath(E.mSetActivityStatus.path, { activityNo }), { status }),
  mActivityConflicts: (goodsNos) =>
    http.post<ActivityConflict[]>(E.mActivityConflicts.path, { goodsNos }),
  mMarketingSummary: () => http.get<MarketingSummary>(E.mMarketingSummary.path),
  mPeriods: (status) => http.get<BatchPeriod[]>(E.mPeriods.path, status ? { status } : undefined),
  mPeriod: (periodNo) => http.get<BatchPeriodDetail>(buildPath(E.mPeriod.path, { periodNo })),
  mCutoffPeriod: (periodNo) => http.post<BatchPeriod>(buildPath(E.mCutoffPeriod.path, { periodNo })),
  mDecidePeriod: (periodNo, action) =>
    http.post<BatchPeriod>(buildPath(E.mDecidePeriod.path, { periodNo }), { action }),
  mPeriodPurchaseLines: (periodNo) =>
    http.get<BatchPurchaseLine[]>(buildPath(E.mPeriodPurchaseLines.path, { periodNo })),
  mPlanReach: (payload) => http.post<ReachPlan>(E.mPlanReach.path, payload),
  mSendReach: (payload) => http.post<ReachResult>(E.mSendReach.path, payload),
  mScheduleReach: (payload, requestKey) => http.post<ScheduledReachResult>(E.mScheduleReach.path, payload satisfies ScheduledReachReq, { "Idempotency-Key": requestKey }),
  mCancelReach: (taskNo) => http.post<void>(buildPath(E.mCancelReach.path, { taskNo })),
  mReachTasks: (page) => http.get<ReachTask[]>(E.mReachTasks.path, { page: page ?? 1, size: 20 }),
  mReachTask: (taskNo) => http.get<ReachTask>(buildPath(E.mReachTask.path, { taskNo })),

  mIncomeSummary: (allStores) =>
    http.get<IncomeSummary>(E.mIncomeSummary.path, allStores ? { allStores: true } : undefined),
  mDailyFlow: (q) =>
    http.get<DailyFlowPage>(E.mDailyFlow.path, {
      ...(q?.from ? { from: q.from } : {}),
      ...(q?.to ? { to: q.to } : {}),
      ...(q?.allStores ? { allStores: true } : {}),
    }),
  mSettleList: (allStores, day) =>
    http.get<SettleBill[]>(E.mSettleList.path, {
      ...(allStores ? { allStores: true } : {}),
      // 空串也不发：后端把空串当「不筛」，但发一个空参数只会让抓包时看不清意图
      ...(day ? { day } : {}),
    }),
  mRateCard: () => http.get<RateCard>(E.mRateCard.path),
  mSettleBatches: () => http.get<MySettleBatch[]>(E.mSettleBatches.path),
  mMyDebt: () => http.get<MyDebt>(E.mMyDebt.path),
  mReportShortage: (subOrderNo, payload) =>
    http.post<PickupOrder>(buildPath(E.mReportShortage.path, { orderNo: subOrderNo }), {
      ...payload,
    } satisfies ReportShortageReq),

  // ---- 积分
  mStorePointStatement: (typeCode, statementNo) => http.get<StorePointStatement>(E.mStorePointStatement.path, { typeCode, statementNo }),
  mStorePointStatementLines: (typeCode, statementNo, revision, after = 0, limit = 20) =>
    http.get<StorePointStatementLinePage>(E.mStorePointStatementLines.path, { typeCode, statementNo, revision, after, limit }),
  mStorePointStatements: (typeCode, after = 0, limit = 20) =>
    http.get<StorePointStatementPage>(E.mStorePointStatements.path, { typeCode, after, limit }),
  mConfirmStorePointStatement: (request: StorePointStatementChange) => http.post<StorePointStatementReceipt>(E.mConfirmStorePointStatement.path, request),
  mDisputeStorePointStatement: (request: StorePointStatementChange) => http.post<StorePointStatementReceipt>(E.mDisputeStorePointStatement.path, request),
  mStorePointTypes: () => http.get<StorePointType[]>(E.mStorePointTypes.path).then(requirePointsNames),
  mStorePointAccount: (typeCode) => http.get<StorePointAccount>(E.mStorePointAccount.path, { typeCode }),
  mStorePointEntries: (typeCode, after = 0, limit = 20) =>
    http.get<StorePointEntryPage>(E.mStorePointEntries.path, { typeCode, after, limit }),
  mStorePointTerms: (typeCode) => http.get<StorePointTerms | null>(E.mStorePointTerms.path, { typeCode }),
  mStorePointAgreement: (typeCode) => http.get<StorePointAgreement | null>(E.mStorePointAgreement.path, { typeCode }),
  mSignStorePointAgreement: (request) => http.post<StorePointAgreement>(E.mSignStorePointAgreement.path, request),
  mTerminateStorePointAgreement: (typeCode) => http.post<void>(E.mTerminateStorePointAgreement.path, { typeCode }),

  // ---- 消息
  mMessageList: () => http.get<Message[]>(E.mMessageList.path),
  mMessageUnread: () => http.get<number>(E.mMessageUnread.path),
  mMessageRead: (messageNo) => http.post<Message[]>(buildPath(E.mMessageRead.path, { messageNo })),
  mMessageReadAll: () => http.post<Message[]>(E.mMessageReadAll.path),
  mSubscribeReport: (templateIds, accepted) =>
    http.post<void>(E.mSubscribeReport.path, { templateIds, accepted }),

  // ---- 推送设备
  mRegisterPushToken: (platform, provider, clientId) =>
    http.post<void>(E.mRegisterPushToken.path, { platform, provider, clientId }),
  mUnregisterPushToken: (clientId) =>
    http.post<void>(E.mUnregisterPushToken.path, { clientId }),

  // 问题回报与版本（TDD-商户App问题回报与版本）
  mSubmitFeedback: (req) => http.post<FeedbackReceipt>(E.mSubmitFeedback.path, req satisfies SubmitFeedbackReq),
  mMyFeedback: () => http.get<MerchantFeedback[]>(E.mMyFeedback.path),
  mAppVersion: (platform, build) =>
    http.get<AppVersionInfo>(E.mAppVersion.path, { platform, ...(build ? { build } : {}) } satisfies AppVersionQuery),

  // ---- 通知设置（TDD-来单四渠道与商家通知设置）。门店级，作用于 X-Store-No 那一家
  mNotifySetting: () => http.get<NotifySetting>(E.mNotifySetting.path),
  mSaveNotifySwitch: (scene, channel, enabled) =>
    http.put<NotifySetting>(E.mSaveNotifySwitch.path, { scene, channel, enabled }),
  mSaveNotifyWecom: (webhook) =>
    http.put<NotifySetting>(E.mSaveNotifyWecom.path, { webhook }),
  mTestNotifyWecom: () => http.post<boolean>(E.mTestNotifyWecom.path),
  mSaveNotifyPhones: (phones) => http.put<NotifySetting>(E.mSaveNotifyPhones.path, { phones }),
  mSaveNotifyEmail: (email) => http.put<NotifySetting>(E.mSaveNotifyEmail.path, { email }),

  // ---- 进销存（P-18）
  mStockOverview: (storeNo, skuNo) => http.get<StockOverview>(buildPath(E.mStockOverview.path, { storeNo }), { skuNo }),
  mStockOverviews: (storeNo, skuNos) => http.post<StockOverview[]>(buildPath(E.mStockOverviews.path, { storeNo }), { skuNos }),
  mStockSummary: () => http.get<StockSummary>(E.mStockSummary.path),
  mStockBalances: (q) => http.get<StockBalance[]>(E.mStockBalances.path, q),
  mStockCrossStore: (q) => http.get<StockCrossStoreRow[]>(E.mStockCrossStore.path, q),
  mStockPickable: (q) => http.get<StockBalance[]>(E.mStockPickable.path, q),
  mSuppliers: (q) => http.get<Supplier[]>(E.mSuppliers.path, q),
  mSupplierCreate: (body) => http.post<{ supplierNo: string }>(E.mSupplierCreate.path, body),
  mSupplierUpdate: (no, body) => http.put<void>(E.mSupplierUpdate.path.replace(":no", no), body),
  mSupplierActive: (no, body) => http.post<void>(E.mSupplierActive.path.replace(":no", no), body),
  mStockItem: (itemId) => http.get<StockItemDetail>(buildPath(E.mStockItem.path, { itemId })),
  mStockLedger: (q) => http.get<StockLedgerPage>(E.mStockLedger.path, q),
  mStockAdjust: (req) => http.post<void>(E.mStockAdjust.path, req),
  mSafetyStock: (itemId, body) => http.put<void>(E.mSafetyStock.path, { itemId, ...body }),
  mItemBySku: (skuNo) => http.get<StockItemDetail | null>(E.mItemBySku.path, { skuNo }),
  mItemByBarcode: (code) => http.get<StockBalance | null>(E.mItemByBarcode.path, { code }),
  mBindBarcode: (body) => http.post<void>(E.mBindBarcode.path, body),

  /*
   * 五个「新建」口返回的是 **`{no}` 而不是裸字符串**。
   *
   * `ApiResponseWrapper` 把 `String` 返回**故意排除**在 `{code,msg,data}` 信封之外
   *（StringHttpMessageConverter 的经典坑），于是裸串到了这里，
   * 而 http 客户端读 `body.code` —— 直接抛「响应格式不符合契约」。
   * 症状很坏：**服务端把单建好了，端上报错**，商家再点一次就是两张草稿单。
   *
   * 契约仍是 `Promise<string>`：页面要的是单号，不该知道 wire 上多包了一层。
   */
  mInboundCreate: (req) => http.post<{ no: string }>(E.mInboundCreate.path, req).then((r) => r.no),
  mInboundUpdate: (no, req) => http.put<void>(buildPath(E.mInboundUpdate.path, { no }), req),
  mInboundPost: (no) => http.post<void>(buildPath(E.mInboundPost.path, { no })),
  mInboundVoid: (no) => http.post<void>(buildPath(E.mInboundVoid.path, { no })),

  mOutboundCreate: (req) => http.post<{ no: string }>(E.mOutboundCreate.path, req).then((r) => r.no),
  mOutboundPost: (no) => http.post<void>(buildPath(E.mOutboundPost.path, { no })),
  mOutboundVoid: (no) => http.post<void>(buildPath(E.mOutboundVoid.path, { no })),

  // **裸数组直接当 body 发** —— 后端收的是 `List<Filled>`，包一层 `{lines}` 会解成空列表，
  // 而空列表在盘点里是「一件都没盘」，不报错
  mCountOpen: (itemIds) =>
    http.post<{ no: string }>(E.mCountOpen.path, { itemIds }).then((r) => r.no),
  mCountDetail: (no) => http.get<StockCount>(buildPath(E.mCountDetail.path, { no })),
  mCountFill: (no, lines) => http.put<void>(buildPath(E.mCountFill.path, { no }), lines),
  mCountPost: (no) => http.post<void>(buildPath(E.mCountPost.path, { no })),

  mTransferCreate: (req) =>
    http.post<{ no: string }>(E.mTransferCreate.path, req).then((r) => r.no),
  mTransferDetail: (no) => http.get<StockTransfer>(buildPath(E.mTransferDetail.path, { no })),
  mTransferShip: (no, body) => http.post<void>(buildPath(E.mTransferShip.path, { no }), body),
  mCarriers: () => http.get<Carrier[]>(E.mCarriers.path),
  mTransferReceive: (no) => http.post<void>(buildPath(E.mTransferReceive.path, { no })),
  mCountVoid: (no) => http.post<void>(buildPath(E.mCountVoid.path, { no })),
  mTransferVoid: (no) => http.post<void>(buildPath(E.mTransferVoid.path, { no })),

  mStockDocuments: (q) => http.get<StockDocument[]>(E.mStockDocuments.path, q),
  mStockMonthly: (month) => http.get<StockMonthly>(E.mStockMonthly.path, { month }),
  mStockRanking: (q) => http.get<StockRank[]>(E.mStockRanking.path, q),

  mStockLocations: () => http.get<StockLocation[]>(E.mStockLocations.path),
  mWarehouseCreate: (name) =>
    http.post<{ no: string }>(E.mWarehouseCreate.path, { name }).then((r) => r.no),
  mLocationSetSource: (id, sourceLocationId) =>
    http.put<void>(buildPath(E.mLocationSetSource.path, { id }), { sourceLocationId }),
  mInvCategorySettings: () => http.get<InvCategorySetting[]>(E.mInvCategorySettings.path),
  mInvSetCategory: (categoryNo, body) =>
    http.put<InvModeChange>(buildPath(E.mInvSetCategory.path, { categoryNo }), body),
  // 后端 `@RequestParam List<String>` 认逗号分隔
  mGoodsInvModes: (goodsNos) =>
    http.get<GoodsInvMode[]>(E.mGoodsInvModes.path, { goodsNos: goodsNos.join(",") }),
  mGoodsSetInvMode: (goodsNo, body) =>
    http.put<InvModeChange>(buildPath(E.mGoodsSetInvMode.path, { goodsNo }), body),
  mStockSync: (storeNo) => http.get<StockSyncState>(buildPath(E.mStockSync.path, { storeNo })),
  mStockSyncRecords: (storeNo, q) =>
    http.get<StockSyncOperationRecord[]>(buildPath(E.mStockSyncRecords.path, { storeNo }), q),
  mSetStockSync: (storeNo, enabled) =>
    http.put<StockSyncState>(buildPath(E.mSetStockSync.path, { storeNo }), { enabled }),
  // 门店号走查询串 / 请求体（09-API设计 §0.6）；不传或 "default" = 所选门店（X-Store-No）
  mStorePaySetting: (storeNo) =>
    http.get<StorePaySetting>(E.mStorePaySetting.path, selectedOr(storeNo) satisfies StoreScopeQuery),
  mSaveStorePaySetting: (storeNo, body) =>
    http.put<StorePaySetting>(E.mSaveStorePaySetting.path, { ...selectedOr(storeNo), ...body } satisfies StorePaySettingReq),
  mGoodsPayMode: (goodsNo) => http.get<GoodsPayMode>(buildPath(E.mGoodsPayMode.path, { goodsNo })),
  mSetGoodsPayMode: (goodsNo, payModes: PayMode[]) =>
    http.put<GoodsPayMode>(buildPath(E.mSetGoodsPayMode.path, { goodsNo }), { payModes }),
  mStockAlignment: (storeNo) => http.get<StockAlignRow[]>(buildPath(E.mStockAlignment.path, { storeNo })),
  mConfirmAlignment: (storeNo, mode) =>
    http.post<{ adjusted: number }>(buildPath(E.mConfirmAlignment.path, { storeNo }), { mode }),
  mPreviewStockAlignment: (storeNo, mode) =>
    http.post<StockAlignmentBatch>(buildPath(E.mPreviewStockAlignment.path, { storeNo }), { mode }),
  mConfirmStockAlignmentBatch: (storeNo, batchNo, operationNo, snapshotVersion) =>
    http.post<StockAlignmentBatch>(buildPath(E.mConfirmStockAlignmentBatch.path, { storeNo, batchNo }), { operationNo, snapshotVersion }),
  mStockAlignmentBatch: (storeNo, batchNo) =>
    http.get<StockAlignmentBatch>(buildPath(E.mStockAlignmentBatch.path, { storeNo, batchNo })),
  mSellRules: (storeNo) => http.get<SellRule[]>(buildPath(E.mSellRules.path, { storeNo })),
  mSaveSellRule: (storeNo, rule) => http.put<SellRule>(buildPath(E.mSaveSellRule.path, { storeNo }), rule),
  mOfflineSales: (storeNo, date) =>
    http.get<OfflineSaleRow[]>(buildPath(E.mOfflineSales.path, { storeNo }), date ? { date } : undefined),
  mOfflineSell: (storeNo, lines, remark) =>
    http.post<{ docNo: string }>(buildPath(E.mOfflineSell.path, { storeNo }), { lines, remark }),
  mOfflineSaleRevoke: (storeNo, docNo) =>
    http.post<{ docNo: string }>(buildPath(E.mOfflineSaleRevoke.path, { storeNo, docNo })),
};
