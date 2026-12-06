package ai.neargo.shop.portal.biz;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.payclient.EntityProfileRemoteCalls;
import ai.neargo.shop.payclient.PayStoreOnboardingApi;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * App 读渠道目录（台湾 P0 S6b，契约 K1）：选<b>新</b>主体（还没有主体号）时按市场与主体类型列出可申请的渠道，
 * 代替 Pocket 写死的渠道表。目录由 near-pay 维护与计算 {@code applicable}（评审 R1），这里只做入参校验与转发。
 *
 * <p>App 接口不出费率（契约〇）：near-pay 的 biz 视图本就不带，转发前仍把名字带 rate / fee 的键去掉，
 * 免得那边加字段时顺带漏到 App。
 */
@Profile("api")
@RestController
@ConditionalOnProperty(name = "shop.pay.entity-profiles.enabled", havingValue = "true")
@PreAuthorize("@perm.merchantAccount()")
public class BizChannelCatalogController {
  static final Set<String> MARKETS = Set.of("TW");
  static final Set<String> LEGAL_FORMS = Set.of("ENTERPRISE", "INDIVIDUAL", "NATURAL_PERSON");

  private final PayStoreOnboardingApi pay;

  public BizChannelCatalogController(PayStoreOnboardingApi pay) {
    this.pay = pay;
  }

  /** {@code industryCode}、{@code planCode} 是预留参数，本期不转发（只按主体类型限制）。 */
  @GetMapping("/biz/pay/v2/channel-catalog")
  public Map<String, Object> catalog(
      @RequestParam(required = false) String market,
      @RequestParam(required = false) String legalForm) {
    if (market == null || !MARKETS.contains(market)) throw invalid("market", "MARKET_UNSUPPORTED");
    if (legalForm != null && !LEGAL_FORMS.contains(legalForm))
      throw invalid("legalForm", "INVALID_LEGAL_FORM");
    var catalog = EntityProfileRemoteCalls.call(() -> pay.channelCatalog(market, legalForm));
    return withoutRates(catalog);
  }

  private static BizDetailedException invalid(String field, String reason) {
    return new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("field", field, "reason", reason));
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> withoutRates(Map<String, Object> catalog) {
    if (catalog == null) return null;
    var out = new LinkedHashMap<String, Object>();
    catalog.forEach(
        (k, v) -> {
          if (rate(k)) return;
          if ("channels".equals(k) && v instanceof List<?> list) {
            var channels = new ArrayList<Object>();
            for (Object c : list)
              channels.add(c instanceof Map<?, ?> m ? withoutRates((Map<String, Object>) m) : c);
            out.put(k, channels);
          } else out.put(k, v);
        });
    return out;
  }

  private static boolean rate(String key) {
    String k = key.toLowerCase(Locale.ROOT);
    return k.contains("rate") || k.contains("fee");
  }

  @ModelAttribute
  public void privateResponse(HttpServletResponse response) {
    response.setHeader("Cache-Control", "no-store");
  }
}
