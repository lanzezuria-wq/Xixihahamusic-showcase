package com.musicdreamer.song.cache;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.mockito.Mockito.*;

class CacheCommitTest {
    @Test void invalidatesAfterCommitRatherThanInsideTransaction(){
        var redis=mock(StringRedisTemplate.class);var cache=new SongCache(redis,null);
        TransactionSynchronizationManager.initSynchronization();
        try{
            cache.evict(7L);verify(redis,never()).delete(anyString());
            TransactionSynchronizationManager.getSynchronizations().forEach(s->s.afterCommit());
            verify(redis).delete("song:public:7");
        }finally{TransactionSynchronizationManager.clearSynchronization();}
    }
}
