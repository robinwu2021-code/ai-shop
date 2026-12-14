package ai.neargo.shop.invoice.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invoice.dto.InvoiceDtos.StoreItemReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.StoreItemVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.StoreSettingsReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.StoreSettingsVO;
import ai.neargo.shop.invoice.entity.IvcStoreItem;
import ai.neargo.shop.invoice.entity.IvcRegimeProfile;
import ai.neargo.shop.invoice.entity.IvcStoreSetting;
import ai.neargo.shop.invoice.gateway.InvoiceFeature;
import ai.neargo.shop.invoice.gateway.InvoiceGateway;
import ai.neargo.shop.invoice.gateway.InvoiceGateways;
import ai.neargo.shop.invoice.mapper.InvoiceMappers.RegimeProfileMapper;
import ai.neargo.shop.invoice.mapper.InvoiceMappers.StoreItemMapper;
import ai.neargo.shop.invoice.mapper.InvoiceMappers.StoreSettingMapper;
import ai.neargo.shop.invoice.service.InvoiceChannelService;
import ai.neargo.shop.invoice.service.InvoiceStoreSetupService;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import ai.neargo.shop.spi.invoice.InvoicePort.StoreSettings;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link InvoiceStoreSetupService} 的实现。设定一店一行（唯一键兜并发首存），品项上限在门店设定行锁下数，
 * 两个店长同时加第 50 项不会都成功。
 */
@Service
public class InvoiceStoreSetupServiceImpl implements InvoiceStoreSetupService {

    private final StoreSettingMapper settings;
    private final StoreItemMapper items;

    /** 生效厂商的能力（S6 捐赠、S7 零税率）；没装配时不校验（单测手工装配） */
    @Autowired(required = false)
    private RegimeProfileMapper profiles;
    @Autowired(required = false)
    private InvoiceGatewayPolicy policy;
    @Autowired(required = false)
    private InvoiceGateways gateways;
    @Autowired(required = false)
    private ObjectProvider<InvoiceChannelService> channels;

    public InvoiceStoreSetupServiceImpl(StoreSettingMapper settings, StoreItemMapper items) {
        this.settings = settings;
        this.items = items;
    }

    @Override
    public StoreSettingsVO settings(Scope scope) {
        var row = settings.selectOne(settingOf(scope));
        return row == null ? new StoreSettingsVO(null, StoreSettings.MANUAL)
                : new StoreSettingsVO(row.getDefaultTaxType(), row.getInvoiceTiming(), row.getNoBuyerAction(),
                        row.getDonateCode());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INVOICE_TX_MANAGER)
    public StoreSettingsVO saveSettings(Scope scope, StoreSettingsReq request) {
        boolean donate = "DONATE".equals(request.noBuyerAction());
        if (donate && request.donateCode() == null) throw BizException.of(ErrorCode.BAD_REQUEST, "donateCode");
        if (ZERO_RATED.equals(request.defaultTaxType())) requireFeature(scope, InvoiceFeature.ZERO_RATED);
        if (donate) requireFeature(scope, InvoiceFeature.DONATION);
        String code = donate ? request.donateCode() : null;
        var row = lockSetting(scope);
        // 「清空默认税别」要显式 set null：updateById 默认跳过 null 字段
        settings.update(null, new UpdateWrapper<IvcStoreSetting>().eq("id", row.getId())
                .set("default_tax_type", request.defaultTaxType()).set("invoice_timing", request.invoiceTiming())
                .set("no_buyer_action", request.noBuyerAction()).set("donate_code", code)
                .set("updated_by", scope.actorNo()).set("updated_at", now()));
        return new StoreSettingsVO(request.defaultTaxType(), request.invoiceTiming(), request.noBuyerAction(), code);
    }

    private static final String ZERO_RATED = "ZERO_RATED";

    /**
     * 生效厂商要支持这项（S6、S7）：使用中通道账户的厂商，没有路由时取营业人设定的厂商（只读、不锁行）。
     * 还没有营业人设定时不拦——开通前存的设定开通时会再过一次厂商选择。
     */
    private void requireFeature(Scope scope, InvoiceFeature feature) {
        if (profiles == null || policy == null || gateways == null) return;
        var profile = profiles.selectOne(new QueryWrapper<IvcRegimeProfile>().eq("tenant_no", scope.tenantNo())
                .eq("entity_no", scope.entityNo()).eq("status", "ACTIVE").last("LIMIT 1"));
        if (profile == null) return;
        String code = null;
        var service = channels == null ? null : channels.getIfAvailable();
        if (service != null) {
            var shared = new Scope(scope.tenantNo(), scope.entityNo(), scope.storeNo(), scope.actorNo());
            var active = service.routes(shared).stream().filter(r -> profile.getRegimeCode().equals(r.regimeCode()))
                    .map(r -> r.activeAccountNo()).findFirst().orElse(null);
            if (active != null) code = service.accounts(shared).stream().filter(a -> a.accountNo().equals(active))
                    .map(a -> a.channelCode()).findFirst().orElse(null);
        }
        if (code == null) code = policy.effective(profile).code();
        String gateway = code;
        boolean supported = gateways.find(gateway).map(InvoiceGateway::profile).map(p -> p.supports(feature))
                .orElse(true);
        if (!supported) throw BizException.of(ErrorCode.INVOICE_PROVIDER_UNSUPPORTED, gateway, feature.name());
    }

