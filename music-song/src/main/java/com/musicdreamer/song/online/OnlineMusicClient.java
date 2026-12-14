package com.musicdreamer.song.online;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.musicdreamer.common.exception.GlobalException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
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
import java.util.Set;

/**
 * 第三方在线音源客户端（flac.music.hi.cn）。
 *
 * <p>对方的接口全在一个 ajax.php 里，按 act 分发：</p>
 * <ul>
 *   <li>{@code act=search}：关键词搜索，返回歌曲列表，每条自带 time/sign；</li>
 *   <li>{@code act=song}：按 songid 取详情，同样带新的 time/sign；</li>
 *   <li>{@code act=getUrl}：用 time/sign 换音频直链（酷我 CDN，支持 Range）；</li>
 *   <li>{@code act=playlist}：按歌单 ID 拉整张榜（热门推荐用的就是它）。</li>
 * </ul>
 *
 * <p>一条实测结论：网易云在这条上游只能搜、拿不到直链（getUrl 恒返回 code=-1），
 * 所以展示用网易云、播放时回源酷我找同款，保证「点一下真的有声音」。</p>
 *
 * <p>三个设计取舍：</p>
 * <ol>
 *   <li><b>签名只留在服务端</b>：time/sign 由上游下发，前端拿不到也不需要知道，
 *       播放统一走我们的 /song/online/stream，避免直链过期后前端无处重试；</li>
 *   <li><b>播放前先查详情</b>：搜索结果的 sign 有时效，直接拿 songid 走 act=song
 *       换一份新的更稳，代价是多一次请求，而结果会按 URL 缓存 20 分钟；</li>
 *   <li><b>只允许酷我 CDN 域名</b>：直链是从上游返回的，转发前校验 host，
 *       防止被上游或中间人改成任意地址，把我们当成 SSRF 跳板。</li>
 * </ol>
 */
@Slf4j
@Component
public class OnlineMusicClient {

    private static final String BASE = "https://flac.music.hi.cn/ajax.php?act=";
    /**
     * 歌词只走网易云：上游 ajax.php 没有 lyric 这个 act（实测返回 code=-4 No Act），
     * 而网易云公开接口带 LRC 时间戳，正好是滚动歌词要的格式。
     */
    private static final String WYY_SEARCH = "https://music.163.com/api/search/get/web";
    private static final String WYY_LYRIC = "https://music.163.com/api/song/lyric";
    /** 上游抖动很常见（code=-1），多试两次比直接把错误抛给用户划算 */
    private static final int MAX_ATTEMPTS = 3;
    private static final long RETRY_BACKOFF_MS = 120L;
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/147.0.0.0 Safari/537.36";
    private static final Set<String> PLATFORMS = Set.of("kuwo", "wyy");
    /** 允许转发的音频域名：酷我 CDN（other-lw/lv 等子域）与网易云（备用）。 */
    private static final Set<String> AUDIO_HOSTS = Set.of("kuwo.cn", "music.126.net");
    /** 允许转发的封面域名：酷我与网易云的图片 CDN。 */
    private static final Set<String> COVER_HOSTS = Set.of("kuwo.cn", "music.126.net");
    /**
     * 默认展示的热门榜单。上游没有「推荐」接口，但 {@code act=playlist} 可以按歌单 ID 拉整张榜，
     * 这里直接用网易云官方榜单的 ID，拿到的是真实榜单而不是编出来的关键词结果。
     */
    private static final Map<String, String> CHARTS = Map.of(
            "hot", "3778678",      // 云音乐热歌榜
            "new", "3779629",      // 云音乐新歌榜
            "rising", "19723756",  // 云音乐飙升榜
            "original", "2884035"  // 云音乐原创榜
    );

    private final ObjectMapper json;
    /** 主音源抖动时的兜底（网易云公开接口 + GD Studio），失败不影响主流程 */
    private final BackupMusicClient backup;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public OnlineMusicClient(ObjectMapper json) {
        this.json = json;
        this.backup = new BackupMusicClient(json);
    }

