<template>
  <sh-scaffold title-key="bizMall.order.title" :denied="!merchant.can('biz:store:admin')">
    <biz-store-tag readonly></biz-store-tag>
    <sh-empty v-if="!detail" :pending="!loaded" :failed="failed" @retry="load"></sh-empty>

    <template v-else>
      <view class="sh-card">
        <view class="sh-row sh-row--between">
          <text class="txt-caption sh-num">{{ orderNo }}</text>
          <text class="sh-chip" :class="paid ? 'sh-chip--primary' : 'sh-chip--warning'">{{ t(`bizMall.payment.${payment}`) }}</text>
        </view>
        <view v-for="line in detail.lines" :key="line.skuVersionNo" class="sh-mt-xs">
          <text class="txt-strong">{{ line.title }} × {{ line.quantity }}</text>
        </view>
        <view v-for="(c, i) in detail.quote?.components ?? detail.summary?.order?.components ?? []" :key="c.componentNo ?? i" class="sh-mt-xs">
          <text class="txt-sub">
            {{ t(`bizMall.kind.${c.kind}`) }}<text v-if="c.cycleDays"> · {{ t("bizMall.checkout.days", { n: c.cycleDays }) }}</text>
            <text v-if="c.quantity && c.quantity > 1"> × {{ c.quantity }}</text>
          </text>
        </view>
        <view class="sh-mt-md">
          <sh-kv between :label="String(t('bizMall.checkout.payable'))"><text class="txt-strong sh-num">{{ mallMoney(detail.summary?.order?.payable) }}</text></sh-kv>
          <sh-kv between :label="String(t('bizMall.order.fulfillment'))"><text class="txt-sub">{{ t(awaitingShipment ? "bizMall.order.awaitingShipment" : `bizMall.fulfillment.${detail.summary?.fulfillmentStatus ?? "PENDING"}`) }}</text></sh-kv>
          <sh-kv between :label="String(t('bizMall.order.createdAt'))"><text class="txt-sub sh-num">{{ mallTime(detail.summary?.order?.createdAt) }}</text></sh-kv>
        </view>
        <view v-if="detail.shippingAddress" class="sh-mt-md">
          <text class="txt-caption txt-quiet">{{ t("bizMall.address.title") }}</text>
          <text class="txt-sub">{{ detail.shippingAddress.recipient }} · {{ detail.shippingAddress.phone }}</text>
          <text class="txt-sub">{{ [detail.shippingAddress.city, detail.shippingAddress.addressLine].filter(Boolean).join(" ") }}</text>
        </view>
        <view v-for="s in confirmedShipments" :key="s.operationNo" class="sh-mt-xs">
          <text class="txt-caption">{{ t("bizMall.order.shipped", { carrier: s.carrierCode, no: s.trackingNo }) }} × {{ s.quantity }}</text>
        </view>
      </view>

      <view v-if="paid && hasDigital">
        <MallOrderRights :store-no="merchant.storeNo" :sources="detail.deliveredSources ?? []" />
      </view>
      <MallAfterSale v-if="paid" :key="merchant.storeNo + orderNo" :store-no="merchant.storeNo" :order-no="orderNo" :detail="detail" @updated="load" />

      <!-- 付款：只在资金维度还没结清时出现。申报≠到账，运营核到款后这一块整块消失 -->
      <view v-if="awaitingTransfer" class="sh-card">
        <text class="txt-strong">{{ t(instructions?.collectionMethod === "SALES_COLLECTION" ? "bizMall.collection.SALES_COLLECTION" : "bizMall.pay.title") }}</text>
        <sh-empty v-if="!instructions" bare :pending="instructionsPending" :failed="!!instructionsError" @retry="loadInstructions"
          :text="instructionsError"></sh-empty>
        <view v-else class="sh-mt-xs">
          <template v-if="instructions.collectionMethod === 'SALES_COLLECTION'">
            <text class="txt-sub">{{ instructions.instructions.contactInstructions || t("bizMall.collection.salesHint") }}</text>
          </template>
          <template v-else>
            <sh-kv between :label="String(t('bizMall.pay.bankCode'))"><text class="sh-num">{{ instructions.instructions.bankCode }}</text></sh-kv>
            <sh-kv between :label="String(t('bizMall.pay.bankAccount'))">
              <text class="sh-num sh-link" @tap="copy(instructions.instructions.bankAccount)">{{ instructions.instructions.bankAccount }}</text>
            </sh-kv>
            <sh-kv between :label="String(t('bizMall.pay.accountName'))"><text>{{ instructions.instructions.accountName }}</text></sh-kv>
            <sh-kv v-if="instructions.instructions.transferRemark" between :label="String(t('bizMall.pay.transferRemark'))"><text class="sh-num sh-link" @tap="copy(instructions.instructions.transferRemark)">{{ instructions.instructions.transferRemark }}</text></sh-kv>
          </template>
          <sh-kv between :label="String(t('bizMall.pay.amount'))"><text class="txt-strong sh-num">{{ mallMoney(instructions.payable) }}</text></sh-kv>
          <sh-kv between :label="String(t('bizMall.pay.dueAt'))"><text class="sh-num">{{ mallTime(instructions.paymentDueAt) }}</text></sh-kv>
          <text class="sh-hint txt-quiet">{{ t(instructions.collectionMethod === "SALES_COLLECTION" ? "bizMall.collection.wait" : "bizMall.pay.hint") }}</text>
        </view>
      </view>

      <view v-if="claims.length" class="sh-card">
        <text class="txt-strong">{{ t("bizMall.claim.history") }}</text>
        <view v-for="c in claims" :key="c.claimNo" class="sh-row--divided">
          <view class="sh-row sh-row--between">
            <text class="txt-sub sh-num">{{ mallMoney(c.declaredAmount) }} · {{ mallTime(c.declaredPaidAt) }}</text>
            <text class="txt-sub" :class="c.status === 'DECLINED' || c.status === 'MISMATCHED' ? 'is-danger' : 'txt-quiet'">
              {{ t(`bizMall.claim.status.${c.status}`) }}
            </text>
          </view>
          <text v-if="c.reviewNote" class="txt-caption">{{ c.reviewNote }}</text>
        </view>
      </view>

      <!-- 申报：没有在审的申报时才能报。被拒（DECLINED）后用新的申报号重报 -->
      <!-- 上次申报没收到结果：只能原样再交同一份，不能另填一份 -->
      <view v-if="awaitingTransfer && unsent && !submitting && !pendingClaim" class="sh-card">
        <text class="txt-strong">{{ t("bizMall.claim.title") }}</text>
        <text class="sh-hint">{{ t("bizMall.claim.unknown") }}</text>
        <text class="txt-sub sh-num">{{ mallMoney(unsent.declaredAmount) }} · {{ mallTime(unsent.declaredPaidAt) }} · {{ unsent.bankReference }}</text>
        <view class="sh-btn sh-mt-md" @tap="submit">{{ t("bizMall.claim.resend") }}</view>
        <text v-if="submitError" class="sh-hint is-danger">{{ submitError }}</text>
      </view>
      <view v-else-if="awaitingTransfer && instructions && instructions.collectionMethod !== 'SALES_COLLECTION' && !pendingClaim" class="sh-card">
        <text class="txt-strong">{{ t("bizMall.claim.title") }}</text>
        <text class="sh-hint txt-quiet">{{ t("bizMall.claim.hint") }}</text>
        <sh-section :title="String(t('bizMall.claim.receipts'))">
          <sh-uploader :list="receipts" :max="3" :uploading="submitting" removable @add="pickReceipt"
            @remove="(i: number) => receipts.splice(i, 1)"></sh-uploader>
        </sh-section>
        <sh-section :title="String(t('bizMall.claim.bankReference'))">
          <sh-go :text="bankReference || String(t('bizMall.claim.bankReferenceHint'))" @tap="askReference"></sh-go>
        </sh-section>
        <sh-section :title="String(t('bizMall.claim.paidAt'))">
          <view class="sh-row paid-at">
            <picker mode="date" :value="paidDate" :end="today" @change="(e: any) => (paidDate = e.detail.value)">
              <text class="sh-link sh-num">{{ paidDate }}</text>
            </picker>
            <picker mode="time" :value="paidClock" @change="(e: any) => (paidClock = e.detail.value)">
              <text class="sh-link sh-num">{{ paidClock }}</text>
            </picker>
          </view>
        </sh-section>
        <view class="sh-btn sh-mt-md" :class="{ 'is-disabled': !canSubmit || submitting }" @tap="submit">
          {{ t("bizMall.claim.submit") }}
        </view>
        <text v-if="submitError" class="sh-hint is-danger">{{ submitError }}</text>
      </view>

      <view v-if="pendingClaim && awaitingTransfer" class="sh-card">
        <text class="sh-hint">{{ t("bizMall.claim.waiting") }}</text>
      </view>
    </template>
  </sh-scaffold>
