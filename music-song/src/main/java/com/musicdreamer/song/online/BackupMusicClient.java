package com.musicdreamer.song.online;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 备用音源：主音源（flac.music.hi.cn）抖动时的兜底。
 *
 * <p>两个来源分工：</p>
 * <ul>
 *   <li><b>搜索 / 榜单</b>用网易云自己的公开接口（{@code music.163.com/api/...}），
 *       不依赖第三方聚合站，字段全（歌名、歌手、专辑、时长都有）；</li>
 *   <li><b>播放地址</b>用 GD Studio 的公开 API（{@code music-api.gdstudio.xyz}），
 *       它能把网易云歌曲 ID 换成 CDN 直链。</li>
 * </ul>
 *
 * <p>所有方法失败都返回 {@code null}，由调用方决定是否抛出主音源的原始错误——
 * 备用源本身再抛异常只会让错误信息更乱。</p>
 */
@Slf4j
public class BackupMusicClient {

    private static final String SEARCH = "https://music.163.com/api/search/get/web";
    private static final String PLAYLIST = "https://music.163.com/api/v6/playlist/detail?id=";
    private static final String GD = "https://music-api.gdstudio.xyz/api.php";
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/147.0.0.0 Safari/537.36";
    private static final String REFERER = "https://music.163.com/";

    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public BackupMusicClient(ObjectMapper json) {
        this.json = json;
    }

    // ---------------- 搜索 ----------------

    /** 网易云搜索，返回结构和主音源一致；失败返回 null。 */
    public Map<String, Object> search(String keyword, int page) {
        try {
            String url = SEARCH + "?s=" + URLEncoder.encode(keyword, StandardCharsets.UTF_8)
                    + "&type=1&limit=20&offset=" + ((page - 1) * 20);
            String body = get(url, REFERER);
            Map<String, Object> data = searchFrom(body, keyword, page);
            return data == null || ((List<?>) data.get("records")).isEmpty() ? null : data;
        } catch (Exception e) {
            log.warn("备用音源搜索失败 keyword={} {}", keyword, e.toString());
            return null;
        }
    }

    /** 把网易云搜索响应转成我们的返回结构（单独抽出来，便于单测不联网）。 */
    @SuppressWarnings("unchecked")
    Map<String, Object> searchFrom(String body, String keyword, int page) throws Exception {
        Map<String, Object> root = json.readValue(body, Map.class);
        Map<String, Object> result = asMap(root.get("result"));
        List<Map<String, Object>> songs = asList(result.get("songs"));
        List<Map<String, Object>> records = new ArrayList<>(songs.size());
        for (Map<String, Object> song : songs) records.add(normalize(song));
        if (records.isEmpty()) return null;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("platform", "wyy");
        out.put("keyword", keyword);
        out.put("page", page);
        out.put("size", records.size());
        out.put("total", number(result.get("songCount")));
        out.put("records", records);
        out.put("source", "backup");
        return out;
    }

    // ---------------- 榜单 ----------------

    /** 按网易云歌单 ID 拉榜单，翻页在本地切；失败返回 null。 */
    public Map<String, Object> chart(String playlistId, String chartKey, int page) {
        try {
            String body = get(PLAYLIST + playlistId + "&n=1000", REFERER);
            return chartFrom(body, chartKey, page);
        } catch (Exception e) {
            log.warn("备用音源榜单失败 chart={} {}", chartKey, e.toString());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> chartFrom(String body, String chartKey, int page) throws Exception {
        Map<String, Object> root = json.readValue(body, Map.class);
        Map<String, Object> playlist = asMap(root.get("playlist"));
        List<Map<String, Object>> tracks = asList(playlist.get("tracks"));
        if (tracks.isEmpty()) return null;

        int size = 20;
        int from = Math.min((page - 1) * size, tracks.size());
        int to = Math.min(from + size, tracks.size());
        List<Map<String, Object>> records = new ArrayList<>(to - from);
        for (Map<String, Object> track : tracks.subList(from, to)) records.add(normalize(track));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("platform", "wyy");
        out.put("chart", chartKey);
        out.put("chartName", text(playlist.get("name")));
        out.put("chartDesc", text(playlist.get("description")));
        out.put("page", page);
        out.put("size", records.size());
        out.put("total", tracks.size());
        out.put("records", records);
        out.put("source", "backup");
        return out;
    }

    // ---------------- 播放地址 ----------------

    /** 用 GD Studio 把网易云 ID 换成 CDN 直链；失败返回 null。 */
    public OnlineMusicClient.PlayInfo playUrl(String songId, OnlineMusicClient.Quality quality) {
        String br = switch (quality.bitrate()) {
            case 128 -> "128";
            case 2000 -> "999";
            default -> "320";
        };
        try {
            String body = get(GD + "?types=url&source=netease&id=" + songId + "&br=" + br, REFERER);
            Map<String, Object> data = asMap(json.readValue(body, Map.class));
            String url = text(data.get("url"));
            if (url.isEmpty()) {
                log.warn("备用音源没有返回地址 songId={} body={}", songId, body.length() > 120 ? body.substring(0, 120) : body);
                return null;
            }
            // 网易云有些 CDN 仍给 http，统一升到 https，避免被音频白名单拦掉
            if (url.startsWith("http://")) url = "https://" + url.substring(7);
            int bitrate = (int) number(data.getOrDefault("br", quality.bitrate()));
            String format = url.contains(".flac") ? "flac" : url.contains(".m4a") ? "m4a" : "mp3";
            long expire = System.currentTimeMillis() / 1000 + 600;
            return new OnlineMusicClient.PlayInfo(url, format, bitrate, 0, "", "", expire);
        } catch (Exception e) {
            log.warn("备用音源解析失败 songId={} {}", songId, e.toString());
            return null;
        }
    }

    // ---------------- 内部 ----------------

    private String get(String url, String referer) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(8))
                .header("User-Agent", UA)
                .header("Accept", "*/*")
                .GET();
        if (referer != null) builder.header("Referer", referer);
        HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) throw new IllegalStateException("HTTP " + response.statusCode());
        return response.body();
    }

    /**
     * 两套字段都要兼容：搜索接口是 artists/album/duration，
     * 歌单详情是 ar/al/dt（网易云自己的新老格式）。
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> normalize(Map<String, Object> row) {
        Map<String, Object> album = row.get("al") instanceof Map ? asMap(row.get("al")) : asMap(row.get("album"));
        List<Map<String, Object>> artists = row.get("ar") instanceof List ? asList(row.get("ar")) : asList(row.get("artists"));

        List<String> names = new ArrayList<>();
        for (Map<String, Object> artist : artists) {
            String name = text(artist.get("name"));
            if (!name.isEmpty()) names.add(name);
        }

        long duration = number(row.containsKey("dt") ? row.get("dt") : row.get("duration"));
        if (duration > 1000) duration = duration / 1000;  // 毫秒转秒

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", text(row.get("id")));
        item.put("songName", text(row.get("name")));
        item.put("singerName", String.join(" / ", names));
        item.put("albumName", text(album.get("name")));
        item.put("duration", duration);
        item.put("coverUrl", text(album.get("picUrl")));
        item.put("sourceUrl", "");
        item.put("platform", "wyy");
        item.put("qualities", new ArrayList<>());
        return item;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asList(Object value) {
        return value instanceof List<?> list ? (List<Map<String, Object>>) list : List.of();
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static long number(Object value) {
        if (value instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (Exception e) {
            return 0;
        }
    }
}
