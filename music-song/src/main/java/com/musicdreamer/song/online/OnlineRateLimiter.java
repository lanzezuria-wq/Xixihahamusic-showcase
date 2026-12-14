package com.musicdreamer.song.online;

import com.musicdreamer.common.exception.GlobalException;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 在线音源的简易限流（固定时间窗，按 IP + 接口分组计数）。
 *
 * <p>上游是免费第三方接口，没有任何配额说明，被刷爆了大家一起用不了；
 * 代理又天然有被当成「免费下载站」的风险，所以在入口按 IP 做个粗粒度限制。</p>
 *
 * <p>必须按接口分组：一张页面会同时打搜索、榜单、封面、音频流，
 * 如果共用一个计数器，正常浏览几十秒就会把搜索额度吃光（表现为「请求过于频繁」）。</p>
 *
 * <p>单实例部署，进程内计数足够；多实例时应换成 Redis 计数。</p>
 */
@Component
public class OnlineRateLimiter {

    private final Map<String, AtomicInteger> counters = new ConcurrentHashMap<>();
    private volatile long currentMinute = -1;

    /** 兼容旧调用：不区分接口，用一个默认桶。 */
    public void check(String ip, int limit) {
        check(ip, "default", limit);
    }

    /**
     * @param ip    调用方 IP
     * @param scope 接口分组（search / hot / stream / download / cover）
     * @param limit 该分组每分钟允许次数
     */
    public void check(String ip, String scope, int limit) {
        long minute = System.currentTimeMillis() / 60_000L;
        if (minute != currentMinute) {
            // 换分钟就整体清空：固定窗口，最多损失一次边界上的计数，够用
            counters.clear();
            currentMinute = minute;
        }
        String key = (ip == null || ip.isBlank() ? "unknown" : ip) + "|" + scope + "|" + limit;
        int used = counters.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
        if (used > limit) {
            throw new GlobalException(429, "这部分操作有点频繁，休息几秒再试");
        }
    }
}