</template>

<script setup lang="ts">
// 商城订单详情 + 线下转账付款。
//
// 流程：看收款账户 → 去银行转账 → 回来上传转账凭证、填转账备注与时间 → 申报。
// **申报不是到账**：申报后订单仍是「待付款」，运营在运营端核到款（录入实际到账）才变「已付款」，
// 权益与发货才开始；运营拒了这份申报，商家看到「未通过」后可重报。
// 凭证按后端要求逐张「预留 → 传原始字节」，全部传完才申报；中途失败整份不报，免得报出没有凭证的申报。
// 传完凭证、申报之前，先把申报号和整份内容存进手机：换号重报会多出一份申报。
import MallOrderRights from "./MallOrderRights.vue";
import MallAfterSale from "./MallAfterSale.vue";
import { computed, ref, shallowRef, type Ref } from "vue";
import { onLoad } from "@dcloudio/uni-app";
import { useI18n } from "vue-i18n";
import { api } from "@/api";
import { useMallOrderStore } from "@/shared/use-mall-order-store";
import { useMerchantStore } from "@/stores/merchant";
import { prompt } from "@ai-shop/ui/prompt";
import { uniPendingCommand } from "@shared/ports/pending-command";
import {
  EVIDENCE_MAX_BYTES, mallErrorText, mallMoney, mallRefused, mallTime, readImageBytes, sniffImageType,
} from "@/shared/mall";
import type { MallOfflineClaim, MallOfflineClaimRequest, MallOfflineInstructions, MallOrderDetail } from "@/api/mall";
import { hourMinute, isoDate, localTimestamp } from "@shared/utils/datetime";

