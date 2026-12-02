import {http} from '@shared/net/http-client';
import {buildPath,ENDPOINTS as E} from './endpoints';
import type {ManagementApi} from './management-types';
const headers=(key:string)=>({'Idempotency-Key':key});
export const managementHttpApi:ManagementApi={
 mManagementRecipients:(m,cursor)=>http.get(buildPath(E.mManagementRecipients.path,{m}),{cursor}),
 mManagementContext:()=>http.get(E.mManagementContext.path),
 mCreateManagementSpace:(body,key)=>http.post(E.mCreateManagementSpace.path,body,headers(key)),
 mManagementResources:(m,query)=>http.get(buildPath(E.mManagementResources.path,{m}),query),
 mManagementGrant:(m,body)=>http.post(buildPath(E.mManagementGrant.path,{m}),body),
 mRevokeManagementGrant:(m,g,expectedRevision,reason)=>http.del(buildPath(E.mRevokeManagementGrant.path,{m,g})+'?expectedRevision='+expectedRevision+'&reason='+encodeURIComponent(reason)),
 mManagementEntities:(m,cursor)=>http.get(buildPath(E.mManagementEntities.path,{m}),{cursor}),
 mManagementStores:(m,query)=>http.get(buildPath(E.mManagementStores.path,{m}),query),
 mPaymentMerchantCandidates:(e,managementNo,query)=>http.get(buildPath(E.mPaymentMerchantCandidates.path,{e}),{managementNo,...query}),
 mBrands:(managementNo,query)=>http.get(E.mBrands.path,{managementNo,...query}),
 mCreateBrand:(body,key)=>http.post(E.mCreateBrand.path,body,headers(key)),
 mBrand:brandNo=>http.get(E.mBrand.path,{brandNo}),
 mEditBrand:(brandNo,body,key)=>http.put(E.mEditBrand.path,{brandNo,...body},headers(key)),
 mBrandStatus:(brandNo,body,key)=>http.post(E.mBrandStatus.path,{brandNo,...body},headers(key)),
 mBrandAudit:(brandNo,cursor)=>http.get(E.mBrandAudit.path,{brandNo,cursor}),
 mChains:(managementNo,query)=>http.get(E.mChains.path,{managementNo,...query}),
 mStoreOperatingContext:(s,managementNo)=>http.get(buildPath(E.mStoreOperatingContext.path,{s}),{managementNo}),
 // 作用域编号不进路径：要变更的门店走 X-Store-No，可以不是当前会话选中的门店
 mCheckChainChange:(s,body)=>http.post(E.mCheckChainChange.path,body,{'X-Store-No':s}),
 mSubmitChainChange:(s,body,key)=>http.post(E.mSubmitChainChange.path,body,{...headers(key),'X-Store-No':s}),
};
