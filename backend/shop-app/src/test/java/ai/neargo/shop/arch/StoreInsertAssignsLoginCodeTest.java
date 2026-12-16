package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.service.StoreLoginCodes;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * U7（19 号方案 §2.4）：每一条建店路径都在插入门店后调了 {@link StoreLoginCodes#ensure}。
 *
 * <p>漏一条的后果不是报错，而是那条路建出来的店在补偿任务跑到之前（最长 5 分钟）没有门店代码 ——
 * 老板刚建完店就想让员工登录，看到的是「產生中」。补偿任务兜得住，但不该靠它兜日常路径。
 */
class StoreInsertAssignsLoginCodeTest {

    /** 本机演示数据，交给补偿任务补 */
    private static final Set<String> ALLOWED = Set.of("ai.neargo.shop.config.DevSeeder");

    @Test
    @DisplayName("调用 MchStoreMapper.insert 的类都调了 StoreLoginCodes.ensure")
    void everyStoreInsertIssuesLoginCode() {
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("ai.neargo.shop");
        var inserting = new TreeSet<String>();
        var missing = new TreeSet<String>();
        for (JavaClass c : classes) {
            JavaClass top = c.isNestedClass() ? c.getEnclosingClass().orElse(c) : c;
            boolean inserts = c.getMethodCallsFromSelf().stream().anyMatch(call ->
                    call.getTargetOwner().isAssignableTo(MchStoreMapper.class) && call.getName().equals("insert"));
            if (!inserts) continue;
            inserting.add(top.getName());
            boolean ensures = classes.stream()
                    .filter(k -> k.equals(top) || k.getName().startsWith(top.getName() + "$"))
                    .flatMap(k -> k.getMethodCallsFromSelf().stream())
                    .anyMatch(call -> call.getTargetOwner().isAssignableTo(StoreLoginCodes.class)
                            && call.getName().equals("ensure"));
            if (!ensures && !ALLOWED.contains(top.getName())) missing.add(top.getName());
        }
        assertThat(inserting).as("扫描要真的找到建店路径，否则这条测试是空转").hasSizeGreaterThanOrEqualTo(4);
        assertThat(missing).as("插了门店却没发门店代码").isEmpty();
    }
}
