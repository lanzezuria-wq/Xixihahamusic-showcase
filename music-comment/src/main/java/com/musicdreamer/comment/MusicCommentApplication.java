package com.musicdreamer.comment;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.context.annotation.ComponentScan;

@SpringBootApplication
@EnableDiscoveryClient
@ComponentScan(basePackages = "com.musicdreamer") // 扫描 common 模块的 Bean
public class MusicCommentApplication {
    public static void main(String[] args) {
        SpringApplication.run(MusicCommentApplication.class, args);
    }
}
