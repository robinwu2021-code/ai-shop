package ai.neargo.shop.merchant.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.entity.MchPersonnel;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.PersonnelMapper;
import ai.neargo.shop.spi.user.MerchantStaffPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * {@link MerchantStaffPort} 实现：店主 + 持角色员工 → 会话主体号（站内信、推送、订阅消息都按它投递）。
 * 店主是商家全局登录人号（老板会话 USR 的 userNo），员工是 mch_account_no（员工会话 MCH 的 userNo）。
 *
 * <p>调用方在 Outbox 消费线程里（没有登录上下文），查询一律绕开数据域拦截 ——
 * 这里回答的是「事实上谁在这家店任职」，不是「当前登录者能看到谁」。
 */
@Component
public class MerchantStaffPortImpl implements MerchantStaffPort {

    private final MchAccountMapper accountMapper;
    private final ai.neargo.shop.merchant.service.impl.StoreRoleGrants storeRoleMapper;
    private final PersonnelMapper personnelMapper;
    /** 老板的手机在商家登录人上（mch_account.login_phone 已冻结）；setter 注入，不动构造器 */
    private ai.neargo.shop.merchant.service.MerchantLoginService logins;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLogins(ai.neargo.shop.merchant.service.MerchantLoginService logins) {
        this.logins = logins;
    }

    public MerchantStaffPortImpl(MchAccountMapper accountMapper, ai.neargo.shop.merchant.service.impl.StoreRoleGrants storeRoleMapper,
                                 PersonnelMapper personnelMapper) {
        this.accountMapper = accountMapper;
        this.storeRoleMapper = storeRoleMapper;
        this.personnelMapper = personnelMapper;
    }

    @Override
    public List<String> staffUserNos(String entityNo, Set<String> roles) {
        if (entityNo == null || entityNo.isBlank()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> {
            List<MchAccount> accounts = accountMapper.selectList(Wrappers.<MchAccount>lambdaQuery()
                    .eq(MchAccount::getEntityNo, entityNo)
                    .eq(MchAccount::getStatus, MchAccount.ACTIVE));
            if (accounts.isEmpty()) {
                return List.of();
            }

            // LinkedHashSet：店主排前面（多数通知场景他是唯一收件人），顺带去重 ——
            // 老板同时给自己配了店长角色时不能收到两条
            Set<String> userNos = new LinkedHashSet<>();
            accounts.stream()
                    .filter(a -> Boolean.TRUE.equals(a.getIsOwner()))
                    .map(MchAccount::getLoginNo)
                    .forEach(userNos::add);
            // 老板若也挂了角色，上面已按登录人号收过，这里只收员工行

            if (roles != null && !roles.isEmpty()) {
                List<String> accountNos = accounts.stream()
                        .map(MchAccount::getMchAccountNo).toList();
                Set<String> hit = storeRoleMapper.ofAccounts(accountNos).stream()
                        .filter(r -> roles.contains(r.role()))
                        .map(ai.neargo.shop.merchant.service.impl.StoreRoleGrants.StoreRole::accountNo)
                        .collect(java.util.stream.Collectors.toSet());
                accounts.stream()
                        .filter(a -> hit.contains(a.getMchAccountNo()) && !Boolean.TRUE.equals(a.getIsOwner()))
                        .map(MchAccount::getMchAccountNo)
                        .forEach(userNos::add);
            }
            userNos.remove(null);
            return List.copyOf(userNos);
        });
    }

    @Override
    public List<String> storeStaffUserNos(String entityNo, String storeNo, Set<String> roles) {
        if (entityNo == null || entityNo.isBlank() || storeNo == null || storeNo.isBlank()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> {
            Set<String> hit = storeRoleMapper.ofStores(List.of(storeNo)).stream()
                    .filter(r -> roles.contains(r.role()))
                    .map(ai.neargo.shop.merchant.service.impl.StoreRoleGrants.StoreRole::accountNo)
                    .collect(java.util.stream.Collectors.toSet());
            if (hit.isEmpty()) {
                return List.of();
            }
            return accountMapper.selectList(Wrappers.<MchAccount>lambdaQuery()
                            .eq(MchAccount::getEntityNo, entityNo)
                            .in(MchAccount::getMchAccountNo, hit)
                            .eq(MchAccount::getStatus, MchAccount.ACTIVE)).stream()
                    .filter(a -> !Boolean.TRUE.equals(a.getIsOwner()))
                    .map(MchAccount::getMchAccountNo).distinct().toList();
        });
    }

    @Override
    public List<String> personnelUserNos(String entityNo, Set<String> personnelNos) {
        if (entityNo == null || entityNo.isBlank() || personnelNos.isEmpty()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> {
            List<String> accountNos = personnelMapper.selectList(Wrappers.<MchPersonnel>lambdaQuery()
                            .eq(MchPersonnel::getEntityNo, entityNo)
                            .in(MchPersonnel::getPersonnelNo, personnelNos)
                            .isNotNull(MchPersonnel::getMchAccountNo)).stream()
                    .map(MchPersonnel::getMchAccountNo).toList();
            if (accountNos.isEmpty()) {
                return List.of();
            }
            return accountMapper.selectList(Wrappers.<MchAccount>lambdaQuery()
                            .eq(MchAccount::getEntityNo, entityNo)
                            .in(MchAccount::getMchAccountNo, accountNos)
                            .eq(MchAccount::getStatus, MchAccount.ACTIVE)).stream()
                    .map(a -> Boolean.TRUE.equals(a.getIsOwner()) ? a.getLoginNo() : a.getMchAccountNo())
                    .filter(Objects::nonNull).distinct().toList();
        });
    }

    /**
     * ⚠️ 同样绕开数据域（理由见类注释）。
     *
     * <p>只取 {@code is_owner=1 AND status=ACTIVE} 的那一个 ——
     * 停用的账号不该再收到来单短信。手机取自老板的全局登录人。
     */
    @Override
    public java.util.Optional<String> ownerPhone(String entityNo) {
        if (entityNo == null || entityNo.isBlank()) {
            return java.util.Optional.empty();
        }
        return DataScopeContext.executeWithoutScope(() -> {
            MchAccount owner = accountMapper.selectOne(Wrappers.<MchAccount>lambdaQuery()
                    .eq(MchAccount::getEntityNo, entityNo)
                    .eq(MchAccount::getStatus, MchAccount.ACTIVE)
                    .eq(MchAccount::getIsOwner, true)
                    .last("limit 1"));
            if (owner == null || owner.getLoginNo() == null || logins == null) return java.util.Optional.<String>empty();
            var view = logins.view(owner.getLoginNo());
            // 本地写法：与商家自填的额外号码同一写法才能去重（见 NotificationConsumer#smsOrderPaid）
            return java.util.Optional.ofNullable(view == null ? null : ai.neargo.shop.common.PhoneRegions.local(view.phone()))
                    .filter(p -> !p.isBlank());
        });
    }
}
