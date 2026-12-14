package com.musicdreamer.song.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 作品详情的读缓存（Cache-Aside）。
 *
 * <p>为什么要缓存：详情页是最高频的读接口，一次请求要 JOIN 歌曲与歌手两张表，
 * 而同一首作品在热门时会被反复打开，内容却几乎不变。</p>
 *
 * <p>三个设计取舍：</p>
 * <ol>
 *   <li><b>只缓存「可公开」的作品</b>：缓存的是 live() 查出来的结果，未上架/下架的根本不会进缓存，
 *       Controller 每次先查公开状态及版本，缓存仅在版本一致时使用；事务提交后再删键。</li>
 *   <li><b>Redis 故障时降级</b>：所有操作吞异常并按「未命中」处理，缓存挂了只是回源数据库，
 *       不能让缓存把主链路拖垮。</li>
 *   <li><b>TTL 兜底</b>：5 分钟。播放量会变，但不值得为每次播放去删全站缓存，
 *       让数字最多陈旧 5 分钟，比强一致更划算。</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SongCache {

    private static final String PREFIX = "song:public:";
    private static final Duration TTL = Duration.ofMinutes(5);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final StringRedisTemplate redis;
    /**
     * 用容器里的 ObjectMapper，不要自己 new 一个。
     *
     * <p>查询结果里带 {@code create_time}（java.sql.Timestamp），裸的 ObjectMapper
     * 不认识时间类型，序列化会直接抛异常——缓存就会一直写不进去，而且异常被吞掉，
     * 表面上看「有缓存」，实际每次都在回源。用容器的 mapper 也能保证缓存里的
     * 时间格式和接口直接返回的一致。</p>
     */
    private final ObjectMapper json;
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();

    /** 命中返回缓存值，未命中返回 null（由调用方回源）。 */
    public Map<String, Object> get(long songId) {
        try {
            String cached = redis.opsForValue().get(PREFIX + songId);
            if (cached == null) {
                misses.incrementAndGet();
                return null;
            }
            hits.incrementAndGet();
            return json.readValue(cached, MAP_TYPE);
        } catch (Exception e) {
            // 反序列化失败多半是缓存里存了旧结构，当未命中处理并顺手清掉。
            misses.incrementAndGet();
            log.debug("读作品缓存失败，回源数据库：songId={} {}", songId, e.toString());
            evict(songId);
            return null;
        }
    }

    public void put(long songId, Map<String, Object> song) {
        try {
            redis.opsForValue().set(PREFIX + songId, json.writeValueAsString(new LinkedHashMap<>(song)), TTL);
        } catch (Exception e) {
            log.debug("写作品缓存失败，忽略：songId={} {}", songId, e.toString());
        }
    }

    /** 审核、编辑、下架、撤回后调用，避免旧内容继续被读到。 */
    public void evict(long songId) {
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void afterCommit() { remove(songId); }
                });
        } else remove(songId);
    }

    private void remove(long songId) {
        try {
            redis.delete(PREFIX + songId);
        } catch (Exception e) {
            log.debug("删作品缓存失败，等 TTL 自然过期：songId={} {}", songId, e.toString());
        }
    }

    /** 给管理端看的命中率，答辩和压测时用来对比开关缓存的差别。 */
    public Map<String, Object> stats() {
        long h = hits.get();
        long m = misses.get();
        long total = h + m;
        return Map.of(
                "hits", h,
                "misses", m,
                "total", total,
                "hitRate", total == 0 ? 0.0 : Math.round(h * 10000.0 / total) / 100.0,
                "ttlSeconds", TTL.toSeconds()
        );
    }

    /** 仅供测试与运维重置计数。 */
    public void resetStats() {
        hits.set(0);
        misses.set(0);
    }
}
