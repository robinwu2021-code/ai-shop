package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.config.ModuleMapperScanConfig;
import ai.neargo.shop.promotion.mapper.PmtActivityReservationMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityScopeMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityVersionMapper;
import ai.neargo.shop.promotion.mapper.PmtPresetTemplateMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers;
import ai.neargo.shop.promotion.mapper.UnifiedActivityManagementMapper;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;

/**
 * 活动链的 Mapper 必须被扫描配置收到会员营销句柄（TDD-会员营销库收敛 P6-R1）。
 * 表 {@code pmt_activity*}、{@code pmt_enrollment}、{@code pmt_quota}、{@code pmt_reservation}、
 * {@code pmt_preset_template} 设计在 n_member；绑到主库时 81 上 {@code /biz/activities} 报 10500。
 * pmt_quota（Budget/Participant/UnifiedOrderActivityAccounting 三个 Mapper）随订单侧名额台账（ActivityOrderQuota，TDD P6-Q）一并切入：
 * 订单提交不再与名额同事务，改由预留台账保证幂等与补偿。
 * 纯静态判定：按 {@code @MapperScan} 的包与标记接口算出每个 Mapper 落到哪个句柄，不起 Spring。
 */
@DisplayName("架构 · 活动链 Mapper 路由到会员营销句柄")
class ActivityChainMapperRoutingTest {
    private static final List<Class<?>> MEMBER_MARKETING_MAPPERS = List.of(
            PromotionMappers.ActivityMapper.class,
            PromotionMappers.EnrollmentMapper.class,
            PmtActivityScopeMapper.class,
            PmtActivityVersionMapper.class,
            PmtActivityReservationMapper.class,
            PmtPresetTemplateMapper.class,
            UnifiedActivityManagementMapper.class,
            ai.neargo.shop.promotion.mapper.PmtActivityBudgetMapper.class,
            ai.neargo.shop.promotion.mapper.PmtActivityParticipantMapper.class,
            ai.neargo.shop.promotion.mapper.UnifiedOrderActivityAccountingMapper.class,
            ai.neargo.shop.promotion.mapper.MemberCommandDedupMapper.class);

    /** 商家活动的范围、人群、组合规则不再有自己的 Mapper：并入版本与范围表（P6-R2） */
    private static final List<String> RETIRED_MAPPERS = List.of(
            "ActivityGoodsMapper", "ActivityAudienceMapper", "ActivityRuleMapper");

    /** 同一个 Mapper 可能被多条扫描同时命中（Spring 以先注册的为准，这里要求只命中一条）。 */
    private static List<String> handlesOf(Class<?> mapper) {
        // getAnnotationsByType 已把 @MapperScans 容器里的拆开，不要再单独加一遍
        List<MapperScan> scans = List.of(ModuleMapperScanConfig.class.getAnnotationsByType(MapperScan.class));
        List<String> hits = new ArrayList<>();
        String pkg = mapper.getPackageName();
        for (MapperScan s : scans) {
            List<String> pkgs = new ArrayList<>(List.of(s.basePackages()));
            pkgs.addAll(List.of(s.value()));
            boolean inPkg = pkgs.stream().anyMatch(p -> pkg.equals(p) || pkg.startsWith(p + "."));
            Class<?> marker = s.markerInterface();
            boolean marked = marker != Class.class && marker.isAssignableFrom(mapper);
            if (inPkg && marked) {
                hits.add(s.sqlSessionFactoryRef());
            }
        }
        return hits;
    }

    @Test
    @DisplayName("设计在 n_member 的活动链 Mapper 只命中会员营销句柄")
    void activityChainMappersAreBoundToMemberMarketing() {
        for (Class<?> mapper : MEMBER_MARKETING_MAPPERS) {
            assertThat(handlesOf(mapper))
                    .as(mapper.getSimpleName() + " 应只被会员营销句柄收到")
                    .containsExactly(ModuleDataSources.MEMBER_MARKETING_SQL_SESSION_FACTORY);
        }
    }

    @Test
    @DisplayName("原 pmt_activity_goods / _audience / _rule 的 Mapper 已退役，读写经版本与范围表")
    void merchantActivityScopeMappersAreRetired() {
        for (Class<?> nested : PromotionMappers.class.getDeclaredClasses()) {
            assertThat(RETIRED_MAPPERS).as("PromotionMappers 不应再有 " + nested.getSimpleName())
                    .doesNotContain(nested.getSimpleName());
        }
    }

    @Test
    @DisplayName("主库那份防重 Mapper 仍留在主库，由尚未迁移的服务使用")
    void mainDedupMapperStaysOnTheMainHandle() {
        assertThat(handlesOf(ai.neargo.shop.promotion.mapper.PmtCommandDedupMapper.class)).isEmpty();
    }
}
