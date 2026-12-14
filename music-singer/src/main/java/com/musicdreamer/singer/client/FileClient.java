package com.musicdreamer.singer.client;

import com.musicdreamer.common.result.R;
import com.musicdreamer.common.vo.FileVO;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;

/**
 * 调用 music-file 文件服务的 Feign 客户端
 * <p>
 * name = "music-file" 必须与文件服务 spring.application.name 一致。
 * multipart 二进制上传由 spring-cloud-openfeign 内置的 SpringFormEncoder 处理，无需额外依赖。
 */
@FeignClient(name = "music-file", path = "/file")
public interface FileClient {

    /**
     * 对应文件服务的 POST /file/upload/{bizType}
     *
     * @param bizType 业务类型，头像固定传 image
     * @param file    上传的文件
     * @param userId  上传者 id，文件服务需要 X-User-Id 头
     */
    @PostMapping(value = "/upload/{bizType}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    R<FileVO> upload(@PathVariable("bizType") String bizType,
                     @RequestPart("file") MultipartFile file,
                     @RequestHeader("X-User-Id") Long userId);
}