const { t, te } = useI18n();
const merchant = useMerchantStore();
const err = (e: unknown) => mallErrorText(e, (k, v) => String(v ? t(k, v) : t(k)), te);

const orderNo = ref("");
const detail = ref<MallOrderDetail | null>(null);
const loaded = ref(false);
const failed = ref(false);
const instructions = ref<MallOfflineInstructions | null>(null);
const instructionsPending = ref(false);
const instructionsError = ref("");
const claims = ref<MallOfflineClaim[]>([]);

const receipts = ref<string[]>([]);
const bankReference = ref("");
const today = ref(isoDate(Date.now()));
const paidDate = ref(today.value);
const paidClock = ref(hourMinute(Date.now()));
const submitting = ref(false);
const submitError = ref("");
/** 这位操作员对这一单、还没弄清结果的那份申报。换店就换一份 */
const box = shallowRef<ReturnType<typeof openBox> | null>(null);
const unsent = computed(() => box.value?.cell.value ?? null);
function openBox(store: string, actor: string) {
  const cell: Ref<MallOfflineClaimRequest | null> = ref(null);
  const key = ["mall-claim", merchant.profile?.merchantNo ?? "", store, actor, orderNo.value].map(encodeURIComponent).join(":");
  return { cell, command: uniPendingCommand(cell, () => key) };
}

