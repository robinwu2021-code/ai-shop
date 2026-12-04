package ai.neargo.shop.common;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RestController;

/**
 * 查询对象（{@code @ModelAttribute} 绑定的 record）在构造时自校验、抛业务异常：
 * 调用方的错要按那个业务码回（缺参 → 10400），不能被 Spring 的实例化包装吞成 10500。
 * 真实案例：{@code GET /biz/schedules} 缺 {@code resourceNos/from/to}。
 */
class ModelAttributeConstructorErrorTest {
    private MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(new QueryController())
                .setControllerAdvice(new GlobalExceptionHandler(), new ApiResponseWrapper()).build();
    }

    @Test void businessRejectionThrownByQueryConstructorKeepsItsCode() throws Exception {
        mvc().perform(get("/biz/ctor-test/biz"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
    }

    @Test void validQueryStillReachesTheHandler() throws Exception {
        mvc().perform(get("/biz/ctor-test/biz").param("name", "R1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value("R1"));
    }

    @Test void nonBusinessFailureInConstructorStaysAServerError() throws Exception {
        mvc().perform(get("/biz/ctor-test/bug").param("name", "R1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(ErrorCode.INTERNAL_ERROR.code()));
    }

    record BizQuery(String name) {
        BizQuery {
            if (name == null) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
        }
    }

    record BuggyQuery(String name) {
        BuggyQuery {
            throw new IllegalStateException("defect");
        }
    }

    @RestController
    static class QueryController {
        @GetMapping("/biz/ctor-test/biz")
        public BizQuery biz(@ModelAttribute BizQuery q) { return q; }
        @GetMapping("/biz/ctor-test/bug")
        public BuggyQuery bug(@ModelAttribute BuggyQuery q) { return q; }
    }
}