    @Override
    public List<StoreItemVO> items(Scope scope) {
        return items.selectList(itemsOf(scope).orderByAsc("sort", "id")).stream().map(InvoiceStoreSetupServiceImpl::view)
                .toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INVOICE_TX_MANAGER)
    public StoreItemVO addItem(Scope scope, StoreItemReq request) {
        if (ZERO_RATED.equals(request.taxType())) requireFeature(scope, InvoiceFeature.ZERO_RATED);
        lockSetting(scope);
        if (items.selectCount(itemsOf(scope)) >= MAX_STORE_ITEMS)
            throw BizException.of(ErrorCode.INVOICE_STORE_ITEM_LIMIT, MAX_STORE_ITEMS);
        var row = new IvcStoreItem();
        row.setStoreItemNo(BizKey.next(BizKey.INVOICE_STORE_ITEM));
        row.setTenantNo(scope.tenantNo());
        row.setEntityNo(scope.entityNo());
        row.setStoreNo(scope.storeNo());
        apply(row, request, scope);
        row.setCreatedAt(row.getUpdatedAt());
        items.insert(row);
        return view(row);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INVOICE_TX_MANAGER)
    public StoreItemVO updateItem(Scope scope, String storeItemNo, StoreItemReq request) {
        if (ZERO_RATED.equals(request.taxType())) requireFeature(scope, InvoiceFeature.ZERO_RATED);
        var row = items.selectOne(itemsOf(scope).eq("store_item_no", storeItemNo).last("FOR UPDATE"));
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        apply(row, request, scope);
        items.updateById(row);
        return view(row);
    }

    @Override
    public void deleteItem(Scope scope, String storeItemNo) {
        items.delete(itemsOf(scope).eq("store_item_no", storeItemNo));
    }

    @Override
    public StoreItemVO item(Scope scope, String storeItemNo) {
        var row = items.selectOne(itemsOf(scope).eq("store_item_no", storeItemNo));
        return row == null ? null : view(row);
    }

    /** 锁住本店设定行，没有就先建一行默认（无默认税别、手动开）；并发首存撞唯一键的一方读回赢家那行。 */
    private IvcStoreSetting lockSetting(Scope scope) {
        var row = settings.selectOne(settingOf(scope).last("FOR UPDATE"));
        if (row != null) return row;
        var fresh = new IvcStoreSetting();
        fresh.setTenantNo(scope.tenantNo());
        fresh.setEntityNo(scope.entityNo());
        fresh.setStoreNo(scope.storeNo());
        fresh.setInvoiceTiming(StoreSettings.MANUAL);
        fresh.setUpdatedBy(scope.actorNo());
        fresh.setCreatedAt(now());
        fresh.setUpdatedAt(fresh.getCreatedAt());
        try {
            settings.insert(fresh);
            return fresh;
        } catch (DuplicateKeyException race) {
            return settings.selectOne(settingOf(scope).last("FOR UPDATE"));
        }
    }

    private static void apply(IvcStoreItem row, StoreItemReq request, Scope scope) {
        row.setName(request.name().strip());
        row.setTaxType(request.taxType());
        row.setSort(request.sort() == null ? 0 : request.sort());
        row.setEnabled(request.enabled() == null || request.enabled());
        row.setUpdatedBy(scope.actorNo());
        row.setUpdatedAt(now());
    }

    private static QueryWrapper<IvcStoreSetting> settingOf(Scope scope) {
        return new QueryWrapper<IvcStoreSetting>().eq("tenant_no", scope.tenantNo()).eq("entity_no", scope.entityNo())
                .eq("store_no", scope.storeNo());
    }

    private static QueryWrapper<IvcStoreItem> itemsOf(Scope scope) {
        return new QueryWrapper<IvcStoreItem>().eq("tenant_no", scope.tenantNo()).eq("entity_no", scope.entityNo())
                .eq("store_no", scope.storeNo());
    }

    private static StoreItemVO view(IvcStoreItem row) {
        return new StoreItemVO(row.getStoreItemNo(), row.getName(), row.getTaxType(),
                row.getSort() == null ? 0 : row.getSort(), Boolean.TRUE.equals(row.getEnabled()));
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
