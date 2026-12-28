package ai.neargo.shop.merchant.mapper;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PlatformSqlMapper;
import ai.neargo.shop.common.config.PlatformTableMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.merchant.dto.EmploymentFactRow;
import ai.neargo.shop.merchant.dto.OperatorAccessRow;
import ai.neargo.shop.merchant.dto.OwnerStoreFactRow;
import ai.neargo.shop.merchant.dto.OperatorPersonnelFactRow;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import ai.neargo.shop.merchant.dto.PersonnelAssignmentFactRow;
import ai.neargo.shop.merchant.dto.PersonnelPositionFactRow;
import ai.neargo.shop.merchant.dto.ResourceFactRow;
import ai.neargo.shop.merchant.dto.ResourceCommandScopeRow;
import ai.neargo.shop.merchant.dto.ScheduleRuleFactRow;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.entity.MchDeviceBinding;
import ai.neargo.shop.merchant.entity.MchEntity;
import ai.neargo.shop.merchant.paymerchant.entity.MchPaymentMerchant;
import ai.neargo.shop.merchant.paymerchant.entity.MchPayoutAccount;
import ai.neargo.shop.merchant.entity.MchPersonnel;
import ai.neargo.shop.merchant.entity.MchPersonnelPosition;
import ai.neargo.shop.merchant.entity.MchPersonnelStore;
import ai.neargo.shop.merchant.entity.MchQualification;
import ai.neargo.shop.merchant.entity.MchStore;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * merchant 域的 Mapper 集合（嵌套接口，沿用 powerbank 的写法）。
 * Mapper负责CRUD与范围投影；关系投影可JOIN确认父链和规范身份。
 * 事务编排、权限和资源/资格许可仍由所有者业务层负责，不在Mapper中替代。
 *
 * <p>原先这六个接口与 user 的四个同住 {@code UserMappers}。合在一起的直接后果是：
 * 任何拿到 {@code UserMappers} 的类都顺手能读写商家表，边界靠自觉——
 * 事实上 {@code CommunityServiceImpl} 与 {@code StoreFavoriteServiceImpl} 都这么做了。
 */
public final class MerchantMappers {

    private MerchantMappers() {
    }

    /** Exact live access projection; source owners must not reuse session-role snapshots or personnel jobs. */
    @Mapper
    public interface OperatorAccessMapper extends PlatformSqlMapper {
        record Candidate(String accountNo, boolean owner, String managementNo) {}

        /** 同一快照内先排除身份歧义，再批量核对该账号的授权与角色权限点。 */
        @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER, readOnly = true,
                isolation = Isolation.REPEATABLE_READ)
        default List<OperatorAccessRow> selectAccess(MerchantOperatorAccessPort.Query query, Timestamp now) {
            var accounts = candidates(query);
            if (accounts.size() != 1) return List.of();
            var account = accounts.getFirst();
            if (account.owner()) return List.of(new OperatorAccessRow(account.accountNo(), true));
            var roles = grantedRoles(query, account, now);
            boolean allowed = !roles.isEmpty() && permits(query, roles);
            return List.of(new OperatorAccessRow(account.accountNo(), allowed));
        }

        @Select("""
                SELECT a.mch_account_no,CASE WHEN a.is_owner=1 THEN 1 ELSE 0 END AS owner_flag,e.management_no
                FROM mch_entity e JOIN mch_store s ON s.tenant_no=e.tenant_no AND s.entity_no=e.entity_no
                JOIN mch_account a ON a.tenant_no=e.tenant_no AND a.entity_no=e.entity_no
                WHERE e.tenant_no=#{q.tenantNo} AND e.entity_no=#{q.entityNo} AND s.store_no=#{q.storeNo}
                  AND CAST(e.tenant_no AS BINARY(256))=CAST(#{q.tenantNo} AS BINARY(256))
                  AND CAST(s.tenant_no AS BINARY(256))=CAST(e.tenant_no AS BINARY(256))
                  AND CAST(s.entity_no AS BINARY(256))=CAST(e.entity_no AS BINARY(256))
                  AND CAST(a.tenant_no AS BINARY(256))=CAST(e.tenant_no AS BINARY(256))
                  AND CAST(a.entity_no AS BINARY(256))=CAST(e.entity_no AS BINARY(256))
                  AND CAST(e.entity_no AS BINARY(256))=CAST(#{q.entityNo} AS BINARY(256))
                  AND CAST(s.store_no AS BINARY(256))=CAST(#{q.storeNo} AS BINARY(256))
                  AND e.status='ACTIVE' AND e.archived_at IS NULL AND e.deleted=0
                  AND s.accepting_orders=1 AND s.deleted=0 AND a.status='ACTIVE' AND a.deleted=0
                  AND ((#{q.subjectKind}='MCH' AND CAST(a.mch_account_no AS BINARY(256))=CAST(#{q.operatorNo} AS BINARY(256)))
                    OR (#{q.subjectKind}='USR' AND CAST(a.login_no AS BINARY(256))=CAST(#{q.operatorNo} AS BINARY(256))))
                LIMIT 2
                """)
        List<Candidate> candidates(@Param("q") MerchantOperatorAccessPort.Query query);

