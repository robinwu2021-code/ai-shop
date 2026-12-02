<script setup lang="ts">
import {ref,watch} from 'vue';
import {useI18n} from 'vue-i18n';
import {api} from '@/api';
import {definiteGovernanceRejection} from '@/shared/stored-value-governance-errors';
import {idempotencyKey} from '@shared/net/http-client';
import {managementGo} from '@/shared/management';
import type {Chain,BrandImpact,ChainChangeAction} from '@/api/management-types';
const props=defineProps<{visible:boolean;managementNo:string;storeNo:string;currentBrandNo?:string;currentFinancial?:boolean}>();
const emit=defineEmits<{close:[];changed:[];pending:[changeNo:string]}>();
const {t}=useI18n();const financial=ref(false),storeRevision=ref(0);const financialPending=ref<{body:{managementNo:string;toBrandNo:string|null;expectedStoreRevision:number;reason:string};key:string}|null>(null);const brands=ref<Chain[]>([]);const next=ref<string|null>(null);const selected=ref<string|null|undefined>();const impact=ref<BrandImpact|null>(null);const busy=ref(false);const loading=ref(false);const failed=ref(false);let actor='';let financialStorage='';let generation=0;let key='';
watch(()=>[props.visible,props.storeNo,props.managementNo],async()=>{const run=++generation;selected.value=undefined;impact.value=null;financial.value=false;financialPending.value=null;brands.value=[];next.value=null;busy.value=false;failed.value=false;key='';if(!props.visible)return;loading.value=true;try{const identity=await api.mManagementContext();if(run!==generation)return;actor=identity.actorKey;financialStorage=['sv-brand-financial',actor,props.managementNo,props.storeNo].map(encodeURIComponent).join(':');const saved=uni.getStorageSync(financialStorage);if(saved){financialPending.value=JSON.parse(String(saved));financial.value=true;selected.value=financialPending.value!.body.toBrandNo;key=financialPending.value!.key;impact.value={allowed:true,blockers:[],checkToken:'',storeVersion:financialPending.value!.body.expectedStoreRevision,bindingRevision:0,fromRevision:null,toRevision:null};}const page=await api.mChains(props.managementNo,{status:'ACTIVE'});if(run===generation){brands.value=page.items;next.value=page.nextCursor}}catch{if(run===generation)failed.value=true}finally{if(run===generation)loading.value=false}},{immediate:true});
async function more(){if(!next.value||loading.value)return;const run=generation;loading.value=true;try{const page=await api.mChains(props.managementNo,{status:'ACTIVE',cursor:next.value});if(run===generation){brands.value.push(...page.items);next.value=page.nextCursor}}catch{if(run===generation)failed.value=true}finally{if(run===generation)loading.value=false}}
// 门店入 / 换 / 退连锁：当前没有连锁是 JOIN，有就是 SWITCH，选「退出」是 LEAVE
function action(chainNo:string|null):ChainChangeAction{return chainNo===null?'LEAVE':props.currentBrandNo?'SWITCH':'JOIN'}
async function choose(brandNo:string|null){if(busy.value||financialPending.value)return;const run=++generation;selected.value=brandNo;impact.value=null;key=idempotencyKey();loading.value=true;failed.value=false;try{financial.value=!!props.currentFinancial||!!brands.value.find(b=>b.chainNo===brandNo&&b.storedValueStatus&&b.storedValueStatus!=='NONE');if(financial.value){const [context,capability]=await Promise.all([api.mStoreOperatingContext(props.storeNo,props.managementNo),api.mSvFinanceCapability()]);if(run!==generation)return;storeRevision.value=context.revision;impact.value={allowed:capability.crossEntityReady,blockers:capability.crossEntityReady?[]:['DEPENDENCY_NOT_READY'],checkToken:'',storeVersion:context.revision,bindingRevision:0,fromRevision:null,toRevision:null};}else{const check=await api.mCheckChainChange(props.storeNo,{action:action(brandNo),chainNo:brandNo});if(run===generation)impact.value=check}}catch{if(run===generation)failed.value=true}finally{if(run===generation)loading.value=false}}
async function confirm(){if(busy.value||!impact.value?.allowed||selected.value===undefined)return;const run=generation;busy.value=true;failed.value=false;try{
 if(financial.value){if(!financialPending.value)financialPending.value={body:{managementNo:props.managementNo,toBrandNo:selected.value,expectedStoreRevision:storeRevision.value,reason:t('management.configureBrand')},key};const p=financialPending.value;uni.setStorageSync(financialStorage,JSON.stringify(p));const result=await api.mSvFinancialBrandStart(props.storeNo,p.body,p.key);if(run!==generation)return;if(result.state==='COMPLETED'){financialPending.value=null;uni.removeStorageSync(financialStorage);emit('changed');emit('close')}else emit('pending',result.changeNo);return;}
 // 入退连锁校验通过当场生效，不走审批；没过就是返回阻断项（如缺连锁权益）
 const change=await api.mSubmitChainChange(props.storeNo,{action:action(selected.value),chainNo:selected.value,checkToken:impact.value.checkToken,expectedStoreRevision:impact.value.storeVersion,expectedScopeRevision:impact.value.bindingRevision,expectedFromChainRevision:impact.value.fromRevision,expectedToChainRevision:impact.value.toRevision,reason:t('management.configureBrand')},key);
 if(run!==generation)return;
 if(change.applied){emit('changed');emit('close')}else{impact.value={...impact.value,allowed:false,blockers:change.blockers,nextAction:change.blockers.includes('CHAIN_ENTITLEMENT_REQUIRED')?'BUY':null};key=idempotencyKey();}
 }catch(error){if(run===generation){failed.value=true;if(financialPending.value&&definiteGovernanceRejection(error)){try{const original=await api.mSvFinancialBrandOriginal(props.storeNo,props.managementNo,financialPending.value.key);if(run!==generation)return;if(original.original)emit('pending',original.original.changeNo);else{uni.removeStorageSync(financialStorage);financialPending.value=null;impact.value=null;selected.value=undefined;key='';}}catch{/* A failed lookup is uncertain; retain the original identity. */}}}}finally{if(run===generation)busy.value=false}}
