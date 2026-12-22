package ai.neargo.shop.member.mapper;

import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.entity.MbrMemberSource;
import ai.neargo.shop.spi.org.ScopeCodes;
import ai.neargo.shop.spi.org.ScopeRef;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

/**
 * {@code mbr_member} 查询条件的唯一入口：一行是一个人在一个范围（主体、品牌、门店）里的会员身份，
 * 所以每条查询都得先说清要哪个范围的行。
 *
 * <p>别处不许自己起 {@code Wrappers.<MbrMember>lambdaQuery()} —— 漏一处范围条件，
 * 品牌行、门店行就会混进主体的会员名单和人数里（守卫 {@code MemberScopeConditionTest}）。
 */
public final class MemberRows {

    /** 主体范围的存储编码，等于 {@code ScopeCodes.encode(ScopeType.ENTITY)}；写成常量是为了能进注解 SQL */
    public static final String ENTITY = "ENTITY";

    /** 手写 SQL 用的主体范围条件；表有别名时前面自己加 {@code m.} */
    public static final String ENTITY_SQL = "scope_type = '" + ENTITY + "'";

    /** 手写 SQL 列来源时的条件：退款冲减也记在来源台账里，但不是来源。前面自己加别名 */
    public static final String REAL_SOURCE_SQL = "source_type NOT IN ('" + MbrMemberSource.REFUND + "', '"
            + MbrMemberSource.ORDER_VOID + "')";

    private MemberRows() {
    }

    /** 一家主体的会员：名单、人数、分层、受众 */
    public static LambdaQueryWrapper<MbrMember> ofEntity(String entityNo) {
        return entityRows().eq(MbrMember::getEntityNo, entityNo);
    }

    /** 不限主体的主体口径：运营端、定级任务、按人列出各家会员卡 */
    public static LambdaQueryWrapper<MbrMember> entityRows() {
        return Wrappers.<MbrMember>lambdaQuery().eq(MbrMember::getScopeType, ENTITY);
    }

    /** 一个范围里的会员（品牌、门店，也可以是主体） */
    public static LambdaQueryWrapper<MbrMember> ofScope(ScopeRef scope) {
        return Wrappers.<MbrMember>lambdaQuery()
                .eq(MbrMember::getScopeType, ScopeCodes.encode(scope.type()))
                .eq(MbrMember::getScopeNo, scope.no());
    }

    /** 确实要跨范围的：按会员号定位一行、一个人各范围的线索一起转正。调用点要登记 */
    public static LambdaQueryWrapper<MbrMember> everyScope() {
        return Wrappers.<MbrMember>lambdaQuery();
    }

    public static LambdaUpdateWrapper<MbrMember> updateOfEntity(String entityNo) {
        return Wrappers.<MbrMember>lambdaUpdate()
                .eq(MbrMember::getScopeType, ENTITY)
                .eq(MbrMember::getEntityNo, entityNo);
    }

    /** 更新条件已经定到一行（主键或会员号）时用。调用点要登记 */
    public static LambdaUpdateWrapper<MbrMember> updateEveryScope() {
        return Wrappers.<MbrMember>lambdaUpdate();
    }

    /** 有主体会员的主体号，去重 */
    public static Wrapper<MbrMember> entityNos() {
        return new QueryWrapper<MbrMember>().select("DISTINCT entity_no").eq("scope_type", ENTITY);
    }
}
