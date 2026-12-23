package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.DayOverviewVO;
import ai.neargo.shop.beauty.dto.ScheduleBoardVO;
import ai.neargo.shop.beauty.service.DayOverviewService;
import ai.neargo.shop.beauty.service.ScheduleBoardService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** 门店的一天：全店排程（TDD-美业全店排程与超时）与来客概览（TDD-美业当日概览与服务历史）；权限在服务层判。 */
@RestController
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty")
public class BizScheduleBoardController {
    private final ObjectProvider<ScheduleBoardService> services;
    private final ObjectProvider<DayOverviewService> overviews;
    private final ObjectProvider<StoreDirectoryPort> directories;

    public BizScheduleBoardController(ObjectProvider<ScheduleBoardService> services,
            ObjectProvider<DayOverviewService> overviews, ObjectProvider<StoreDirectoryPort> directories) {
        this.services = services;
        this.overviews = overviews;
        this.directories = directories;
    }

    /** 每位技师、每间房一天里的安排；{@code date} 不给就是门店当地的今天。 */
    @GetMapping("/schedule-board/get")
    public ScheduleBoardVO board(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate date,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return services.getObject().board(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), date);
    }

    /** 这一天约了几位、来了几位、做到哪一步；{@code date} 不给就是门店当地的今天。 */
    @GetMapping("/day-overview/get")
    public DayOverviewVO overview(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate date,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return overviews.getObject().get(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), date);
    }

    /** 技师本人的一天，只认登录账号关联的人；{@code date} 不给就是门店当地的今天。 */
    @GetMapping("/my-schedule/get")
    public ScheduleBoardVO mine(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate date,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return services.getObject().mine(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), date);
    }
}
