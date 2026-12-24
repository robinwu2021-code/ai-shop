package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * 柜台的操作人只从 {@code CounterOperator} 取。班次按「收款人 = 当班收银员」归集现金，某一处改用登录号，
 * 店主在那一处收或退的现金就不进自己的班次，而且不报错（零售核心链路验证 D25）。
 */
class CounterOperatorSourceTest {
    private static final Path CORE = Path.of("../shop-core/src/main/java/ai/neargo/shop/trade/api/biz");
    private static final Path GATEWAY = Path.of("../shop-gateway/src/main/java/ai/neargo/shop/portal/biz");
    /** 作用域、当面收款确认、出码收款与查自己那笔、储值充值收款与撤销：这些语句里出现登录号就是写错了。 */
    private static final Pattern LOGIN_NO = Pattern.compile("(?:new (?:\\w+\\.)?(?:Counter|Scope|ReceiveCmd|CloseCmd)"
            + "|\\.confirmOfflinePay|collections\\.collect(?:ion)?|return ownStatus)\\([^;]*?currentUserNo");

    @Test
    void counterEntriesTakeTheOperatorFromOnePlace() throws Exception {
        List<Path> sources = new ArrayList<>(List.of(
                GATEWAY.resolve("BizStoredValueRechargeController.java"),
                GATEWAY.resolve("pay/BizStoreOrderCollectionController.java"),
                GATEWAY.resolve("pay/BizPaymentController.java")));
        try (var files = Files.list(CORE)) {
            files.filter(f -> f.toString().endsWith(".java")).forEach(sources::add);
        }
        assertThat(sources).hasSizeGreaterThan(10);
        List<String> wrong = new ArrayList<>();
        for (Path source : sources) {
            if (LOGIN_NO.matcher(Files.readString(source)).find()) wrong.add(source.getFileName().toString());
        }
        assertThat(wrong).as("改用 CounterOperator#currentNo").isEmpty();
    }
}
