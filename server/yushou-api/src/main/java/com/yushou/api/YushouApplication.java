package com.yushou.api;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {"com.yushou"})
@MapperScan({
        "com.yushou.api.modules",
        "com.yushou.api.auth.mapper",
        "com.yushou.api.workbench.mapper",
        "com.yushou.api.knowledge.mapper",
        "com.yushou.api.document.mapper",
        "com.yushou.api.conversation.mapper",
        "com.yushou.api.task.mapper",
        "com.yushou.api.confirmation.mapper",
        "com.yushou.api.storage.mapper",
        "com.yushou.api.audit.mapper"
})
@EnableScheduling
public class YushouApplication {

    public static void main(String[] args) {
        SpringApplication.run(YushouApplication.class, args);
    }
}
