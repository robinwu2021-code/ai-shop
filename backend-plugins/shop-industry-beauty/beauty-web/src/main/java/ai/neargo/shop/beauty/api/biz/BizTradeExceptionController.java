package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.TradeExceptionVO;
import ai.neargo.shop.beauty.service.TradeExceptionService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 收退款异常待办（TDD-美业收退款异常待办）。门店与身份只取当前认证上下文；判权在服务层（查看订单）。 */
@RestController("beautyBizTradeExceptionController")
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty/trade-exception")
public class BizTradeExceptionController {
    private final ObjectProvider<TradeExceptionService> exceptions;
    private final ObjectProvider<StoreDirectoryPort> directories;

    public BizTradeExceptionController(ObjectProvider<TradeExceptionService> exceptions,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.exceptions = exceptions;
        this.directories = directories;
    }

    /** 当前门店的待办；没有时为空数组。 */
    @GetMapping("/list")
    public List<TradeExceptionVO> list(
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return exceptions.getObject().list(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo());
    }
}
