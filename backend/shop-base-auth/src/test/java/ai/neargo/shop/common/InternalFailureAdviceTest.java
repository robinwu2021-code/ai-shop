package ai.neargo.shop.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.svc.InternalServiceResponses;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

class InternalFailureAdviceTest {
    // 全局处理器写在前面：公共转换要靠自己的次序排到它之前
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new Shared(), new Basic(), new Special(), new Unmarked())
            .setControllerAdvice(new GlobalExceptionHandler(), new InternalFailureAdvice())
            .build();

    @Test
    void sharedBaseMatchesInternalServiceResponsesForEveryCode() throws Exception {
        for (ErrorCode code : ErrorCode.values()) {
            int expected = InternalServiceResponses
                    .invoke("T", "T", () -> { throw BizException.of(code); }).getStatusCode().value();
            assertThat(call("/shared", code).getStatus()).as(code.name()).isEqualTo(expected);
        }
    }

    @Test
    void basicBaseKeepsFourStatusesAndTurnsTheRestIntoItsFallback() throws Exception {
        assertThat(call("/basic", ErrorCode.BAD_REQUEST).getStatus()).isEqualTo(400);
        assertThat(call("/basic", ErrorCode.FORBIDDEN).getStatus()).isEqualTo(403);
        assertThat(call("/basic", ErrorCode.NOT_FOUND).getStatus()).isEqualTo(404);
        assertThat(call("/basic", ErrorCode.CONFLICT).getStatus()).isEqualTo(409);
        assertThat(call("/basic", ErrorCode.PRICING_OWNER_UNSUPPORTED).getStatus()).isEqualTo(500);
        assertThat(call("/basic", ErrorCode.UNAUTHORIZED).getStatus()).isEqualTo(500);
    }

    @Test
    void namedStatusesWinOverTheBaseAndTheFallbackIsReplaceable() throws Exception {
        assertThat(call("/special", ErrorCode.FOOD_TABLE_CODE_INVALID).getStatus()).isEqualTo(410);
        assertThat(call("/special", ErrorCode.FOOD_DAY_CHANGED).getStatus()).isEqualTo(412);
        assertThat(call("/special", ErrorCode.FOOD_RETURN_PENDING).getStatus()).isEqualTo(423);
        assertThat(call("/special", ErrorCode.FORBIDDEN).getStatus()).isEqualTo(500);
        assertThat(call("/special", ErrorCode.INTERNAL_ERROR).getStatus()).isEqualTo(409);
    }

    @Test
    void errorNameIsExposedOnlyWhenAskedAndTheBodyStaysEmpty() throws Exception {
        var coded = call("/special", ErrorCode.CONFLICT);
        assertThat(coded.getHeader(InternalServiceResponses.ERROR_CODE_HEADER)).isEqualTo("CONFLICT");
        assertThat(coded.getContentAsString()).isEmpty();
        var plain = call("/basic", ErrorCode.CONFLICT);
        assertThat(plain.getHeader(InternalServiceResponses.ERROR_CODE_HEADER)).isNull();
        assertThat(plain.getContentAsString()).isEmpty();
    }

    @Test
    void unmarkedControllersStayWithTheGlobalHandler() throws Exception {
        var response = call("/unmarked", ErrorCode.CONFLICT);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains(String.valueOf(ErrorCode.CONFLICT.code()));
    }

    private MockHttpServletResponse call(String path, ErrorCode code) throws Exception {
        return mvc.perform(get(path).param("code", code.name())).andReturn().getResponse();
    }

    @RestController
    @InternalFailureStatus
    static class Shared {
        @GetMapping("/shared")
        void run(@RequestParam("code") ErrorCode code) {
            throw BizException.of(code);
        }
    }

    @RestController
    @InternalFailureStatus(base = Base.BASIC)
    static class Basic {
        @GetMapping("/basic")
        void run(@RequestParam("code") ErrorCode code) {
            throw BizException.of(code);
        }
    }

    @RestController
    @InternalFailureStatus(base = Base.BASIC, fallback = 409, coded = true, on = {
            @On(status = 410, codes = ErrorCode.FOOD_TABLE_CODE_INVALID),
            @On(status = 412, codes = ErrorCode.FOOD_DAY_CHANGED),
            @On(status = 423, codes = ErrorCode.FOOD_RETURN_PENDING),
            @On(status = 500, codes = ErrorCode.FORBIDDEN)})
    static class Special {
        @GetMapping("/special")
        void run(@RequestParam("code") ErrorCode code) {
            throw BizException.of(code);
        }
    }

    @RestController
    static class Unmarked {
        @GetMapping("/unmarked")
        void run(@RequestParam("code") ErrorCode code) {
            throw BizException.of(code);
        }
    }
}