</script>
<template><sh-sheet :visible="visible" :title="t('management.configureBrand')" @close="!busy&&emit('close')">
 <view v-if="loading" class="txt-sub sh-muted">{{t('management.loading')}}</view>
 <view v-for="brand in brands" :key="brand.chainNo" class="sh-cell sh-row sh-row--between" data-testid="brand-option" @tap="choose(brand.chainNo)"><text>{{brand.name}}</text><sh-check :model-value="selected===brand.chainNo" round/></view>
 <view v-if="currentBrandNo" class="sh-cell" @tap="choose(null)">{{t('management.leaveBrand')}}</view>
 <view v-if="next" class="sh-btn sh-btn--soft" @tap="more">{{t('management.more')}}</view>
 <sh-empty v-if="!loading&&!brands.length" bare :text="t('management.empty')"/>
 <view v-if="impact&&!impact.allowed" class="txt-sub sh-muted">{{t('management.blocked')}}<text v-for="reason in impact.blockers" :key="reason"> · {{t('management.blocker.'+reason)}}</text></view>
 <view v-if="failed" class="txt-sub sh-muted">{{t('management.retry')}}</view>
 <view v-if="impact?.nextAction==='BUY'" class="sh-btn sh-btn--soft brand-buy-chain" data-testid="brand-buy-chain" @tap="managementGo('bizMall',{s:storeNo})">{{t('management.buyChain')}}</view>
 <template #foot><view class="sh-btn" :class="{'sh-btn--muted':busy||!impact?.allowed}" data-testid="brand-confirm" @tap="confirm">{{t(busy?'management.loading':'management.confirm')}}</view></template>
</sh-sheet></template>

<style scoped>
.brand-buy-chain {
  margin-top: var(--sh-gap-block, 20rpx);
}
</style>
