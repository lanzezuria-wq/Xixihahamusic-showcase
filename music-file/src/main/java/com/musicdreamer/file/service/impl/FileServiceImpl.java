package com.musicdreamer.file.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.ResultCodeEnum;
import com.musicdreamer.file.config.FileStorageConfig;
import com.musicdreamer.file.dto.FileQueryDTO;
import com.musicdreamer.file.entity.FileMetadata;
import com.musicdreamer.file.mapper.FileMetadataMapper;
import com.musicdreamer.file.service.FileDownloadResult;
import com.musicdreamer.file.service.FileService;
import com.musicdreamer.common.vo.FileVO;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class FileServiceImpl extends ServiceImpl<FileMetadataMapper, FileMetadata> implements FileService {

    private final FileStorageConfig storageConfig;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    /** 日期目录格式 yyyy/MM/dd */
    private static final DateTimeFormatter DATE_DIR_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    /**
     * 启动时确保存储根目录存在
     */
    @PostConstruct
    public void initStorage() throws IOException {
        Path root = Paths.get(storageConfig.getStorageRoot()).toAbsolutePath().normalize();
        Files.createDirectories(root);
        log.info("[music-file] 存储根目录已就绪: {}", root);
    }

    @Override
    public FileVO upload(MultipartFile file, String bizType, Long uploaderId) throws IOException {
        // 1. 校验文件
        if (file == null || file.isEmpty()) {
            throw new GlobalException("上传文件不能为空");
        }
        if (uploaderId == null) {
            throw new GlobalException(ResultCodeEnum.UNAUTHORIZED);
        }

        // 2. 校验业务类型
        if (!StringUtils.hasText(bizType)) {
            bizType = "file";
        }
        if (!storageConfig.getAllowedBizTypes().contains(bizType)) {
            throw new GlobalException(ResultCodeEnum.FILE_TYPE_NOT_SUPPORTED);
        }

        // 3. 校验大小（兜底，Spring 上传阶段已经限制过 max-file-size）
        long size = file.getSize();
        if (size > storageConfig.getMaxFileSize()) {
            throw new GlobalException(ResultCodeEnum.FILE_SIZE_EXCEED);
        }

        // 4. 解析原始文件名和扩展名
        String originalName = file.getOriginalFilename();
        if (!StringUtils.hasText(originalName)) {
            originalName = "unknown";
        }
        String ext = "";
        int dotIdx = originalName.lastIndexOf('.');
        if (dotIdx > -1 && dotIdx < originalName.length() - 1) {
            ext = originalName.substring(dotIdx).toLowerCase();
        }

        String trustedMime=file.getContentType();
        if ("song".equals(bizType)) {
            if (db.queryForObject("SELECT COUNT(*) FROM singer WHERE user_id=? AND status=1 AND deleted=0",Integer.class,uploaderId)!=1) throw new GlobalException(403,"请先通过歌手入驻审核");
            if (size>50L*1024*1024) throw new GlobalException(413,"音频不能超过50MB");
            byte[] h; try(var in=file.getInputStream()) { h=in.readNBytes(16); }
            boolean wav=h.length>=12 && new String(h,0,4,java.nio.charset.StandardCharsets.US_ASCII).equals("RIFF") && new String(h,8,4,java.nio.charset.StandardCharsets.US_ASCII).equals("WAVE");
            boolean mp3=h.length>=3 && ((h[0]=='I' && h[1]=='D' && h[2]=='3') || ((h[0]&255)==255 && (h[1]&224)==224));
            if (!(ext.equals(".wav")&&wav) && !(ext.equals(".mp3")&&mp3)) throw new GlobalException(400,"请上传有效的MP3或WAV音频");
            trustedMime=wav?"audio/wav":"audio/mpeg";
        } else if ("image".equals(bizType)) {
            if (size>5L*1024*1024 || !(ext.equals(".png")||ext.equals(".jpg")||ext.equals(".jpeg"))) throw new GlobalException(400,"封面仅支持5MB以内PNG或JPG");
            try(var in=file.getInputStream()) { if(javax.imageio.ImageIO.read(in)==null) throw new GlobalException(400,"图片内容无效"); }
            trustedMime=ext.equals(".png")?"image/png":"image/jpeg";
        } else if ("lyric".equals(bizType)) {
            if(size>1024*1024 || !(ext.equals(".lrc")||ext.equals(".txt"))) throw new GlobalException(400,"歌词仅支持1MB以内LRC或TXT");
            try { java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(file.getBytes())); }
            catch(java.nio.charset.CharacterCodingException e) { throw new GlobalException(400,"歌词需为UTF-8编码"); }
            trustedMime="text/plain;charset=UTF-8";
        } else { trustedMime="application/octet-stream"; }
        // 5. 生成存储路径：{bizType}/{yyyy/MM/dd}/{uuid}{ext}
        String dateDir = LocalDate.now().format(DATE_DIR_FORMAT);
        String storedName = UUID.randomUUID().toString().replace("-", "") + ext;
        String relativePath = bizType + "/" + dateDir + "/" + storedName;

        Path root = Paths.get(storageConfig.getStorageRoot()).toAbsolutePath().normalize();
        Path target = root.resolve(relativePath).normalize();

        // 防路径穿越：resolved 必须仍在 root 之下
        if (!target.startsWith(root)) {
            throw new GlobalException("非法的文件路径");
        }

        // 6. 创建子目录并写入
        Files.createDirectories(target.getParent());
        try (var in = file.getInputStream()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            log.error("[music-file] 文件写入失败: path={}", target, e);
            throw new GlobalException(ResultCodeEnum.FILE_UPLOAD_ERROR);
        }

        // 7. 保存元数据
        FileMetadata meta = new FileMetadata();
        meta.setOriginalName(originalName);
        meta.setStoredName(storedName);
        meta.setBizType(bizType);
        meta.setRelativePath(relativePath);
        meta.setContentType(trustedMime);
        meta.setSize(size);
        meta.setUploaderId(uploaderId);
        save(meta);

        log.info("[music-file] 文件上传成功: id={}, bizType={}, size={}, uploader={}",
                meta.getId(), bizType, size, uploaderId);

        return toVO(meta);
    }

    @Override
    public FileDownloadResult loadAsResource(Long id) {
        FileMetadata meta = getMetadata(id);
        Path root = Paths.get(storageConfig.getStorageRoot()).toAbsolutePath().normalize();
        Path file = root.resolve(meta.getRelativePath()).normalize();
        if (!file.startsWith(root) || !Files.exists(file)) {
            throw new GlobalException(ResultCodeEnum.FILE_NOT_FOUND);
        }
        return new FileDownloadResult(meta, new FileSystemResource(file));
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public void delete(Long id, Long operatorId, Integer operatorRole) {
        if(db.queryForList("SELECT id FROM file_metadata WHERE id=? AND deleted=0 FOR UPDATE",Long.class,id).isEmpty())
            throw new GlobalException(ResultCodeEnum.FILE_NOT_FOUND);
        FileMetadata meta = getMetadata(id);

        // 仅上传者本人或管理员（role=1）可删除
        boolean isOwner = operatorId != null && operatorId.equals(meta.getUploaderId());
        boolean isAdmin  = operatorRole != null && operatorRole == 1;
        if (!isOwner && !isAdmin) {
            throw new GlobalException(ResultCodeEnum.FILE_DELETE_FORBIDDEN);
        }

        if (db.queryForObject("SELECT COUNT(*) FROM song WHERE deleted=0 AND (audio_file_id=? OR cover_file_id=?)",Integer.class,id,id)>0) throw new GlobalException(409,"文件已被作品引用，不能删除");
        if(db.queryForObject("SELECT COUNT(*) FROM playlist WHERE cover_file_id=? AND deleted=0",Integer.class,id)>0) throw new GlobalException(409,"文件已被歌单引用，不能删除");
        if(db.queryForObject("SELECT COUNT(*) FROM user_avatar WHERE file_id=?",Integer.class,id)>0
                || db.queryForObject("SELECT COUNT(*) FROM singer WHERE singer_avatar=? AND deleted=0",Integer.class,"/file/preview/"+id)>0)
            throw new GlobalException(409,"文件已被头像引用，不能删除");
        // 1. 删数据库（逻辑删除）
        removeById(id);

        // 数据库提交后才删除磁盘文件，回滚时仍保留可读的原件。
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
            new org.springframework.transaction.support.TransactionSynchronization() {
                @Override public void afterCommit() { deleteFromDisk(meta); }
            });
        log.info("[music-file] 文件已删除: id={}, operator={}, role={}", id, operatorId, operatorRole);
    }

    private void deleteFromDisk(FileMetadata meta) {
        try {
            Path root = Paths.get(storageConfig.getStorageRoot()).toAbsolutePath().normalize();
            Path file = root.resolve(meta.getRelativePath()).normalize();
            if (file.startsWith(root)) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            // 磁盘文件删不掉不影响业务主流程，仅记录
            log.warn("[music-file] 删除磁盘文件失败: id={}, err={}", meta.getId(), e.getMessage());
        }
    }

    @Override
    public FileMetadata getMetadata(Long id) {
        FileMetadata meta = getById(id);
        if (meta == null) {
            throw new GlobalException(ResultCodeEnum.FILE_NOT_FOUND);
        }
        return meta;
    }

    @Override
    public Page<FileMetadata> pageQuery(FileQueryDTO q) {
        LambdaQueryWrapper<FileMetadata> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(q.getBizType())) {
            wrapper.eq(FileMetadata::getBizType, q.getBizType());
        }
        if (q.getUploaderId() != null) {
            wrapper.eq(FileMetadata::getUploaderId, q.getUploaderId());
        }
        if (StringUtils.hasText(q.getNameKeyword())) {
            wrapper.like(FileMetadata::getOriginalName, q.getNameKeyword());
        }
        wrapper.orderByDesc(FileMetadata::getCreateTime);
        return page(new Page<>(q.getCurrent(), q.getSize()), wrapper);
    }

    /**
     * 实体 -> VO，给前端 url / previewUrl 拼前缀
     */
    private FileVO toVO(FileMetadata meta) {
        String url = "/file/download/" + meta.getId();
        String previewUrl = "/file/preview/" + meta.getId();
        return FileVO.builder()
                .id(meta.getId())
                .originalName(meta.getOriginalName())
                .bizType(meta.getBizType())
                .contentType(meta.getContentType())
                .size(meta.getSize())
                .uploaderId(meta.getUploaderId())
                .url(url)
                .previewUrl(previewUrl)
                .createTime(meta.getCreateTime())
                .build();
    }
}
