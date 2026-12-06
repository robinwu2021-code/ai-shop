package ai.neargo.shop.platform;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.ErrorCode;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 旧入驻申请（{@code mch_entity_apply}）写口只读（台湾 P0 S5a / R5）：主体审核已收敛到 near-pay「主体审核」。
 *
 * <p>一个开关 {@code shop.merchant.legacy-apply.read-only}（缺省 true）管所有写口：App 提交、C 端提交与修改、
 * 运营代填、运营受理与审核。测试与 E2E 世界关掉它，大量场景用例仍以旧入驻建店作脚手架。读口不受影响。
 */
@Component
public class LegacyApplyGuard {
  public static final String REASON = "LEGACY_APPLY_READ_ONLY";

  private boolean readOnly;

  public LegacyApplyGuard(@Value("${shop.merchant.legacy-apply.read-only:true}") boolean readOnly) {
    this.readOnly = readOnly;
  }

  public boolean readOnly() {
    return readOnly;
  }

  /** 运营端与 C 端：10409，{@code reason=LEGACY_APPLY_READ_ONLY}。 */
  public void check() {
    if (readOnly) throw new BizDetailedException(ErrorCode.CONFLICT, Map.of("reason", REASON));
  }

  /** 商户 App：10426 进升级页，{@code reason=LEGACY_APPLY_READ_ONLY}。 */
  public void checkApp() {
    if (readOnly)
      throw new BizDetailedException(ErrorCode.CLIENT_UPGRADE_REQUIRED, Map.of("reason", REASON));
  }
}
