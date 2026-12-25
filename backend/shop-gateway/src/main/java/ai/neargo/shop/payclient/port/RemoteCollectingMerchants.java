package ai.neargo.shop.payclient.port;

import ai.neargo.shop.merchant.paymerchant.CollectingMerchants;
import ai.neargo.shop.merchant.paymerchant.entity.MchPaymentMerchant;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.observability.MdcTasks;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PayBizInternalApi.EntityChannelAccount;
import ai.neargo.shop.payclient.impl.RemoteBizPaymentAppService;
import ai.neargo.shop.payclient.nearpay.NearPayCapability;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 收款商户以 near-pay 为准（TDD-订单售后与收款商户读对库 §1.3）：按主体问渠道账户，映射成调用方认识的行。
 *
 * <p>账户归主体所有，每个账户给一条主体级的行；已启用它的门店再各给一条门店行，于是「先本店、没有再取主体级」照旧成立。
 * near-pay 不给支付方式、额度、费率承担方：这些列为空，调用方按「不限 / 未知」处理。
 */
@Component
public class RemoteCollectingMerchants implements CollectingMerchants {

    private static final Logger log = LoggerFactory.getLogger(RemoteCollectingMerchants.class);
    private static final int PARALLEL = 8;

    private final PayBizInternalApi pay;
    private String sourceScope = "MAIN";

    public RemoteCollectingMerchants(PayBizInternalApi pay) {
        this.pay = pay;
    }

    /** 来源范围与门店同步一致（主体是按这个范围登记到支付侧的） */
    @Autowired(required = false)
    void setStoreSync(StoreSyncProperties sync) {
        if (sync != null && sync.sourceScope() != null && !sync.sourceScope().isBlank()) this.sourceScope = sync.sourceScope();
    }

    @Override
    public boolean managedHere() {
        return false;
    }

    @Override
    public List<MchPaymentMerchant> all(String entityNo) {
        var answer = RemoteBizPaymentAppService.unwrap(() -> pay.entityChannelAccounts(entityNo, sourceScope));
        // 能收款的排前面：调用方取第一条时不会先拿到停用的
        return answer.accounts().stream()
                .sorted(Comparator.comparing(a -> !a.live()))
                .flatMap(a -> rows(entityNo, a).stream()).toList();
    }

    private static List<MchPaymentMerchant> rows(String entityNo, EntityChannelAccount a) {
        List<MchPaymentMerchant> rows = new ArrayList<>();
        rows.add(row(entityNo, MchPaymentMerchant.ENTITY_LEVEL, a));
        if (a.boundStoreNos() != null) {
            a.boundStoreNos().forEach(store -> rows.add(row(entityNo, store, a)));
        }
        return rows;
    }

    private static MchPaymentMerchant row(String entityNo, String storeNo, EntityChannelAccount a) {
        MchPaymentMerchant row = new MchPaymentMerchant();
        row.setEntityNo(entityNo);
        row.setStoreNo(storeNo);
        row.setPayMerchantNo(a.payMerchantNo());
        row.setPayChannel(a.channelCode());
        row.setSubMchid(a.channelMerchantId());
        row.setApplyStatus(a.live() ? MchPaymentMerchant.ACTIVE
                : "SUSPENDED".equals(a.accountStatus()) ? MchPaymentMerchant.FROZEN : MchPaymentMerchant.APPLYING);
        // near-pay 不回账户版本；账户换了商户号由 subMchid 体现
        row.setVersion(0L);
        return row;
    }

    @Override
    public Map<String, List<MchPaymentMerchant>> activeOf(Collection<String> entityNos) {
        Map<String, List<MchPaymentMerchant>> found = new ConcurrentHashMap<>();
        // 一次失败后剩下的不再问：支付服务不可达时逐个等超时会拖住整页
        AtomicBoolean failed = new AtomicBoolean();
        try (var pool = Executors.newFixedThreadPool(PARALLEL)) {
            for (String entityNo : List.copyOf(new java.util.LinkedHashSet<>(entityNos))) {
                pool.execute(MdcTasks.wrap(() -> {
                    if (failed.get()) {
                        return;
                    }
                    try {
                        found.put(entityNo, active(entityNo));
                    } catch (RuntimeException e) {
                        if (failed.compareAndSet(false, true)) {
                            log.warn("[collecting] 问不到主体 {} 的收款账户，本批其余主体不再问：{}", entityNo, e.toString());
                        }
                    }
                }));
            }
        }
        return found;
    }

    @Override
    public List<MchPaymentMerchant> allByStore(String entityNo) {
        return all(entityNo).stream().sorted(Comparator.comparing(MchPaymentMerchant::getStoreNo)).toList();
    }

    @Override
    public List<MchPaymentMerchant> active(String entityNo) {
        return all(entityNo).stream().filter(r -> MchPaymentMerchant.ACTIVE.equals(r.getApplyStatus())).toList();
    }

    @Override
    public boolean exists(String entityNo) {
        return !all(entityNo).isEmpty();
    }

    @Override
    public List<MchPaymentMerchant> byPayMerchantNo(String entityNo, String payMerchantNo) {
        return all(entityNo).stream().filter(r -> Objects.equals(payMerchantNo, r.getPayMerchantNo())).toList();
    }

    @Override
    public Optional<MchPaymentMerchant> firstByPayMerchantNo(String entityNo, String payMerchantNo) {
        return byPayMerchantNo(entityNo, payMerchantNo).stream().findFirst();
    }

    @Override
    public Optional<MchPaymentMerchant> activeByPayMerchantNo(String entityNo, String payMerchantNo, String channel) {
        return byPayMerchantNo(entityNo, payMerchantNo).stream()
                .filter(r -> MchPaymentMerchant.ACTIVE.equals(r.getApplyStatus()) && Objects.equals(channel, r.getPayChannel()))
                .findFirst();
    }

    @Override
    public Optional<String> activePayMerchantNoForStore(String entityNo, String storeNo) {
        return CollectingMerchants.usableBy(active(entityNo), storeNo);
    }

    @Override
    public Optional<MchPaymentMerchant> forStoreAndChannel(String entityNo, String storeNo, String channel) {
        var rows = all(entityNo).stream().filter(r -> Objects.equals(channel, r.getPayChannel())).toList();
        return CollectingMerchants.forStore(rows, storeNo);
    }

    @Override
    public Optional<MchPaymentMerchant> firstForStore(String entityNo, String storeNoOrEntityLevel) {
        return all(entityNo).stream().filter(r -> Objects.equals(storeNoOrEntityLevel, r.getStoreNo())).findFirst();
    }

    // near-pay 没有跨主体的进件列表，进件、额度也由它自己管：不悄悄走本地库
    @Override
    public Page<MchPaymentMerchant> pageForOps(Collection<String> statuses, String payChannel, String keyword,
            Collection<String> entityNosMatchingName, long page, long size) {
        throw NearPayCapability.COLLECTING_MERCHANT_MANAGE.unavailable("进件看板");
    }

    @Override
    public void insert(MchPaymentMerchant row) {
        throw NearPayCapability.COLLECTING_MERCHANT_MANAGE.unavailable();
    }

    @Override
    public void update(MchPaymentMerchant row) {
        throw NearPayCapability.COLLECTING_MERCHANT_MANAGE.unavailable();
    }

    @Override
    public int addQuotaUsed(long id, String period, long amountMinor) {
        throw NearPayCapability.COLLECTING_MERCHANT_MANAGE.unavailable();
    }
}