const payment = computed(() => detail.value?.summary?.paymentStatus ?? "UNPAID");
const awaitingTransfer = computed(() => payment.value === "UNPAID" || payment.value === "PAYING");
const paid = computed(() => payment.value === "PAID");
const hasDigital = computed(() => !!detail.value?.deliveredSources?.length
  || (detail.value?.quote?.components ?? detail.value?.summary?.order?.components)?.some(c => c.kind === "PLAN" || c.kind === "END_PACKAGE"));
const confirmedShipments = computed(() => detail.value?.shipments?.filter(s => s.status === "SUCCEEDED") ?? []);
const awaitingShipment = computed(() => paid.value && detail.value?.summary?.fulfillmentStatus === "PARTIAL"
  && detail.value.summary.refundStatus === "NONE" && !confirmedShipments.value.length
  && detail.value.quote?.components?.some(c => c.kind === "HARDWARE"));
const pendingClaim = computed(() => claims.value.some((c) => c.status === "SUBMITTED" || c.status === "REVIEWING"));
const canSubmit = computed(() => receipts.value.length > 0 && bankReference.value.length > 0);

let loadRevision = 0;
async function load() {
  const request = ++loadRevision;
  failed.value = false;
  const store = merchant.storeNo;
  loaded.value = false;
  detail.value = null;
  instructions.value = null;
  claims.value = [];
  box.value = null;
  try {
    const [d, { actorKey }] = await Promise.all([
      api.mMallOrder(store, orderNo.value), api.mManagementContext(), merchant.ensureProfile(),
    ]);
    if (request !== loadRevision || store !== merchant.storeNo) return;
    const history = await api.mMallClaims(store, orderNo.value).catch((e: unknown) => {
      if (e instanceof Error && e.message === "OFFLINE_INTENT_REQUIRED") return [];
      throw e;
    });
    if (request !== loadRevision || store !== merchant.storeNo) return;
    claims.value = history;
    const mine = openBox(store, actorKey);
    const saved = mine.command.restore();
    if (saved && history.some((c) => c.claimNo === saved.claimNo)) mine.command.clear();
    box.value = mine;
    detail.value = d;
    if (awaitingTransfer.value) await loadInstructions();
  } catch {
    if (request === loadRevision && store === merchant.storeNo) failed.value = true;
  } finally {
    if (request === loadRevision && store === merchant.storeNo) loaded.value = true;
  }
}

/** 读指引；还没发出（下单后发指引那一步失败过）就当场发一次 —— 发指引是幂等的 */
async function loadInstructions() {
  instructionsPending.value = true;
  instructionsError.value = "";
  const store = merchant.storeNo;
  try {
    const issued = await api.mMallInstructions(store, orderNo.value).catch((e: unknown) => {
      if (e instanceof Error && e.message === "OFFLINE_INSTRUCTIONS_NOT_ISSUED") {
        return api.mMallIssueInstructions(store, orderNo.value);
      }
      throw e;
    });
    if (store === merchant.storeNo) instructions.value = issued;
  } catch (e) {
    if (store === merchant.storeNo) instructionsError.value = err(e);
  } finally {
    if (store === merchant.storeNo) instructionsPending.value = false;
  }
}

function copy(text?: string) {
  if (text) uni.setClipboardData({ data: text });
}

function pickReceipt() {
  uni.chooseImage({
    count: 3 - receipts.value.length,
    sizeType: ["compressed"],
    success: (res) => {
      const paths = Array.isArray(res.tempFilePaths) ? res.tempFilePaths : [res.tempFilePaths];
      receipts.value = [...receipts.value, ...paths].slice(0, 3);
    },
  });
}

