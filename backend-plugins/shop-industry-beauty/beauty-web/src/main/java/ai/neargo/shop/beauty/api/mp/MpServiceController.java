package ai.neargo.shop.beauty.api.mp;

import ai.neargo.shop.beauty.dto.PublicServiceListVO;
import ai.neargo.shop.beauty.dto.PublicServiceVO;
import ai.neargo.shop.beauty.service.ServiceCatalogQueryService;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.ServiceDetailQuery;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public read-only catalog; owner resolution happens in the service, never from identity headers. */
@RestController("beautyMpServiceController")
@Validated
@ConditionalOnBeautyWebEnabled
@Profile("api")
public class MpServiceController {
    private final ObjectProvider<ServiceCatalogQueryService> services;
    public MpServiceController(ObjectProvider<ServiceCatalogQueryService> services) { this.services = services; }
    /** 本店能约的项目，连同门店、分组、币种与时区。 */
    @GetMapping("/mp/x/beauty/service/list")
    public PublicServiceListVO listPublicServices(@RequestParam @NotBlank @Size(max = 32) String storeNo) {
        return services.getObject().listPublicServices(storeNo);
    }
    @GetMapping("/mp/x/beauty/service/get")
    public PublicServiceVO getPublicService(@RequestParam String skuNo,
            @Valid @ModelAttribute ServiceDetailQuery query) {
        return services.getObject().getPublicService(skuNo, query);
    }
}
