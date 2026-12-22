package ai.neargo.shop.portal.biz.pay;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import ai.neargo.shop.trade.service.StoreOrderSplitService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderSplitService.LineRef;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 建立分账的请求体（TDD-餐饮分账收款 §2）：按菜分的行原样交给服务，旧两种方式的请求体不变。 */
class BizStoreOrderSplitControllerTest {

    private static final String URL = "/biz/store-orders/split-plans/create";

    private final StoreOrderSplitService service = mock(StoreOrderSplitService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var user = new LoginUser(Realm.MERCHANT, SubjectKind.USR, "U1", "o", List.of(), List.of(), null, null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        BizContext.set(new BizContext("E1", Set.of(), Set.of()).withStore("S1"));
        mvc = MockMvcBuilders.standaloneSetup(new BizStoreOrderSplitController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @AfterEach
    void tearDown() {
        BizContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void byLinePassesTheLinesThrough() throws Exception {
        send("""
                {"storeOrderNo":"SO1","mode":"BY_LINE","reason":"各付各的","proratedLineNos":[3],
                 "shares":[{"lines":[{"lineNo":1,"quantity":1}]},{"lines":[{"lineNo":2,"quantity":2}]}]}
                """);
        verify(service).create(any(), eq(new CreateCmd("SO1", "BY_LINE", null, null,
                List.of(List.of(new LineRef(1, 1)), List.of(new LineRef(2, 2))), List.of(3), "各付各的")));
    }

    @Test
    void theOldBodyStillWorks() throws Exception {
        send("{\"storeOrderNo\":\"SO1\",\"mode\":\"BY_PERSON\",\"persons\":3,\"reason\":\"平分\"}");
        verify(service).create(any(), eq(new CreateCmd("SO1", "BY_PERSON", 3, null, "平分")));
    }

    @Test
    void malformedLinesAreRejectedBeforeTheService() throws Exception {
        for (String shares : List.of("[{\"lines\":[]},{\"lines\":[]}]", "[{\"lines\":[{\"lineNo\":0,\"quantity\":1}]}]",
                "[{\"lines\":[{\"lineNo\":1}]}]", "[null]")) {
            mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(
                            "{\"storeOrderNo\":\"SO1\",\"mode\":\"BY_LINE\",\"reason\":\"x\",\"shares\":" + shares + "}"))
                    .andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
        }
        verifyNoMoreInteractions(service);
    }

    private void send(String body) throws Exception {
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
    }
}
