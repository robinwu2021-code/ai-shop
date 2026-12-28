package ai.neargo.shop.merchant.mapper;

import ai.neargo.shop.common.config.PlatformSqlMapper;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 运营端连锁 / 品牌只读查询（n_base 四域 WP7，09 §7）。
 *
 * <p>走 MyBatis 而不是 JdbcTemplate，是为了经过数据域拦截器：{@code mch_chain} 按连锁主体、{@code mch_store}
 * 按门店主体登记了 MERCHANT 维度，配了「只看某商家」的运营在这里同样只看得到域内的连锁与成员门店。
 * 结果用列别名的小写 Map，免得记录类按列序构造时类型对不上。
 */
@Mapper
public interface OpsChainMapper extends PlatformSqlMapper {

    String CHAIN_COLUMNS = """
            c.chain_no AS chain_no, c.name AS name, c.management_no AS management_no, g.name AS management_name,
            c.brand_no AS brand_no, c.entity_no AS entity_no,
            c.status AS status, c.stored_value_status AS stored_value_status, c.version AS version,
            (SELECT COUNT(*) FROM mch_chain_store m WHERE m.tenant_no = c.tenant_no AND m.chain_no = c.chain_no
               AND m.status = 'ACTIVE' AND m.deleted = 0) AS store_count
            """;

    String CHAIN_FROM = """
            FROM mch_chain c
            LEFT JOIN mch_group g ON g.tenant_no = c.tenant_no AND g.management_no = c.management_no AND g.deleted = 0
            """;

    /** 仅为本页可见连锁补读展示名，保留二次查询的主体权限过滤。 */
    @Select("""
            <script>
            SELECT c.chain_no AS chain_no, b.name AS brand_name, e.name AS entity_name
              FROM mch_chain c
              LEFT JOIN mch_brand b ON b.tenant_no=c.tenant_no AND b.brand_no=c.brand_no AND b.deleted=0
              LEFT JOIN mch_entity e ON e.tenant_no=c.tenant_no AND e.entity_no=c.entity_no AND e.deleted=0
             WHERE c.tenant_no='MAIN' AND c.deleted=0 AND c.chain_no IN
                <foreach collection="keys" item="key" open="(" separator="," close=")">#{key}</foreach>
            </script>
            """)
    List<Map<String, Object>> displayNames(@Param("keys") Collection<String> keys);

    String CHAIN_WHERE = """
            WHERE c.tenant_no = 'MAIN' AND c.deleted = 0
            <if test="q.keyword != null"> AND (c.name LIKE CONCAT('%', #{q.keyword}, '%') OR c.chain_no = #{q.keyword})</if>
            <if test="q.managementNo != null"> AND c.management_no = #{q.managementNo}</if>
            <if test="q.brandNo != null"> AND c.brand_no = #{q.brandNo}</if>
            <if test="q.status != null"> AND c.status = #{q.status}</if>
            """;

    /** 列表筛选；各项为空 = 不按这一项筛 */
    record ChainQuery(String keyword, String managementNo, String brandNo, String status) {
    }

