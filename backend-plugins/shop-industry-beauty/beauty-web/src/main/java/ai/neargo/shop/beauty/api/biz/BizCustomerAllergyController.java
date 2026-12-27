package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.CustomerAllergyVO;
import ai.neargo.shop.beauty.dto.DeleteCustomerAllergyReq;
import ai.neargo.shop.beauty.dto.SaveCustomerAllergyReq;
import ai.neargo.shop.beauty.service.CustomerAllergyService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 顾客的过敏提醒（TDD-美业过敏提醒）；主体与门店取自登录身份，权限在服务层判。 */
@RestController
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty")
public class BizCustomerAllergyController {
    private final ObjectProvider<CustomerAllergyService> allergies;
    private final ObjectProvider<StoreDirectoryPort> directories;

    public BizCustomerAllergyController(ObjectProvider<CustomerAllergyService> allergies,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.allergies = allergies;
        this.directories = directories;
    }

    /** {@code appointmentNo} 与 {@code memberNo} 恰好一个。 */
    @GetMapping("/customer-allergy/get")
    public CustomerAllergyVO get(@RequestParam(required = false) @Size(min = 1, max = 32) String appointmentNo,
            @RequestParam(required = false) @Size(min = 1, max = 32) String memberNo,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return allergies.getObject().get(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), appointmentNo, memberNo);
    }

    /** 填或改；不收防重键，重送会因版本不符被拒，重新读就看得到已经存好。 */
    @PostMapping("/customer-allergy/update")
    public CustomerAllergyVO save(@Valid @RequestBody SaveCustomerAllergyReq req,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return allergies.getObject().save(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req);
    }

    @PostMapping("/customer-allergy/delete")
    public CustomerAllergyVO delete(@Valid @RequestBody DeleteCustomerAllergyReq req,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return allergies.getObject().delete(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req);
    }
}
