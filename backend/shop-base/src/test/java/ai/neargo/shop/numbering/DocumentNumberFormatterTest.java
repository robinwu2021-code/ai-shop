package ai.neargo.shop.numbering;

import static org.assertj.core.api.Assertions.*;

import java.time.LocalDate;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import ai.neargo.shop.numbering.BizNumber;

class DocumentNumberFormatterTest {
    @Test void registeredPrefixesAreUniqueAndLegacySequenceExpandsWithoutWrapping() {
        assertThat(Arrays.stream(DocumentType.values()).map(DocumentType::prefix)).doesNotHaveDuplicates();
        assertThat(DocumentNumberFormatter.format(DocumentType.SV_RECHARGE, LocalDate.of(2026,10,20),1))
                .isEqualTo("PR20261020000001");
        assertThat(DocumentNumberFormatter.format(DocumentType.POINTS_VOUCHER,LocalDate.of(2026,10,20),1000000))
                .isEqualTo("PTV202610201000000");
    }
    @Test void rejectsInvalidDatesWrongTypeZeroAndInvalidWidth() {
        assertThat(DocumentNumberFormatter.isValid(DocumentType.SV_RECHARGE,"PR20260230000001")).isFalse();
        assertThat(DocumentNumberFormatter.isValid(DocumentType.SV_RECHARGE,"EU20261020000001")).isFalse();
        assertThat(DocumentNumberFormatter.isValid(DocumentType.SV_RECHARGE,"PR20261020000000")).isFalse();
        assertThat(DocumentNumberFormatter.isValid(DocumentType.SV_RECHARGE,"PR202610201")).isFalse();
        assertThat(DocumentNumberFormatter.isValid(DocumentType.SV_RECHARGE,"PR202610200000001")).isFalse();
        assertThatThrownBy(()->DocumentNumberFormatter.format(DocumentType.SV_RECHARGE,LocalDate.now(),0)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void acceptsLongMaxWithoutOverflowAndRejectsUnsupportedYear() {
        assertThat(DocumentNumberFormatter.isValid(DocumentType.SV_RECHARGE,
            DocumentNumberFormatter.format(DocumentType.SV_RECHARGE,LocalDate.of(2026,10,20),Long.MAX_VALUE))).isTrue();
        assertThatThrownBy(()->DocumentNumberFormatter.format(DocumentType.SV_RECHARGE,LocalDate.of(10000,1,1),1)).isInstanceOf(IllegalArgumentException.class);
    }

    /** 22 号 D1：前缀 + yyMMdd + 6 位，满 999999 回到 000001；旧格式的类型两种号都认 */
    @Test void shortFormatWrapsAndBothFormatsAreParsed() {
        var day=LocalDate.of(2026,12,14);
        assertThat(BizNumber.ORDER.format(day,123)).isEqualTo("OD261214000123");
        assertThat(BizNumber.SUB_ORDER.format(day,999_999)).isEqualTo("OS261214999999");
        assertThat(BizNumber.SUB_ORDER.format(day,1_000_000)).isEqualTo("OS261214000001");
        assertThat(DocumentNumberFormatter.dateOf(DocumentType.SV_RECHARGE,"PR261214000123")).contains(day);
        assertThat(DocumentNumberFormatter.dateOf(DocumentType.SV_RECHARGE,"PR20261214000123")).contains(day);
        assertThat(DocumentNumberFormatter.isValid(DocumentType.SV_RECHARGE,"PR261214000000")).isFalse();
        assertThat(DocumentNumberFormatter.isValid(DocumentType.SV_RECHARGE,"PR261314000001")).isFalse();
    }

    /** 门店代码 yyMM + 1000–9999，转满一圈回到 1000 */
    @Test void storeCodeHasItsOwnRule() {
        var day=LocalDate.of(2027,1,31);
        assertThat(BizNumber.STORE_CODE.format(day,1)).isEqualTo("27011000");
        assertThat(BizNumber.STORE_CODE.format(day,9000)).isEqualTo("27019999");
        assertThat(BizNumber.STORE_CODE.format(day,9001)).isEqualTo("27011000");
        assertThat(BizNumber.STORE_CODE.format(day,18001)).isEqualTo("27011000");
    }
}