async function askReference() {
  const v = await prompt({ title: String(t("bizMall.claim.bankReference")), value: bankReference.value, maxlength: 64 });
  if (v != null) bankReference.value = v.trim();
}

/** 逐张传凭证，拼出要申报的那一份。只在内存里，存下之前什么都没报 */
async function buildClaim(store: string, order: string): Promise<MallOfflineClaimRequest> {
  const paths = [...receipts.value];
  const claim = {
    declaredAmount: instructions.value!.payable,
    declaredPaidAt: new Date(localTimestamp(paidDate.value, paidClock.value)).toISOString(),
    bankReference: bankReference.value,
  };
  const evidenceKeys: string[] = [];
  for (const path of paths) {
    const bytes = await readImageBytes(path);
    const type = sniffImageType(bytes);
    if (!type) throw new Error("EVIDENCE_NOT_IMAGE");
    if (bytes.byteLength > EVIDENCE_MAX_BYTES) throw new Error("EVIDENCE_TOO_LARGE");
    const ticket = await api.mMallReserveEvidence(store, order);
    await api.mMallUploadEvidence(store, order, ticket.assetKey, bytes, type);
    evidenceKeys.push(ticket.assetKey);
  }
  return { claimNo: `CL${Date.now()}${Math.random().toString(36).slice(2, 6).toUpperCase()}`, ...claim, evidenceKeys };
}

async function submit() {
  const mine = box.value;
  if (submitting.value || !mine) return;
  const shown = unsent.value;
  if (!shown && (!canSubmit.value || !instructions.value)) return;
  const store = merchant.storeNo;
  const order = orderNo.value;
  if (detail.value?.summary?.order?.store?.storeNo !== store || (!shown && instructions.value?.orderNo !== order)) return;
  submitting.value = true;
  submitError.value = "";
  // 换了店或重新载入过：只收自己那份的尾，不碰眼前的页面
  const moved = () => box.value !== mine;
  try {
    let sent = mine.command.restore();
    // 另一个页面已经报过一份：先让人看到那一份，不接着报眼前这份
    if (sent && sent.claimNo !== shown?.claimNo) return;
    const resent = !!sent;
    if (!sent) {
      const built = await buildClaim(store, order);
      if (moved()) return;
      try {
        sent = mine.command.begin(() => built);
      } catch {
        submitError.value = String(t("bizMall.claim.notSaved"));
        return;
      }
      if (sent.claimNo !== built.claimNo) return;
    }
    try {
      await api.mMallSubmitClaim(store, order, sent);
    } catch (e) {
      if (!mallRefused(e, te)) {
        if (!moved()) submitError.value = String(t("bizMall.claim.unknown"));
        return;
      }
      // 重发被拒说明不了上一次：读得到申报列表才能下结论
      const history = resent ? await api.mMallClaims(store, order).catch(() => null) : [];
      if (!history) {
        if (!moved()) submitError.value = String(t("bizMall.claim.unknown"));
        return;
      }
      mine.command.clear();
      if (moved()) return;
      if (resent) claims.value = history;
      submitError.value = err(e);
      return;
    }
    mine.command.clear();
    if (moved()) return;
    receipts.value = [];
    bankReference.value = "";
    uni.showToast({ title: String(t("bizMall.claim.submitted")), icon: "none" });
    await load();
  } catch (e) {
    if (!moved()) submitError.value = err(e);
  } finally {
    submitting.value = false;
  }
}

onLoad(async (q) => {
  orderNo.value = decodeURIComponent(String(q?.orderNo ?? ""));
  const [day, clock] = [paidDate.value, paidClock.value];
  await merchant.ensureStoreTimeZone().catch(() => null);
  today.value = isoDate(Date.now());
  if (paidDate.value === day && paidClock.value === clock) {
    paidDate.value = today.value;
    paidClock.value = hourMinute(Date.now());
  }
});
useMallOrderStore(() => merchant.storeNo, load);
</script>

<style scoped>
.paid-at {
  gap: 32rpx;
}
</style>