    @Select("<script>SELECT " + CHAIN_COLUMNS + CHAIN_FROM + CHAIN_WHERE
            + " ORDER BY c.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<Map<String, Object>> chains(@Param("q") ChainQuery q, @Param("limit") long limit, @Param("offset") long offset);

    @Select("<script>SELECT COUNT(*) FROM mch_chain c " + CHAIN_WHERE + "</script>")
    long countChains(@Param("q") ChainQuery q);

    @Select("SELECT " + CHAIN_COLUMNS + CHAIN_FROM
            + " WHERE c.tenant_no = 'MAIN' AND c.chain_no = #{chainNo} AND c.deleted = 0 LIMIT 1")
    Map<String, Object> chain(@Param("chainNo") String chainNo);

    /** 生效中与待确认的结算指定，新版本在前 */
    @Select("""
            SELECT d.designation_no AS designation_no, d.entity_no AS entity_no, e.name AS entity_name,
                   d.version_index AS version_index, d.status AS status, d.effective_at AS effective_at
              FROM mch_settlement_designation d
              LEFT JOIN mch_entity e ON e.tenant_no = d.tenant_no AND e.entity_no = d.entity_no AND e.deleted = 0
             WHERE d.tenant_no = 'MAIN' AND d.subject_type = 'CHAIN' AND d.subject_no = #{chainNo}
               AND d.status IN ('ACTIVE', 'DRAFT') AND d.deleted = 0
             ORDER BY d.version_index DESC
            """)
    List<Map<String, Object>> designations(@Param("chainNo") String chainNo);

    /** 成员门店：门店可见性由 {@code mch_store} 的数据域裁；直营 / 加盟要的门店主体集团一起取 */
    @Select("""
            SELECT s.store_no AS store_no, s.name AS name, s.entity_no AS entity_no, e.name AS entity_name,
                   e.management_no AS entity_management_no, s.status AS status, s.business_state AS business_state,
                   s.pause_reason AS pause_reason, s.offline_violation_no AS offline_violation_no,
                   s.plan_suspended AS plan_suspended, s.accepting_orders AS accepting_orders,
                   m.effective_from AS joined_at
              FROM mch_chain_store m
              JOIN mch_store s ON s.tenant_no = m.tenant_no AND s.store_no = m.store_no AND s.deleted = 0
              LEFT JOIN mch_entity e ON e.tenant_no = s.tenant_no AND e.entity_no = s.entity_no AND e.deleted = 0
             WHERE m.tenant_no = 'MAIN' AND m.chain_no = #{chainNo} AND m.status = 'ACTIVE' AND m.deleted = 0
             ORDER BY m.effective_from, s.store_no
             LIMIT 1000
            """)
    List<Map<String, Object>> members(@Param("chainNo") String chainNo);

    /**
     * 一批门店各自生效中的连锁（与 {@code StoreChainPortImpl#chainOf} 同一口径：成员 ACTIVE、连锁 ACTIVE），
     * 门店列表按页批取，不逐行调端口。门店号来自已过数据域的门店列表。
     */
    @Select("""
            <script>
            SELECT m.store_no AS store_no, c.chain_no AS chain_no, c.name AS chain_name, c.brand_no AS brand_no,
                   c.management_no AS management_no, c.entity_no AS chain_entity_no, s.entity_no AS store_entity_no,
                   c.scope_revision AS scope_revision
              FROM mch_chain_store m
              JOIN mch_chain c ON c.tenant_no = m.tenant_no AND c.chain_no = m.chain_no AND c.status = 'ACTIVE' AND c.deleted = 0
              JOIN mch_store s ON s.tenant_no = m.tenant_no AND s.store_no = m.store_no AND s.deleted = 0
             WHERE m.tenant_no = 'MAIN' AND m.status = 'ACTIVE' AND m.deleted = 0
               AND m.store_no IN <foreach collection="storeNos" item="s" open="(" separator="," close=")">#{s}</foreach>
            </script>
            """)
    List<Map<String, Object>> chainsOfStores(@Param("storeNos") Collection<String> storeNos);

    @Select("""
            <script>
            SELECT s.store_no AS store_no, e.management_no AS store_management_no
              FROM mch_store s
              LEFT JOIN mch_entity e ON e.tenant_no=s.tenant_no AND e.entity_no=s.entity_no AND e.deleted=0
             WHERE s.tenant_no='MAIN' AND s.deleted=0 AND s.store_no IN
                <foreach collection="keys" item="key" open="(" separator="," close=")">#{key}</foreach>
            </script>
            """)
    List<Map<String, Object>> storeGroups(@Param("keys") Collection<String> keys);

    /** 连锁生效中成员的门店号（门店列表按连锁筛用） */
    @Select("""
            SELECT m.store_no FROM mch_chain_store m
             WHERE m.tenant_no = 'MAIN' AND m.chain_no = #{chainNo} AND m.status = 'ACTIVE' AND m.deleted = 0
            """)
    List<String> memberStoreNos(@Param("chainNo") String chainNo);

    String BRAND_WHERE = """
            WHERE b.tenant_no = 'MAIN' AND b.deleted = 0
            <if test="keyword != null"> AND (b.name LIKE CONCAT('%', #{keyword}, '%') OR b.brand_no = #{keyword})</if>
            <if test="managementNo != null"> AND b.management_no = #{managementNo}</if>
            """;

    @Select("<script>SELECT b.brand_no AS brand_no, b.name AS name, b.management_no AS management_no,"
            + " g.name AS management_name, b.legal_entity_no AS trademark_holder_entity_no, b.status AS status,"
            + " (SELECT COUNT(*) FROM mch_chain c WHERE c.tenant_no = b.tenant_no AND c.brand_no = b.brand_no"
            + "    AND c.deleted = 0) AS chain_count"
            + " FROM mch_brand b"
            + " LEFT JOIN mch_group g ON g.tenant_no = b.tenant_no AND g.management_no = b.management_no AND g.deleted = 0 "
            + BRAND_WHERE + " ORDER BY b.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<Map<String, Object>> brands(@Param("keyword") String keyword, @Param("managementNo") String managementNo,
                                     @Param("limit") long limit, @Param("offset") long offset);

    @Select("<script>SELECT COUNT(*) FROM mch_brand b " + BRAND_WHERE + "</script>")
    long countBrands(@Param("keyword") String keyword, @Param("managementNo") String managementNo);
}
