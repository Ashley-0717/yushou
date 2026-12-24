package com.yushou.api;

import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.mybatis.spring.annotation.MapperScans;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {"com.yushou"})
// modules 包下除 Mapper 外还有 Service/Port 等普通接口，限定 @Mapper 注解避免被误注册成 Mapper Bean；
// 其余包沿用主线的显式包名扫描（第五章~第十五章的 mapper 未标 @Mapper），并包含独立的 yushou-mapper 模块
@MapperScans({
        @MapperScan(basePackages = "com.yushou.api.modules", annotationClass = Mapper.class),
        @MapperScan({
                "com.yushou.api.auth.mapper",
                "com.yushou.api.workbench.mapper",
                "com.yushou.api.knowledge.mapper",
                "com.yushou.api.document.mapper",
                "com.yushou.api.conversation.mapper",
                "com.yushou.api.task.mapper",
                "com.yushou.api.confirmation.mapper",
                "com.yushou.api.audit.mapper",
                "com.yushou.mapper"
        })
})
@EnableScheduling
public class YushouApplication {

    public static void main(String[] args) {
        SpringApplication.run(YushouApplication.class, args);
    }
}
