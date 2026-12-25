package ai.neargo.shop.storedvalue.port;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.spi.marketing.StoredValueReturnPort;
import ai.neargo.shop.storedvalue.entity.SvAccount;
import ai.neargo.shop.storedvalue.entity.SvEntry;
import ai.neargo.shop.storedvalue.entity.SvLot;
import ai.neargo.shop.storedvalue.entity.SvUsage;
import ai.neargo.shop.storedvalue.entity.SvVoucher;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.UsageMapper;
import ai.neargo.shop.storedvalue.service.StoredValueLedger;
import ai.neargo.shop.storedvalue.service.StoredValueLedger.Change;
import ai.neargo.shop.storedvalue.service.StoredValueLedger.Posting;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** {@link StoredValueReturnPort}：按扣款凭证的分录原样加回。停用的账户也照退。 */
@Component
public class StoredValueReturnPortImpl implements StoredValueReturnPort {

    private static final String TENANT = StoredValueLedger.TENANT;

    private final UsageMapper usages;
    private final StoredValueLedger ledger;
    private final TransactionTemplate memberTx;

    public StoredValueReturnPortImpl(UsageMapper usages, StoredValueLedger ledger,
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager manager) {
        this.usages = usages;
        this.ledger = ledger;
        this.memberTx = new TransactionTemplate(manager);
    }

    @Override
    public void returnPayment(String paymentNo, String operatorNo) {
        SvVoucher consumed = ledger.voucher(SvVoucher.CONSUME, paymentNo)
                .orElseThrow(() -> new IllegalStateException("储值付款 " + paymentNo + " 还没扣完，稍后再退"));
        List<SvEntry> entries = ledger.entries(consumed.getVoucherNo());
        String accountNo = consumed.getAccountNo();
        memberTx.executeWithoutResult(tx -> {
            SvAccount account = ledger.lock(accountNo);
            if (ledger.reversalOf(SvVoucher.REFUND, consumed.getVoucherNo()).isPresent()) return;
            Map<String, SvLot> held = ledger.lockLots(accountNo).stream()
                    .collect(Collectors.toMap(SvLot::getLotNo, Function.identity()));
            ledger.post(account, new Posting(SvVoucher.REFUND, paymentNo, consumed.getOrderNo(),
                    consumed.getVoucherNo(), null, operatorNo), entries.stream().map(e -> new Change(
                            held.get(e.getLotNo()), -e.getPrincipalDeltaAmount(), -e.getBonusDeltaAmount())).toList());
            usages.update(Wrappers.<SvUsage>lambdaUpdate().eq(SvUsage::getTenantNo, TENANT)
                    .eq(SvUsage::getOperationNo, paymentNo).eq(SvUsage::getAssetKind, SvUsage.STORED_VALUE)
                    .set(SvUsage::getStatus, SvUsage.REVERTED)
                    .set(SvUsage::getRevertedAt, UtcTime.nowTruncatedToMillis())
                    .set(SvUsage::getUpdatedAt, LocalDateTime.now()));
        });
    }
}
