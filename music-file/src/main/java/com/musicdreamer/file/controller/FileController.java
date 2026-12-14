package com.musicdreamer.file.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.musicdreamer.common.result.R;
import com.musicdreamer.file.dto.FileQueryDTO;
import com.musicdreamer.file.entity.FileMetadata;
import com.musicdreamer.file.service.FileService;
import com.musicdreamer.file.service.FileDownloadResult;
import com.musicdreamer.common.vo.FileVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 文件管理 Controller
 * <p>
 * 所有接口都经过 music-gateway 网关统一鉴权（白名单外的接口必须带 JWT）。
 * 网关会从 token 解析 userId / role 写入 X-User-Id / X-User-Role 头。
 */
@Slf4j
@RestController
@RequestMapping("/file")
@RequiredArgsConstructor
public class FileController {

    private final FileService fileService;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    @GetMapping("/avatar/{userId}")
    public ResponseEntity<Resource> avatar(@PathVariable long userId) {
        var ids=db.queryForList("SELECT a.file_id FROM user_avatar a JOIN sys_user u ON u.id=a.user_id WHERE a.user_id=? AND u.deleted=0",Long.class,userId);
        if(ids.isEmpty()) throw new com.musicdreamer.common.exception.GlobalException(404,"头像尚未设置");
        return buildResponse(fileService.loadAsResource(ids.get(0)),true);
    }

    @GetMapping("/singer/{singerId}/avatar")
    public ResponseEntity<Resource> singerAvatar(@PathVariable long singerId) {
        var urls=db.queryForList("SELECT singer_avatar FROM singer WHERE id=? AND status=1 AND deleted=0",String.class,singerId);
        if(urls.isEmpty() || urls.get(0)==null || !urls.get(0).matches("/file/preview/[0-9]+"))
            throw new com.musicdreamer.common.exception.GlobalException(404,"歌手头像尚未公开");
        long fileId=Long.parseLong(urls.get(0).substring("/file/preview/".length()));
        if(!"image".equals(fileService.getMetadata(fileId).getBizType())) throw new com.musicdreamer.common.exception.GlobalException(404,"头像不存在");
        return buildResponse(fileService.loadAsResource(fileId),true);
    }
    private void access(Long id) {
        var uid=com.musicdreamer.common.util.RequestUser.id();
        var owner=fileService.getMetadata(id).getUploaderId();
        com.musicdreamer.common.util.RequestUser.owner(owner);
        if(uid!=owner && db.queryForObject("SELECT COUNT(*) FROM playlist WHERE cover_file_id=? AND visibility=0 AND deleted=0",Integer.class,id)>0) throw new com.musicdreamer.common.exception.GlobalException(403,"私有歌单封面仅本人可见");
    }
    @GetMapping("/playlist/{id}/cover")
    public ResponseEntity<Resource> playlistCover(@PathVariable long id) {
        var ids=db.queryForList("SELECT cover_file_id FROM playlist WHERE id=? AND deleted=0 AND visibility=1 AND cover_file_id IS NOT NULL",Long.class,id);
        if(ids.isEmpty()) throw new com.musicdreamer.common.exception.GlobalException(404,"封面不存在或非公开");
        return buildResponse(fileService.loadAsResource(ids.get(0)),true);
    }
    @GetMapping("/playlist-private/{id}/cover")
    public ResponseEntity<Resource> privateCover(@PathVariable long id) {
        var ids=db.queryForList("SELECT cover_file_id FROM playlist WHERE id=? AND user_id=? AND deleted=0 AND cover_file_id IS NOT NULL",Long.class,id,com.musicdreamer.common.util.RequestUser.id());
        if(ids.isEmpty()) throw new com.musicdreamer.common.exception.GlobalException(404,"封面不存在或无权访问");
        return buildResponse(fileService.loadAsResource(ids.get(0)),true);
    }

    /** Publication is checked on every request, including byte-range requests. */
    @GetMapping("/song/{songId}/{kind}")
    public ResponseEntity<Resource> publicMedia(@PathVariable long songId,@PathVariable String kind) {
        if (!kind.equals("audio") && !kind.equals("cover")) throw new com.musicdreamer.common.exception.GlobalException(404,"文件不存在");
        String column=kind.equals("audio")?"audio_file_id":"cover_file_id";
        var ids=db.queryForList("SELECT s."+column+" FROM song s JOIN singer a ON a.id=s.singer_id AND a.deleted=0 WHERE s.id=? AND s.deleted=0 AND s.status=1 AND a.status=1 AND s."+column+" IS NOT NULL", Long.class,songId);
        if(ids.isEmpty()) throw new com.musicdreamer.common.exception.GlobalException(404,"作品尚未发布或已下架");
        return buildResponse(fileService.loadAsResource(ids.get(0)),true);
    }

