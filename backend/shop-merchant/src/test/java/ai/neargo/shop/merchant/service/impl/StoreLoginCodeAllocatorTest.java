package ai.neargo.shop.merchant.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

/** U1–U5（19 号方案 §8.1）：门店代码的格式、撞码、并发、游标不回退、当月用尽。库换成内存里的唯一约束。 */
class StoreLoginCodeAllocatorTest {

    /** 2026-11-30 17:30 UTC = 台湾 2026-12-01 01:30 */
    private static final Clock TW_DEC_FIRST = Clock.fixed(Instant.parse("2026-11-30T17:30:00Z"), ZoneOffset.UTC);

    /** 内存里的 mch_store：store_no → login_code，login_code 全局唯一 */
    private static final class Stores {
        final Map<String, String> codes = new ConcurrentHashMap<>();
        final MchStoreMapper mapper = mock(MchStoreMapper.class);

        Stores() {
            when(mapper.loginCodeOf(anyString())).thenAnswer(i -> codes.get(i.<String>getArgument(0)));
            when(mapper.setLoginCodeIfNull(anyString(), anyString())).thenAnswer(i -> {
                String store = i.getArgument(0);
                String code = i.getArgument(1);
                synchronized (codes) {
                    if (codes.containsValue(code)) throw new DuplicateKeyException("uk_mch_store_login_code");
                    if (codes.containsKey(store)) return 0;
                    codes.put(store, code);
                    return 1;
                }
            });
        }
    }

    @Test
    @DisplayName("U1 格式：v=1→1000、9000→9999、9001→1000、18001→1000；yymm 按台湾时间")
    void format() {
        YearMonth ym = YearMonth.of(2026, 12);
        assertThat(StoreLoginCodeAllocator.format(ym, 1)).isEqualTo("26121000");
        assertThat(StoreLoginCodeAllocator.format(ym, 9000)).isEqualTo("26129999");
        assertThat(StoreLoginCodeAllocator.format(ym, 9001)).isEqualTo("26121000");
        assertThat(StoreLoginCodeAllocator.format(ym, 18001)).isEqualTo("26121000");
        assertThat(StoreLoginCodeAllocator.format(YearMonth.of(2027, 1), 2)).isEqualTo("27011001");

        var stores = new Stores();
        var allocator = new StoreLoginCodeAllocator(stores.mapper, new AtomicLong()::incrementAndGet, TW_DEC_FIRST);
        assertThat(allocator.ensure("S1")).as("UTC 还在 11 月，台湾已是 12 月 1 日").contains("26121000");
        assertThat(allocator.ensure("S1")).as("已发过的原样返回，不再领号").contains("26121000");
    }

    @Test
    @DisplayName("U2 撞码：26121000 已被占，跳到下一个号")
    void skipsTakenCode() {
        var stores = new Stores();
        stores.codes.put("OLD", "26121000");
        var allocator = new StoreLoginCodeAllocator(stores.mapper, new AtomicLong()::incrementAndGet, TW_DEC_FIRST);
        assertThat(allocator.ensure("S1")).contains("26121001");
    }

    @Test
    @DisplayName("U3 并发：20 家店同时发码互不相同；同一家店并发只生效一次")
    void concurrent() throws Exception {
        var stores = new Stores();
        var cursor = new AtomicLong();
        var allocator = new StoreLoginCodeAllocator(stores.mapper, cursor::incrementAndGet, TW_DEC_FIRST);
        var pool = Executors.newFixedThreadPool(20);
        var go = new CountDownLatch(1);
        var results = new ConcurrentHashMap<String, String>();
        var sameStore = ConcurrentHashMap.<String>newKeySet();
        var done = new CountDownLatch(40);
        for (int i = 0; i < 20; i++) {
            String store = "S" + i;
            pool.submit(() -> {
                go.await();
                results.put(store, allocator.ensure(store).orElseThrow());
                done.countDown();
                return null;
            });
            pool.submit(() -> {
                go.await();
                sameStore.add(allocator.ensure("SAME").orElseThrow());
                done.countDown();
                return null;
            });
        }
        go.countDown();
        done.await();
        pool.shutdown();
        assertThat(new HashSet<>(results.values())).hasSize(20);
        assertThat(sameStore).as("同一家店并发 20 次，只认一个码").hasSize(1);
        assertThat(stores.codes).hasSize(21);
    }

    @Test
    @DisplayName("U4 游标不退回：领了号的那家店没写成（事务回滚），下一家拿到后面的号")
    void cursorNeverReturns() {
        var stores = new Stores();
        var cursor = new AtomicLong();
        var allocator = new StoreLoginCodeAllocator(stores.mapper, cursor::incrementAndGet, TW_DEC_FIRST);
        assertThat(allocator.ensure("S1")).contains("26121000");
        stores.codes.remove("S1"); // 建店事务回滚：门店那一行没了，游标（独立事务）不回退
        assertThat(allocator.ensure("S2")).contains("26121001");
    }

    @Test
    @DisplayName("U5 当月用尽：返回空、不抛错，只试 9000 次")
    void exhausted() {
        var stores = new Stores();
        var tries = new AtomicInteger();
        when(stores.mapper.setLoginCodeIfNull(anyString(), anyString())).thenAnswer(i -> {
            tries.incrementAndGet();
            throw new DuplicateKeyException("uk_mch_store_login_code");
        });
        var allocator = new StoreLoginCodeAllocator(stores.mapper, new AtomicLong()::incrementAndGet, TW_DEC_FIRST);
        assertThat(allocator.ensure("S1")).isEmpty();
        assertThat(tries.get()).isEqualTo(9000);
    }
}
