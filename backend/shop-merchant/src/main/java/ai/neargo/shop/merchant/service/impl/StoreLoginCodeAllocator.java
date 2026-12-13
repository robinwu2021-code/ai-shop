package ai.neargo.shop.merchant.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.service.StoreLoginCodes;
import ai.neargo.shop.numbering.store.JdbcDocumentNumberRepository;
import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Optional;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 发门店代码（19 号方案 §2.2–2.3）。<b>游标单调递增，序号由游标取模算出</b>：{@code serial = 1000 + (v-1) mod 9000}，
 * 第 9001 个号回到 1000，回绕不需要任何状态。
 *
 * <ul>
 *   <li>游标 = {@code sys_sequence.store_login_code}，经 {@code coreDocumentNumbers.claimSegment(name, 1)} 在独立事务里领：
 *       多实例、多线程不会拿到同一个值；外层建店事务回滚时不退回（跳一个号，允许）。</li>
 *   <li>月份固定按 {@code Asia/Taipei} 取：服务器在 UTC 时，台湾 1 日 0–8 点不能算到上个月。</li>
 *   <li>撞码（同月内转满一圈才会）：唯一索引拒绝 → 领下一个号。连续 9000 次都撞 = 当月用尽：留空、记 ERROR，不抛错。</li>
 * </ul>
 *
 * <p><b>本方法不开事务</b>：撞码的 {@link DuplicateKeyException} 在这里接住，不能穿过事务边界把外层建店事务标成只回滚。
 */
@Service
public class StoreLoginCodeAllocator implements StoreLoginCodes {

    private static final Logger log = LoggerFactory.getLogger(StoreLoginCodeAllocator.class);

    static final String SEQ = "store_login_code";
    static final ZoneId TW = ZoneId.of("Asia/Taipei");
    static final int MIN = 1000;
    static final int SPAN = 9000;
    /** 当月用尽时的日志标记，运维按它配告警（19 号方案 2.2「用尽」） */
    public static final String EXHAUSTED = "STORE_LOGIN_CODE_EXHAUSTED";

    private final MchStoreMapper stores;
    private final LongSupplier cursor;
    private final Clock clock;

    @Autowired
    public StoreLoginCodeAllocator(MchStoreMapper stores,
                                   @Qualifier("coreDocumentNumbers") JdbcDocumentNumberRepository numbers,
                                   ObjectProvider<Clock> clock) {
        this(stores, () -> numbers.claimSegment(SEQ, 1)[0], clock.getIfAvailable(Clock::systemUTC));
    }

    StoreLoginCodeAllocator(MchStoreMapper stores, LongSupplier cursor, Clock clock) {
        this.stores = stores;
        this.cursor = cursor;
        this.clock = clock;
    }

    /** 纯函数：游标 → 门店代码。v=1→1000，v=9000→9999，v=9001→1000。 */
    static String format(YearMonth ym, long v) {
        long serial = MIN + Math.floorMod(v - 1, SPAN);
        return String.format("%02d%02d%04d", ym.getYear() % 100, ym.getMonthValue(), serial);
    }

    @Override
    public Optional<String> ensure(String storeNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            String current = stores.loginCodeOf(storeNo);
            if (current != null) return Optional.of(current);
            YearMonth ym = YearMonth.now(clock.withZone(TW));
            for (int i = 0; i < SPAN; i++) {
                String code = format(ym, cursor.getAsLong());
                try {
                    // 只填空值：同一门店并发两次 ensure 只有一次生效，另一次读回生效的那个
                    int n = stores.setLoginCodeIfNull(storeNo, code);
                    return Optional.ofNullable(n == 1 ? code : stores.loginCodeOf(storeNo));
                } catch (DuplicateKeyException taken) {
                    // 这个号本月已发给别的门店：领下一个
                }
            }
            log.error("[store-login-code] {} {} 本月 9000 个门店代码已用尽，门店 {} 暂不发码，补偿任务下月补上",
                    EXHAUSTED, ym, storeNo);
            return Optional.<String>empty();
        });
    }
}
