package com.resort.booking;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * 全项目统一的时钟来源（契约 §1.3：时区 Asia/Shanghai）。
 * 15 分钟未付过期任务是「按时间判断」的逻辑，必须能注入固定 Clock 才能测边界，
 * 所以不让 Service 直接调 LocalDateTime.now()。
 */
@Configuration
public class BookingClockConfig {

    @Bean
    public Clock resortClock() {
        return Clock.system(ZoneId.of("Asia/Shanghai"));
    }
}
