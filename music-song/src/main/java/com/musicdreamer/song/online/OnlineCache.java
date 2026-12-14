package com.musicdreamer.song.online;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 在线音源用的进程内 TTL 缓存。
 *
 * <p>为什么不用 Redis：这里存的是「上游直链」和「搜索结果」这类可随时重建的数据，
 * 丢了最多多打一次上游；用进程内 Map 少一次网络往返，也不必给直链做序列化。
 * 服务是单实例部署（lite 模式），不涉及多节点一致性。</p>
 *
 * <p>容量上限 500 条，超过就先清过期项，仍超就整体清空——缓存清空不影响正确性。</p>
 */
@Component
public class OnlineCache {

    private static final int MAX_ENTRIES = 500;

    private record Entry(long expireAt, Object value) {
    }

    private final Map<String, Entry> store = new ConcurrentHashMap<>();

    public <T> T get(String key, Class<T> type) {
        Entry entry = store.get(key);
        if (entry == null) return null;
        if (entry.expireAt() <= System.currentTimeMillis()) {
            store.remove(key);
            return null;
        }
        return type.cast(entry.value());
    }

    public void put(String key, Object value, int ttlSeconds) {
        if (store.size() >= MAX_ENTRIES) purge();
        store.put(key, new Entry(System.currentTimeMillis() + ttlSeconds * 1000L, value));
    }

    /** 供验收脚本/测试观察缓存规模。 */
    public int size() {
        return store.size();
    }

    private void purge() {
        long now = System.currentTimeMillis();
        store.entrySet().removeIf(e -> e.getValue().expireAt() <= now);
        if (store.size() >= MAX_ENTRIES) store.clear();
    }
}
