package com.zhongyuan.dashboard;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Spring Boot 启动入口。
 *
 * @EnableScheduling 开启定时任务，使 CampusEnergyService 能周期性清洗数据并推送快照。
 */
@EnableScheduling
@SpringBootApplication
public class DashboardBackendApplication {

    public static void main(String[] args) {
        SpringApplication.run(DashboardBackendApplication.class, args);
    }
}
