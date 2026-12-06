package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.paysync.StoreSnapshotReader;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.merchant.service.MerchantEntityService;
import ai.neargo.shop.payclient.EntityProfileRemoteCalls;
import ai.neargo.shop.payclient.OnboardingStatusAssembler;
import ai.neargo.shop.payclient.PayEntityProfileApi;
import ai.neargo.shop.payclient.PayStoreOnboardingApi;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * App 进件状态（台湾 P0 S4a，契约 K4）：Y05 进度页与 Y02「進件進度」读这一份，不再自己拼草稿与渠道两个接口。
 *
 * <p>主体须是我能进的（同主体草稿读），门店须就是所选门店（{@code X-Store-No}）且属该主体 —— 「本店可收款」按店算。
 * 主动回查由 near-pay 按商户 + 渠道 1 次/分钟限流；可查渠道全被限时给 {@code TOO_MANY_REQUESTS} 带
 * {@code reason=REFRESH_THROTTLED}、最小的 {@code retryAfterSeconds}。
 */
@Profile("api")
@RestController
@Validated
@ConditionalOnProperty(name = "shop.pay.entity-profiles.enabled", havingValue = "true")
@PreAuthorize("@perm.merchantAccount()")
public class BizOnboardingStatusController {
  static final String NO = "[A-Za-z0-9_-]{1,64}";
  /** near-pay 渠道行没给秒数时按限流窗口给。 */
  static final int DEFAULT_RETRY_AFTER_SECONDS = 60;

  private final MerchantEntityService entities;
  private final StoreSnapshotReader stores;
  private final PayEntityProfileApi profiles;
  private final PayStoreOnboardingApi pay;
  private final StoreSyncProperties properties;

  public BizOnboardingStatusController(
      MerchantEntityService entities,
      StoreSnapshotReader stores,
      PayEntityProfileApi profiles,
      PayStoreOnboardingApi pay,
      StoreSyncProperties properties) {
    this.entities = entities;
    this.stores = stores;
    this.profiles = profiles;
    this.pay = pay;
    this.properties = properties;
  }

  public record Refresh(
      @NotBlank @Pattern(regexp = NO) String entityNo,
      @NotBlank @Pattern(regexp = NO) String storeNo,
      // near-pay 按渠道拼 <requestNo>-<渠道> 作回查幂等号，限 1..48
      @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,48}") String requestNo) {}

  @GetMapping("/biz/entity/onboarding-status")
  public Map<String, Object> status(
      @RequestParam @NotBlank @Pattern(regexp = NO) String entityNo,
      @RequestParam @NotBlank @Pattern(regexp = NO) String storeNo) {
    boolean active = storeActive(entityNo, storeNo);
    var channels =
        EntityProfileRemoteCalls.call(
            () -> pay.storeChannelStatus(properties.sourceScope(), entityNo, storeNo));
    return assemble(entityNo, storeNo, channels, active);
  }

  /** 契约 K4 / Pocket 用 {@code …/refresh}；v5 修订写的是不带后缀的 POST，两个都收。 */
  @PostMapping({"/biz/entity/onboarding-status/refresh", "/biz/entity/onboarding-status"})
  public Map<String, Object> refresh(@RequestBody @Valid Refresh req) {
    boolean active = storeActive(req.entityNo(), req.storeNo());
    var body = new LinkedHashMap<String, Object>();
    body.put("sourceScope", properties.sourceScope());
    body.put("actorRef", BizAuthController.personalUser().userNo());
    body.put("entityNo", req.entityNo());
    body.put("storeNo", req.storeNo());
    body.put("requestNo", req.requestNo());
    var result = EntityProfileRemoteCalls.call(() -> pay.refreshStoreChannelStatus(body));
    Integer wait = allThrottled(result == null ? null : result.get("refresh"));
    if (wait != null) throw throttled(wait);
    Map<?, ?> status = result != null && result.get("status") instanceof Map<?, ?> m ? m : null;
    return assemble(req.entityNo(), req.storeNo(), status, active);
  }

  /**
   * near-pay 限流不报错，按渠道回 {@code THROTTLED}+{@code retryAfterSeconds}（接口清单 §6.2）。可查的渠道
   * （{@code SKIPPED} 之外）全被限流才算这次回查被限，回最小等待秒数；否则 null。
   */
  static Integer allThrottled(Object refresh) {
    if (!(refresh instanceof List<?> rows)) return null;
    Integer min = null;
    boolean any = false;
    for (Object row : rows) {
      if (!(row instanceof Map<?, ?> r) || "SKIPPED".equals(r.get("result"))) continue;
      any = true;
      if (!"THROTTLED".equals(r.get("result"))) return null;
      int sec = r.get("retryAfterSeconds") instanceof Number n ? n.intValue() : DEFAULT_RETRY_AFTER_SECONDS;
      min = min == null ? sec : Math.min(min, sec);
    }
    return any ? min : null;
  }

  private Map<String, Object> assemble(
      String entity, String store, Map<?, ?> channels, boolean active) {
    var draft =
        EntityProfileRemoteCalls.call(() -> profiles.read(entity, properties.sourceScope()));
    return OnboardingStatusAssembler.assemble(entity, store, draft, channels, active);
  }

  /** 主体须我能进；门店须是所选门店且属该主体。回门店是否 ACTIVE。 */
  private boolean storeActive(String entity, String store) {
    entities.detail(BizAuthController.personalUser().userNo(), entity);
    if (!store.equals(BizContext.requireStoreNo())) throw BizException.of(ErrorCode.FORBIDDEN);
    var snapshot =
        stores
            .read(store)
            .filter(s -> entity.equals(s.entityNo()) && !s.deleted())
            .orElseThrow(() -> BizException.of(ErrorCode.FORBIDDEN));
    return "ACTIVE".equals(snapshot.status());
  }

  private static BizDetailedException throttled(int seconds) {
    return new BizDetailedException(
        ErrorCode.TOO_MANY_REQUESTS,
        Map.of("reason", "REFRESH_THROTTLED", "retryAfterSeconds", Math.max(1, seconds)));
  }
}
