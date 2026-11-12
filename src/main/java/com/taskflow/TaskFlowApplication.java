package com.taskflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

import java.util.Arrays;
import java.util.Map;

/**
 * TaskFlow Platform - Distributed Task Processing and Automation Platform.
 * <p>
 * Modular Monolith architecture supporting dual runtime profiles:
 * - 'api': Dedicated HTTP intake, authentication, and state management.
 * - 'worker': Multi-lane priority polling, task execution, heartbeat emission, and zombie recovery.
 * - 'all-in-one' / 'dev': Unified process running both API and Worker layers.
 */
@SpringBootApplication(exclude = {UserDetailsServiceAutoConfiguration.class})
public class TaskFlowApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(TaskFlowApplication.class);
        if (isProvisionAdminInvocation(args)) {
            app.setWebApplicationType(WebApplicationType.NONE);
            app.setDefaultProperties(Map.of(
                    "taskflow.api.enabled", "false",
                    "taskflow.worker.enabled", "false"
            ));
        }
        app.run(args);
    }

    static boolean isProvisionAdminInvocation(String[] args) {
        if (args == null) {
            return false;
        }
        return Arrays.stream(args)
                .anyMatch(arg -> "--provision-admin".equals(arg) || arg.startsWith("--provision-admin="));
    }
}

