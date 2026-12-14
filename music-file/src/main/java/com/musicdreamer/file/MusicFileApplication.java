package com.musicdreamer.file;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * 文件管理微服务启动类
 * <p>
 * 提供图片、文件、歌词、歌曲的上传/下载/预览/删除/分页查询。
 * 存储方式：本地文件系统（路径规则：{storageRoot}/{bizType}/{yyyy}/{MM}/{dd}/{uuid}.{ext}）
 * 文件元数据保存在 MySQL 表 file_metadata。
 */
@SpringBootApplication
@EnableDiscoveryClient
@EnableTransactionManagement
@ComponentScan(basePackages = "com.musicdreamer") // 扫描 common 模块的 Bean（GlobalExceptionHandler 等）
@ConfigurationPropertiesScan(basePackages = "com.musicdreamer.file") // 自动加载 @ConfigurationProperties 类
@MapperScan("com.musicdreamer.file.mapper")
public class MusicFileApplication {
    public static void main(String[] args) {
        SpringApplication.run(MusicFileApplication.class, args);
    }
}
