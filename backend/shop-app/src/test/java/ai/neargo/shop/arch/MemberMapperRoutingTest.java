package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.config.ModuleMapperScanConfig;
import ai.neargo.shop.marketing.attribution.mapper.AttributionMappers;
import ai.neargo.shop.member.mapper.MemberMappers;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;

/**
 * 会员域 Mapper 切到会员营销句柄（TDD-会员营销库收敛 P6-M1 / D1a）。
 * 触达任务、收件人、触达日志（D1b）与待迁出、旧结构的表不在此列，仍落主库。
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
            ai.neargo.shop.member.mapper.ReachRecipientMapper.class,
            AttributionMappers.AttributionMapper.class,
            AttributionMappers.AttributionLogMapper.class,
            AttributionMappers.AttributionRuleMapper.class);

    /** 触达任务与日志已在 D1b、归因日志与规则已在 P6-A 切走；这里是仍留在主库的旧裂变结构。 */
    private static final List<Class<?>> STAYS_ON_MAIN = List.of(
            AttributionMappers.FissionInviteMapper.class,
            AttributionMappers.FissionCampaignMapper.class);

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
    @DisplayName("会员、标签、分群、设置、触达、归因 Mapper 只命中会员营销句柄")
    void memberMappersAreBoundToMemberMarketing() {
        for (Class<?> mapper : MEMBER_MARKETING) {
            assertThat(handlesOf(mapper)).as(mapper.getSimpleName() + " 应只被会员营销句柄收到")
                    .containsExactly(ModuleDataSources.MEMBER_MARKETING_SQL_SESSION_FACTORY);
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
    @DisplayName("旧归因结构不被会员营销句柄收走")
    void deferredMappersStayOnTheMainHandle() {
        for (Class<?> mapper : STAYS_ON_MAIN) {
            assertThat(handlesOf(mapper)).as(mapper.getSimpleName() + " 暂不切句柄").isEmpty();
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
