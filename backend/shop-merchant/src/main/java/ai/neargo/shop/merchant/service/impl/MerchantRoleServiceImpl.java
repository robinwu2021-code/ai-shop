package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.dto.RoleVO;
import ai.neargo.shop.merchant.entity.MchRole;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchRoleMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.service.MerchantRoleService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** {@link MerchantRoleService} 实现。 */
@Service
public class MerchantRoleServiceImpl implements MerchantRoleService {

    private final MchRoleMapper roleMapper;
    private final StoreRoleGrants grantMapper;
    private final MchStoreMapper storeMapper;
    private final StaffAuditLogger audit;
    private final RolePointStore points;

    public MerchantRoleServiceImpl(MchRoleMapper roleMapper, StoreRoleGrants grantMapper,
                                   MchStoreMapper storeMapper, StaffAuditLogger audit, RolePointStore points) {
        this.points = points;
        this.roleMapper = roleMapper;
        this.grantMapper = grantMapper;
        this.storeMapper = storeMapper;
        this.audit = audit;
    }

    @Override
    public List<RoleVO> list(String merchantNo) {
        Map<String, Long> usage = usageOf(merchantNo);
        List<MchRole> roles = rolesOf(merchantNo);
        Map<RolePointStore.Key, Set<String>> codes = points.ofRoles(roles);
        return roles.stream()
                .map(r -> toVO(r, codes.getOrDefault(new RolePointStore.Key(r.getEntityNo(), r.getRoleCode()), Set.of()),
                        usage.getOrDefault(r.getRoleCode(), 0L).intValue()))
                .toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public RoleVO create(String merchantNo, String name, List<String> perms) {
        String clean = requireName(name);
        Set<String> codes = requirePerms(perms);

        MchRole r = new MchRole();
        r.setEntityNo(merchantNo);
        r.setRoleCode(BizKey.next(BizKey.MERCHANT_ROLE));
        r.setName(clean);
        r.setBuiltin(false);
        DataScopeContext.executeWithoutScope(() -> roleMapper.insert(r));
        points.replaceAfterRoleWrite(merchantNo, r.getRoleCode(), sorted(codes));

        audit.role(merchantNo, StaffAuditLogger.ROLE_CREATE,
                r.getRoleCode(), "新建角色「" + clean + "」：" + labels(codes));
        return toVO(r, codes, 0);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public RoleVO update(String merchantNo, String roleCode, String name, List<String> perms) {
        MchRole r = requireCustom(merchantNo, roleCode);
        String clean = requireName(name);
        Set<String> codes = requirePerms(perms);

        /*
         * **改权限影响的是所有持有者，而且下一个请求就生效**（见 BizContext.can 的说明）。
         * 所以这条日志要写清楚改成了什么 —— 事后问「他怎么突然能改价了」，
         * 答案就在这一行里。
         */
        String oldName = r.getName();
        String before = labels(points.of(r.getEntityNo(), roleCode));
        r.setName(clean);
        updateVersion(r);
        points.replaceAfterRoleWrite(r.getEntityNo(), roleCode, sorted(codes));

        audit.role(merchantNo, StaffAuditLogger.ROLE_UPDATE, roleCode,
                "角色「" + oldName + "」→「" + clean + "」权限：" + before + " → " + labels(codes));
        return toVO(r, codes, usageOf(merchantNo).getOrDefault(roleCode, 0L).intValue());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void delete(String merchantNo, String roleCode) {
        MchRole r = requireCustom(merchantNo, roleCode);
        long inUse = usageOf(merchantNo).getOrDefault(roleCode, 0L);
        if (inUse > 0 || grantMapper.hasReferences(merchantNo, roleCode)) {
            /*
             * 还有人持有 —— 删掉的后果是那些人的权限凭空消失，
             * 而他们只会看到「昨天还能做的事今天点不动了」。
             * 专用码而不是 BAD_REQUEST：端上要据此说清「还有 N 人在用」（409，09 §6）。
             * 「在用」= 本主体门店上仍生效的 STORE 级角色授权（mch_grant）。
             */
            throw BizException.of(ErrorCode.CONFLICT);
        }
        DataScopeContext.executeWithoutScope(() -> roleMapper.deleteById(r.getId()));
        points.delete(r.getEntityNo(), roleCode);
        audit.role(merchantNo, StaffAuditLogger.ROLE_DELETE, roleCode,
                "删除角色「" + r.getName() + "」");
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public RoleVO updateBuiltinPoints(String roleCode, List<String> perms) {
        if (BizPerms.OWNER.equals(roleCode)) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        MchRole r = DataScopeContext.executeWithoutScope(() ->
                roleMapper.selectOne(Wrappers.<MchRole>lambdaQuery()
                        .eq(MchRole::getEntityNo, MchRole.BUILTIN_ENTITY)
                        .eq(MchRole::getRoleCode, roleCode).last("limit 1 for update")));
        if (r == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        // 与自定义角色同一道边界：管人的码与通配授不出去，认不出的码拒收
        // 编辑预置角色只替换可编辑点。不可下放的既有点不能因表单未提交而丢失。
        var fixed = new java.util.HashSet<>(points.of(MchRole.BUILTIN_ENTITY, roleCode));
        fixed.retainAll(Set.of(BizPerms.INVOICE_SETUP, BizPerms.STAFF_PWD_RESET, BizPerms.DELIVERY_SELF));
        var editable = perms == null ? null : perms.stream().filter(code -> !fixed.contains(code)).toList();
        var codes = new java.util.HashSet<>(requirePerms(editable));
        codes.addAll(fixed);
        updateVersion(r);
        points.replaceAfterRoleWrite(MchRole.BUILTIN_ENTITY, roleCode, sorted(codes));
        return toVO(r, codes, 0);
    }

    // 角色行与权限明细在同一事务提交。乐观锁失败时不能继续替换权限。
    private void updateVersion(MchRole role) {
        int updated = DataScopeContext.executeWithoutScope(() -> roleMapper.updateById(role));
        if (updated != 1) throw BizException.of(ErrorCode.CONFLICT);
    }

    @Override
    public BuiltinRoles builtinRoles() {
        // 只读平台预置行（entity_no='*'），不属于任何商家
        List<MchRole> roles = roleMapper.selectList(Wrappers.<MchRole>lambdaQuery()
                .eq(MchRole::getEntityNo, MchRole.BUILTIN_ENTITY)
                .ne(MchRole::getRoleCode, BizPerms.OWNER)
                .orderByAsc(MchRole::getId));
        Map<RolePointStore.Key, Set<String>> codes = points.ofRoles(roles);
        List<RoleVO> vos = roles.stream()
                .map(r -> toVO(r, codes.getOrDefault(new RolePointStore.Key(r.getEntityNo(), r.getRoleCode()), Set.of()), 0))
                .toList();
        List<Point> assignable = BizPerms.assignableCodes().stream().sorted()
                .map(c -> new Point(c, BizPerms.LABELS.getOrDefault(c, c))).toList();
        return new BuiltinRoles(vos, assignable);
    }

    // ---------------------------------------------------------------- 校验

    /**
     * <b>这三条是整个自定义角色能不能放开的前提。</b>
     *
     * <p>界面上 {@code biz:store:admin} 根本不出现（见 {@code BizPerms.assignableCodes}），
     * 这里再挡一次 —— 界面那道是体验，<b>这道才是边界</b>：
     * 端点是公开的，绕过界面直接发一个带它的请求是最容易想到的事。
     */
    private static Set<String> requirePerms(List<String> perms) {
        if (perms == null || perms.isEmpty()) {
            // 一个权限都没有的角色是个陷阱：授出去等于没授，而老板以为授了
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        /*
         * JSON 数组里 ["a", null] 是合法输入，而 Set.copyOf 见到 null 元素直接 NPE ——
         * 表现是 500（像系统坏了）而不是 400（你发的东西不对）。
         * 本方法头上自己写着「端点是公开的」，所以这条是真可达的，不是防御性洁癖。
         */
        if (perms.stream().anyMatch(java.util.Objects::isNull)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        Set<String> codes = Set.copyOf(perms);
        if (codes.contains(BizPerms.STORE_ADMIN) || codes.contains("*")) {
            /*
             * **不是 70006**。70006 的文案是「你在这家店的角色没有——让店主给你加个角色」，
             * 而发这个请求的人就是店主，他有权建角色 —— 被拒的是那个码本身。
             * 而且 70006 的文案带 `{0}`（缺的那个权限名），这里没有参数可传，
             * 于是界面上直接显示占位符 `{0}`（2026-08-15 e2e 实测到）。
             */
            throw BizException.of(ErrorCode.ROLE_PERM_NOT_ASSIGNABLE);
        }
        if (!BizPerms.assignableCodes().containsAll(codes)) {
            // 认不出的码：手滑写错存进去不会报错，只会让那个角色少一样能力
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return codes;
    }

    private static String requireName(String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty() || clean.length() > 16 || Set.of("店主", "老板", "老闆").contains(clean)
                || "OWNER".equalsIgnoreCase(clean)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return clean;
    }

    /**
     * 取一个可改的角色。
     *
     * <p><b>查询范围包含预置角色</b>（{@code '*'}），就为了能给出**准确的拒绝理由**：
     * 「MANAGER 是平台预置的，改不了」和「没有这个角色」是两回事，
     * 而端上要据此说不同的话 —— 前者应该引导他「复制为自定义角色」。
     * 只查自己家的话，改预置角色会得到 404「没有这个角色」，
     * 而他明明在列表里看得见它。
     */
    private MchRole requireCustom(String merchantNo, String roleCode) {
        MchRole r = DataScopeContext.executeWithoutScope(() ->
                roleMapper.selectOne(Wrappers.<MchRole>lambdaQuery()
                        .in(MchRole::getEntityNo, grantMapper.roleOwners(merchantNo))
                        .eq(MchRole::getRoleCode, roleCode).last("limit 1 for update")));
        if (r == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (Boolean.TRUE.equals(r.getBuiltin()) || MchRole.BUILTIN_ENTITY.equals(r.getEntityNo())) {
            // 预置角色对商家只读（403，09 §6）—— 要改先复制一份，改的是他自己的副本；预置角色由运营维护
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        return r;
    }

    // ---------------------------------------------------------------- 内部

    /** 预置（{@code '*'}）+ 本商家自定义。**少查任何一半都表现为「权限突然变少」** */
    private List<MchRole> rolesOf(String merchantNo) {
        return DataScopeContext.executeWithoutScope(() ->
                roleMapper.selectList(Wrappers.<MchRole>lambdaQuery()
                        .in(MchRole::getEntityNo, grantMapper.roleOwners(merchantNo))
                        .orderByDesc(MchRole::getBuiltin)
                        .orderByAsc(MchRole::getId)));
    }

    /** 角色码 → 本商家有几个人持有（按授权行数去重到人）。预置角色各家共用，必须限定在本商家的门店上。 */
    private Map<String, Long> usageOf(String merchantNo) {
        List<String> storeNos = DataScopeContext.executeWithoutScope(() ->
                storeMapper.selectList(Wrappers.<MchStore>lambdaQuery()
                        .select(MchStore::getStoreNo)
                        .eq(MchStore::getEntityNo, merchantNo)))
                .stream().map(MchStore::getStoreNo).toList();
        if (storeNos.isEmpty()) {
            return Map.of();
        }
        List<StoreRoleGrants.StoreRole> grants = grantMapper.ofStores(storeNos);
        return grants.stream().collect(Collectors.groupingBy(StoreRoleGrants.StoreRole::role,
                Collectors.mapping(StoreRoleGrants.StoreRole::accountNo,
                        Collectors.collectingAndThen(Collectors.toSet(), s -> (long) s.size()))));
    }

    private static RoleVO toVO(MchRole r, Set<String> perms, int usedBy) {
        List<String> codes = perms.stream().sorted().toList();
        boolean builtin = Boolean.TRUE.equals(r.getBuiltin());
        return new RoleVO(r.getRoleCode(), builtin ? PlatformRoleNames.shown(r.getRoleCode(), r.getName()) : r.getName(), builtin,
                codes, codes.stream().map(c -> BizPerms.LABELS.getOrDefault(c, c)).toList(),
                usedBy);
    }

    private static String labels(Set<String> codes) {
        return codes.stream().map(c -> BizPerms.LABELS.getOrDefault(c, c))
                .sorted().collect(Collectors.joining("、"));
    }

    /** 按码排序后写入：读回来的顺序稳定 */
    private static Set<String> sorted(Set<String> codes) {
        return new java.util.TreeSet<>(codes);
    }
}
