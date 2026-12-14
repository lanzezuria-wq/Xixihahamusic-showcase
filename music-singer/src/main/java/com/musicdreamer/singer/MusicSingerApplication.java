package com.musicdreamer.singer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * 歌手服务启动类。
 *
 * <p>数据访问统一用 JdbcTemplate，所以不再需要 {@code @MapperScan}；
 * MyBatis-Plus 的注解只用于实体字段映射。</p>
 */
@SpringBootApplication
@EnableDiscoveryClient
@EnableFeignClients(basePackages = "com.musicdreamer.singer.client") // 开启Feign远程调用
@ComponentScan(basePackages = "com.musicdreamer") // 扫描common模块的Bean
@EnableTransactionManagement
public class MusicSingerApplication {
    public static void main(String[] args) {
        SpringApplication.run(MusicSingerApplication.class, args);
    }
}
