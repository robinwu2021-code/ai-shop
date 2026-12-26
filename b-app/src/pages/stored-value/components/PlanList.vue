<script setup lang="ts">
import { computed,ref,watch,onMounted } from 'vue';
import { useI18n } from 'vue-i18n';
import { api } from '@/api';
import { useMerchantStore } from '@/stores/merchant';
import { useCursorPager } from '@ai-shop/ui/pager';
import { money } from '@shared/utils/money';
import { datetime } from '@shared/utils/datetime';
const props=defineProps<{governance?:boolean}>();
const {t}=useI18n();const merchant=useMerchantStore();const status=ref('');
const {rows:records,hasMore,loading,failed,moreFailed,error:cause,clear:invalidate,reset,more}=useCursorPager(c=>api.mSvPlans({storeNo:merchant.storeNo,status:status.value||undefined,cursor:c}),{scope:()=>merchant.storeNo});
const error=computed(()=>failed.value?(cause.value as Error).message:'');
async function load(){if(merchant.storeNo)await reset();}
watch(()=>merchant.storeNo,()=>{invalidate();void load();});
const statuses=computed(()=>[{key:'',label:t('storedValue.allPlans')},{key:'ACTIVE',label:t('storedValue.active')},{key:'INACTIVE',label:t('storedValue.inactive')}]);
function select(event:{detail:{value:string|number}}){status.value=statuses.value[Number(event.detail.value)]!.key;void load();}
function go(no:string){navigate(`/pages/stored-value-plan-detail/index?planNo=${encodeURIComponent(no)}`);}
onMounted(()=>void load());defineExpose({refresh:()=>load()});
function navigate(url:string){uni.navigateTo({url});}
</script>
<template>
 <view class="sv-list">
  <picker v-if="merchant.can('pay:sv:plan:read')||merchant.can('pay:sv:plan:manage')" :range="statuses" range-key="label" @change="select"><view class="sh-card sh-row sh-row--between"><text class="txt-body">{{statuses.find(x=>x.key===status)?.label}}</text><sh-icon name="chevronDown" :size="24"/></view></picker>
  <text v-if="error" class="sh-hint">{{error}}</text><button v-if="error" class="sh-btn sh-btn--soft" @tap="load()">{{t('storedValue.retry')}}</button>
  <view v-for="p in records" :key="p.planNo" class="sh-card sv-card" @tap="go(p.planNo)">
   <view class="sh-row sh-row--between"><text class="txt-strong">{{p.name}}</text><text class="sh-chip" :class="p.status==='ACTIVE'?'sh-chip--success':''">{{t(p.status==='ACTIVE'?'storedValue.active':'storedValue.inactive')}}</text></view>
   <sh-kv :label="t('storedValue.total')" between><text class="txt-price sh-num">{{money(p.totalAmountMinor,p.currency)}}</text></sh-kv>
   <text class="sh-muted">{{t('storedValue.paid')}} {{money(p.paidAmountMinor,p.currency)}} · {{t('storedValue.bonus')}} {{money(p.bonusAmountMinor,p.currency)}}</text>
   <sh-kv :label="t('storedValue.createdAt')" between><text class="sh-muted sh-num">{{datetime(Date.parse(p.createdAt))}}</text></sh-kv>
   <sh-kv :label="t('storedValue.updatedAt')" between><text class="sh-muted sh-num">{{p.updatedAt?datetime(Date.parse(p.updatedAt)):'—'}}</text></sh-kv>
  </view>
  <sh-empty v-if="!loading&&!error&&!records.length" :text="t('storedValue.empty')"/>
  <text v-if="loading&&!records.length" class="sh-muted">{{t('storedValue.loading')}}</text><sh-more :has-more="hasMore" :loading="loading" :failed="moreFailed" @more="more"/>
  <sh-actionbar v-if="!props.governance&&merchant.can('pay:sv:plan:manage')"><button class="sh-btn" @tap="navigate('/pages/stored-value-plan-edit/index')">{{t('storedValue.newPlan')}}</button></sh-actionbar>
 </view>
</template>
<style scoped>.sv-list{display:flex;flex-direction:column;gap:var(--sh-gap-block)}</style>
