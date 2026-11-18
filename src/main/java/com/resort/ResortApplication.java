package com.resort;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 全项目唯一的 main，由集成 owner 建骨架时写一次，另外两人永远不用改、也不用 import。
 * 容器会扫描 com.resort 下所有包，各人新建的 @RestController / @Service 会被自动发现。
 */
@SpringBootApplication
public class ResortApplication {

    public static void main(String[] args) {
        SpringApplication.run(ResortApplication.class, args);
    }
}
