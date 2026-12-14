package ai.neargo.shop.numbering;

import static org.assertj.core.api.Assertions.*;

import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** 22 号 D1 §2.5：前缀注册表三端共用、前缀不能重复；单据号服务的前缀都要登记 */
class NumberPrefixRegistryTest {
    @Test void registryLoadsWithUniquePrefixesAndCoversEveryDocumentType() {
        var registry=NumberPrefixRegistry.get();
        assertThat(registry.entries()).extracting(NumberPrefixRegistry.Entry::prefix).doesNotHaveDuplicates();
        for(var type:DocumentType.values())
            assertThat(registry.find(type.prefix())).as(type.name()).isPresent();
        // 本轮切到新格式的五个
        for(var p:List.of("OD","OS","TPA","TRA","MGA"))
            assertThat(registry.require(p).sequenced()).as(p).isTrue();
        // 只有 Pocket 离线前缀开放号段
        assertThat(registry.entries().stream().filter(NumberPrefixRegistry.Entry::offline)
                .map(NumberPrefixRegistry.Entry::prefix).collect(Collectors.toSet()))
                .containsExactlyInAnyOrder("L","SH","DE","CM","EX");
    }
    @Test void duplicateOrMalformedRowsAreRejected() {
        assertThatThrownBy(()->NumberPrefixRegistry.parse(List.of("OD\tai-shop\tSEQ6\t20\tN\t主单","OD\tnearpay\tPLANNED\t1\tN\t撞")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("重复");
        assertThatThrownBy(()->NumberPrefixRegistry.parse(List.of("od\tai-shop\tSEQ6\t20\tN\tx")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->NumberPrefixRegistry.parse(List.of("XX\tai-shop\tLEGACY\t20\tY\t离线须 SEQ6")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->NumberPrefixRegistry.get().require("ZZZ")).isInstanceOf(IllegalStateException.class);
    }
}
