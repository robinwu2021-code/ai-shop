package ai.neargo.shop.portal.biz;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.merchant.service.MerchantEntityService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@Profile("api")
@ConditionalOnProperty(name = "shop.pay.biz-onboarding.enabled", havingValue = "true")
public class BizPaySessionController {
  /**
   * @param managementNo   集团号（默认主体所在集团），未归集团为空（09-API设计 §1）
   * @param defaultEntityNo 不带 {@code X-Store-No} 时解析到的主体
   * @param defaultStoreNo 不带 {@code X-Store-No} 时解析到的门店；请求头一律不看
   */
  public record SessionVO(
      String realm, String subjectType, String subjectRef, String tenantNo, String status,
      String managementNo, String defaultEntityNo, String defaultStoreNo) {}

  private final BizIdentityResolver resolver;
  private final MerchantEntityService entities;

  public BizPaySessionController(BizIdentityResolver resolver, MerchantEntityService entities) {
    this.resolver = resolver;
    this.entities = entities;
  }

  @GetMapping("/biz/auth/session")
  public ResponseEntity<SessionVO> session() {
    var user = SecurityUtils.requireUser();
    // 默认作用域按会话现算（门店号传 null）：与不带 X-Store-No 的 /biz/** 同一个口径，请求头不参与
    var scope = resolver.resolveAuthenticated(user, null);
    String entityNo = scope == null ? null : scope.merchantNo();
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(
            new SessionVO(
                user.realm().name(),
                user.subjectKind() == SubjectKind.USR ? "USER" : "MCH_ACCOUNT",
                user.userNo(),
                user.tenantNo(),
                "ACTIVE",
                entities.managementNoOf(entityNo),
                entityNo,
                scope == null ? null : scope.currentStoreNo()));
  }
}
