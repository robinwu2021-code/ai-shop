package ai.neargo.shop.merchant.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.service.StoreLoginCodes;
import ai.neargo.shop.numbering.BizNumber;
import ai.neargo.shop.numbering.SequenceNumbers;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 发门店代码（19 号方案 §2.2–2.3）。取号与格式规则（yyMM + 1000–9999、按台湾时间取月份）在 {@link BizNumber#STORE_CODE}，
 * 这里只管写进门店与撞码重试。
 *
 * <ul>
 *   <li>外层建店事务回滚时号不退回（跳一个号，允许）。</li>
 *   <li>撞码（同月内转满一圈才会）：唯一索引拒绝 → 领下一个号。连续 9000 次都撞 = 当月用尽：留空、记 ERROR，不抛错。</li>
 * </ul>
 *
 * <p><b>本方法不开事务</b>：撞码的 {@link DuplicateKeyException} 在这里接住，不能穿过事务边界把外层建店事务标成只回滚。
 */
@Service
public class StoreLoginCodeAllocator implements StoreLoginCodes {

    private static final Logger log = LoggerFactory.getLogger(StoreLoginCodeAllocator.class);

    /** 一个月里不重复的代码个数，也就是最多试几次 */
    static final int SPAN = 9000;
    /** 当月用尽时的日志标记，运维按它配告警（19 号方案 2.2「用尽」） */
    public static final String EXHAUSTED = "STORE_LOGIN_CODE_EXHAUSTED";

    private final MchStoreMapper stores;
    private final SequenceNumbers numbers;

    public StoreLoginCodeAllocator(MchStoreMapper stores, SequenceNumbers numbers) {
        this.stores = stores;
        this.numbers = numbers;
    }

    @Override
    public Optional<String> ensure(String storeNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            String current = stores.loginCodeOf(storeNo);
            if (current != null) return Optional.of(current);
            String code = null;
            for (int i = 0; i < SPAN; i++) {
                code = numbers.next(BizNumber.STORE_CODE);
                try {
                    // 只填空值：同一门店并发两次 ensure 只有一次生效，另一次读回生效的那个
                    int n = stores.setLoginCodeIfNull(storeNo, code);
                    return Optional.ofNullable(n == 1 ? code : stores.loginCodeOf(storeNo));
                } catch (DuplicateKeyException taken) {
                    // 这个号本月已发给别的门店：领下一个
                }
            }
            log.error("[store-login-code] {} 本月 9000 个门店代码已用尽（最后试到 {}），门店 {} 暂不发码，补偿任务下月补上",
                    EXHAUSTED, code, storeNo);
            return Optional.<String>empty();
        });
    }
}
