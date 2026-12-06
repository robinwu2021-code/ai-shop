package ai.neargo.shop.payclient;

import java.util.Map;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * 台湾 P0 新进件链路里 near-pay 提供、ai-shop 转发给 App 的两组内部接口（契约 K1、K3）：
 * 渠道目录（S6b，评审 R1：nearpay 实现、ai-shop 转发）与门店照片（S7b，评审 R2：照片归门店）。
 * 来源作用域与操作人由 ai-shop 填，App 不能选。
 */
public interface PayStoreOnboardingApi {

  /** K1：只出 ENABLED、市场匹配的渠道，带了 legalForm 时算 applicable / reason；不出费率与凭据。 */
  @GetExchange("/internal/pay/v2/channel-catalog")
  Map<String, Object> channelCatalog(
      @RequestParam("market") String market,
      @RequestParam(value = "legalForm", required = false) String legalForm);

  /** K3 上传：同一 purpose 再传即替换（旧照留档）；near-pay 存 {@code mer_material}（STORE_PHOTO）。 */
  @PostExchange(value = "/internal/pay/v2/store-photos", contentType = "multipart/form-data")
  Map<String, Object> uploadStorePhoto(
      @RequestParam("sourceScope") String scope,
      @RequestParam("actorRef") String actor,
      @RequestParam("storeNo") String store,
      @RequestParam("requestNo") String request,
      @RequestParam("purpose") String purpose,
      @RequestPart("file") Resource file);

  /** K3 列表：每个 purpose 的当前照片。 */
  @GetExchange("/internal/pay/v2/store-photos")
  Map<String, Object> storePhotos(
      @RequestParam("sourceScope") String scope, @RequestParam("storeNo") String store);

  /** K3 预览：照片字节；属主由 ai-shop 先校验门店、near-pay 再按门店核对照片号。 */
  @GetExchange("/internal/pay/v2/store-photos/content")
  ResponseEntity<byte[]> storePhoto(
      @RequestParam("sourceScope") String scope,
      @RequestParam("storeNo") String store,
      @RequestParam("photoNo") String photo);

  /**
   * K4（S4c，接口清单 §6.1）：{@code Status{entityNo, storeNo, merchantNo, storeStatus, channels[{code, state, appState,
   * onboardingNo, accountNoMasked, accountState, bound, canReceiveMoney, blockedBy, reasonText, lastError, retryAfter,
   * apiOnboarding}], storeCanReceiveMoney}}。
   */
  @GetExchange("/internal/pay/v2/store-channel-status")
  Map<String, Object> storeChannelStatus(
      @RequestParam("sourceScope") String scope,
      @RequestParam("entityNo") String entity,
      @RequestParam("storeNo") String store);

  /**
   * K4 主动回查（§6.2）：体 {@code sourceScope, entityNo, storeNo, actorRef, requestNo}（requestNo ≤48），
   * 回 {@code {status: Status, refresh:[{channel, result(REFRESHED|THROTTLED|SKIPPED|FAILED), retryAfterSeconds}]}}。
   */
  @PostExchange("/internal/pay/v2/store-channel-status/refresh")
  Map<String, Object> refreshStoreChannelStatus(@RequestBody Map<String, Object> body);
}
