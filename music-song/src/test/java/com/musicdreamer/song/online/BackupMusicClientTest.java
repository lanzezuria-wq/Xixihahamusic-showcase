package com.musicdreamer.song.online;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 备用音源的字段映射：不联网，只喂两种真实响应结构进去验证解析。
 *
 * <p>搜索接口用 {@code artists/album/duration}（毫秒），歌单接口用 {@code ar/al/dt}——
 * 两套字段都要能归一成前端认识的形状，否则主音源一挂、页面就变空白。</p>
 */
@DisplayName("备用音源：搜索 / 歌单字段映射")
class BackupMusicClientTest {

    private final BackupMusicClient client = new BackupMusicClient(new ObjectMapper());

    @Test
    @DisplayName("搜索响应：歌手数组拼成字符串，毫秒时长换算成秒")
    void searchFrom_mapsSongFields() throws Exception {
        String body = """
                {"result":{"songCount":290,"songs":[
                  {"id":82360,"name":"Love Song","duration":269293,
                   "artists":[{"name":"方大同"}],"album":{"name":"未来"}},
                  {"id":1,"name":"合唱曲","duration":180000,
                   "artists":[{"name":"甲"},{"name":"乙"}],"album":{"name":"专辑"}}
                ]}}
                """;

        Map<String, Object> data = client.searchFrom(body, "方大同", 1);

        List<?> records = (List<?>) data.get("records");
        assertThat(records).hasSize(2);
        Map<?, ?> first = (Map<?, ?>) records.get(0);
        assertThat(first.get("id")).isEqualTo("82360");
        assertThat(first.get("songName")).isEqualTo("Love Song");
        assertThat(first.get("singerName")).isEqualTo("方大同");
        assertThat(first.get("albumName")).isEqualTo("未来");
        assertThat(first.get("duration")).isEqualTo(269L);
        assertThat(first.get("platform")).isEqualTo("wyy");
        assertThat(data.get("total")).isEqualTo(290L);
        assertThat(data.get("source")).isEqualTo("backup");

        Map<?, ?> second = (Map<?, ?>) records.get(1);
        assertThat(second.get("singerName")).isEqualTo("甲 / 乙");
    }

    @Test
    @DisplayName("歌单响应：新字段 ar/al/dt 也能解析，并按页码切片")
    void chartFrom_mapsPlaylistTracks() throws Exception {
        StringBuilder tracks = new StringBuilder();
        for (int i = 1; i <= 25; i++) {
            if (i > 1) tracks.append(',');
            tracks.append("{\"id\":").append(i).append(",\"name\":\"歌").append(i)
                    .append("\",\"dt\":180000,\"ar\":[{\"name\":\"歌手").append(i)
                    .append("\"}],\"al\":{\"name\":\"专辑\",\"picUrl\":\"https://p1.music.126.net/a.jpg\"}}");
        }
        String body = "{\"playlist\":{\"name\":\"热歌榜\",\"description\":\"云音乐热歌榜\",\"tracks\":[" + tracks + "]}}";

        Map<String, Object> page2 = client.chartFrom(body, "hot", 2);

        assertThat(page2.get("chartName")).isEqualTo("热歌榜");
        assertThat(page2.get("total")).isEqualTo(25);
        List<?> records = (List<?>) page2.get("records");
        assertThat(records).hasSize(5);                       // 第 2 页只剩 21-25
        Map<?, ?> first = (Map<?, ?>) records.get(0);
        assertThat(first.get("id")).isEqualTo("21");
        assertThat(first.get("duration")).isEqualTo(180L);
        assertThat(first.get("coverUrl")).isEqualTo("https://p1.music.126.net/a.jpg");
    }

    @Test
    @DisplayName("空结果返回 null，让调用方保留主音源的原始错误")
    void emptyResponseReturnsNull() throws Exception {
        assertThat(client.searchFrom("{\"result\":{\"songs\":[]}}", "无结果", 1)).isNull();
        assertThat(client.chartFrom("{\"playlist\":{\"tracks\":[]}}", "hot", 1)).isNull();
    }
}
