package com.yushou.api;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {"com.yushou"})
@MapperScan({
        "com.yushou.api.modules",
        "com.yushou.mapper"
})
@EnableScheduling
public class YushouApplication {

    public static void main(String[] args) {
        SpringApplication.run(YushouApplication.class, args);
    }
}
