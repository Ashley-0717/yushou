package com.yushou.api;

import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {"com.yushou"})
// 仅把标注 @Mapper 的接口注册为 MyBatis Mapper：modules 包下还有 Service/Port 等普通接口，
// 若不限定注解会被 MapperScanner 误注册，与 @Service 实现产生同类型多 Bean 冲突
@MapperScan(basePackages = "com.yushou.api.modules", annotationClass = Mapper.class)
@EnableScheduling
public class YushouApplication {

    public static void main(String[] args) {
        SpringApplication.run(YushouApplication.class, args);
    }
}