        @Select("""
                SELECT g.role_code FROM mch_grant g
                JOIN mch_group m ON m.tenant_no=g.tenant_no AND m.management_no=g.management_no
                  AND CAST(m.management_no AS BINARY(256))=CAST(g.management_no AS BINARY(256))
                  AND m.status='ACTIVE' AND m.deleted=0
                WHERE g.tenant_no=#{q.tenantNo} AND g.grant_kind='ROLE' AND g.resource_type='STORE'
                  AND g.status='ACTIVE' AND g.deleted=0 AND g.role_code IS NOT NULL
                  AND g.actor_no=CONCAT('MCH:',#{account.accountNo}) AND g.resource_no=#{q.storeNo}
                  AND CAST(g.actor_no AS BINARY(256))=CAST(CONCAT('MCH:',#{account.accountNo}) AS BINARY(256))
                  AND CAST(g.resource_no AS BINARY(256))=CAST(#{q.storeNo} AS BINARY(256))
                  AND CAST(g.management_no AS BINARY(256))=CAST(#{account.managementNo} AS BINARY(256))
                  AND g.valid_from<=#{now} AND (g.valid_to IS NULL OR g.valid_to>#{now})
                """)
        List<String> grantedRoles(@Param("q") MerchantOperatorAccessPort.Query query,
                @Param("account") Candidate account, @Param("now") Timestamp now);

