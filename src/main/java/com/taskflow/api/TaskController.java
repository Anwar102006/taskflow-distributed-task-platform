package com.taskflow.api;

import com.taskflow.api.dto.TaskSubmissionRequest;
import com.taskflow.api.dto.TaskSubmissionResponse;
import com.taskflow.api.mapper.TaskSubmissionMapper;
import com.taskflow.application.TaskSubmissionCommand;
import com.taskflow.application.TaskSubmissionResult;
import com.taskflow.application.TaskSubmissionService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Objects;

/**
 * REST Controller handling asynchronous task ingestion.
 */
@RestController
@RequestMapping("/api/v1/tasks")
@ConditionalOnProperty(name = "taskflow.api.enabled", havingValue = "true", matchIfMissing = true)
public class TaskController {

    private final TaskSubmissionService taskSubmissionService;
    private final TaskSubmissionMapper taskSubmissionMapper;

    public TaskController(
            TaskSubmissionService taskSubmissionService,
            TaskSubmissionMapper taskSubmissionMapper
    ) {
        this.taskSubmissionService = Objects.requireNonNull(taskSubmissionService, "taskSubmissionService cannot be null");
        this.taskSubmissionMapper = Objects.requireNonNull(taskSubmissionMapper, "taskSubmissionMapper cannot be null");
    }

    @PostMapping(
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<TaskSubmissionResponse> submitTask(@Valid @RequestBody TaskSubmissionRequest request) {
        TaskSubmissionCommand command = taskSubmissionMapper.toCommand(request);
        TaskSubmissionResult result = taskSubmissionService.submitTask(command);
        TaskSubmissionResponse response = taskSubmissionMapper.toResponse(result);

        URI location = URI.create("/api/v1/tasks/" + response.taskId());
        return ResponseEntity.accepted()
                .location(location)
                .body(response);
    }
}

