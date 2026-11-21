package com.taskboard;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Main entry point for the TaskBoard application.
 * A real-time task board system with WebSocket support, Redis caching, and RabbitMQ messaging.
 *
 * <p>Scheduling is enabled for the outbox relay, which drains recorded integration events to the
 * message bus.
 */
@SpringBootApplication
@EnableScheduling
public class TaskBoardApplication {

    public static void main(String[] args) {
        SpringApplication.run(TaskBoardApplication.class, args);
    }
}
