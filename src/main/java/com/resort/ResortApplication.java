package com.resort;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.TimeZone;

/**
 * 全项目唯一的 main，由集成 owner 维护，另外两人不用改、也不用 import。
 * 容器会扫描 com.resort 下所有包，各人新建的 @RestController / @Service 会被自动发现。
 * @EnableScheduling：打开两个定时任务（入住前 1 天提醒、15 分钟未付取消）。
 * 时区固定 Asia/Shanghai（契约 §1.3），否则服务器在别的时区时「15 分钟」和「次日」都会算错。
 */
@SpringBootApplication
@EnableScheduling
public class ResortApplication {

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        SpringApplication.run(ResortApplication.class, args);
    }
}
