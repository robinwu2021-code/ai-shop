package ai.neargo.shop.numbering;

import static org.assertj.core.api.Assertions.*;

import java.time.LocalDate;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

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

    /** 22 号 D1：OD / OS 改成「前缀 + yyMMdd + 6 位」，满 999999 回到 000001；旧号照样认得 */
    @Test void sequencedTypesUseShortDateAndSixDigitsThatWrapAndOldNumbersStayValid() {
        var day=LocalDate.of(2026,12,14);
        assertThat(DocumentNumberFormatter.sequenced(DocumentType.TRADE_ORDER)).isTrue();
        assertThat(DocumentNumberFormatter.sequenced(DocumentType.SV_RECHARGE)).isFalse();
        assertThat(DocumentNumberFormatter.format(DocumentType.TRADE_ORDER,day,123)).isEqualTo("OD261214000123");
        assertThat(DocumentNumberFormatter.format(DocumentType.TRADE_SUBORDER,day,999_999)).isEqualTo("OS261214999999");
        assertThat(DocumentNumberFormatter.format(DocumentType.TRADE_SUBORDER,day,1_000_000)).isEqualTo("OS261214000001");
        assertThat(DocumentNumberFormatter.formatSeq6("TPA",day,1_999_999)).isEqualTo("TPA261214000001");
        // 新旧两种都认；日期段解析成出号日
        assertThat(DocumentNumberFormatter.dateOf(DocumentType.TRADE_ORDER,"OD261214000123")).contains(day);
        assertThat(DocumentNumberFormatter.dateOf(DocumentType.TRADE_ORDER,"OD20261214000123")).contains(day);
        assertThat(DocumentNumberFormatter.isValid(DocumentType.TRADE_ORDER,"OD261214000000")).isFalse();
        assertThat(DocumentNumberFormatter.isValid(DocumentType.TRADE_ORDER,"OD261314000001")).isFalse();
        assertThat(new ReservedDocumentNumber(DocumentType.TRADE_ORDER,day,"OD261214000123").value()).hasSize(14);
        assertThatThrownBy(()->new ReservedDocumentNumber(DocumentType.TRADE_ORDER,day.plusDays(1),"OD261214000123"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