        @Select("""
                <script>
                SELECT EXISTS (
                    SELECT 1 FROM mch_role d
                    JOIN mch_role_point p ON p.tenant_no=d.tenant_no AND p.entity_no=d.entity_no
                      AND p.role_code=d.role_code
                      AND CAST(p.entity_no AS BINARY(256))=CAST(d.entity_no AS BINARY(256))
                      AND CAST(p.role_code AS BINARY(256))=CAST(d.role_code AS BINARY(256))
                    WHERE d.tenant_no=#{q.tenantNo} AND d.deleted=0
                      AND d.entity_no IN (#{q.entityNo},'@SYSTEM','*')
                      AND CAST(d.role_code AS BINARY(256)) IN
                        <foreach collection="roles" item="code" open="(" separator="," close=")">
                            CAST(#{code} AS BINARY(256))
                        </foreach>
                      AND (CAST(d.entity_no AS BINARY(256))=CAST(#{q.entityNo} AS BINARY(256))
                        OR d.entity_no='@SYSTEM'
                        OR (d.entity_no='*' AND NOT EXISTS (SELECT 1 FROM mch_role_local ml
                          WHERE ml.tenant_no=d.tenant_no AND ml.entity_no=#{q.entityNo})
                          AND NOT EXISTS (SELECT 1 FROM mch_role custom
                          WHERE custom.tenant_no=d.tenant_no AND custom.deleted=0
                            AND CAST(custom.entity_no AS BINARY(256))=CAST(#{q.entityNo} AS BINARY(256))
                            AND CAST(custom.role_code AS BINARY(256))=CAST(d.role_code AS BINARY(256)))))
                      AND (p.perm_code=#{q.permission} OR p.perm_code='*'))
                </script>
                """)
        boolean permits(@Param("q") MerchantOperatorAccessPort.Query query, @Param("roles") List<String> roles);
    }

    /** 设备当前门店（09-API设计 §4 切店） */
    public interface DeviceBindingMapper extends PlatformTableMapper<MchDeviceBinding> {
    }

    public interface MchEntityMapper extends PlatformTableMapper<MchEntity> {
        /** Financial history remains scoped but readable after soft deletion; MP data-scope still applies. */
        @org.apache.ibatis.annotations.Select("SELECT entity_no FROM mch_entity WHERE tenant_no='MAIN' AND entity_no=#{entityNo}")
        String financialVisibleEntity(@org.apache.ibatis.annotations.Param("entityNo") String entityNo);
    }

    /**
     * 商家地理覆盖项（ADR-013）。**物理删除**，不走 MyBatis-Plus 的逻辑删除 ——
     * 见 {@link ai.neargo.shop.merchant.entity.MchServiceArea} 的说明。
     */
    public interface ServiceAreaMapper extends PlatformTableMapper<ai.neargo.shop.merchant.entity.MchServiceArea> {

        /**
         * 物理删掉一条覆盖项。
         *
         * <p>必须手写：{@code @TableLogic} 会把 {@code delete()} 变成
         * {@code UPDATE ... SET deleted = 1}，而那正是本仓库踩过四次的坑 ——
         * 墓碑行占着 {@code uk_service_area}，「移除之后又加回同一条」直接撞键。
         */
        @org.apache.ibatis.annotations.Delete("""
                DELETE FROM mch_store_service_area WHERE id = #{id}
                """)
        int hardDeleteById(@Param("id") Long id);

        /** 删掉某门店某方式的收窄拷贝（改收窄选择、改回「全部」口径时整体替换） */
        @org.apache.ibatis.annotations.Delete("DELETE FROM mch_store_service_area WHERE store_no = #{storeNo}"
                + " AND channel = #{channel} AND level <> 'PICKUP_POINT'")
        int purgeNarrowed(@Param("storeNo") String storeNo, @Param("channel") String channel);

        /** 删掉某门店某方式的自提点行 */
        @org.apache.ibatis.annotations.Delete("DELETE FROM mch_store_service_area WHERE store_no = #{storeNo}"
                + " AND channel = #{channel} AND level = 'PICKUP_POINT'")
        int purgePickups(@Param("storeNo") String storeNo, @Param("channel") String channel);

        /*
         * 原来是 hardDelete(entityNo, level, refCode)。经营范围改门店级（V381）之后
         * 同一条 (level, ref) 在每家门店各有一行 —— 按那三个键删会把**所有门店**的那一条
         * 一起删掉，正是这次要修的「改一家、全变」换个方向重演。按 id 删，只删手上这一行。
         */
    }

    /**
     * 门店送货方式（方案 v4）。物理删除同 {@link ServiceAreaMapper} ——
     * 但注意日常「关一路」是 {@code enabled=0} 不是删行，删行只发生在门店被删时。
     */
    public interface FulfillmentChannelMapper
            extends PlatformTableMapper<ai.neargo.shop.merchant.entity.MchFulfillmentChannel> {
    }
    /** SUBSET 收窄（P2 启用）。 */
    /**
     * 多边形范围的 S2 网格派生行（V396，ADR-034）。查询走 {@code cell_id IN (...)}（见 ReachMatchMapper），
     * 这里只管写入与级联清理。
     */
    public interface ServiceAreaCellMapper
            extends PlatformTableMapper<ai.neargo.shop.merchant.entity.MchServiceAreaCell> {

        /**
         * **物理删**这些范围项的全部网格行。多边形项被删或几何改了（指纹变 = 新项）时同事务调用；
         * 不删的话旧网格还会让消费者命中一片已经不存在的范围。
         */
        @org.apache.ibatis.annotations.Delete({"<script>",
                "DELETE FROM mch_service_area_cell WHERE area_no IN",
                "<foreach collection='areaNos' item='n' open='(' separator=',' close=')'>#{n}</foreach>",
                "</script>"})
        int purgeByAreaNos(@Param("areaNos") java.util.Collection<String> areaNos);
    }


    public interface QualificationMapper extends PlatformTableMapper<MchQualification> {
    }

    /** 门店（mch_store）。V44 起一主体可有多行。 */
    public interface MchStoreMapper extends PlatformTableMapper<MchStore> {
        /** 门店代码（V753）：已发过就原样返回，没发过为空。 */
        @Select("SELECT login_code FROM mch_store WHERE store_no=#{storeNo} AND deleted=0 LIMIT 1")
        String loginCodeOf(@Param("storeNo") String storeNo);

        /** 只填空值：并发两次发码只有一次生效；撞上唯一索引抛 DuplicateKeyException，由发码方换下一个号。 */
        @Update("UPDATE mch_store SET login_code=#{code}, login_code_at=CURRENT_TIMESTAMP(3)"
                + " WHERE store_no=#{storeNo} AND login_code IS NULL AND deleted=0")
        int setLoginCodeIfNull(@Param("storeNo") String storeNo, @Param("code") String code);

        /** 补偿任务：还没发码、没关店的门店，按建店先后。 */
        @Select("SELECT store_no FROM mch_store WHERE login_code IS NULL AND status<>'CLOSED' AND deleted=0"
                + " ORDER BY created_at, id LIMIT #{limit}")
        List<String> storesWithoutLoginCode(@Param("limit") int limit);

        /**
         * 门店范围只读：主体、门店都在用才返回。资源、班表、预约在门店交易库，经这里读一次校验，
         * 不在交易事务里跨库给平台的主体、门店加锁（TDD-零售域对齐门店交易库 §2.4 T13）。
         */
        @Select("""
                SELECT e.tenant_no,e.entity_no,s.store_no FROM mch_entity e
                JOIN mch_store s ON s.tenant_no=e.tenant_no AND s.entity_no=e.entity_no
                WHERE e.tenant_no=#{tenantNo} AND e.entity_no=#{entityNo} AND s.store_no=#{storeNo}
                  AND e.status='ACTIVE' AND e.archived_at IS NULL AND e.deleted=0
                  AND s.accepting_orders=1 AND s.deleted=0
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        ResourceCommandScopeRow selectActiveScope(@Param("tenantNo") String tenantNo,
                @Param("entityNo") String entityNo, @Param("storeNo") String storeNo);

        /**
         * 平台事务里（人员维护）用：共享锁挡住同时停用主体或门店。JSQLParser 解析不了 LOCK IN SHARE MODE，
         * 只有这条完整限定范围的语句跳过数据域改写。
         */
        @InterceptorIgnore(dataPermission = "true")
        @Select("""
                SELECT e.tenant_no,e.entity_no,s.store_no FROM mch_entity e
                JOIN mch_store s ON s.tenant_no=e.tenant_no AND s.entity_no=e.entity_no
                WHERE e.tenant_no=#{tenantNo} AND e.entity_no=#{entityNo} AND s.store_no=#{storeNo}
                  AND e.status='ACTIVE' AND e.archived_at IS NULL AND e.deleted=0
                  AND s.accepting_orders=1 AND s.deleted=0 LOCK IN SHARE MODE
                """)
        ResourceCommandScopeRow lockActiveScope(@Param("tenantNo") String tenantNo,
                @Param("entityNo") String entityNo, @Param("storeNo") String storeNo);

        /** 预约资源的应用层联表用（StaffEmploymentFactsPort）：主体在用标志 + 请求门店里未删的那些。 */
        @Select("""
                <script>
                SELECT (e.status='ACTIVE' AND e.archived_at IS NULL) AS entity_active,
                s.store_no, s.status, s.accepting_orders
                FROM mch_entity e
                LEFT JOIN mch_store s ON s.tenant_no=e.tenant_no AND s.entity_no=e.entity_no AND s.deleted=0
                AND s.store_no IN
                <foreach collection="storeNos" item="store" open="(" separator="," close=")">#{store}</foreach>
                WHERE e.tenant_no=#{tenantNo} AND e.entity_no=#{entityNo} AND e.deleted=0
                LIMIT 51
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<OwnerStoreFactRow> selectOwnerStores(@Param("tenantNo") String tenantNo,
                @Param("entityNo") String entityNo, @Param("storeNos") Set<String> storeNos);
    }


    /** 商家登录人（TDD-商家端独立登录与员工帐号）：只由 MerchantLoginService 读写。 */
    public interface MchLoginMapper extends PlatformTableMapper<ai.neargo.shop.merchant.entity.MchLogin> {
    }

    /** 商家登录凭证：只由 MerchantLoginService 读写。 */
    public interface MchLoginCredentialMapper extends PlatformTableMapper<ai.neargo.shop.merchant.entity.MchLoginCredential> {
    }

    /** 商家子账号：账号 ↔ 主体的成员关系。**身份来源**（取代 mch_entity.owner_user_no）。 */
    public interface MchAccountMapper extends PlatformTableMapper<MchAccount> {
        /** Personnel account linking and suspension serialize on the existing canonical membership row. */
        @Select("SELECT * FROM mch_account WHERE tenant_no='MAIN' AND entity_no=#{entity} "
                + "AND mch_account_no=#{account} AND deleted=0 FOR UPDATE")
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        MchAccount lockPersonnelAccount(@Param("entity") String entity, @Param("account") String account);

    }
    /**
     * 商家角色（V71）：6 个预置（{@code entity_no='*'}）+ 商家自定义。
     *
     * <p>⚠️ 查询一律 {@code entity_no IN (当前商家, '*')} —— 少了 `'*'` 预置角色全没，
     * 少了当前商家自定义角色全没，两种漏法都表现为「权限突然变少」。
     */
    public interface MchRoleMapper extends PlatformTableMapper<ai.neargo.shop.merchant.entity.MchRole> {
    }





    /** 店招与公告的人审队列。 */
    public interface StoreAuditMapper extends BaseMapper<ai.neargo.shop.merchant.entity.MchStoreAudit> {
    }





    // 父链按传入的唯一门店查询一次，与人员批次共用事务。保留全部重叠记录供上层拒绝歧义。
    private static final String ACTIVE_PERSONNEL_STORE = """
            SELECT COUNT(*) FROM mch_store s JOIN mch_entity e ON e.tenant_no=s.tenant_no AND e.entity_no=s.entity_no
            WHERE s.tenant_no=#{scope.tenantNo} AND s.entity_no=#{scope.entityNo} AND s.store_no=#{scope.storeNo}
              AND CAST(s.tenant_no AS BINARY(256))=CAST(#{scope.tenantNo} AS BINARY(256))
              AND CAST(s.entity_no AS BINARY(256))=CAST(#{scope.entityNo} AS BINARY(256))
              AND CAST(s.store_no AS BINARY(256))=CAST(#{scope.storeNo} AS BINARY(256))
              AND CAST(e.tenant_no AS BINARY(256))=CAST(s.tenant_no AS BINARY(256))
              AND CAST(e.entity_no AS BINARY(256))=CAST(s.entity_no AS BINARY(256))
              AND s.deleted=0 AND s.accepting_orders=1 AND e.deleted=0 AND e.status='ACTIVE' AND e.archived_at IS NULL
            """;

    /** Shared personnel master; login accounts are optional independent associations. */
    public interface PersonnelMapper extends PlatformTableMapper<MchPersonnel> {
        /** Parent CAS serializes every employment, account and status maintenance command. */
        @Update("UPDATE mch_personnel SET status=#{status},version=version+1,updated_at=#{at},updated_by=#{actor} "
                + "WHERE tenant_no='MAIN' AND entity_no=#{entity} AND personnel_no=#{personnel} "
                + "AND version=#{expected} AND version<9223372036854775807 AND deleted=0")
        int advanceMaintenance(@Param("entity") String entity, @Param("personnel") String personnel,
                @Param("expected") long expected, @Param("status") String status, @Param("actor") String actor,
                @Param("at") LocalDateTime at);

        /** 关联或解除账号（{@code account} 为空即解除）：与状态维护同一把父行 CAS，版本加一 */
        @Update("UPDATE mch_personnel SET mch_account_no=#{account},account_linked_at=#{linkedAt},version=version+1,"
                + "updated_at=#{at},updated_by=#{actor} "
                + "WHERE tenant_no='MAIN' AND entity_no=#{entity} AND personnel_no=#{personnel} "
                + "AND version=#{expected} AND version<9223372036854775807 AND deleted=0")
        int linkAccount(@Param("entity") String entity, @Param("personnel") String personnel,
                @Param("expected") long expected, @Param("account") String account,
                @Param("linkedAt") LocalDateTime linkedAt, @Param("actor") String actor, @Param("at") LocalDateTime at);

        /** 账号已关联到的别的人员（新库没有账号唯一键，一个账号只关联一个人员靠这里守） */
        @Select("SELECT * FROM mch_personnel WHERE tenant_no='MAIN' AND entity_no=#{entity} "
                + "AND mch_account_no=#{account} AND personnel_no<>#{personnel} AND deleted=0 FOR UPDATE")
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<MchPersonnel> lockAccountLinkedElsewhere(@Param("entity") String entity, @Param("account") String account,
                @Param("personnel") String personnel);

        /**
         * Effective joins preserve every candidate so overlapping assignments fail closed at the owner.
         * 关联在人员行上：关联版本取人员的 version，关联号取人员号（Q4）。
         */
        @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER, readOnly = true,
                isolation = Isolation.REPEATABLE_READ)
        default List<OperatorPersonnelFactRow> selectCurrentOperatorPersonnel(String tenantNo, String entityNo,
                String storeNo, String accountNo, LocalDateTime at) {
            var scope = new ResourceCommandScopeRow(tenantNo, entityNo, storeNo);
            return activeStore(scope) == 1 ? selectCurrentOperatorPersonnel(scope, accountNo, at) : List.of();
        }

        @Select(ACTIVE_PERSONNEL_STORE)
        int activeStore(@Param("scope") ResourceCommandScopeRow scope);

        @Select("""
                SELECT p.personnel_no,a.assignment_no,p.version AS personnel_revision,
                  a.version AS assignment_revision,p.version AS link_revision,a.valid_from,a.valid_to,
                  p.personnel_no AS link_no
                FROM mch_personnel p
                JOIN mch_personnel_store a ON a.tenant_no=p.tenant_no AND a.entity_no=p.entity_no
                  AND a.personnel_no=p.personnel_no
                  AND CAST(a.tenant_no AS BINARY(256))=CAST(p.tenant_no AS BINARY(256))
                  AND CAST(a.entity_no AS BINARY(256))=CAST(p.entity_no AS BINARY(256))
                  AND CAST(a.personnel_no AS BINARY(256))=CAST(p.personnel_no AS BINARY(256))
                WHERE p.tenant_no=#{scope.tenantNo} AND p.entity_no=#{scope.entityNo} AND a.store_no=#{scope.storeNo}
                  AND CAST(p.tenant_no AS BINARY(256))=CAST(#{scope.tenantNo} AS BINARY(256))
                  AND CAST(p.entity_no AS BINARY(256))=CAST(#{scope.entityNo} AS BINARY(256))
                  AND CAST(a.store_no AS BINARY(256))=CAST(#{scope.storeNo} AS BINARY(256))
                  AND CAST(p.mch_account_no AS BINARY(256))=CAST(#{accountNo} AS BINARY(256))
                  AND p.deleted=0 AND a.deleted=0 AND p.status='ACTIVE' AND a.status='ACTIVE'
                  AND a.valid_from<=#{at} AND (a.valid_to IS NULL OR #{at}<a.valid_to)
                LIMIT 2
                """)
        List<OperatorPersonnelFactRow> selectCurrentOperatorPersonnel(@Param("scope") ResourceCommandScopeRow scope,
                @Param("accountNo") String accountNo, @Param("at") LocalDateTime at);

        /** 人员维护先锁人员行。 */
        @Select("""
                SELECT * FROM mch_personnel WHERE tenant_no=#{scope.tenantNo} AND entity_no=#{scope.entityNo}
                  AND personnel_no=#{personnelNo} AND deleted=0 FOR UPDATE
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        MchPersonnel lockScopedPersonnel(@Param("scope") ResourceCommandScopeRow scope,
                @Param("personnelNo") String personnelNo);

    }

    /** Bounded effective employment projection; overlapping rows remain visible for explicit ambiguity rejection. */
    public interface PersonnelStoreMapper extends PlatformTableMapper<MchPersonnelStore> {
        /** Canonical parent identity and all effective employments let the owner reject ambiguity. */
        @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER, readOnly = true,
                isolation = Isolation.REPEATABLE_READ)
        default List<PersonnelAssignmentFactRow> selectEffectiveAssignments(String tenantNo, String entityNo,
                String storeNo, Set<String> personnelNos, LocalDateTime at) {
            var scope = new ResourceCommandScopeRow(tenantNo, entityNo, storeNo);
            return activeStore(scope) == 1 ? selectEffectiveAssignments(scope, personnelNos, at) : List.of();
        }

        @Select(ACTIVE_PERSONNEL_STORE)
        int activeStore(@Param("scope") ResourceCommandScopeRow scope);

        @Select("""
                <script>
                SELECT a.assignment_no, p.personnel_no, p.name AS display_name, a.level_code,
                a.public_visible, a.sort_order, a.valid_from, a.valid_to
                FROM mch_personnel_store a
                JOIN mch_personnel p ON p.tenant_no=a.tenant_no AND p.entity_no=a.entity_no
                AND p.personnel_no=a.personnel_no
                WHERE a.tenant_no=#{scope.tenantNo} AND a.entity_no=#{scope.entityNo} AND a.store_no=#{scope.storeNo}
                AND a.deleted=0 AND p.deleted=0 AND a.status='ACTIVE' AND p.status='ACTIVE'
                AND a.valid_from &lt;= #{at} AND (a.valid_to IS NULL OR a.valid_to>#{at})
                AND a.personnel_no IN
                <foreach collection="personnelNos" item="person" open="(" separator="," close=")">#{person}</foreach>
                ORDER BY a.sort_order, a.personnel_no, a.assignment_no LIMIT 201
                </script>
                """)
        List<PersonnelAssignmentFactRow> selectEffectiveAssignments(@Param("scope") ResourceCommandScopeRow scope,
                @Param("personnelNos") Set<String> personnelNos, @Param("at") LocalDateTime at);

        /** 预约资源的应用层联表用（StaffEmploymentFactsPort）：未删人员的未删任职与区间相交，状态原样带出。 */
        @Select("""
                <script>
                SELECT p.personnel_no, p.status AS personnel_status, a.assignment_no, a.store_no, a.status,
                a.public_visible, a.valid_from, a.valid_to
                FROM mch_personnel_store a
                JOIN mch_personnel p ON p.tenant_no=a.tenant_no AND p.entity_no=a.entity_no
                AND p.personnel_no=a.personnel_no
                WHERE a.tenant_no=#{tenantNo} AND a.entity_no=#{entityNo} AND a.deleted=0 AND p.deleted=0
                <if test="from != null">AND (a.valid_to IS NULL OR a.valid_to &gt; #{from})</if>
                <if test="until != null">AND a.valid_from &lt; #{until}</if>
                AND a.store_no IN
                <foreach collection="storeNos" item="store" open="(" separator="," close=")">#{store}</foreach>
                AND a.personnel_no IN
                <foreach collection="personnelNos" item="person" open="(" separator="," close=")">#{person}</foreach>
                ORDER BY a.personnel_no, a.assignment_no LIMIT 5001
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<EmploymentFactRow> selectEmployments(@Param("tenantNo") String tenantNo,
                @Param("entityNo") String entityNo, @Param("personnelNos") Set<String> personnelNos,
                @Param("storeNos") Set<String> storeNos, @Param("from") LocalDateTime from,
                @Param("until") LocalDateTime until);
    }

    /** Batch positions only for the already authorized employment rows in the same snapshot. */
    public interface PersonnelPositionMapper extends PlatformTableMapper<MchPersonnelPosition> {
        /** Read only authorized assignment IDs; the parent supplies the stable grouping identity. */
        @Select("""
                <script>
                SELECT a.assignment_no, p.position_code FROM mch_personnel_position p
                JOIN mch_personnel_store a ON a.tenant_no=p.tenant_no AND a.entity_no=p.entity_no
                AND a.assignment_no=p.assignment_no
                WHERE p.tenant_no=#{tenantNo} AND p.entity_no=#{entityNo} AND a.store_no=#{storeNo}
                AND p.deleted=0 AND a.deleted=0 AND p.status='ACTIVE' AND a.status='ACTIVE'
                AND p.assignment_no IN
                <foreach collection="assignmentNos" item="assignment" open="(" separator="," close=")">
                #{assignment}</foreach>
                ORDER BY p.assignment_no, p.position_code LIMIT 2001
                </script>
                """)
        List<PersonnelPositionFactRow> selectByAssignments(@Param("tenantNo") String tenantNo,
                @Param("entityNo") String entityNo, @Param("storeNo") String storeNo,
                @Param("assignmentNos") List<String> assignmentNos);
    }






}
