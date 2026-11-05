package com.taskflow;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@DisplayName("Application Context Startup Verification")
class TaskFlowApplicationTests {

    @Test
    @DisplayName("Spring Application Context loads cleanly with test profile")
    void contextLoads() {
        // Assert that Spring container starts without error and bean graph is valid
        assertThat(true).isTrue();
    }
}

