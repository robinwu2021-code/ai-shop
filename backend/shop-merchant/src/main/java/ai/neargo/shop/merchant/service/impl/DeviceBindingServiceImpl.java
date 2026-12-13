package ai.neargo.shop.merchant.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.merchant.entity.MchDeviceBinding;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.merchant.mapper.MerchantMappers.DeviceBindingMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.service.DeviceBindingService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.function.Predicate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 设备改绑。读写都解除数据域：设备行与目标门店都可能不在请求进来时的那个主体下（切店本来就是换主体）。
 */
@Service
public class DeviceBindingServiceImpl implements DeviceBindingService {

    private final DeviceBindingMapper bindings;
    private final MchStoreMapper stores;

    public DeviceBindingServiceImpl(DeviceBindingMapper bindings, MchStoreMapper stores) {
        this.bindings = bindings;
        this.stores = stores;
    }

    private static String actor(LoginUser user) {
        return user.subjectKind().name() + ":" + user.userNo();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void bind(LoginUser user, String deviceId, String requestKey, String entityNo, String storeNo) {
        DataScopeContext.executeWithoutScope(() -> {
            MchStore store = stores.selectOne(Wrappers.<MchStore>lambdaQuery()
                    .eq(MchStore::getStoreNo, storeNo).eq(MchStore::getEntityNo, entityNo).last("LIMIT 1"));
            // 只能切到营业中的门店（09-API设计 §4：lifecycle=ACTIVE，现由 mch_store.status 表达）
            if (store == null || !MchStore.ACTIVE.equals(store.getStatus())) throw BizException.of(ErrorCode.CONFLICT);
            MchDeviceBinding row = locked(user.tenantNo(), deviceId);
            if (row != null && requestKey.equals(row.getRequestKey()) && !storeNo.equals(row.getStoreNo()))
                throw BizException.of(ErrorCode.CONFLICT);
            boolean fresh = row == null;
            if (fresh) {
                row = new MchDeviceBinding();
                row.setTenantNo(user.tenantNo());
                row.setDeviceId(deviceId);
            }
            row.setActorNo(actor(user));
            row.setEntityNo(entityNo);
            row.setStoreNo(storeNo);
            row.setStatus(MchDeviceBinding.BOUND);
            row.setRequestKey(requestKey);
            row.setBoundAt(LocalDateTime.now());
            if (fresh) bindings.insert(row);
            else bindings.updateById(row);
            return null;
        });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void unbind(LoginUser user, String deviceId, Predicate<String> mayRelease) {
        DataScopeContext.executeWithoutScope(() -> {
            MchDeviceBinding row = locked(user.tenantNo(), deviceId);
            if (row == null || !MchDeviceBinding.BOUND.equals(row.getStatus())) return null;
            if (!mayRelease.test(row.getStoreNo())) throw BizException.of(ErrorCode.FORBIDDEN);
            // 显式置空：updateById 默认跳过 null 字段
            bindings.update(null, Wrappers.<MchDeviceBinding>lambdaUpdate()
                    .eq(MchDeviceBinding::getId, row.getId())
                    .set(MchDeviceBinding::getStatus, MchDeviceBinding.UNBOUND)
                    .set(MchDeviceBinding::getEntityNo, null)
                    .set(MchDeviceBinding::getStoreNo, null)
                    .set(MchDeviceBinding::getActorNo, actor(user)));
            return null;
        });
    }

    @Override
    public boolean boundTo(String tenantNo, String deviceId, String storeNo) {
        if (deviceId == null || deviceId.isBlank()) return false;
        return DataScopeContext.executeWithoutScope(() -> bindings.selectCount(Wrappers.<MchDeviceBinding>lambdaQuery()
                .eq(MchDeviceBinding::getTenantNo, tenantNo).eq(MchDeviceBinding::getDeviceId, deviceId)
                .eq(MchDeviceBinding::getStatus, MchDeviceBinding.BOUND).eq(MchDeviceBinding::getStoreNo, storeNo)) > 0);
    }

    private MchDeviceBinding locked(String tenantNo, String deviceId) {
        return bindings.selectOne(Wrappers.<MchDeviceBinding>lambdaQuery()
                .eq(MchDeviceBinding::getTenantNo, tenantNo).eq(MchDeviceBinding::getDeviceId, deviceId)
                .last("LIMIT 1 FOR UPDATE"));
    }
}
