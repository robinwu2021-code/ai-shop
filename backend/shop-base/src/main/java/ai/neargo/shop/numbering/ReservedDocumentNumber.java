package ai.neargo.shop.numbering;

import java.time.LocalDate;
import java.util.Objects;

/** Reserve before the domain transaction; a reservation is not a committed business fact. */
public record ReservedDocumentNumber(DocumentType type, LocalDate businessDate, String value) {
    public ReservedDocumentNumber {
        Objects.requireNonNull(type); Objects.requireNonNull(businessDate);
        // 新旧两种格式都认（22 号 D1）：日期段要与出号日一致
        if(!DocumentNumberFormatter.dateOf(type,value).map(businessDate::equals).orElse(false))
            throw new IllegalArgumentException("Number does not match type/date");
    }
}
