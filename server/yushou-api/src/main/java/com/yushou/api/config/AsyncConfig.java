package com.yushou.api.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Map;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 异步任务线程池（文档解析、摘要/比对/起草、对话回答生成）。
 * 线程池有界队列 + CallerRunsPolicy，避免任务高峰丢任务；业务日志自行传递 traceId/tenantId。
 */
@Configuration
public class AsyncConfig {

    public static final String TASK_EXECUTOR = "yushouTaskExecutor";
    public static final String SSE_EXECUTOR = "yushouSseExecutor";

    @Bean(name = TASK_EXECUTOR)
    public ThreadPoolTaskExecutor yushouTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(200);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("yushou-task-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(20);
        executor.initialize();
        return executor;
    }

    /** 任务 SSE 推送线程池：长连接优先，避免占用业务任务线程池 */
    @Bean(name = SSE_EXECUTOR)
    public ThreadPoolTaskExecutor yushouSseExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(32);
        executor.setQueueCapacity(100);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("yushou-sse-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.initialize();
        return executor;
    }
}
