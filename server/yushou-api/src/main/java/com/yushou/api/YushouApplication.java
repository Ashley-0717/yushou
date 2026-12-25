package com.yushou.api;

import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.mybatis.spring.annotation.MapperScans;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {"com.yushou"})
// 两段扫描，兼顾主线与 B3 的约定：
// 1) com.yushou.api.modules 下除 Mapper 外还有 Service/Port 等普通接口，必须限定 @Mapper 注解，避免被 MyBatis 误注册成 Mapper Bean；
// 2) 主线的 Mapper 已在 dev 归口到独立模块 yushou-mapper（com.yushou.mapper，类上均标了 @Mapper），这里直接按包名扫描即可。
@MapperScans({
        @MapperScan(basePackages = "com.yushou.api.modules", annotationClass = Mapper.class),
        @MapperScan("com.yushou.mapper")
})
@EnableScheduling
public class YushouApplication {

    public static void main(String[] args) {
        SpringApplication.run(YushouApplication.class, args);
    }
}
