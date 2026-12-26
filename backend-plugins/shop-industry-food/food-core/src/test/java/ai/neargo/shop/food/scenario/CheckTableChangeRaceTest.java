package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.dto.ClearCheckReq;
import ai.neargo.shop.food.dto.CombineTablesReq;
import ai.neargo.shop.food.dto.OpenCheckReq;
import ai.neargo.shop.food.dto.SaveCheckSeatsReq;
import ai.neargo.shop.food.dto.TableVO;
import ai.neargo.shop.food.dto.TableVersionReq;
import ai.neargo.shop.food.dto.TransferCheckReq;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.impl.CheckServiceImpl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * 换台、并台、部分清台、改人数：开桌台事务之前先问「这张预点单还能不能动」，问完到开事务之间别台可能已经改了它。
 * 全程只给一条连接：问的那一步要是放在桌台事务里，会拿不到第二条而失败。
 */
class CheckTableChangeRaceTest {
    private final CheckServiceTest base = new CheckServiceTest();

    /** 一张坐两桌的预点单；between 是问完之后、开桌台事务之前别台做的事。 */
    private final class Dining {
        final JdbcTemplate db;
        final CheckService service;
        final CheckBusinessGuardService guard = mock(CheckBusinessGuardService.class);
        final AtomicInteger asked = new AtomicInteger();
        final TableVO first;
        final TableVO second;
        final TableVO spare;
        final CheckVO check;
        final String secondOccupancy;
        Runnable between = () -> { };

        Dining(AssertableApplicationContext c) {
            db = base.fixture(c).sql();
            service = c.getBean(CheckService.class);
            first = base.table(c, "T1");
            second = base.table(c, "T2");
            spare = base.table(c, "T3");
            check = service.openCheck("E", "A", "actor", new OpenCheckReq(List.of(first.tableNo(), second.tableNo()), 2,
                    "PREPAY", null, List.of(version(first), version(second)), "EXCLUSIVE", List.of(), null), "open").check();
            secondOccupancy = db.queryForObject("SELECT occupancy_no FROM fnb_table_occupancy WHERE table_no=?",
                    String.class, second.tableNo());
            var own = new TransactionTemplate(c.getBean("transactionManager", PlatformTransactionManager.class));
            own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            doAnswer(call -> {
                asked.incrementAndGet();
                own.executeWithoutResult(s -> between.run());
                return null;
            }).when(guard).admitTableChange(anyString(), anyString(), anyString(), anyBoolean());
            CheckServiceImpl impl = AopTestUtils.getUltimateTargetObject(service);
            impl.setBusinessGuard(guard);
        }

        TableVersionReq version(TableVO table) {
            return new TableVersionReq(table.tableNo(), db.queryForObject(
                    "SELECT version FROM fnb_table WHERE table_no=?", Long.class, table.tableNo()));
        }

        /** 店员按下去的那一次；请求在改动之前就备好，重送时内容一样。 */
        java.util.function.Supplier<Object> request(String change) {
            return switch (change) {
                case "TRANSFER" -> {
                    var req = new TransferCheckReq(0L, "换台", null, List.of(spare.tableNo()),
                            List.of(version(first), version(second), version(spare)));
                    yield () -> service.transferCheck("E", "A", check.checkNo(), "actor", req, "change");
                }
                case "COMBINE" -> {
                    var req = new CombineTablesReq(0L, List.of(version(spare)), "并台");
                    yield () -> service.combineTables("E", "A", check.checkNo(), "actor", req, "change");
                }
                case "CLEAR" -> {
                    var req = new ClearCheckReq(0L, "撤一桌", null, List.of(secondOccupancy));
                    yield () -> service.clearCheck("E", "A", check.checkNo(), "actor", req, "change");
                }
                case "SEATS" -> {
                    var req = new SaveCheckSeatsReq(0L, 5, List.of(), "加人");
                    yield () -> service.saveSeats("E", "A", check.checkNo(), "actor", req, "change");
                }
                default -> throw new IllegalArgumentException(change);
            };
        }

        /** 桌台、占用、操作记录、预点单与它的操作日志。 */
        List<Object> state() {
            return List.of(db.queryForList("SELECT * FROM fnb_table ORDER BY table_no"),
                    db.queryForList("SELECT * FROM fnb_table_occupancy ORDER BY occupancy_no"),
                    db.queryForList("SELECT * FROM fnb_table_operation ORDER BY operation_no"),
                    db.queryForList("SELECT check_no,status,service_state,party_size,version FROM fnb_check"),
                    service.listActions("E", "A", check.checkNo(), null).records());
        }

        void checkBecomes(String set) {
            assertThat(db.update("UPDATE fnb_check SET " + set + " WHERE check_no=?", check.checkNo())).isOne();
        }
    }

