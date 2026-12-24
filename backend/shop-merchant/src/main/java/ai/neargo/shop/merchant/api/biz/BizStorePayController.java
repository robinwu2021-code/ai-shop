package ai.neargo.shop.merchant.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.merchant.service.StorePaySettingService;
import ai.neargo.shop.merchant.service.StorePaySettingService.PaySettingVO;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 商家端 · 门店收款方式（TDD-线下收款商家开关）。
 *
 * <p>读用 {@code biz:store}；改用 {@code biz:store:admin} —— 收不收现金、敢不敢货到付款，
 * 是店主级的经营决定（拒收、跑单的损失全在商家），与库存同步开关同一档。
 */
@Profile("api")
@RestController
public class BizStorePayController {

    private final StorePaySettingService service;

    public BizStorePayController(StorePaySettingService service) {
        this.service = service;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    @GetMapping("/biz/store/pay-setting")
    public PaySettingVO get(@RequestParam(required = false) String storeNo) {
        return service.get(BizContext.requireMerchantNo(), BizContext.requestedStore(storeNo));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/store/pay-setting/update")
    public PaySettingVO update(@RequestBody PaySettingReq req) {
        return service.save(BizContext.requireMerchantNo(), BizContext.requestedStore(req.storeNo()),
                req.offlinePayEnabled(), req.codEnabled());
    }

    /** @deprecated 用 {@code POST /biz/store/pay-setting/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PutMapping("/biz/store/pay-setting")
    public PaySettingVO save(@RequestBody PaySettingReq req) {
        return update(req);
    }

    /** 两个开关都是「null = 不改」；{@code storeNo} 不传 = 所选门店（X-Store-No，09-API设计 §0.6） */
    public record PaySettingReq(String storeNo, Boolean offlinePayEnabled, Boolean codEnabled) {
    }
}
