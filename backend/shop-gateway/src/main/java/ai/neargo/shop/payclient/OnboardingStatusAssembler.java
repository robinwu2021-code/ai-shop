package ai.neargo.shop.payclient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 台湾 P0 S4a（契约 K4）：把 near-pay 主体草稿视图（{@code profile-draft}）、本店渠道状态（S4c
 * {@code store-channel-status}）与门店营业态合成 App 进件状态。App 只按 {@code appState} 显示，
 * {@code state} 留作排错；只拷贝契约里的键，near-pay 多给的内部字段不外露。
 */
public final class OnboardingStatusAssembler {
  private OnboardingStatusAssembler() {}

  /** 不给 App 的渠道行（契约 K4：CANCELLED、SUPERSEDED 不显示）。 */
  static final Set<String> HIDDEN = Set.of("CANCELLED", "SUPERSEDED");

  private static final Map<String, String> APP_STATE =
      Map.ofEntries(
          Map.entry("WAITING_PLATFORM", "PLATFORM_PROCESSING"),
          Map.entry("INTERNAL_REVIEW", "PLATFORM_PROCESSING"),
          Map.entry("PROCESSING", "PLATFORM_PROCESSING"),
          Map.entry("RETRY", "PLATFORM_PROCESSING"),
          Map.entry("PREFILL_PENDING", "PLATFORM_PROCESSING"),
          Map.entry("PENDING_CREDENTIAL", "PLATFORM_PROCESSING"),
          Map.entry("PENDING_BIND", "PLATFORM_PROCESSING"),
          Map.entry("CHANNEL_REVIEW", "CHANNEL_REVIEW"),
          Map.entry("SUPPLEMENT_REQUIRED", "SUPPLEMENT_REQUIRED"),
          Map.entry("NEED_SIGN", "ACTION_REQUIRED"),
          Map.entry("ACTIVE", "ACTIVE"),
          Map.entry("SUSPENDED", "SUSPENDED"),
          Map.entry("REJECTED", "REJECTED"));

  private static final List<String> ENTITY_KEYS =
      List.of(
          "submittedRevisionNo",
          "supplementFields",
          "supplementDocuments",
          "supplementChannelMaterials",
          "supplementPhotos",
          "reasonText",
          "allowedActions");

  /** near-pay {@code store-channel-status} 渠道行原样透传的键（契约 v5 K4）。 */
  private static final List<String> CHANNEL_KEYS =
      List.of(
          "onboardingNo",
          "accountState",
          "bound",
          "blockedBy",
          "reasonText",
          "lastError",
          "retryAfter",
          "apiOnboarding");

  /** near-pay 暂不提供、App 须容忍为 null 的键（契约 v5 K4）。 */
  private static final List<String> NOT_YET =
      List.of("supplementFields", "reasonCode", "timeline", "nextAction");

  /**
   * 未知状态（含 near-pay 仍给的 {@code APPROVED}：核准不等于能收钱）一律平台处理中。
   */
  public static String appState(String state) {
    return APP_STATE.getOrDefault(state, "PLATFORM_PROCESSING");
  }

  /**
   * {@code canReceiveMoney} = near-pay 判的能收（账户 ACTIVE ∧ 本店生效绑定 ∧ 门店来源 ACTIVE）∧ 方案生效（门店 ACTIVE）。
   * near-pay 没给 {@code canReceiveMoney} 时退回按 {@code state=ACTIVE} 判。
   */
  static boolean canReceiveMoney(Map<?, ?> row, String state, boolean storeActive) {
    if (!storeActive) return false;
    return row.get("canReceiveMoney") instanceof Boolean b ? b : "ACTIVE".equals(state);
  }

  /**
   * @param draft near-pay 主体草稿视图，可为 null（还没建草稿）
   * @param channelStatus near-pay 本店渠道状态 {@code Status}（S4c，接口清单 §6.1），可为 null
   * @param storeActive 门店 ACTIVE（新店由方案单开通，故同时就是 {@code planActive}）
   */
  public static Map<String, Object> assemble(
      String entityNo,
      String storeNo,
      Map<?, ?> draft,
      Map<?, ?> channelStatus,
      boolean storeActive) {
    var out = new LinkedHashMap<String, Object>();
    out.put("entityNo", entityNo);
    out.put("storeNo", storeNo);
    out.put("profileVersion", draft == null ? null : draft.get("version"));
    var entity = new LinkedHashMap<String, Object>();
    Object review = draft == null ? null : draft.get("platformReview");
    entity.put("review", review == null ? "NONE" : review);
    for (String key : ENTITY_KEYS) entity.put(key, value(key, draft == null ? null : draft.get(key)));
    entity.put("submittedAt", null); // near-pay 视图暂无（契约 v5 K4）
    out.put("entity", entity);
    var channels = new ArrayList<Map<String, Object>>();
    boolean any = false;
    if (channelStatus != null && channelStatus.get("channels") instanceof List<?> rows) {
      for (Object row : rows) {
        if (!(row instanceof Map<?, ?> r) || !(r.get("code") instanceof String code)) continue;
        String state = r.get("state") instanceof String s ? s : null;
        if (state != null && HIDDEN.contains(state)) continue;
        var c = new LinkedHashMap<String, Object>();
        c.put("code", code);
        c.put("state", state);
        c.put("appState", r.get("appState") instanceof String a ? a : appState(state));
        c.put("merchantNoMasked", r.get("accountNoMasked"));
        boolean receive = canReceiveMoney(r, state, storeActive);
        any |= receive;
        c.put("canReceiveMoney", receive);
        for (String key : CHANNEL_KEYS) c.put(key, r.get(key));
        for (String key : NOT_YET) c.put(key, null);
        channels.add(c);
      }
    }
    out.put("channels", channels);
    out.put("storeCanReceiveMoney", any);
    out.put("planActive", storeActive);
    return out;
  }

  /** 主体级列表键缺省给空列表，App 不必判空。 */
  private static final Set<String> LISTS =
      Set.of("supplementFields", "supplementDocuments", "supplementPhotos", "allowedActions");

  private static Object value(String key, Object v) {
    return v == null && LISTS.contains(key) ? List.of() : v;
  }
}
