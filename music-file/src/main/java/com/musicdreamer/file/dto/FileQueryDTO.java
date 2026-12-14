package com.musicdreamer.file.dto;

import lombok.Data;

/**
 * 文件分页查询条件
 */
@Data
public class FileQueryDTO {

    /** 业务类型（image/file/lyric/song），可空 */
    private String bizType;

    /** 上传者 id，可空 */
    private Long uploaderId;

    /** 文件名模糊匹配（原始名），可空 */
    private String nameKeyword;

    /** 当前页，从 1 开始 */
    private long current = 1;

    /** 每页大小 */
    private long size = 10;
}
