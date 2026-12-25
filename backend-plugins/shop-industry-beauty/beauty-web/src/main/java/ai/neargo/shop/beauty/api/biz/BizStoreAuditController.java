package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.StoreAuditQuery;
import ai.neargo.shop.beauty.dto.StoreAuditVO;
import ai.neargo.shop.beauty.service.StoreAuditService;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;

/** 店里查本店的操作记录（TDD-店内操作记录查询）；主体与门店取自登录身份，权限在服务层判。 */
@RestController
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty")
public class BizStoreAuditController {
    private final ObjectProvider<StoreAuditService> audits;
    private final ObjectProvider<StoreDirectoryPort> directories;

    public BizStoreAuditController(ObjectProvider<StoreAuditService> audits,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.audits = audits;
        this.directories = directories;
    }

    /** from / to：ISO 8601 带偏移，左闭右开，最长 31 天；都不给是最近 31 天。 */
    @GetMapping("/audit-log/list")
    public PageData<StoreAuditVO> list(@RequestParam(required = false) String action,
            @RequestParam(required = false) @Pattern(regexp = "[A-Za-z0-9_.:-]{1,64}") String refNo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(defaultValue = "1") @Min(1) @Max(10000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return audits.getObject().list(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), new StoreAuditQuery(action, refNo, from, to), page, size);
    }
}
