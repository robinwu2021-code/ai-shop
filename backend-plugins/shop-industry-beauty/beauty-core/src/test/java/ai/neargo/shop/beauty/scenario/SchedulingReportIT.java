package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.SchedulingReportQuery;
import ai.neargo.shop.beauty.dto.SchedulingReportVO;
import ai.neargo.shop.beauty.entity.BtyServiceParticipation;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.impl.SchedulingReportServiceImpl;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.MultiDataPermissionHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.DataPermissionInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 服务业报表首期（TDD-服务业报表，BAPI-119 子集）：预约按 {@code start_at}、各人做的按完工时刻落在窗口内计。
 *
 * <p>只需要预约四张表（V1–V7），库迁到 V9 即可（{@link BeautySchemaMigrationIT#baseNine()}）。
 */
class SchedulingReportIT {
    private static final OffsetDateTime FROM = OffsetDateTime.parse("2026-11-09T00:00+08:00");
    private static final OffsetDateTime TO = OffsetDateTime.parse("2026-11-10T00:00+08:00");
    /** 窗口内的一个 UTC 时刻（台北 11-09 10:00） */
    private static final LocalDateTime IN = LocalDateTime.of(2026, 11, 9, 2, 0);

    private final BeautySchemaMigrationIT database = new BeautySchemaMigrationIT();
    private final AtomicBoolean allowed = new AtomicBoolean(true);
    private JdbcTemplate sql;
    private int seq;

    @BeforeEach
    void database() throws Exception {
        database.isolatedDatabase();
        database.baseNine();
        database.tradeTables(); // 预约在门店交易库的定稿表（§2.6）
        sql = database.sql();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.merchant("ACTOR", "operator"), null, List.of()));
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
        database.dropDatabases();
    }

    /** 只注册本测试用到的映射器：持久化配置会拒绝停在 V9 的库，这里不需要它的就绪检查 */
    private SqlSessionTemplate session() throws Exception {
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(BeautyMappers.AppointmentMapper.class);
        configuration.addMapper(BeautyMappers.ServiceParticipationMapper.class);
        var interceptor = new MybatisPlusInterceptor();
        MultiDataPermissionHandler handler = (table, where, statement) -> null;
        interceptor.addInnerInterceptor(new DataPermissionInterceptor(handler));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database.industryHandle());
        factory.setConfiguration(configuration);
        factory.setPlugins(interceptor);
        return new SqlSessionTemplate(factory.getObject());
    }

    private SchedulingReportVO report(OffsetDateTime from, OffsetDateTime to) throws Exception {
        var factory = new StaticListableBeanFactory(Map.of("access",
                (MerchantOperatorAccessPort) q -> allowed.get() && "E".equals(q.entityNo())
                        && "S".equals(q.storeNo())));
        var session = session();
        var service = new SchedulingReportServiceImpl(session.getMapper(BeautyMappers.AppointmentMapper.class),
                session.getMapper(BeautyMappers.ServiceParticipationMapper.class),
                new AppointmentAccess(factory.getBeanProvider(MerchantOperatorAccessPort.class), null));
        return service.scheduling("E", "S", "ACTOR", new SchedulingReportQuery(from, to));
    }

    private String appointment(String store, String status, LocalDateTime start, int revision) {
        String no = "BAP" + (++seq);
        sql.update("INSERT INTO bty_appointment (tenant_no, entity_no, created_at, updated_at, appointment_no, store_no,"
                + " source, status, start_at, end_at, timezone, policy_version_no) VALUES ('MAIN','E',?,?,?,?,"
                + "'STAFF',?,?,?,'Asia/Taipei','PV')", IN, IN, no, store, status, start, start.plusHours(1));
        // 当前生效版本在预约单上（§2.6 第 4–6 项 4-4b-2，取代当前行）
        sql.update("UPDATE bty_appointment SET current_revision=? WHERE appointment_no=?", revision, no);
        return no;
    }

    private String item(String appointment, String sku) {
        String no = "BAI" + (++seq);
        sql.update("INSERT INTO bty_appointment_item (tenant_no, entity_no, created_at, updated_at, appointment_item_no,"
                + " appointment_no, sku_no, definition_version_no, qty, uom, sequence_no, status,"
                + " execution_snapshot) VALUES ('MAIN','E',?,?,?,?,?,'DV',1,'COUNT',0,'CONFIRMED','{}')", IN, IN, no, appointment, sku);
        return no;
    }

    /** 一项服务任务；{@code finished} 为空＝还没做完。 */
    private String task(String store, LocalDateTime finished) {
        String order = "BWO" + (++seq);
        sql.update("INSERT INTO bty_work_order (entity_no, work_order_no, store_no, customer_ref, status,"
                + " scope_revision, scope_frozen) VALUES ('E',?,?,'USR1','OPEN',0,0)", order, store);
        String no = "BTK" + (++seq);
        sql.update("INSERT INTO bty_service_task (entity_no, task_no, work_order_no, scope_revision, sku_no,"
                + " definition_version_no, qty, done_qty, voided_qty, uom, status, binding_revision, started_at,"
                + " finished_at, execution_snapshot) VALUES ('E',?,?,0,'FACIAL','DV',1,?,0,'COUNT',?,0,?,?,'{}')",
                no, order, finished == null ? 0 : 1, finished == null ? "IN_SERVICE" : "DONE", IN.minusDays(1),
                finished);
        return no;
    }

    /** 某人做这一项的一段：{@code minutes} 为空＝还在做。 */
    private void worked(String task, String personnel, boolean designated, Integer minutes) {
        sql.update("INSERT INTO ind_assignment (entity_no, store_no, assignment_no, target_type, target_no,"
                + " assignment_kind, personnel_no, started_at, ended_at, status, designated)"
                + " VALUES ('E','S',?,?,?,?,?,?,?,?,?)", "BSP" + (++seq), BtyServiceParticipation.TARGET_TYPE, task,
                BtyServiceParticipation.KIND, personnel, IN, minutes == null ? null : IN.plusMinutes(minutes),
                minutes == null ? "ACTIVE" : "ENDED", designated ? 1 : 0);
    }

    @Test
    @DisplayName("★★★ AC1–AC3 计数口径：占位不算、到店率分母扣掉取消、热门项目取前 5")
    void countsFollowTheAgreedDefinitions() throws Exception {
        String a1 = appointment("S", "ARRIVED", IN, 1);
        item(a1, "FACIAL");
        item(a1, "MASSAGE");
        item(appointment("S", "ARRIVED", IN.plusHours(1), 2), "FACIAL");
        item(appointment("S", "CONFIRMED", IN, 1), "FACIAL");
        appointment("S", "NO_SHOW", IN, 1);
        appointment("S", "CANCELLED", IN, 1);
        appointment("S", "HELD", IN, 1);
        item(appointment("S", "ARRIVED", IN.plusDays(1), 1), "OUTSIDE");
        item(appointment("OTHER", "ARRIVED", IN, 1), "OTHER_STORE");
        String a9 = appointment("S", "ARRIVED", IN, 1);
        for (String sku : List.of("S5", "S4", "S3", "S2", "S1")) item(a9, sku);

        SchedulingReportVO r = report(FROM, TO);
        assertThat(r.appointments()).isEqualTo(6);
        assertThat(r.arrivals()).isEqualTo(3);
        assertThat(r.noShows()).isEqualTo(1);
        assertThat(r.cancellations()).isEqualTo(1);
        assertThat(r.arrivalRateBp()).isEqualTo(6000);
        assertThat(r.byPersonnel()).isEmpty();
        assertThat(r.topServices()).containsExactly(
                new SchedulingReportVO.ServiceCount("FACIAL", 2), new SchedulingReportVO.ServiceCount("MASSAGE", 1),
                new SchedulingReportVO.ServiceCount("S1", 1), new SchedulingReportVO.ServiceCount("S2", 1),
                new SchedulingReportVO.ServiceCount("S3", 1));
    }

    @Test
    @DisplayName("★★★ TDD-美业业绩归属 AC1、AC2：谁做的算谁的，换过人的都算、同一人几段算一项，按做完的时刻入账")
    void personnelWorkFollowsWhoActuallyServed() throws Exception {
        String alone = task("S", IN);
        worked(alone, "P1", true, 10);
        worked(alone, "P1", true, 5);
        String handedOver = task("S", IN);
        worked(handedOver, "P1", false, 20);
        worked(handedOver, "P2", true, 30);
        worked(task("S", null), "P2", true, null);
        worked(task("S", TO.toLocalDateTime().minusHours(8)), "P2", false, 60);
        worked(task("OTHER", IN), "P2", false, 60);

        assertThat(report(FROM, TO).byPersonnel()).containsExactly(
                new SchedulingReportVO.PersonnelCount("P1", 2, 1, 35 * 60),
                new SchedulingReportVO.PersonnelCount("P2", 1, 1, 30 * 60));
    }

    @Test
    @DisplayName("★★ 空窗口：计数为 0，到店率为空（分母为 0 不报 0%）")
    void emptyWindowHasNoRate() throws Exception {
        appointment("S", "CANCELLED", IN, 1);
        SchedulingReportVO r = report(FROM, TO);
        assertThat(r.appointments()).isEqualTo(1);
        assertThat(r.arrivalRateBp()).isNull();
        assertThat(r.byPersonnel()).isEmpty();
        assertThat(r.topServices()).isEmpty();
    }

    @Test
    @DisplayName("★★ AC4/AC5 窗口必填、左闭右开且不超过 93 天；没有预约查看权限 403")
    void windowAndPermissionAreChecked() {
        assertThatThrownBy(() -> report(null, TO)).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.BAD_REQUEST);
        assertThatThrownBy(() -> report(TO, FROM)).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.BAD_REQUEST);
        assertThatThrownBy(() -> report(FROM, FROM.plusDays(94))).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.BAD_REQUEST);
        allowed.set(false);
        assertThatThrownBy(() -> report(FROM, TO)).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.FORBIDDEN);
    }
}
