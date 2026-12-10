package com.aiinquiry;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 定时任务开关。
 *
 * 目前只有一个用处：清扫内存里没人要的问诊会话（{@code ConsultService#sweepIdle}）。
 * 不开这个注解，那个方法就是个普通方法，一次都不会跑 —— 会话只涨不落，跑一天就撑爆内存。
 */
@EnableScheduling
@SpringBootApplication
@MapperScan("com.aiinquiry.**.mapper")
public class AiInquiryApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiInquiryApplication.class, args);
    }
}
