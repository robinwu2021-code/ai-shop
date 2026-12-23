package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.review.mapper.ReviewMappers;
import ai.neargo.shop.config.ModuleMapperScanConfig;
import ai.neargo.shop.trade.rfq.mapper.GroupMappers;
import ai.neargo.shop.promotion.mapper.VisitMappers;
import ai.neargo.shop.promotion.mapper.AttributionMappers;
import ai.neargo.shop.promotion.mapper.GroupBuyMappers;
import ai.neargo.shop.member.mapper.MemberMappers;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers;
import ai.neargo.shop.user.mapper.UserMappers;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;

/**
 * 会员域 Mapper 切到会员营销句柄（TDD-会员营销库收敛 P6-M1 / D1a）。
 * 归因、裂变（P6-A、P6-F）也已切到会员营销句柄。
 * 纯静态判定：按 {@code @MapperScan} 的包与标记接口算出每个 Mapper 落到哪个句柄，不起 Spring。
 */
@DisplayName("架构 · 会员域 Mapper 路由到会员营销句柄")
class MemberMapperRoutingTest {
    private static final List<Class<?>> MEMBER_MARKETING = List.of(
            MemberMappers.MemberMapper.class,
            MemberMappers.MemberStoreMapper.class,
            MemberMappers.MemberSourceMapper.class,
            MemberMappers.SettingMapper.class,
            MemberMappers.TagMapper.class,
            MemberMappers.MemberTagMapper.class,
            MemberMappers.SegmentMapper.class,
            MemberMappers.ReachTaskMapper.class,
            MemberMappers.ReachLogMapper.class,
            ReviewMappers.ReviewMapper.class,
            ReviewMappers.AppealMapper.class,
            ReviewMappers.ReviewLikeMapper.class,
            ai.neargo.shop.member.mapper.ReachRecipientMapper.class,
            AttributionMappers.AttributionMapper.class,
            AttributionMappers.AttributionLogMapper.class,
            AttributionMappers.AttributionRuleMapper.class,
            GroupBuyMappers.GroupBuyMapper.class,
            GroupBuyMappers.GroupMemberMapper.class,
            UserMappers.StoreFavoriteMapper.class,
            VisitMappers.StoreVisitMapper.class,
            // 券模板（TDD-券迁移 P1）
            ai.neargo.shop.promotion.mapper.EntTemplateMapper.class,
            ai.neargo.shop.promotion.mapper.EntIssueBatchMapper.class,
            ai.neargo.shop.promotion.mapper.EntGrantMapper.class,
            ai.neargo.shop.promotion.mapper.EntInstanceMapper.class,
            ai.neargo.shop.promotion.mapper.EntLedgerMapper.class,
            ai.neargo.shop.promotion.mapper.EntUseIntentMapper.class,
            ai.neargo.shop.promotion.mapper.EntUsageMapper.class,
            // 裂变邀请台账（P6-F）；裂变活动本身是 pmt_activity，走 ActivityMapper
            ai.neargo.shop.promotion.mapper.PromotionMappers.InviteMapper.class,
            ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper.class,
            // 会员储值
            StoredValueMappers.PlanMapper.class,
            StoredValueMappers.AccountMapper.class,
            StoredValueMappers.LotMapper.class,
            StoredValueMappers.RechargeMapper.class,
            StoredValueMappers.VoucherMapper.class,
            StoredValueMappers.EntryMapper.class,
            StoredValueMappers.HoldAllocationMapper.class,
            StoredValueMappers.UseIntentMapper.class,
            StoredValueMappers.UsageMapper.class);

    private static List<String> handlesOf(Class<?> mapper) {
        List<MapperScan> scans = List.of(ModuleMapperScanConfig.class.getAnnotationsByType(MapperScan.class));
        List<String> hits = new ArrayList<>();
        String pkg = mapper.getPackageName();
        for (MapperScan s : scans) {
            List<String> pkgs = new ArrayList<>(List.of(s.basePackages()));
            pkgs.addAll(List.of(s.value()));
            boolean inPkg = pkgs.stream().anyMatch(p -> pkg.equals(p) || pkg.startsWith(p + "."));
            Class<?> marker = s.markerInterface();
            if (inPkg && marker != Class.class && marker.isAssignableFrom(mapper)) {
                hits.add(s.sqlSessionFactoryRef());
            }
        }
        return hits;
    }

    @Test
    @DisplayName("会员、标签、分群、设置、触达、归因、裂变、拼团、门店收藏 Mapper 只命中会员营销句柄")
    void memberMappersAreBoundToMemberMarketing() {
        for (Class<?> mapper : MEMBER_MARKETING) {
            assertThat(handlesOf(mapper)).as(mapper.getSimpleName() + " 应只被会员营销句柄收到")
                    .containsExactly(ModuleDataSources.MEMBER_MARKETING_SQL_SESSION_FACTORY);
        }
    }

    @Test
    @DisplayName("求团、报价与报价修订的 Mapper 只命中交易句柄")
    void groupRequestMappersStayOnTrade() {
        for (Class<?> mapper : List.of(GroupMappers.RequestMapper.class,
                GroupMappers.RequestInterestMapper.class, GroupMappers.QuoteMapper.class,
                GroupMappers.QuoteRevisionMapper.class)) {
            assertThat(handlesOf(mapper)).as(mapper.getSimpleName() + " 应只被交易句柄收到")
                    .containsExactly(ModuleDataSources.TRADE_SQL_SESSION_FACTORY);
        }
    }

    @Test
    @DisplayName("会员码票据只命中平台句柄（auth_ticket，P6-I）")
    void identityTicketsAreBoundToThePlatformDatabase() {
        assertThat(handlesOf(ai.neargo.shop.member.mapper.MemberIdentityTicketMapper.class))
                .containsExactly(ModuleDataSources.PLATFORM_SQL_SESSION_FACTORY);
        assertThat(ai.neargo.shop.member.entity.MbrIdentityTicket.class
                .getAnnotation(com.baomidou.mybatisplus.annotation.TableName.class).value()).isEqualTo("auth_ticket");
    }

    @Test
    @DisplayName("旧裂变结构已退役：归因域不再有裂变 Mapper（P6-F）")
    void legacyFissionMappersAreRetired() {
        for (Class<?> nested : AttributionMappers.class.getDeclaredClasses()) {
            assertThat(nested.getSimpleName()).doesNotStartWith("Fission");
        }
    }

    @Test
    @DisplayName("标签合并日志旧表并入统一审计，不再有自己的 Mapper")
    void tagMergeLogMapperIsRetired() {
        for (Class<?> nested : MemberMappers.class.getDeclaredClasses()) {
            assertThat(nested.getSimpleName()).isNotEqualTo("TagMergeLogMapper");
        }
    }
}
