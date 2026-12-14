package com.musicdreamer.song.online;

import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 在线音乐：搜索 / 在线播放 / 下载。
 *
 * <p>为什么要由后端代理：上游 ajax.php 不带 CORS 头，前端跨域 fetch 会被浏览器拦；
 * 而且返回的是带时效的酷我 CDN 直链，前端拿到后过期了没法自己续。
 * 统一走这里，前端只需要认识 {@code /song/online/...} 三个地址。</p>
 *
 * <p>接口一览（网关前缀 /song）：</p>
 * <ul>
 *   <li>{@code GET /song/online/hot?chart=hot&page=1} 热门榜单，页面默认内容（热歌/新歌/飙升/原创）；</li>
 *   <li>{@code GET /song/online/search?q=&platform=wyy&page=1} 搜索，返回归一化列表；</li>
 *   <li>{@code GET /song/online/match?title=&artist=&album=&duration=} 精选音源匹配，
 *       给「歌手 + 歌名 + 时长」找一条能直接播的音源，未命中返回 matched=false；</li>
 *   <li>{@code GET /song/online/lyric?title=&artist=&duration=} 歌词匹配，
 *       同一套判据找到最可信的一版并返回 LRC，未命中返回 matched=false；</li>
 *   <li>{@code GET /song/online/stream/{platform}/{id}?quality=320} 在线播放，透传 Range；</li>
 *   <li>{@code GET /song/online/download/{platform}/{id}?quality=320} 下载，带文件名；</li>
 *   <li>{@code GET /song/online/cover?src=} 封面转发，页面所有图片都走本站域名。</li>
 * </ul>
 */
@RestController
@RequestMapping("/song/online")
@RequiredArgsConstructor
public class OnlineMusicController {

    private final OnlineMusicClient client;
    private final OnlineCache cache;
    private final OnlineRateLimiter limiter;

    /** 搜索：结果缓存 5 分钟，同一关键词翻来覆去搜不打上游。 */
    @GetMapping("/search")
    @SuppressWarnings("unchecked")
    public R<?> search(@RequestParam(defaultValue = "") String q,
                       @RequestParam(defaultValue = "wyy") String platform,
                       @RequestParam(defaultValue = "1") int page,
                       HttpServletRequest request) {
        // 60 次/分/IP：前端搜索 + 首页「在线音乐」区块会各发一次，30 太容易误伤
        limiter.check(ip(request), "search", 90);
        String keyword = q == null ? "" : q.trim();
        if (keyword.isEmpty()) throw new GlobalException(400, "请输入搜索关键词");
        if (keyword.length() > 50) throw new GlobalException(400, "关键词不能超过 50 字");
        String source = OnlineMusicClient.platform(platform);
        int current = Math.min(50, Math.max(1, page));
        return R.ok(searchCached(source, keyword, current));
    }

    /**
     * 热门推荐：页面默认内容。上游没有「推荐」接口，这里拉网易云官方榜单
     * （热歌榜 / 新歌榜 / 飙升榜 / 原创榜），返回结构和搜索一致。
     * 榜单变化慢，缓存 10 分钟。
     */
    @GetMapping("/hot")
    @SuppressWarnings("unchecked")
    public R<?> hot(@RequestParam(defaultValue = "hot") String chart,
                    @RequestParam(defaultValue = "wyy") String platform,
                    @RequestParam(defaultValue = "1") int page,
                    HttpServletRequest request) {
        limiter.check(ip(request), "hot", 180);
        String source = OnlineMusicClient.platform(platform);
        String key = OnlineMusicClient.chartKey(chart);
        int current = Math.min(10, Math.max(1, page));
        String cacheKey = "chart:" + source + ":" + key + ":" + current;
        Map<String, Object> cached = cache.get(cacheKey, Map.class);
        if (cached != null) return R.ok(cached);
        Map<String, Object> data = client.chart(source, key, current);
        cache.put(cacheKey, data, 600);
        return R.ok(data);
    }

