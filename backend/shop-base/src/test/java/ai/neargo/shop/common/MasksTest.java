package ai.neargo.shop.common;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 脱敏口径的单元测试（U3）。
 *
 * <p>它值得单独测的原因不是逻辑复杂，而是**这段代码错了不会报错** ——
 * 多留几位、少留几位，看到的人都不会觉得异常，直到有人拿它去比对另一处。
 */
class MasksTest {

    private static final String PHONE = "13800138000";

    @AfterEach
    void restoreDefaults() {
        Masks.install(Masks.defaults());
    }

    @Test
    @DisplayName("★ 默认值：只有显示类给完整内容，日志、入库、验证前提示都遮")
    void defaultsShowOnlyDisplay() {
        new MaskEnvironment().postProcessEnvironment(new MockEnvironment(), new SpringApplication());
        assertThat(Masks.phone(PHONE)).isEqualTo(PHONE);
        assertThat(Masks.email("robin@neargo.ai")).isEqualTo("robin@neargo.ai");
        assertThat(Masks.name("王小明")).isEqualTo("王小明");
        for (MaskScope scope : EnumSet.complementOf(EnumSet.of(MaskScope.DISPLAY))) {
            assertThat(Masks.phone(PHONE, scope)).as(scope.name()).isEqualTo("138****8000");
        }
    }

    @ParameterizedTest
    @EnumSource(MaskScope.class)
    @DisplayName("★ 每一类单独开、单独关，不影响别的类")
    void eachScopeIsSwitchedOnItsOwn(MaskScope target) {
        Masks.install(EnumSet.of(target));
        for (MaskScope scope : MaskScope.values()) {
            assertShown(scope, scope != target);
        }
        Masks.install(EnumSet.complementOf(EnumSet.of(target)));
        for (MaskScope scope : MaskScope.values()) {
            assertShown(scope, scope == target);
        }
    }

    private static void assertShown(MaskScope scope, boolean shown) {
        assertThat(Masks.phone(PHONE, scope)).isEqualTo(shown ? PHONE : "138****8000");
        assertThat(Masks.email("robin@neargo.ai", scope)).isEqualTo(shown ? "robin@neargo.ai" : "r***n@neargo.ai");
        assertThat(Masks.name("王小明", scope)).isEqualTo(shown ? "王小明" : "王**");
        assertThat(Masks.tail("6222021234567890123", scope)).isEqualTo(shown ? "6222021234567890123" : "****0123");
    }

    @Test
    @DisplayName("不带用途的帐号尾号不受任何开关影响")
    void plainTailIsAlwaysMasked() {
        Masks.install(Set.of());
        assertThat(Masks.tail("6222021234567890123")).isEqualTo("****0123");
    }

    @Test
    @DisplayName("★ 配置在应用启动时生效（走真实的 spring.factories 登记）")
    void environmentInstallsConfiguredValues() {
        var app = new SpringApplication(MasksTest.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        try (var ignored = app.run("--shop.privacy.mask.display=true", "--shop.privacy.mask.stored=false")) {
            assertShown(MaskScope.DISPLAY, false);
            assertShown(MaskScope.LOG, false);
            assertShown(MaskScope.STORED, true);
            assertShown(MaskScope.UNVERIFIED, false);
        }
    }

    @Test
    @DisplayName("★ 写错的值启动失败，不悄悄当成不遮")
    void invalidValueStopsStartup() {
        var env = new MockEnvironment().withProperty("shop.privacy.mask.log", "yes");
        assertThatThrownBy(() -> new MaskEnvironment().postProcessEnvironment(env, new SpringApplication()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("shop.privacy.mask.log");
    }

    @ParameterizedTest
    @CsvSource({
            "13800138000, 138****8000",
            "  13800138000  , 138****8000",   // 前后空白不该影响结果
    })
    @DisplayName("手机号留头三尾四 —— 本人要能认出是不是自己的号")
    void phoneKeepsHeadAndTail(String raw, String expected) {
        assertThat(Masks.phone(raw, MaskScope.LOG)).isEqualTo(expected);
    }

    /**
     * 位数不够时**退化而不是抛错**：脱敏是展示逻辑，
     * 为一条脏数据让整个页面 500 是不成比例的。
     */
    @ParameterizedTest
    @ValueSource(strings = {"1380013", "138"})
    @DisplayName("位数不足时退化成只留尾四，不抛错")
    void shortPhoneDegrades(String raw) {
        assertThat(Masks.phone(raw, MaskScope.LOG)).startsWith("****");
    }

    @ParameterizedTest
    @CsvSource({
            "6222021234567890123, ****0123",
            "SUB1720368602,       ****8602",
            "12345,               ****2345",
    })
    @DisplayName("★ 账号类只留尾四 —— 银行卡与二级商户号必须同一口径")
    void tailKeepsLastFour(String raw, String expected) {
        assertThat(Masks.tail(raw)).isEqualTo(expected);
    }

    @Test
    @DisplayName("★ 四位及以下全掩 —— 留一位都算泄露")
    void shortAccountFullyMasked() {
        assertThat(Masks.tail("1234")).isEqualTo("****");
        assertThat(Masks.tail("12")).isEqualTo("****");
    }

    /**
     * 空值返回 null 而不是空串：前端拿到 null 才知道「没有这个值」，
     * 拿到空串会渲染成一个空字段，看着像数据丢了。
     */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("空值返回 null，不返回空串")
    void blankReturnsNull(String raw) {
        assertThat(Masks.phone(raw)).isNull();
        assertThat(Masks.tail(raw)).isNull();
        assertThat(Masks.name(raw)).isNull();
    }

    @Test
    @DisplayName("★ 脱敏结果里不能残留原值的可识别片段")
    void maskedValueLeaksNothingBeyondTail() {
        String account = "6222021234567890123";
        String masked = Masks.tail(account);
        // 掩码之外只应剩尾四位；把尾四位去掉后，不该还含有原号的任何片段
        assertThat(masked.replace("****", "")).isEqualTo("0123");
        assertThat(masked).doesNotContain("622202");
    }

    @ParameterizedTest
    @CsvSource({"王小明, 王**", "王, 王**", "Robin, R**", "🍜老板, 🍜**", "𠮷野, 𠮷**"})
    @DisplayName("姓名只留首字，表情与生僻字不拆成半个")
    void nameKeepsFirstCharacter(String raw, String expected) {
        assertThat(Masks.name(raw, MaskScope.LOG)).isEqualTo(expected);
    }
}
