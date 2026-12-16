package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 员工编号（19 号方案 §3.3、§12.6–12.7）：老板固定 {@value #OWNER_CODE}；员工从 1002 起，取主体内现有纯数字编号的最大值 + 1。
 *
 * <p>分配前先锁 {@code mch_entity} 行（同一主体并发加员工排队），{@code uk(entity_no, employee_code)} 兜底。
 * 停用员工的编号保留、不回收。不用 {@code sys_sequence}：每主体一个序列名超长，而且编号允许手动改。
 */
@Component
public class EmployeeCodes {

    private static final Logger log = LoggerFactory.getLogger(EmployeeCodes.class);

    public static final String OWNER_CODE = "1001";
    static final long MAX = 99_999_999L;
    private static final String CODE_SHAPE = "[0-9]{4,8}";
    /** 系统调整编号时写进员工变更记录的说明（12.7 第 1 步） */
    static final String ADJUSTED = "系統調整員工編號";

    private final JdbcTemplate jdbc;
    private final StaffAuditLogger audit;

    public EmployeeCodes(@Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate jdbc,
                         StaffAuditLogger audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /** 手动给员工编号的校验：4–8 位数字；1001 留给老板（10400 EMPLOYEE_CODE_RESERVED）。 */
    public static void requireAssignable(String code) {
        if (code == null || !code.matches(CODE_SHAPE)) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (OWNER_CODE.equals(code)) throw reserved();
    }

    public static BizException reserved() {
        return new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", "EMPLOYEE_CODE_RESERVED"));
    }

    public static BizException taken() {
        return new BizDetailedException(ErrorCode.CONFLICT, Map.of("reason", "EMPLOYEE_CODE_TAKEN"));
    }

    /** 加员工页的默认编号（A9）：只是建议，不占号、不加锁；真正分配在加员工时锁主体后完成。 */
    public String suggest(String entityNo) {
        return nextFree(codesOf(entityNo));
    }

    /** 下一个员工编号。调用方须已在平台事务里；这里锁主体行，同一主体的并发分配排队。 */
    public String next(String entityNo) {
        lockEntity(entityNo);
        return nextFree(codesOf(entityNo));
    }

    /**
     * 12.7 第 1、3 步，一个主体一个事务（补偿任务与转让老板共用）：
     * 老板不是 1001 时，先把占用 1001 的员工挪到「最大值 + 1」并记员工变更，再把老板改成 1001；
     * 多于一个老板行不处理、记 ERROR；在职员工没有编号的按建档先后补发。
     *
     * @return 本次改了几行
     */
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public int normalize(String entityNo) {
        lockEntity(entityNo);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT mch_account_no, is_owner, status, employee_code"
                + " FROM mch_account WHERE entity_no=? AND deleted=0 ORDER BY created_at, id FOR UPDATE", entityNo);
        List<Map<String, Object>> owners = rows.stream().filter(EmployeeCodes::isOwner).toList();
        int changed = 0;
        if (owners.size() > 1) {
            log.error("[employee-code] 主体 {} 有 {} 个老板行，数据异常，不处理老板编号", entityNo, owners.size());
        } else if (owners.size() == 1 && !OWNER_CODE.equals(owners.getFirst().get("employee_code"))) {
            for (var holder : rows) {
                if (!isOwner(holder) && OWNER_CODE.equals(holder.get("employee_code"))) {
                    String moved = nextFree(codesOf(entityNo));
                    changed += setCode((String) holder.get("mch_account_no"), moved);
                    audit.staff(entityNo, (String) holder.get("mch_account_no"), StaffAuditLogger.STAFF_PHONE_CHANGE,
                            null, null, ADJUSTED + " " + OWNER_CODE + " → " + moved);
                }
            }
            changed += setCode((String) owners.getFirst().get("mch_account_no"), OWNER_CODE);
        }
        for (var row : rows) {
            if (!isOwner(row) && "ACTIVE".equals(row.get("status")) && row.get("employee_code") == null) {
                changed += setCode((String) row.get("mch_account_no"), nextFree(codesOf(entityNo)));
            }
        }
        return changed;
    }

    /** 还有待处理的主体：老板不是 1001、非老板占着 1001、在职员工没编号。补偿任务每轮取一批。 */
    public List<String> entitiesToNormalize(int limit) {
        return jdbc.queryForList("SELECT DISTINCT entity_no FROM mch_account WHERE deleted=0 AND entity_no IS NOT NULL AND ("
                + " (is_owner=1 AND (employee_code IS NULL OR employee_code<>'" + OWNER_CODE + "'))"
                + " OR (is_owner=0 AND employee_code='" + OWNER_CODE + "')"
                + " OR (is_owner=0 AND status='ACTIVE' AND employee_code IS NULL)) ORDER BY entity_no LIMIT " + limit,
                String.class);
    }

    private int setCode(String accountNo, String code) {
        return jdbc.update("UPDATE mch_account SET employee_code=?, updated_at=CURRENT_TIMESTAMP, version=version+1"
                + " WHERE mch_account_no=? AND deleted=0", code, accountNo);
    }

    private void lockEntity(String entityNo) {
        jdbc.queryForList("SELECT entity_no FROM mch_entity WHERE entity_no=? FOR UPDATE", entityNo);
    }

    private List<String> codesOf(String entityNo) {
        return jdbc.queryForList("SELECT employee_code FROM mch_account WHERE entity_no=? AND deleted=0"
                + " AND employee_code IS NOT NULL", String.class, entityNo);
    }

    /** max(1001, 现有最大纯数字编号) + 1；超过 8 位时取 1002 起最小的空号。 */
    static String nextFree(List<String> codes) {
        var used = new TreeSet<Long>();
        for (String c : codes) if (c != null && c.matches(CODE_SHAPE)) used.add(Long.parseLong(c));
        long next = Math.max(Long.parseLong(OWNER_CODE), used.isEmpty() ? 0 : used.last()) + 1;
        if (next <= MAX) return String.valueOf(next);
        for (long n = Long.parseLong(OWNER_CODE) + 1; n <= MAX; n++) if (!used.contains(n)) return String.valueOf(n);
        throw BizException.of(ErrorCode.CONFLICT);
    }

    private static boolean isOwner(Map<String, Object> row) {
        Object v = row.get("is_owner");
        return v instanceof Boolean b ? b : v instanceof Number n && n.intValue() == 1;
    }
}