    private void dining(Consumer<Dining> test) {
        base.runOnOneConnection(c -> test.accept(new Dining(c)));
    }

    /** 问完「能改」之后预点单被别台结掉、正在结帐、放台或改过：都拒绝，桌台和占用不变。 */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "TRANSFER | status='CLOSED'", "TRANSFER | status='SETTLING'", "TRANSFER | service_state='RELEASED'", "TRANSFER | version=version+1",
        "COMBINE | status='CLOSED'", "COMBINE | status='SETTLING'", "COMBINE | service_state='RELEASED'", "COMBINE | version=version+1",
        "CLEAR | status='CLOSED'", "CLEAR | status='SETTLING'", "CLEAR | service_state='RELEASED'", "CLEAR | version=version+1",
        "SEATS | status='CLOSED'", "SEATS | status='SETTLING'", "SEATS | service_state='RELEASED'", "SEATS | version=version+1"})
    void aCheckChangedAfterAskingRefusesTheTableChange(String change, String elsewhere) {
        dining(t -> {
            var request = t.request(change);
            var before = new java.util.concurrent.atomic.AtomicReference<List<Object>>();
            t.between = () -> {
                t.checkBecomes(elsewhere);
                before.set(t.state());
            };
            DiningSessionTest.code(request::get, ErrorCode.CONFLICT);
            assertThat(t.asked).hasValue(1);
            assertThat(t.state()).isEqualTo(before.get());
        });
    }

    /** 问完之后别台刚好送了单：部分清台拒绝。 */
    @Test
    void anOrderPlacedAfterAskingRefusesThePartialClear() {
        dining(t -> {
            var request = t.request("CLEAR");
            var before = t.state();
            t.between = () -> t.db.update("INSERT INTO fnb_order_batch(entity_no,check_no,batch_no,status)"
                    + " VALUES('E',?,'BATCH','PLACING')", t.check.checkNo());
            DiningSessionTest.code(request::get, ErrorCode.CONFLICT);
            assertThat(t.state()).isEqualTo(before);
        });
    }

    /** 只有守卫看得出来的（冻结、结帐明细、服务单）在问完之后才出现：桌台事务里再核对时拒绝。 */
    @ParameterizedTest
    @ValueSource(strings = {"TRANSFER", "COMBINE", "CLEAR", "SEATS"})
    void aCheckFrozenAfterAskingRefusesTheTableChange(String change) {
        dining(t -> {
            var request = t.request(change);
            var before = t.state();
            doThrow(BizException.of(ErrorCode.CONFLICT)).when(t.guard)
                    .assertTableChangeNow(any(), any(), any(), org.mockito.ArgumentMatchers.eq(change.equals("SEATS")));
            DiningSessionTest.code(request::get, ErrorCode.CONFLICT);
            assertThat(t.asked).hasValue(1);
            assertThat(t.state()).isEqualTo(before);
        });
    }

    /** 做成之后预点单已经结掉，同一操作号重送仍回原来的结果，不再问也不再动桌台。 */
    @ParameterizedTest
    @ValueSource(strings = {"TRANSFER", "COMBINE", "CLEAR", "SEATS"})
    void resendingAFinishedChangeReturnsTheOriginalResult(String change) {
        dining(t -> {
            var request = t.request(change);
            var done = request.get();
            assertThat(t.asked).hasValue(1);
            t.checkBecomes("status='CLOSED'");
            var after = t.state();
            assertThat(request.get()).isEqualTo(done);
            assertThat(t.asked).hasValue(1);
            assertThat(t.state()).isEqualTo(after);
        });
    }

    /** 问的时候等锁超时：照旧回「资源冲突」，桌台不变。 */
    @ParameterizedTest
    @ValueSource(strings = {"TRANSFER", "COMBINE", "CLEAR", "SEATS"})
    void aBusyCheckIsAConflictNotAServerError(String change) {
        dining(t -> {
            var request = t.request(change);
            var before = t.state();
            t.between = () -> { throw new CannotAcquireLockException("busy"); };
            DiningSessionTest.code(request::get, ErrorCode.CONFLICT);
            assertThat(t.state()).isEqualTo(before);
        });
    }

    /** 桌空出来后撤扫码会话失败：不影响已经做完的放台，日志认得出是哪家店哪张桌。 */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aFailedSessionRevokeSaysWhichTable(CapturedOutput output) {
        base.run(c -> {
            base.fixture(c);
            var table = base.table(c, "T1");
            var check = c.getBean(CheckService.class)
                    .openCheck("E", "A", "actor", base.open(table, 2, "EXCLUSIVE"), "open").check();
            CheckServiceTest.tableOps(c, (entity, store, no, actor) -> { throw new IllegalStateException("down"); })
                    .release("E", "A", check.checkNo(), "actor");
            assertThat(output).contains("food-table-vacated store=A table=" + table.tableNo());
        });
    }
}
