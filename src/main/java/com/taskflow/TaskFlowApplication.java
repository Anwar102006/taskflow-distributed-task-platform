package com.taskflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * TaskFlow Platform - Distributed Task Processing and Automation Platform.
 * <p>
 * Modular Monolith architecture supporting dual runtime profiles:
 * - 'api': Dedicated HTTP intake, authentication, and state management.
 * - 'worker': Multi-lane priority polling, task execution, heartbeat emission, and zombie recovery.
 * - 'all-in-one' / 'dev': Unified process running both API and Worker layers.
 */
@SpringBootApplication
public class TaskFlowApplication {

    public static void main(String[] args) {
        SpringApplication.run(TaskFlowApplication.class, args);
    }
}