    /**
     * 通用上传：业务类型由参数 bizType 指定（image/file/lyric/song）
     * POST /file/upload?bizType=image
     * Content-Type: multipart/form-data
     */
    @PostMapping("/upload")
    public R<FileVO> upload(@RequestParam("bizType") String bizType,
                            @RequestPart("file") MultipartFile file,
                            @RequestHeader("X-User-Id") Long userId) throws IOException {
        return R.ok(fileService.upload(file, bizType, userId));
    }

    /**
     * 指定业务类型上传（RESTful 风格）：POST /file/upload/{bizType}
     */
    @PostMapping("/upload/{bizType}")
    public R<FileVO> uploadByPath(@PathVariable("bizType") String bizType,
                                  @RequestPart("file") MultipartFile file,
                                  @RequestHeader("X-User-Id") Long userId) throws IOException {
        return R.ok(fileService.upload(file, bizType, userId));
    }

    /**
     * 下载文件（强制 attachment 头）
     * GET /file/download/{id}
     */
    @GetMapping("/download/{id}")
    public ResponseEntity<Resource> download(@PathVariable("id") Long id) {
        access(id);
        FileDownloadResult r = fileService.loadAsResource(id);
        return buildResponse(r, false);
    }

    /**
     * 预览文件（inline，适合图片/歌词/音频在线播放）
     * GET /file/preview/{id}
     */
    @GetMapping("/preview/{id}")
    public ResponseEntity<Resource> preview(@PathVariable("id") Long id) {
        access(id);
        FileDownloadResult r = fileService.loadAsResource(id);
        return buildResponse(r, true);
    }

    /**
     * 获取文件元数据
     * GET /file/info/{id}
     */
    @GetMapping("/info/{id}")
    public R<FileMetadata> info(@PathVariable("id") Long id) {
        access(id);
        return R.ok(fileService.getMetadata(id));
    }

    /**
     * 删除文件（仅上传者本人或管理员）
     * DELETE /file/delete/{id}
     */
    @DeleteMapping("/delete/{id}")
    public R<Void> delete(@PathVariable("id") Long id,
                          @RequestHeader("X-User-Id") Long userId,
                          @RequestHeader(value = "X-User-Role", defaultValue = "0") Integer role) {
        fileService.delete(id, userId, role);
        return R.ok();
    }

    /**
     * 分页查询文件
     * GET /file/page?current=1&size=10&bizType=image&uploaderId=1&nameKeyword=xxx
     */
    @GetMapping("/page")
    public R<Page<FileMetadata>> page(FileQueryDTO query) {
        if (!com.musicdreamer.common.util.RequestUser.isAdmin()) query.setUploaderId(com.musicdreamer.common.util.RequestUser.id());
        query.setSize(Math.min(100L, Math.max(1L,query.getSize())));
        return R.ok(fileService.pageQuery(query));
    }

    // ----------------------------------------------------------------

    /**
     * 构造下载/预览响应，统一处理中文文件名编码、Content-Type、Content-Disposition
     */
    private ResponseEntity<Resource> buildResponse(FileDownloadResult r, boolean inline) {
        FileMetadata meta = r.metadata();
        Resource resource = r.resource();

        // Content-Type：有元数据用元数据的，否则按二进制流
        MediaType mediaType = MediaType.APPLICATION_OCTET_STREAM;
        if (meta.getContentType() != null && !meta.getContentType().isBlank()) {
            try {
                mediaType = MediaType.parseMediaType(meta.getContentType());
            } catch (Exception ignore) {
                // 解析失败就用默认
            }
        }

        // 文件名要做 RFC 5987 编码，兼容各种浏览器
        String encodedName = URLEncoder.encode(meta.getOriginalName(), StandardCharsets.UTF_8)
                .replaceAll("\\+", "%20");
        String dispositionType = inline && !"file".equals(meta.getBizType()) ? "inline" : "attachment";
        String disposition = dispositionType + "; filename=\"" + encodedName + "\"; " +
                "filename*=UTF-8''" + encodedName;

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL,"no-store")
                .header("X-Content-Type-Options","nosniff")
                .header(HttpHeaders.ACCEPT_RANGES,"bytes")
                .contentType(mediaType)
                .contentLength(meta.getSize())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                // 允许前端跨域读取 Content-Disposition（默认是不允许的）
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                        HttpHeaders.CONTENT_DISPOSITION + "," + HttpHeaders.CONTENT_LENGTH)
                .body(resource);
    }
}
