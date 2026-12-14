package com.musicdreamer.singer.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("singer")
public class Singer {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 关联用户id
     */
    private Long userId;

    /**
     * 歌手艺名
     */
    private String singerName;

    /**
     * 歌手头像
     */
    private String singerAvatar;

    /**
     * 歌手简介
     */
    private String introduction;

    /**
     * 审核状态 0待审核 1审核通过 2驳回
     */
    private Integer status=0;
    private String reviewReason;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /**
     * 逻辑删除 0未删 1已删
     */
    @TableLogic
    private Integer deleted;
}
