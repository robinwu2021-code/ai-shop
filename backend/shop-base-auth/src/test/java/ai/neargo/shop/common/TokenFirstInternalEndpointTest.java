package ai.neargo.shop.common;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.svc.InternalHttp;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@DisplayName("内部接口父类：先验令牌，再定 400 / 500，且不被宿主的全局处理抢走")
class TokenFirstInternalEndpointTest {

    @RestController
    static class Endpoint extends TokenFirstInternalEndpoint {
        Endpoint(String token) {
            super(token);
        }

        @PostMapping("/internal/x")
        ResponseEntity<?> x(@RequestBody Map<String, String> body) {
            throw new IllegalStateException("private detail");
        }
    }

    /** 宿主里真有这样的：不限范围、最高优先级。 */
    @RestControllerAdvice
    @Order(Ordered.HIGHEST_PRECEDENCE)
    static class Greedy {
        @ExceptionHandler(Exception.class)
        ResponseEntity<String> all(Exception failure) {
            return ResponseEntity.ok("envelope");
        }
    }

    private static MockMvc mvc(String token) {
        return MockMvcBuilders.standaloneSetup(new Endpoint(token)).setControllerAdvice(new Greedy()).build();
    }

    private static void expect(String configured, String given, String body, int status) throws Exception {
        var request = post("/internal/x").contentType("application/json").content(body);
        if (given != null) request.header(InternalHttp.TOKEN_HEADER, given);
        mvc(configured).perform(request).andExpect(status().is(status)).andExpect(content().string(""));
    }

    @Test
    void tokenComesFirst() throws Exception {
        for (String body : new String[] {"{", "", "{}"}) {
            expect("secret", null, body, 401);
            expect("secret", "wrong", body, 401);
            expect("", "", body, 401);
        }
    }

    @Test
    void malformedIs400AndUnexpectedIs500WithEmptyBody() throws Exception {
        expect("secret", "secret", "{", 400);
        expect("secret", "secret", "", 400);
        expect("secret", "secret", "{}", 500);
    }
}
