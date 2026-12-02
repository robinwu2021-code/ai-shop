package ai.neargo.shop.portal.biz;
import ai.neargo.shop.merchant.brand.*;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** 门店经营上下文。入 / 退 / 换连锁已移到 {@code POST /biz/store/chain-changes}（{@link BizChainController}）。 */
@Profile("api") @RestController @PreAuthorize("@managementAccess.authenticated()")
public class BizStoreOperatingContextController {
 private final ManagementAccess access;private final ManagementQueryService queries;
 public BizStoreOperatingContextController(ManagementAccess access,ManagementQueryService queries){this.access=access;this.queries=queries;}
 @GetMapping("/biz/stores/{storeNo}/operating-context") public Map<String,Object> context(@PathVariable String storeNo,@RequestParam String managementNo){return queries.operating(access.actor(),managementNo,storeNo);}
}