    /** 音质档位：前端传 128 / 320 / flac，映射到上游的 format + bitrate。 */
    public record Quality(String format, int bitrate) {
        public static Quality of(String value) {
            return switch (value == null ? "" : value.trim().toLowerCase()) {
                case "128" -> new Quality("mp3", 128);
                case "flac" -> new Quality("flac", 2000);
                default -> new Quality("mp3", 320);
            };
        }
    }

    /** 解析出来的播放信息，缓存的就是它。 */
    public record PlayInfo(String url, String format, int bitrate, int duration,
                           String name, String artist, long expireAt) {
    }

    public static String platform(String value) {
        String p = value == null ? "" : value.trim().toLowerCase();
        if (!PLATFORMS.contains(p)) throw new GlobalException(400, "音源平台仅支持 kuwo / wyy");
        return p;
    }

    /** 搜索并归一化字段；上游的 time/sign 不往外传。 */
    public Map<String, Object> search(String platform, String keyword, int page) {
        try {
            return searchPrimary(platform, keyword, page);
        } catch (GlobalException e) {
            Map<String, Object> data = backup.search(keyword, page);
            if (data == null) throw e;
            log.warn("主音源搜索失败，已改用备用源 keyword={} 原因={}", keyword, e.getMessage());
            return data;
        }
    }

