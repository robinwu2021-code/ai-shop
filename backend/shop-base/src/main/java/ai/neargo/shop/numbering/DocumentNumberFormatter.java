package ai.neargo.shop.numbering;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * 号码格式（22 号 D1）。两种并存：
 * <ul>
 *   <li><b>新格式 SEQ6</b>：前缀 + yyMMdd + 6 位（000001–999999）。序号按前缀全局计数、不按天归零，满 999999 回到 000001；
 *       日期段只标出号那天。注册表里 format=SEQ6 的前缀用它。</li>
 *   <li><b>旧格式</b>：前缀 + yyyyMMdd + ≥6 位，按天计数。还没迁的单据类型继续用；旧号原样保留。</li>
 * </ul>
 * 解析一律两种都认（{@link #isValid}、{@link #dateOf}）：新号比旧号短（14/15 位 vs ≥16 位），不会撞号。
 */
public final class DocumentNumberFormatter {
    private static final DateTimeFormatter DATE=DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter SHORT_DATE=DateTimeFormatter.ofPattern("yyMMdd",Locale.ROOT);
    /** 新格式的序号上限；满了回到 1 */
    public static final long SEQ6_MAX=999_999L;
    private DocumentNumberFormatter() { }

    public static String format(DocumentType type, LocalDate date, long sequence) {
        Objects.requireNonNull(type); Objects.requireNonNull(date);
        if(sequenced(type))return formatSeq6(type.prefix(),date,sequence);
        if(sequence<1 || date.getYear()<1 || date.getYear()>9999)
            throw new IllegalArgumentException("Unsupported document date or sequence");
        String number=type.prefix()+DATE.format(date)+String.format(Locale.ROOT,"%0"+type.minimumSequenceWidth()+"d",sequence);
        if(number.length()>32)throw new IllegalArgumentException("Document number exceeds 32 characters");
        return number;
    }

    /** 新格式：{@code sequence} 是计数器原值（只增不减），这里折成 1..999999 */
    public static String formatSeq6(String prefix, LocalDate date, long sequence) {
        Objects.requireNonNull(prefix); Objects.requireNonNull(date);
        if(sequence<1 || date.getYear()<2000 || date.getYear()>2099)
            throw new IllegalArgumentException("Unsupported document date or sequence");
        return prefix+SHORT_DATE.format(date)+String.format(Locale.ROOT,"%06d",display(sequence));
    }

    /** 计数器原值折成 6 位序号：1..999999 循环，永远不是 000000 */
    public static long display(long sequence) {
        if(sequence<1)throw new IllegalArgumentException("Sequence must be positive");
        return (sequence-1)%SEQ6_MAX+1;
    }

    /** 这个单据类型现在是否按新格式发号（注册表 format=SEQ6） */
    public static boolean sequenced(DocumentType type) {
        return NumberPrefixRegistry.get().require(type.prefix()).sequenced();
    }

    public static boolean isValid(DocumentType type, String number) {
        return type!=null && dateOf(type,number).isPresent();
    }

    /** 解析出号日期；新旧两种格式都认，不合法返回空 */
    public static Optional<LocalDate> dateOf(DocumentType type, String number) {
        if(type==null || number==null || number.length()>32 || !number.startsWith(type.prefix()))return Optional.empty();
        int start=type.prefix().length();
        if(number.length()==start+12) {
            String rawDate=number.substring(start,start+6), rawSequence=number.substring(start+6);
            if(!rawDate.matches("[0-9]{6}") || !rawSequence.matches("[0-9]{6}") || "000000".equals(rawSequence))return Optional.empty();
            try {
                LocalDate date=LocalDate.parse("20"+rawDate,DATE);
                return Optional.of(date);
            } catch (RuntimeException invalid) { return Optional.empty(); }
        }
        if(number.length()<start+8+type.minimumSequenceWidth())return Optional.empty();
        try {
            String rawDate=number.substring(start,start+8), rawSequence=number.substring(start+8);
            if(!rawDate.matches("[0-9]{8}") || !rawSequence.matches("[0-9]+"))return Optional.empty();
            LocalDate date=LocalDate.parse(rawDate,DATE);
            long sequence=Long.parseLong(rawSequence);
            if(sequence<1)return Optional.empty();
            String legacy=type.prefix()+DATE.format(date)+String.format(Locale.ROOT,"%0"+type.minimumSequenceWidth()+"d",sequence);
            return legacy.equals(number)?Optional.of(date):Optional.empty();
        } catch (RuntimeException invalid) { return Optional.empty(); }
    }
}