    /**
     * 精选音源匹配：给「Apple 目录里的一首歌」找一条能直接播的在线音源。
     *
     * <p>为什么不在前端调 search：一次 search 回 20 条，前端要自己写繁简归一化、
     * 去副标题、剔 live/翻唱、按时长校验，还没法单测；而且六个浏览器各算一遍、
     * 还要占用 search 的 90 次/分额度。放后端做一次、缓存一次更划算。</p>
     *
     * <p>返回语义必须和「失败」分开：{@code matched=false} 表示确实没有这首歌
     * （前端提示「暂无可播放音源」）；上游挂了仍抛 502，前端提示「音源解析失败」。
     * 把两者混成一句话，用户会以为全网都没有。</p>
     */
    @GetMapping("/match")
    @SuppressWarnings("unchecked")
    public R<?> match(@RequestParam String title,
                      @RequestParam String artist,
                      @RequestParam(defaultValue = "") String album,
                      @RequestParam(defaultValue = "0") int duration,
                      @RequestParam(defaultValue = "kuwo") String platform,
                      HttpServletRequest request) {
        // 独立限流桶：匹配和搜索的调用量互不影响
        limiter.check(ip(request), "match", 60);

        String wantedTitle = title == null ? "" : title.trim();
        String wantedArtist = artist == null ? "" : artist.trim();
        if (wantedTitle.isEmpty() || wantedArtist.isEmpty()) throw new GlobalException(400, "缺少歌名或歌手");
        if (wantedTitle.length() > 60 || wantedArtist.length() > 40) throw new GlobalException(400, "歌名或歌手过长");
        int seconds = Math.min(3600, Math.max(0, duration));
        String source = OnlineMusicClient.platform(platform);

        String key = "match:" + source + ":"
                + wantedArtist.toLowerCase(Locale.ROOT) + "|"
                + wantedTitle.toLowerCase(Locale.ROOT) + "|" + seconds;
        Map<String, Object> cached = cache.get(key, Map.class);
        if (cached != null) return R.ok(cached);

        Map<String, Object> best = null;
        double bestScore = -1;
        for (String keyword : OnlineMatcher.keywords(wantedArtist, wantedTitle)) {
            Map<String, Object> data = searchCached(source, keyword, 1);
            if (data == null) continue;
            OnlineMatcher.Hit hit = OnlineMatcher.best(
                    (List<Map<String, Object>>) data.get("records"),
                    wantedTitle, wantedArtist, album, seconds);
            if (hit != null && hit.score() > bestScore) {
                best = hit.song();
                bestScore = hit.score();
            }
            if (bestScore >= 0.85) break;   // 已经够确定，不必再打第二个关键词
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("matched", best != null);
        out.put("score", Math.round(Math.max(0, bestScore) * 100) / 100.0);
        if (best != null) out.put("song", best);
        // 正结果缓存 1 小时；「没有」只缓存 10 分钟，给上游补歌留余地
        cache.put(key, out, best != null ? 3600 : 600);
        return R.ok(out);
    }

    /** 在线播放：浏览器发 Range 就透传，返回 206 让进度条能拖。 */    @GetMapping("/stream/{platform}/{songId}")
    public void stream(@PathVariable String platform, @PathVariable String songId,
                       @RequestParam(defaultValue = "320") String quality,
                       @RequestHeader(value = "Range", required = false) String range,
                       HttpServletRequest request, HttpServletResponse response) throws IOException {
        limiter.check(ip(request), "stream", 400);
        forward(resolve(platform, songId, quality), range, null, response);
    }

    /** 下载：同一份音频，加 Content-Disposition，文件名用「歌名 - 歌手.格式」。 */
    @GetMapping("/download/{platform}/{songId}")
    public void download(@PathVariable String platform, @PathVariable String songId,
                         @RequestParam(defaultValue = "320") String quality,
                         @RequestHeader(value = "Range", required = false) String range,
                         HttpServletRequest request, HttpServletResponse response) throws IOException {
        limiter.check(ip(request), "download", 20);
        OnlineMusicClient.PlayInfo info = resolve(platform, songId, quality);
        String name = (info.name().isEmpty() ? songId : info.name())
                + (info.artist().isEmpty() ? "" : " - " + info.artist())
                + "." + extension(info.format());
        forward(info, range, name, response);
    }

    /**
     * 封面转发：把酷我/网易云的图片换成我们自己的地址。
     * 好处是页面请求全部同源（没有第三方域名、没有跨域/防盗链问题），
     * 浏览器缓存 7 天，服务端只在回源时多一次请求。
     */
    @GetMapping("/cover")
    public void cover(@RequestParam("src") String src, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        limiter.check(ip(request), "cover", 1500);
        if (src == null || src.isBlank() || src.length() > 500) throw new GlobalException(400, "封面地址不合法");
        HttpResponse<InputStream> upstream;
        try {
            upstream = client.openCover(src.trim());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GlobalException(502, "封面请求被中断");
        } catch (IOException e) {
            throw new GlobalException(502, "封面加载失败");
        }
        try (InputStream body = upstream.body()) {
            if (upstream.statusCode() >= 400) throw new GlobalException(404, "封面不存在");
            response.setStatus(200);
            response.setHeader("Content-Type", upstream.headers().firstValue("Content-Type").orElse("image/jpeg"));
            response.setHeader("Cache-Control", "public, max-age=604800");
            copyHeader(upstream, response, "Content-Length");
            body.transferTo(response.getOutputStream());
        }
    }

    /**
     * 在线歌词：按「歌名 + 歌手 + 时长」在网易云找最匹配的一版，返回 LRC 原文。
     *
     * <p>为什么要匹配而不是直接拿搜索结果第一条：同名歌曲满地都是，
     * 直接取第一条经常配到翻唱、live、或者同名不同曲。这里复用 {@link OnlineMatcher}
     * 的三道门禁（歌手 / 标题相似度 / 时长差 20 秒），和「精选音源匹配」同一套判据，
     * 保证配到的歌词和正在放的那首歌是同一首。</p>
     *
     * <p>返回语义与 {@code /match} 对齐：{@code matched=false} 表示确实没找到可信的歌词
     * （纯音乐、冷门曲目），前端就不显示歌词行；上游挂了仍抛 502，两者不混。</p>
     */
    @GetMapping("/lyric")
    @SuppressWarnings("unchecked")
    public R<?> lyric(@RequestParam String title,
                      @RequestParam String artist,
                      @RequestParam(defaultValue = "") String album,
                      @RequestParam(defaultValue = "0") int duration,
                      HttpServletRequest request) {
        limiter.check(ip(request), "lyric", 60);

        String wantedTitle = title == null ? "" : title.trim();
        String wantedArtist = artist == null ? "" : artist.trim();
        if (wantedTitle.isEmpty() || wantedArtist.isEmpty()) throw new GlobalException(400, "缺少歌名或歌手");
        if (wantedTitle.length() > 60 || wantedArtist.length() > 40) throw new GlobalException(400, "歌名或歌手过长");
        int seconds = Math.min(3600, Math.max(0, duration));

        String key = "lrc:" + wantedArtist.toLowerCase(Locale.ROOT) + "|"
                + wantedTitle.toLowerCase(Locale.ROOT) + "|" + seconds;
        Map<String, Object> cached = cache.get(key, Map.class);
        if (cached != null) return R.ok(cached);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("matched", false);

        for (String keyword : OnlineMatcher.keywords(wantedArtist, wantedTitle)) {
            List<Map<String, Object>> rows = client.lyricCandidates(keyword, 20);
            OnlineMatcher.Hit hit = OnlineMatcher.best(rows, wantedTitle, wantedArtist, album, seconds, wantedArtist);
            if (hit == null) continue;

            String lrc = cleanLrc(client.lyric(String.valueOf(hit.song().get("id"))));
            if (lrc.isEmpty()) continue;        // 纯音乐没有歌词，换下一个关键词再试

            out.put("matched", true);
            out.put("lrc", lrc);
            out.put("lines", lrc.lines().count());
            out.put("song", hit.song());
            out.put("score", Math.round(hit.score() * 100) / 100.0);
            break;
        }

        // 找到了就缓存 12 小时（歌词基本不变）；没找到只缓存 30 分钟，给曲库补充留余地
        cache.put(key, out, Boolean.TRUE.equals(out.get("matched")) ? 43200 : 1800);
        return R.ok(out);
    }

    // ---------------- 内部方法 ----------------

    /** 只删除明确的制作职务行；对唱标记及不确定的冒号句保留原文。 */
    private static final Pattern CREDIT_KEYWORD = Pattern.compile(
            "^(作词|作曲|编曲|制作人|监制|混音|混音师|母带|母带工程师|录音|录音师|录制|工程师|"
                    + "吉他|电吉他|贝斯|电贝斯|鼓|键盘|钢琴|和声|弦乐总监|音乐总监|额外编程|数字编辑|"
                    + "出品|发行|词|曲)\\s*[:：].*");

    private static String cleanLrc(String raw) {
        if (raw == null || raw.isBlank()) return "";
        return raw.lines()
                .filter(line -> {
                    String body = line.replaceAll("^(\\[[^\\]]*\\])+\\s*", "").trim();
                    return !body.isEmpty() && !CREDIT_KEYWORD.matcher(body).matches();
                })
                .collect(java.util.stream.Collectors.joining("\n"))
                .trim();
    }

    /** search 与 match 共用同一份 5 分钟搜索结果缓存，避免重复打上游。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> searchCached(String source, String keyword, int page) {
        String key = "search:" + source + ":" + page + ":" + keyword.toLowerCase(Locale.ROOT);
        Map<String, Object> cached = cache.get(key, Map.class);
        if (cached != null) return cached;
        Map<String, Object> data = client.search(source, keyword, page);
        cache.put(key, data, 300);
        return data;
    }

    /** 先把直链缓存起来：20 分钟内重复播放/下载同一首不打上游。 */
    private OnlineMusicClient.PlayInfo resolve(String platform, String songId, String quality) {
        String source = OnlineMusicClient.platform(platform);
        if (songId == null || !songId.matches("\\d{1,20}")) throw new GlobalException(400, "歌曲 ID 不合法");
        String qualityKey = quality == null ? "320" : quality.trim().toLowerCase(Locale.ROOT);
        String key = "url:" + source + ":" + songId + ":" + qualityKey;
        OnlineMusicClient.PlayInfo cached = cache.get(key, OnlineMusicClient.PlayInfo.class);
        if (cached != null) return cached;
        OnlineMusicClient.PlayInfo info = client.playInfo(source, songId, OnlineMusicClient.Quality.of(qualityKey));
        cache.put(key, info, 1200);
        return info;
    }

    /**
     * 把上游音频原样转发给浏览器：状态码、Content-Type/Length/Range 都照抄，
     * 分块读写，不把整首歌读进内存（flac 单曲 25MB，并发几个就撑爆堆）。
     */
    private void forward(OnlineMusicClient.PlayInfo info, String range, String downloadName,
                         HttpServletResponse response) throws IOException {
        HttpResponse<InputStream> upstream;
        try {
            upstream = client.open(info.url(), range);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GlobalException(502, "音源请求被中断");
        } catch (IOException e) {
            throw new GlobalException(502, "音源连接失败，请稍后重试");
        }
        int status = upstream.statusCode();
        try (InputStream body = upstream.body()) {
            if (status >= 400) throw new GlobalException(502, "音源返回 HTTP " + status);

            response.setStatus(status);
            response.setHeader("Content-Type", contentType(upstream, info.format()));
            response.setHeader("Accept-Ranges", "bytes");
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("X-Online-Quality", info.format() + "/" + info.bitrate());
            copyHeader(upstream, response, "Content-Length");
            copyHeader(upstream, response, "Content-Range");
            if (downloadName != null) response.setHeader("Content-Disposition", disposition(downloadName));

            OutputStream out = response.getOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int read;
            try {
                while ((read = body.read(buffer)) != -1) out.write(buffer, 0, read);
                out.flush();
            } catch (IOException e) {
                // 用户拖进度条/关页面会主动断开，属于正常现象，不当作错误往上抛
            }
        }
    }

    private static String contentType(HttpResponse<?> upstream, String format) {
        return upstream.headers().firstValue("Content-Type").orElseGet(() -> switch (format) {
            case "flac" -> "audio/flac";
            case "aac" -> "audio/aac";
            case "m4a" -> "audio/mp4";
            default -> "audio/mpeg";
        });
    }

    private static void copyHeader(HttpResponse<?> upstream, HttpServletResponse response, String name) {
        upstream.headers().firstValue(name).ifPresent(v -> response.setHeader(name, v));
    }

    private static String extension(String format) {
        return switch (format == null ? "" : format.toLowerCase(Locale.ROOT)) {
            case "flac" -> "flac";
            case "aac" -> "aac";
            case "m4a" -> "m4a";
            default -> "mp3";
        };
    }

    /** RFC 5987：中文文件名用 filename* 传，filename 留一个 ASCII 兜底给老浏览器。 */
    private static String disposition(String name) {
        String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
        String ascii = name.replaceAll("[^\\x20-\\x7e]", "_").replace("\"", "_");
        return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
    }

    /** 网关/nginx 会带 X-Forwarded-For，取第一跳；本地直连时回落到 remoteAddr。 */
    private static String ip(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        String real = request.getHeader("X-Real-IP");
        return real != null && !real.isBlank() ? real.trim() : request.getRemoteAddr();
    }
}
