package com.musicdreamer.file.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.musicdreamer.file.dto.FileQueryDTO;
import com.musicdreamer.common.vo.FileVO;
import com.musicdreamer.file.entity.FileMetadata;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * 文件管理 Service 接口
 */
public interface FileService extends IService<FileMetadata> {

    /**
     * 上传文件
     *
     * @param file       上传的 multipart 文件
     * @param bizType    业务类型（image/file/lyric/song）
     * @param uploaderId 上传者用户 id（来自网关注入的 X-User-Id）
     * @return 文件信息 VO
     */
    FileVO upload(MultipartFile file, String bizType, Long uploaderId) throws IOException;

    /**
     * 根据 id 加载磁盘文件资源（用于下载/预览）
     */
    FileDownloadResult loadAsResource(Long id);

    /**
     * 删除文件（磁盘 + 数据库元数据）
     *
     * @param id            文件 id
     * @param operatorId    当前操作用户 id
     * @param operatorRole  当前操作用户角色（0普通 1管理员，管理员可删任意文件）
     */
    void delete(Long id, Long operatorId, Integer operatorRole);

    /**
     * 获取单个文件元数据
     */
    FileMetadata getMetadata(Long id);

    /**
     * 分页查询
     */
    Page<FileMetadata> pageQuery(FileQueryDTO query);
}
