package com.musicdreamer.comment.cache;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 评论数缓存。
 *
 * <p>评论数是列表页和详情页都要的数字，但它是 {@code COUNT(*)} —— 热门作品评论多时，
 * 每刷一次首页就是十几次聚合查询。这里按作品缓存 60 秒：数字允许短暂陈旧，
 * 换来的是列表页几乎不碰数据库。</p>
 *
 * <p>「0 条」也要缓存：否则没人评论的作品每次都会穿透到数据库，
 * 而这恰恰是列表页里占比最大的情况。</p>
 *
 * <p>发评论、删评论后立刻删键，保证作者自己能看到数字变化——
 * 这是 TTL 之外必须做的主动失效，只靠过期会让「我刚发的评论没算进去」变成 bug 报告。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CommentCountCache {

    private static final String PREFIX = "comment:count:";
    private static final Duration TTL = Duration.ofSeconds(60);

    private final StringRedisTemplate redis;

    /** 未命中返回 null，由调用方回源；命中返回 0 或正数。 */
    public Long get(long songId) {
        try {
            String value = redis.opsForValue().get(PREFIX + songId);
            return value == null ? null : Long.parseLong(value);
        } catch (Exception e) {
            // Redis 不可用或值损坏时按未命中处理，不影响主流程。
            log.debug("读评论数缓存失败，回源：songId={} {}", songId, e.toString());
            return null;
        }
    }

    public void put(long songId, long count) {
        try {
            redis.opsForValue().set(PREFIX + songId, Long.toString(count), TTL);
        } catch (Exception e) {
            log.debug("写评论数缓存失败，忽略：songId={} {}", songId, e.toString());
        }
    }

    public void evict(long songId) {
        try {
            redis.delete(PREFIX + songId);
        } catch (Exception e) {
            log.debug("删评论数缓存失败，等 TTL 过期：songId={} {}", songId, e.toString());
        }
    }
}
