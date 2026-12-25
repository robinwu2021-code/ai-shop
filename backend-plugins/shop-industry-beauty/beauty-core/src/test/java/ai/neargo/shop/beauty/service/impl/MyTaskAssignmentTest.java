package ai.neargo.shop.beauty.service.impl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyServiceStep;
import ai.neargo.shop.beauty.policy.ServiceExecutionAccess.Current;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort.OperatorPersonnelFact;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class MyTaskAssignmentTest {
    private static final Instant NOW = Instant.parse("2026-12-23T05:00:00Z");
    private static final ServiceTaskWorkflowServiceImpl.Shown SHOWN =
            new ServiceTaskWorkflowServiceImpl.Shown(null, null, null, null, null, null);

    @Test
    void overrunStartsOnlyAfterTheExpectedEnd() {
        var task = new BtyServiceTask();
        task.setStatus(BtyServiceTask.IN_SERVICE);
        task.setVersion(1L);
        assertFalse(ServiceTaskWorkflowServiceImpl.project(task, List.of(), "P1", null, NOW, null, SHOWN).overrun());
        assertFalse(ServiceTaskWorkflowServiceImpl.project(task, List.of(), "P1", NOW, NOW, null, SHOWN).overrun());
        var late = ServiceTaskWorkflowServiceImpl.project(task, List.of(), "P1", NOW.minusSeconds(60), NOW, null, SHOWN);
        assertTrue(late.overrun());
        assertTrue(late.expectedEndAt().toInstant().equals(NOW.minusSeconds(60)));
    }

    @Test
    void activeAssignmentMustMatchBothItemAndLinkedPerson() {
        var personnel = mock(OperatorPersonnelFact.class);
        when(personnel.personnelNo()).thenReturn("P1");
        var current = new Current(null, personnel, "scope");
        var task = new BtyServiceTask();
        task.setAppointmentItemNo("A");
        var link = new AppointmentAssignmentVO("A", null, "P1", null, null, null);
        var snapshot = new WorkOrderCoordinator.TaskExecutionSnapshot(1, "ASSIGNED", null, List.of(link), null, null, null);
        assertTrue(ServiceTaskWorkflowServiceImpl.assigned(snapshot, task, current));
        task.setAppointmentItemNo("B");
        assertFalse(ServiceTaskWorkflowServiceImpl.assigned(snapshot, task, current));
        task.setAppointmentItemNo("A");
        when(personnel.personnelNo()).thenReturn("P2");
        assertFalse(ServiceTaskWorkflowServiceImpl.assigned(snapshot, task, current));
    }

    @Test
    void onlyFinishedStepsAllowCompletion() {
        var task = new BtyServiceTask();
        task.setStatus(BtyServiceTask.IN_SERVICE);
        task.setVersion(3L);
        var step = new BtyServiceStep();
        step.setStepNo("S1");
        step.setStatus(BtyServiceStep.IN_PROGRESS);
        var active = ServiceTaskWorkflowServiceImpl.project(task, List.of(step), "P1", null, NOW, null, SHOWN);
        assertTrue("S1".equals(active.activeStepNo()));
        assertFalse(active.canComplete());
        step.setStatus(BtyServiceStep.PENDING);
        assertFalse(ServiceTaskWorkflowServiceImpl.project(task, List.of(step), "P1", null, NOW, null, SHOWN).canComplete());
        step.setStatus(BtyServiceStep.DONE);
        assertTrue(ServiceTaskWorkflowServiceImpl.project(task, List.of(step), "P1", null, NOW, null, SHOWN).canComplete());
        task.setStatus(BtyServiceTask.PAUSED);
        assertFalse(ServiceTaskWorkflowServiceImpl.project(task, List.of(step), "P1", null, NOW, null, SHOWN).canComplete());
    }
}