    private Map<String, Object> searchPrimary(String platform, String keyword, int page) {
        Map<String, Object> res = post("search", Map.of(
                "platform", platform, "keyword", keyword, "page", String.valueOf(page), "size", "20"));
        Map<String, Object> data = asMap(res.get("data"));
        List<Map<String, Object>> rows = asList(data.get("list"));
        List<Map<String, Object>> records = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) records.add(normalize(row, platform));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("platform", platform);
        out.put("keyword", keyword);
        out.put("page", page);
        out.put("size", records.size());
        out.put("total", number(data.get("total")));
        out.put("records", records);
        return out;
    }

    /** 榜单类型白名单，非法值直接 400，避免把任意歌单 ID 变成对外接口。 */
    public static String chartKey(String value) {
        String key = value == null ? "" : value.trim().toLowerCase();
        if (key.isEmpty()) return "hot";
        if (!CHARTS.containsKey(key)) throw new GlobalException(400, "榜单仅支持 hot / new / rising / original");
        return key;
    }

    /**
     * 拉一张热门榜单。首页默认内容就是它，所以字段和搜索保持一致，
     * 额外给 chart / chartName / chartDesc，前端可以直接拿去当标题。
     */
    public Map<String, Object> chart(String platform, String chartKey, int page) {
        try {
            return chartPrimary(platform, chartKey, page);
        } catch (GlobalException e) {
            Map<String, Object> data = backup.chart(CHARTS.get(chartKey), chartKey, page);
            if (data == null) throw e;
            log.warn("主音源榜单失败，已改用备用源 chart={} 原因={}", chartKey, e.getMessage());
            return data;
        }
    }

    private Map<String, Object> chartPrimary(String platform, String chartKey, int page) {
        Map<String, Object> res = post("playlist", Map.of(
                "platform", platform, "id", CHARTS.get(chartKey),
                "page", String.valueOf(page), "size", "20"));
        Map<String, Object> data = asMap(res.get("data"));
        Map<String, Object> info = asMap(data.get("info"));
        List<Map<String, Object>> rows = asList(data.get("list"));
        List<Map<String, Object>> records = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) records.add(normalize(row, platform));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("platform", platform);
        out.put("chart", chartKey);
        out.put("chartName", text(info.get("name")));
        out.put("chartDesc", text(info.get("description")));
        out.put("page", page);
        out.put("size", records.size());
        out.put("total", number(data.get("total")));
        out.put("records", records);
        return out;
    }

    /**
     * 网易云搜索，只用于配歌词。
     *
     * <p>返回字段刻意对齐 {@link #normalize}：{@code id/songName/singerName/albumName/duration}
     * （duration 由毫秒换算成秒），这样能直接丢给 {@link OnlineMatcher} 打分，
     * 不用为歌词再写一套「剔 live、去副标题、按时长核对」的判据。</p>
     */
    public List<Map<String, Object>> lyricCandidates(String keyword, int limit) {
        String url = WYY_SEARCH + "?csrf_token=&type=1&offset=0&total=true&limit=" + Math.min(30, Math.max(1, limit))
                + "&s=" + URLEncoder.encode(keyword, StandardCharsets.UTF_8);
        Map<String, Object> body = get(url);
        List<Map<String, Object>> songs = asList(asMap(body.get("result")).get("songs"));

        List<Map<String, Object>> out = new ArrayList<>(songs.size());
        for (Map<String, Object> row : songs) {
            StringBuilder artists = new StringBuilder();
            for (Map<String, Object> ar : asList(row.get("artists"))) {
                if (!artists.isEmpty()) artists.append('/');
                artists.append(text(ar.get("name")));
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", text(row.get("id")));
            item.put("songName", text(row.get("name")));
            item.put("singerName", artists.toString());
            item.put("albumName", text(asMap(row.get("album")).get("name")));
            // 网易云的 duration 是毫秒，Matcher 的时长门禁按秒算
            item.put("duration", number(row.get("duration")) / 1000);
            item.put("platform", "wyy");
            out.add(item);
        }
        return out;
    }

    /**
     * 按网易云歌曲 ID 取 LRC 原文。
     *
     * <p>只返回 {@code lrc.lyric}，不要翻译版 {@code tlyric}：两者时间轴一致，
     * 混在一起会让同一秒出现两行，滚动歌词反而乱。</p>
     *
     * <p>纯音乐（没有歌词）返回空串，不是错误——调用方据此返回 matched=false。</p>
     */
    public String lyric(String songId) {
        if (songId == null || !songId.matches("\\d{1,20}")) throw new GlobalException(400, "歌曲 ID 不合法");
        Map<String, Object> body = get(WYY_LYRIC + "?id=" + songId + "&lv=1&kv=1&tv=-1");
        return text(asMap(body.get("lrc")).get("lyric"));
    }

    /**
     * 网易云接口要求带 Referer，否则部分网络出口会被判成爬虫直接返回空。
     * 域名写死在常量里、不接受外部传入，所以这里不做 SSRF 白名单校验。
     */
    private Map<String, Object> get(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("User-Agent", UA)
                    .header("Referer", "https://music.163.com/")
                    .header("Accept", "*/*")
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) throw new GlobalException(502, "歌词源返回 HTTP " + response.statusCode());
            Map<String, Object> body = json.readValue(response.body(), Map.class);
            if (number(body.get("code")) != 200) throw new GlobalException(502, "歌词源暂时不可用");
            return body;
        } catch (GlobalException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GlobalException(502, "歌词请求被中断");
        } catch (Exception e) {
            log.warn("请求歌词源失败 url={} {}", url, e.toString());
            throw new GlobalException(502, "歌词源暂时不可用");
        }
    }

    /** 按 songid 取详情：拿最新的 time/sign 与曲目信息。 */
    private Map<String, Object> detail(String platform, String songId) {
        Map<String, Object> res = post("song", Map.of("platform", platform, "id", songId));
        List<Map<String, Object>> rows = asList(asMap(res.get("data")).get("list"));
        if (rows.isEmpty()) throw new GlobalException(404, "在线音源里找不到这首作品");
        return rows.get(0);
    }

    /** 详情 + getUrl，一次播放要把两件事都做完。 */
    public PlayInfo playInfo(String platform, String songId, Quality quality) {
        Map<String, Object> item;
        try {
            item = detail(platform, songId);
        } catch (GlobalException e) {
            // 详情都拿不到，说明主站整个不可用，回源酷我（同一台主机）也没意义，直接走备用源
            if (!"wyy".equals(platform)) throw e;
            PlayInfo direct = backup.playUrl(songId, quality);
            if (direct == null) throw e;
            log.warn("主音源详情失败，改用备用音源 songId={} 原因={}", songId, e.getMessage());
            return direct;
        }
        try {
            return resolveUrl(platform, songId, item, quality);
        } catch (GlobalException e) {
            // 网易云在这条上游上拿不到直链（getUrl 一律 code=-1），只能搜不能播。
            // 为了让「点播放真有声音」，用歌名+歌手去酷我找同款，播放走酷我 CDN。
            if (!"wyy".equals(platform)) throw e;
            log.info("网易云取不到直链，回源酷我 songId={} name={}", songId, text(item.get("name")));
        }
        try {
            return resolveFromKuwo(item, quality);
        } catch (GlobalException e) {
            // 原站和回源都失败时，最后用备用音源按网易云 ID 换直链
            PlayInfo info = backup.playUrl(songId, quality);
            if (info == null) throw e;
            log.warn("主音源与回源都失败，改用备用音源 songId={} 原因={}", songId, e.getMessage());
            return info;
        }
    }

    /** 在酷我按关键词搜一页，失败交给上层决定是否换关键词。 */
    private List<Map<String, Object>> searchKuwo(String keyword) {
        Map<String, Object> res = post("search", Map.of(
                "platform", "kuwo", "keyword", keyword, "page", "1", "size", "10"));
        return asList(asMap(res.get("data")).get("list"));
    }

    /** 用原曲名和歌手在酷我找同款，返回酷我的播放信息，但保留原标题用于下载文件名。 */
    private PlayInfo resolveFromKuwo(Map<String, Object> source, Quality quality) {
        String name = text(source.get("name"));
        String artist = text(source.get("artist"));
        if (name.isEmpty()) throw new GlobalException(502, "这首暂时取不到播放地址");
        List<Map<String, Object>> rows = searchKuwo((name + " " + artist).trim());
        // 带歌手搜不到多半是署名写法不一致（feat./合唱），退一步只按歌名找
        if (rows.isEmpty() && !artist.isEmpty()) rows = searchKuwo(name);
        if (rows.isEmpty()) throw new GlobalException(404, "换源没找到可播放的同款");

        Map<String, Object> hit = rows.get(0);
        for (Map<String, Object> row : rows) {
            if (text(row.get("name")).equalsIgnoreCase(name)) { hit = row; break; }
        }
        String hitId = text(hit.get("id"));
        PlayInfo info = resolveUrl("kuwo", hitId, detail("kuwo", hitId), quality);
        return new PlayInfo(info.url(), info.format(), info.bitrate(), info.duration(),
                name, artist.isEmpty() ? info.artist() : artist, info.expireAt());
    }

    /** 拿 time/sign 换直链。 */
    private PlayInfo resolveUrl(String platform, String songId, Map<String, Object> item, Quality quality) {
        Map<String, Object> res = post("getUrl", Map.of(
                "platform", platform,
                "songid", songId,
                "format", quality.format(),
                "bitrate", String.valueOf(quality.bitrate()),
                "time", String.valueOf(item.get("time")),
                "sign", String.valueOf(item.get("sign"))));
        Map<String, Object> data = asMap(res.get("data"));
        String url = text(data.get("url"));
        if (url.isEmpty()) throw new GlobalException(502, "音源没有返回可播放地址");
        return new PlayInfo(url,
                text(data.getOrDefault("format", quality.format())),
                (int) number(data.get("bitrate")),
                (int) number(data.getOrDefault("duration", item.get("duration"))),
                text(item.get("name")), text(item.get("artist")),
                System.currentTimeMillis() / 1000 + 1200);
    }

    /** 打开音频流，Range 原样透传给上游，返回未读取的 body 供调用方边读边写。 */
    public HttpResponse<InputStream> open(String url, String range) throws IOException, InterruptedException {
        return open(url, range, AUDIO_HOSTS, true);
    }

    /**
     * 打开封面图。封面来自酷我/网易云的图片 CDN，域名和音频不同，
     * 单独放行一份白名单，避免把任意 URL 都当成图片转发。
     */
    public HttpResponse<InputStream> openCover(String url) throws IOException, InterruptedException {
        return open(url, null, COVER_HOSTS, false);
    }

    private HttpResponse<InputStream> open(String url, String range, Set<String> hosts, boolean httpsOnly)
            throws IOException, InterruptedException {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new GlobalException(400, "地址格式不正确");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        boolean schemeOk = httpsOnly ? "https".equals(scheme) : ("http".equals(scheme) || "https".equals(scheme));
        boolean hostOk = hosts.stream().anyMatch(h -> host.equals(h) || host.endsWith("." + h));
        if (!schemeOk || !hostOk) throw new GlobalException(502, "音源返回了不受信任的地址");

        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", UA)
                .header("Accept", "*/*")
                .GET();
        if (range != null && range.startsWith("bytes=")) builder.header("Range", range);
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
    }

    // ---------------- 内部方法 ----------------

    /**
     * 上游只认表单，返回统一是 {code,msg,data}。
     * 偶发 code=-1（对方上游抖动），重试一次再放弃，避免把抖动直接抛给用户。
     */
    private Map<String, Object> post(String act, Map<String, String> form) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(BASE + act))
                        .timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                        .header("User-Agent", UA)
                        .header("Accept", "*/*")
                        .POST(HttpRequest.BodyPublishers.ofString(encode(form)))
                        .build();
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (response.statusCode() != 200) throw new GlobalException(502, "在线音源返回 HTTP " + response.statusCode());
                Map<String, Object> body = json.readValue(response.body(), Map.class);
                long code = number(body.get("code"));
                if (code != 0) {
                    String msg = text(body.get("msg"));
                    if (code == -1 && attempt < MAX_ATTEMPTS) {
                        log.warn("在线音源返回 code=-1（{}），第 {} 次重试 act={}", msg, attempt, act);
                        pause(RETRY_BACKOFF_MS * attempt);
                        continue;
                    }
                    throw new GlobalException(502, msg.isEmpty() ? "在线音源暂时不可用" : msg);
                }
                return body;
            } catch (GlobalException e) {
                throw e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new GlobalException(502, "在线音源请求被中断");
            } catch (IOException e) {
                last = new GlobalException(502, "在线音源请求失败：" + e.getClass().getSimpleName());
                log.warn("调用在线音源失败 act={} attempt={} {}", act, attempt, e.toString());
                if (attempt < MAX_ATTEMPTS) pause(RETRY_BACKOFF_MS * attempt);
            } catch (Exception e) {
                last = new GlobalException(502, "在线音源返回格式异常");
                log.warn("解析在线音源响应失败 act={}", act, e);
            }
        }
        throw last == null ? new GlobalException(502, "在线音源暂时不可用") : last;
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String encode(Map<String, String> form) {
        StringBuilder sb = new StringBuilder();
        form.forEach((k, v) -> {
            if (!sb.isEmpty()) sb.append('&');
            sb.append(URLEncoder.encode(k, StandardCharsets.UTF_8))
              .append('=')
              .append(URLEncoder.encode(v == null ? "" : v, StandardCharsets.UTF_8));
        });
        return sb.toString();
    }

    private Map<String, Object> normalize(Map<String, Object> row, String platform) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", text(row.get("id")));
        item.put("songName", text(row.get("name")));
        item.put("singerName", text(row.get("artist")));
        item.put("albumName", text(row.get("album_name")));
        item.put("duration", number(row.get("duration")));
        item.put("coverUrl", text(row.get("pic_url")));
        item.put("sourceUrl", text(row.get("link")));
        item.put("platform", platform);
        List<Map<String, Object>> qualities = new ArrayList<>();
        for (Map<String, Object> m : asList(row.get("minfo"))) {
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("format", text(m.get("format")));
            q.put("bitrate", number(m.get("bitrate")));
            q.put("size", text(m.get("size")));
            qualities.add(q);
        }
        item.put("qualities", qualities);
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
