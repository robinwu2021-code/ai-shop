package ai.neargo.shop.numbering;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * 本系统经 {@link SequenceNumbers} 发的每一种业务号。要发一种新的流水号，就在这里加一行，并在前缀注册表登记为 SEQ6。
 *
 * <p>默认规则：前缀 + yyMMdd + 6 位；按前缀计数、不按天归零，满 999999 回到 000001；日期取业务时区；步长看注册表。
 * 不一样的在自己那一行写明。哪些号<b>不</b>走这里（券码、核销码、员工编号、发票字轨……）及原因，
 * 见 docs/technical/design/号码生成-需求清单与业务规则.md。
 */
public enum BizNumber {
    /** 主单 */
    ORDER("OD"),
    /** 子单（门店单） */
    SUB_ORDER("OS"),
    /** 售后单；退款失败后重开的也是一张新单 */
    AFTER_SALE("AS"),
    /** 开票申请；驳回后重填沿用原号 */
    INVOICE_REQUEST("IRQ"),
    /** 收款记录（{@code ord_payment}）：现金、线下转账、线上到账分摊，以及对应的退款与冲正行。Pocket 靠 OFR 开头认现金记录，前缀不能改 */
    OFFLINE_RECORD("OFR"),
    /** 团购单，每开一个团一个。团详情匿名可看、号可以猜到，不能拿「知道团号」当权限 */
    GROUP_BUY("GB"),
    /** 营销活动，含平台活动与裂变；改活动、出新版本都沿用原号 */
    ACTIVITY("PT"),
    /** 券模板，含次卡、品牌券；出新版本沿用原号 */
    COUPON_TEMPLATE("PC"),
    /** 库存对齐批次 */
    STOCK_ALIGNMENT("IAL"),
    /** 门店进出连锁 */
    CHAIN_CHANGE("BRC"),
    /** 终端收款尝试 */
    TERMINAL_PAYMENT("TPA"),
    /** 终端退款尝试，也是发给支付服务的退款请求号 */
    TERMINAL_REFUND("TRA"),
    /** 店长授权单 */
    MANAGER_GRANT("MGA"),

    // Pocket 离线单据：平时由设备在领到的号段里自己编号，见 SequenceNumbers#allocate
    OFFLINE_SALE("L"),
    SHIFT_HANDOVER("SH"),
    DAY_END("DE"),
    CASH_MOVE("CM"),
    EXCHANGE("EX"),

    /**
     * 门店代码：yyMM + 1000–9999，不带前缀，店员手输登录用。月份固定按台湾时间；每次只领 1 个，不预取；
     * 同月转满一圈会重复，由唯一键挡住后取下一个。
     */
    STORE_CODE("store_login_code") {
        private static final int MIN = 1000;
        private static final int SPAN = 9000;

        @Override
        public ZoneId zone(ZoneId business) {
            return ZoneId.of("Asia/Taipei");
        }

        @Override
        public int step() {
            return 1;
        }

        @Override
        public String format(LocalDate date, long value) {
            return DateTimeFormatter.ofPattern("yyMM", Locale.ROOT).format(date) + (MIN + (value - 1) % SPAN);
        }
    };

    private final String key;

    BizNumber(String key) {
        this.key = key;
    }

    /** 计数器的名字；带前缀的号就是前缀 */
    public String key() {
        return key;
    }

    /** 号码上的日期按哪个时区算 */
    public ZoneId zone(ZoneId business) {
        return business;
    }

    /** 每次向数据库领多少个；1 = 不预取。没登记为 SEQ6 的前缀在这里报错 */
    public int step() {
        var registry = NumberPrefixRegistry.get();
        registry.requireSequenced(List.of(key));
        return registry.require(key).step();
    }

    /** @param value 计数器原值，从 1 起只增不减 */
    public String format(LocalDate date, long value) {
        return DocumentNumberFormatter.formatSeq6(key, date, value);
    }
}
