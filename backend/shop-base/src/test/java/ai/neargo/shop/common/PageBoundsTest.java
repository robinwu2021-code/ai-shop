package ai.neargo.shop.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PageBoundsTest {

    @ParameterizedTest(name = "传 {0}，上限 50 → {1}")
    @CsvSource({"20,20", "1,1", "50,50", "51,50", "2147483647,50", "0,1", "-1,1", "-2147483648,1"})
    @DisplayName("合法值原样，超过上限取上限，小于 1 取 1")
    void clampsSize(int requested, int expected) {
        assertThat(PageBounds.size(requested, 50)).isEqualTo(expected);
        assertThat(PageBounds.size((long) requested, 50)).isEqualTo(expected);
        assertThat(PageBounds.size(Integer.valueOf(requested), 20, 50)).isEqualTo(expected);
        assertThat(PageBounds.size(Long.valueOf(requested), 20, 50)).isEqualTo(expected);
    }

    @Test
    @DisplayName("没传才用默认；传了 0 或负数不算没传")
    void defaultsOnlyWhenMissing() {
        assertThat(PageBounds.size((Integer) null, 20, 50)).isEqualTo(20);
        assertThat(PageBounds.size((Long) null, 20, 50)).isEqualTo(20);
        assertThat(PageBounds.size(Integer.valueOf(0), 20, 50)).isEqualTo(1);
    }

    @Test
    @DisplayName("long 超出 int 范围也按上限夹，不截断成负数")
    void longBeyondInt() {
        assertThat(PageBounds.size(Long.MAX_VALUE, 50)).isEqualTo(50);
        assertThat(PageBounds.size(Long.MIN_VALUE, 50)).isEqualTo(1);
    }

    @Test
    @DisplayName("页码从 1 起；极大的页码算出来的偏移量仍是正数，翻过头是空页")
    void page() {
        assertThat(PageBounds.page(3)).isEqualTo(3);
        assertThat(PageBounds.page(0)).isEqualTo(1);
        assertThat(PageBounds.page(-5)).isEqualTo(1);
        long last = PageBounds.page(Long.MAX_VALUE);
        assertThat((last - 1) * PageBounds.LIST_MAX).isPositive();
        assertThat(PageData.ofAll(List.of("a"), last, PageBounds.LIST_MAX).records()).isEmpty();
    }
}
