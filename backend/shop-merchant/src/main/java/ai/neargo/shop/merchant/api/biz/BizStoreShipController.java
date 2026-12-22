package ai.neargo.shop.merchant.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.merchant.service.StoreShipSettingService;
import ai.neargo.shop.merchant.service.StoreShipSettingService.ShipSettingCmd;
import ai.neargo.shop.merchant.service.StoreShipSettingService.ShipSettingVO;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 门店发货设置（TDD-快递100商家寄件 §7 AC12）。读写权限与收款设置同一档：
 * 看是 {@code biz:store}，改是 {@code biz:store:admin} —— 寄件地址改错了，快递员就去了别处。
 */
@Profile("api")
@RestController
public class BizStoreShipController {

    private final StoreShipSettingService service;

    public BizStoreShipController(StoreShipSettingService service) {
        this.service = service;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    @GetMapping("/biz/store/{storeNo}/ship-setting")
    public ShipSettingVO get(@PathVariable String storeNo) {
        return service.get(BizContext.requireMerchantNo(), storeNo);
    }

    /** 门店号在请求体 {@code storeNo}，不传 = 所选门店（X-Store-No，09-API设计 §0.6） */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/store/ship-setting/update")
    public ShipSettingVO update(@RequestBody ShipSettingReq req) {
        return service.save(BizContext.requireMerchantNo(), BizContext.requestedStore(req.storeNo()), req.command());
    }

    /** @deprecated 用 {@code POST /biz/store/ship-setting/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PutMapping("/biz/store/ship-setting")
    public ShipSettingVO save(@RequestBody ShipSettingReq req) {
        return update(req);
    }

    /** {@link ShipSettingCmd} 加上门店号 */
    public record ShipSettingReq(String storeNo, String senderName, String senderPhone, String address, String carrier,
                                 Integer weightG) {
        ShipSettingCmd command() {
            return new ShipSettingCmd(senderName, senderPhone, address, carrier, weightG);
        }
    }
}
