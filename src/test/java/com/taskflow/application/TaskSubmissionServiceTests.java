package com.taskflow.application;

import com.taskflow.domain.exception.DomainValidationException;
import com.taskflow.domain.model.Task;
import com.taskflow.domain.model.TaskPriority;
import com.taskflow.domain.model.TaskStatus;
import com.taskflow.domain.port.TaskRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TaskSubmissionService Unit Verification")
class TaskSubmissionServiceTests {

    @Mock
    private TaskRepository taskRepository;

    @InjectMocks
    private TaskSubmissionService service;

    @Test
    @DisplayName("Immediate submission delegates to Task.create defaults and flags database clock usage")
    void immediateSubmissionUsesDatabaseClockFlag() {
        when(taskRepository.persistNew(any(Task.class), eq(true)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TaskSubmissionCommand command = new TaskSubmissionCommand(
                "INVOICE_EXPORT",
                TaskPriority.NORMAL,
                "{\"invoiceId\":\"INV-1\"}",
                null,
                TaskSubmissionCommand.DEFAULT_TIMEOUT_SECONDS,
                TaskSubmissionCommand.DEFAULT_MAX_RETRIES,
                TaskSubmissionCommand.DEFAULT_CREATED_BY
        );

        TaskSubmissionResult result = service.submitTask(command);

        ArgumentCaptor<Task> taskCaptor = ArgumentCaptor.forClass(Task.class);
        verify(taskRepository).persistNew(taskCaptor.capture(), eq(true));
        Task created = taskCaptor.getValue();

        assertThat(created.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(created.getPriority()).isEqualTo(TaskPriority.NORMAL);
        assertThat(created.getPriorityRank()).isEqualTo((short) 2);
        assertThat(created.getRetryCount()).isEqualTo(0);
        assertThat(created.getNextAttemptNumber()).isEqualTo(1);
        assertThat(created.getFencingToken()).isEqualTo(0L);
        assertThat(created.getTimeoutSeconds()).isEqualTo(300);
        assertThat(created.getMaxRetries()).isEqualTo(3);

        assertThat(result.taskId()).isEqualTo(created.getId());
        assertThat(result.status()).isEqualTo(TaskStatus.PENDING);
        assertThat(result.priority()).isEqualTo(TaskPriority.NORMAL);
    }

    @Test
    @DisplayName("Future scheduled submission preserves explicit timestamp, uses PENDING status, and clears dbClock flag")
    void futureSubmissionPreservesTimestampAndUsesPendingStatus() {
        Instant futureTime = Instant.now().plus(2, ChronoUnit.HOURS);
        when(taskRepository.persistNew(any(Task.class), eq(false)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TaskSubmissionCommand command = new TaskSubmissionCommand(
                "REPORT_BUILD",
                TaskPriority.CRITICAL,
                "{\"region\":\"EU\"}",
                futureTime,
                600,
                5,
                "SYSTEM"
        );

        TaskSubmissionResult result = service.submitTask(command);

        ArgumentCaptor<Task> taskCaptor = ArgumentCaptor.forClass(Task.class);
        verify(taskRepository).persistNew(taskCaptor.capture(), eq(false));
        Task created = taskCaptor.getValue();

        assertThat(created.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(created.getPriority()).isEqualTo(TaskPriority.CRITICAL);
        assertThat(created.getPriorityRank()).isEqualTo((short) 4);
        assertThat(created.getScheduledAt()).isEqualTo(futureTime);
        assertThat(result.scheduledAt()).isEqualTo(futureTime);
        assertThat(result.status()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    @DisplayName("Command validation rejects blank taskType, non-positive timeout, and negative maxRetries")
    void commandRejectsInvalidDomainParameters() {
        assertThatThrownBy(() -> new TaskSubmissionCommand(
                " ", TaskPriority.NORMAL, "{}", null, 300, 3, "SYSTEM"))
                .isInstanceOf(DomainValidationException.class);

        assertThatThrownBy(() -> new TaskSubmissionCommand(
                "JOB", TaskPriority.NORMAL, "{}", null, 0, 3, "SYSTEM"))
                .isInstanceOf(DomainValidationException.class);

        assertThatThrownBy(() -> new TaskSubmissionCommand(
                "JOB", TaskPriority.NORMAL, "{}", null, 300, -1, "SYSTEM"))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    @DisplayName("Persistence exceptions propagate for transaction rollback without false success")
    void persistenceFailurePropagates() {
        when(taskRepository.persistNew(any(Task.class), eq(true)))
                .thenThrow(new DataAccessResourceFailureException("DB down"));

        TaskSubmissionCommand command = new TaskSubmissionCommand(
                "EMAIL_SEND",
                TaskPriority.HIGH,
                "{\"to\":\"a@b.com\"}",
                null,
                120,
                2,
                "SYSTEM"
        );

        assertThatThrownBy(() -> service.submitTask(command))
                .isInstanceOf(DataAccessResourceFailureException.class);
    }
}

