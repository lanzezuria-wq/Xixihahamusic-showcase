package com.musicdreamer.song.online;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * 在线音乐接口：参数校验、质量映射、缓存、限流。
 *
 * <p>不联网：上游客户端换成计数用的替身，音频 body 换成空流，只验证我们自己的逻辑。
 * 「能不能真搜到、真播出来」由服务器上的联调脚本覆盖。</p>
 */
@DisplayName("在线音乐：参数校验 / 质量映射 / 缓存 / 限流")
class OnlineMusicControllerTest {

    private FakeClient client;
    private OnlineMusicController controller;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        client = new FakeClient();
        controller = new OnlineMusicController(client, new OnlineCache(), new OnlineRateLimiter());
        request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.8");
        response = new MockHttpServletResponse();
    }

    // ---------------- 搜索 ----------------

    @Test
    @DisplayName("关键词为空直接 400，不打上游")
    void search_rejectsBlankKeyword() {
        Throwable t = catchThrowable(() -> controller.search("   ", "kuwo", 1, request));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
        assertThat(client.searches).isZero();
    }

    @Test
    @DisplayName("关键词超长 400")
    void search_rejectsLongKeyword() {
        Throwable t = catchThrowable(() -> controller.search("歌".repeat(51), "kuwo", 1, request));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
        assertThat(client.searches).isZero();
    }

    @Test
    @DisplayName("平台只接受 kuwo / wyy")
    void search_rejectsUnknownPlatform() {
        Throwable t = catchThrowable(() -> controller.search("方大同", "qq", 1, request));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
    }

    @Test
    @DisplayName("同一关键词第二次走缓存，不再请求上游")
    void search_hitsCache() {
        controller.search("方大同", "kuwo", 1, request);
        controller.search("方大同", "kuwo", 1, request);

        assertThat(client.searches).isEqualTo(1);
    }

    @Test
    @DisplayName("关键词大小写不同视为同一次搜索")
    void search_cacheIsCaseInsensitive() {
        controller.search("Taylor", "kuwo", 1, request);
        controller.search("taylor", "kuwo", 1, request);

        assertThat(client.searches).isEqualTo(1);
    }

    @Test
    @DisplayName("页码越界夹到 1，不会把负数丢给上游")
    void search_clampsPage() {
        controller.search("方大同", "kuwo", -5, request);

        assertThat(client.lastPage).isEqualTo(1);
    }

    @Test
    @DisplayName("同一 IP 每分钟超过 90 次搜索返回 429")
    void search_rateLimited() {
        for (int i = 0; i < 90; i++) controller.search("关键词" + i, "kuwo", 1, request);

        Throwable t = catchThrowable(() -> controller.search("第91次", "kuwo", 1, request));

        assertThat(((GlobalException) t).getCode()).isEqualTo(429);
    }

    @Test
    @DisplayName("限流按接口分桶：封面刷满不会占用搜索额度")
    void rateLimit_bucketsAreSeparate() throws Exception {
        for (int i = 0; i < 200; i++) controller.cover("https://img1.kuwo.cn/a.jpg", request, response);

        // 封面打了 200 次，搜索仍应有额度（分桶前这里会直接 429）
        controller.search("方大同", "kuwo", 1, request);

        assertThat(client.searches).isEqualTo(1);
    }

    // ---------------- 热门榜单 ----------------

    @Test
    @DisplayName("默认热门：不传 chart 时按热歌榜拉，返回榜单名与曲目")
    void hot_defaultsToHotChart() {
        R<?> res = controller.hot("hot", "wyy", 1, request);

        Map<?, ?> data = (Map<?, ?>) res.getData();
        assertThat(data.get("chart")).isEqualTo("hot");
        assertThat(data.get("chartName")).isEqualTo("热歌榜");
        assertThat((List<?>) data.get("records")).hasSize(2);
        assertThat(client.charts).isEqualTo(1);
    }

    @Test
    @DisplayName("榜单只认四个值，乱传 400 且不打上游")
    void hot_rejectsUnknownChart() {
        Throwable t = catchThrowable(() -> controller.hot("vip", "wyy", 1, request));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
        assertThat(client.charts).isZero();
    }

    @Test
    @DisplayName("同一榜单同一页走缓存，换榜单才重新请求")
    void hot_cachesPerChartAndPage() {
        controller.hot("hot", "wyy", 1, request);
        controller.hot("hot", "wyy", 1, request);
        controller.hot("new", "wyy", 1, request);

        assertThat(client.charts).isEqualTo(2);
    }

    // ---------------- 播放 ----------------

    @Test
    @DisplayName("songId 必须是纯数字，避免把奇怪内容拼进上游请求")
    void stream_rejectsIllegalSongId() throws Exception {
        Throwable t = catchThrowable(() -> controller.stream("kuwo", "1' or 1=1", "320", null, request, response));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
        assertThat(client.resolves).isZero();
    }

    @Test
    @DisplayName("音质映射：128 / 320 / flac，非法值回落 320")
    void quality_mapping() {
        assertThat(OnlineMusicClient.Quality.of("128")).isEqualTo(new OnlineMusicClient.Quality("mp3", 128));
        assertThat(OnlineMusicClient.Quality.of("flac")).isEqualTo(new OnlineMusicClient.Quality("flac", 2000));
        assertThat(OnlineMusicClient.Quality.of("320")).isEqualTo(new OnlineMusicClient.Quality("mp3", 320));
        assertThat(OnlineMusicClient.Quality.of(null)).isEqualTo(new OnlineMusicClient.Quality("mp3", 320));
    }

    @Test
    @DisplayName("传 flac 时上游收到 flac/2000")
    void stream_passesQualityToUpstream() throws Exception {
        controller.stream("kuwo", "4100778", "flac", null, request, response);

        assertThat(client.lastQuality.format()).isEqualTo("flac");
        assertThat(client.lastQuality.bitrate()).isEqualTo(2000);
    }

    @Test
    @DisplayName("直链缓存：同一首重复播放只解析一次")
    void stream_cachesResolvedUrl() throws Exception {
        controller.stream("kuwo", "4100778", "320", null, request, response);
        controller.stream("kuwo", "4100778", "320", null, request, response);

        assertThat(client.resolves).isEqualTo(1);
    }

    @Test
    @DisplayName("Range 原样透传给上游，响应带 206 与 Content-Range")
    void stream_forwardsRange() throws Exception {
        controller.stream("kuwo", "4100778", "320", "bytes=0-1023", request, response);

        assertThat(client.lastRange).isEqualTo("bytes=0-1023");
        assertThat(response.getStatus()).isEqualTo(206);
        assertThat(response.getHeader("Content-Range")).isEqualTo("bytes 0-1023/4096");
        assertThat(response.getHeader("Content-Type")).isEqualTo("audio/mpeg");
    }

    @Test
    @DisplayName("下载带 Content-Disposition，中文文件名用 filename* 编码")
    void download_setsDisposition() throws Exception {
        controller.download("kuwo", "4100778", "320", null, request, response);

        String disposition = response.getHeader("Content-Disposition");
        assertThat(disposition).contains("attachment;");
        assertThat(disposition).contains("filename*=UTF-8''");
        assertThat(disposition).contains("%E7%89%B9%E5%88%AB%E7%9A%84%E4%BA%BA"); // 特别的人
    }

    // ---------------- 封面 ----------------

    @Test
    @DisplayName("封面 src 为空时 400，不做任何转发")
    void cover_rejectsBlankSrc() {
        Throwable t = catchThrowable(() -> controller.cover("   ", request, response));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
        assertThat(client.covers).isZero();
    }

    @Test
    @DisplayName("封面转发成功并带上 7 天浏览器缓存")
    void cover_proxiesWithCacheHeader() throws Exception {
        controller.cover("https://img1.kuwo.cn/a.jpg", request, response);

        assertThat(client.covers).isEqualTo(1);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Content-Type")).isEqualTo("image/jpeg");
        assertThat(response.getHeader("Cache-Control")).contains("max-age=604800");
    }

    // ---------------- 精选音源匹配 ----------------

    @Test
    @DisplayName("匹配：缺歌名或歌手直接 400，不打上游")
    void match_rejectsMissingParams() {
        Throwable t = catchThrowable(() -> controller.match("  ", "方大同", "", 259, "kuwo", request));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
        assertThat(client.searches).isZero();
    }

    @Test
    @DisplayName("匹配：命中原版时返回 matched=true 与归一化歌曲")
    void match_returnsHit() {
        client.searchRows = List.of(row("特别的人", "方大同", "危险世界", 259));

        Map<String, Object> data = data(controller.match("特别的人", "方大同", "危险世界", 259, "kuwo", request));

        assertThat(data.get("matched")).isEqualTo(true);
        assertThat(((Number) data.get("score")).doubleValue()).isGreaterThanOrEqualTo(0.9);
        Map<String, Object> song = songOf(data);
        assertThat(song.get("songName")).isEqualTo("特别的人");
    }

    @Test
    @DisplayName("匹配：没有候选时返回 matched=false，而不是抛错")
    void match_returnsMissInsteadOfError() {
        client.searchRows = List.of();

        Map<String, Object> data = data(controller.match("不存在的歌", "方大同", "", 200, "kuwo", request));

        assertThat(data.get("matched")).isEqualTo(false);
        assertThat(data).doesNotContainKey("song");
    }

    @Test
    @DisplayName("匹配：正结果走缓存，同一个请求只打一次上游")
    void match_cachesPositiveResult() {
        client.searchRows = List.of(row("特别的人", "方大同", "危险世界", 259));

        controller.match("特别的人", "方大同", "危险世界", 259, "kuwo", request);
        int afterFirst = client.searches;
        controller.match("特别的人", "方大同", "危险世界", 259, "kuwo", request);

        assertThat(afterFirst).isEqualTo(1);
        assertThat(client.searches).isEqualTo(afterFirst);
    }

    @Test
    @DisplayName("匹配：负结果也缓存，避免反复打上游")
    void match_cachesNegativeResult() {
        client.searchRows = List.of();

        controller.match("没有这首", "方大同", "", 200, "kuwo", request);
        int afterFirst = client.searches;
        controller.match("没有这首", "方大同", "", 200, "kuwo", request);

        assertThat(afterFirst).isEqualTo(2);   // 两个关键词都没命中
        assertThat(client.searches).isEqualTo(afterFirst);
    }

    @Test
    @DisplayName("匹配：第一个关键词没结果时，退化用纯歌名再搜一次")
    void match_fallsBackToTitleOnlyKeyword() {
        client.rowsByKeyword.put("方大同 特别的人", List.of());
        client.rowsByKeyword.put("特别的人", List.of(row("特别的人", "方大同", "危险世界", 259)));

        Map<String, Object> data = data(controller.match("特别的人", "方大同", "危险世界", 259, "kuwo", request));

        assertThat(data.get("matched")).isEqualTo(true);
        assertThat(client.searches).isEqualTo(2);
    }

    @Test
    @DisplayName("匹配和搜索用不同的限流桶：匹配额度耗尽不影响搜索")
    void match_usesSeparateRateLimitBucket() {
        client.searchRows = List.of();

        for (int i = 0; i < 60; i++) {
            controller.match("歌" + i, "方大同", "", 200, "kuwo", request);
        }
        Throwable t = catchThrowable(() -> controller.match("第61首", "方大同", "", 200, "kuwo", request));
        assertThat(((GlobalException) t).getCode()).isEqualTo(429);

        // search 的桶还是满的
        assertThat(controller.search("方大同", "kuwo", 1, request)).isNotNull();
    }

    private static Map<String, Object> row(String songName, String singerName, String albumName, int duration) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", String.valueOf(Math.abs(songName.hashCode())));
        m.put("songName", songName);
        m.put("singerName", singerName);
        m.put("albumName", albumName);
        m.put("duration", duration);
        return m;
    }

    // ---------------- 歌词 ----------------

    @Test
    @DisplayName("歌词：缺歌手直接 400，不打上游")
    void lyric_rejectsBlankArtist() {
        Throwable t = catchThrowable(() -> controller.lyric("特别的人", "   ", "", 259, request));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
        assertThat(client.lyricCandidateCalls).isZero();
    }

    @Test
    @DisplayName("歌词：命中后返回 LRC 原文与行数")
    void lyric_returnsLrcOnHit() {
        client.lyricRows = List.of(row("特别的人", "方大同", "危险世界", 259));
        client.lyricRaw = "[00:01.00]爱一个人或许要慷慨\n[00:05.20]若只想要被爱";

        Map<String, Object> data = data(controller.lyric("特别的人", "方大同", "危险世界", 259, request));

        assertThat(data.get("matched")).isEqualTo(true);
        assertThat(String.valueOf(data.get("lrc"))).contains("[00:01.00]爱一个人或许要慷慨");
        assertThat(((Number) data.get("lines")).intValue()).isEqualTo(2);
    }

    @Test
    @DisplayName("歌词：署名行被清洗，不会当成第一句唱出来")
    void lyric_stripsCreditLines() {
        client.lyricRows = List.of(row("特别的人", "方大同", "危险世界", 259));
        client.lyricRaw = String.join("\n",
                "[00:00.00] 作词 : 小寒",
                "[00:00.10] 作曲 : 方大同",
                "[00:00.20] 编曲 : 方大同",
                "[00:01.00]爱一个人或许要慷慨");

        Map<String, Object> data = data(controller.lyric("特别的人", "方大同", "危险世界", 259, request));
        String lrc = String.valueOf(data.get("lrc"));

        assertThat(lrc).doesNotContain("作词").doesNotContain("作曲").doesNotContain("编曲");
        assertThat(lrc).contains("爱一个人或许要慷慨");
        assertThat(((Number) data.get("lines")).intValue()).isEqualTo(1);
    }

    @Test
    @DisplayName("歌词：删除录制、工程师和弦乐总监等明确职务")
    void lyric_stripsCreditsWithoutKeywords() {
        client.lyricRows = List.of(row("特别的人", "方大同", "危险世界", 259));
        // 这些职业名来自实际返回的制作署名，正常歌词应保留。
        client.lyricRaw = String.join("\n",
                "[00:04.000] 录制：Lightroom Studio",
                "[00:05.000] 工程师：Derrick Sepnio",
                "[00:06.000] 混音师：Phil Tan",
                "[00:07.000] 弦乐总监：Marc Cargill",
                "[00:15.360]爱一个人或许要慷慨",
                "[00:20.280]若只想要被爱");

        Map<String, Object> data = data(controller.lyric("特别的人", "方大同", "危险世界", 259, request));
        String lrc = String.valueOf(data.get("lrc"));

        assertThat(lrc).doesNotContain("Lightroom").doesNotContain("Derrick").doesNotContain("弦乐总监");
        assertThat(lrc).contains("爱一个人或许要慷慨");
        assertThat(((Number) data.get("lines")).intValue()).isEqualTo(2);
    }

    @Test
    @DisplayName("歌词：对唱标记和正常冒号句不作为职员表删除")
    void lyric_preservesDuetAndDialogue() {
        client.lyricRows = List.of(row("测试对唱", "测试歌手", "测试专辑", 200));
        client.lyricRaw = "[00:10]男：今天风很轻\n[00:12]女：我们一起走\n[00:20]我想说：明天见";

        Map<String, Object> data = data(controller.lyric("测试对唱", "测试歌手", "测试专辑", 200, request));

        assertThat(data.get("matched")).isEqualTo(true);
        assertThat(data.get("lrc")).isEqualTo(client.lyricRaw);
    }

    @Test
    @DisplayName("歌词：制作署名被删除时仍保留后面的对唱")
    void lyric_preservesDuetAfterCredits() {
        client.lyricRows = List.of(row("测试对唱", "测试歌手", "测试专辑", 200));
        client.lyricRaw = "[00:01]工程师：测试团队\n[00:02]额外编程：测试团队\n[00:10]男：今天风很轻\n[00:12]女：我们一起走";

        Map<String, Object> data = data(controller.lyric("测试对唱", "测试歌手", "测试专辑", 200, request));

        assertThat(data.get("lrc")).isEqualTo("[00:10]男：今天风很轻\n[00:12]女：我们一起走");
    }

    @Test
    @DisplayName("歌词：整首歌只有一句带冒号的歌词时，不会被当成职员表删掉")
    void lyric_keepsLoneColonLine() {
        client.lyricRows = List.of(row("特别的人", "方大同", "危险世界", 259));
        client.lyricRaw = String.join("\n",
                "[00:15.360]爱一个人或许要慷慨",
                "[00:20.000]我想说：爱是真的");   // 整秒 + 冒号，但只有 1 条，不该被当成职员表

        Map<String, Object> data = data(controller.lyric("特别的人", "方大同", "危险世界", 259, request));
        String lrc = String.valueOf(data.get("lrc"));

        assertThat(lrc).contains("我想说：爱是真的");
        assertThat(((Number) data.get("lines")).intValue()).isEqualTo(2);
    }


    @Test
    @DisplayName("歌词：纯音乐返回明确的无匹配结果")
    void lyric_returnsMissForInstrumental() {
        client.lyricRows = List.of(row("特别的人", "方大同", "危险世界", 259));
        client.lyricRaw = "";

        Map<String, Object> data = data(controller.lyric("特别的人", "方大同", "危险世界", 259, request));

        assertThat(data.get("matched")).isEqualTo(false);
        assertThat(data).doesNotContainKey("lrc");
        assertThat(client.lyricCandidateCalls).isEqualTo(2);   // 两个关键词都试过
    }

    @Test
    @DisplayName("歌词：歌手门禁按传入歌手判定，别的歌也能配到自己的歌词")
    void lyric_gateUsesRequestedArtist() {
        // 这里刻意不是方大同：验证 Matcher 不再是「只认方大同」的专用逻辑
        client.lyricRows = List.of(row("富士山下", "陈奕迅", "What's Going On...?", 259));
        client.lyricRaw = "[00:01.00]谁能凭爱意要富士山私有";

        Map<String, Object> data = data(controller.lyric("富士山下", "陈奕迅", "", 259, request));

        assertThat(data.get("matched")).isEqualTo(true);
        assertThat(String.valueOf(data.get("lrc"))).contains("富士山私有");
    }

    @Test
    @DisplayName("歌词：同名但歌手对不上，宁可不配也不错配")
    void lyric_rejectsWrongArtist() {
        client.lyricRows = List.of(row("特别的人", "某翻唱歌手", "", 259));

        Map<String, Object> data = data(controller.lyric("特别的人", "方大同", "", 259, request));

        assertThat(data.get("matched")).isEqualTo(false);
    }

    @Test
    @DisplayName("歌词：时长差超过 20 秒的候选被剔除（live / 片段）")
    void lyric_rejectsDurationMismatch() {
        client.lyricRows = List.of(row("特别的人", "方大同", "", 61));   // 目标 259 秒
        client.lyricRaw = "[00:01.00]不该配到这首";

        Map<String, Object> data = data(controller.lyric("特别的人", "方大同", "", 259, request));

        assertThat(data.get("matched")).isEqualTo(false);
    }

    @Test
    @DisplayName("歌词源失败不缓存为无匹配，恢复后可以重新获取")
    void lyric_doesNotCacheUpstreamFailure() {
        client.lyricRows = List.of(row("测试歌曲", "测试歌手", "", 200));
        client.lyricFailure = true;
        assertThat(catchThrowable(() -> controller.lyric("测试歌曲", "测试歌手", "", 200, request)))
                .isInstanceOf(GlobalException.class);
        client.lyricFailure = false;
        client.lyricRaw = "[00:01]测试歌词";
        assertThat(data(controller.lyric("测试歌曲", "测试歌手", "", 200, request)).get("matched"))
                .isEqualTo(true);
        assertThat(client.lyricCalls).isEqualTo(2);
    }

    @Test
    @DisplayName("歌词：正结果走缓存，同一首只打一次上游")
    void lyric_cachesPositiveResult() {
        client.lyricRows = List.of(row("特别的人", "方大同", "危险世界", 259));
        client.lyricRaw = "[00:01.00]爱一个人或许要慷慨";

        controller.lyric("特别的人", "方大同", "危险世界", 259, request);
        int afterFirst = client.lyricCandidateCalls;
        controller.lyric("特别的人", "方大同", "危险世界", 259, request);

        assertThat(afterFirst).isEqualTo(1);
        assertThat(client.lyricCandidateCalls).isEqualTo(afterFirst);
    }

    @Test
    @DisplayName("歌词：负结果也缓存，避免反复打上游")
    void lyric_cachesNegativeResult() {
        client.lyricRows = List.of();

        controller.lyric("没有这首", "方大同", "", 200, request);
        int afterFirst = client.lyricCandidateCalls;
        controller.lyric("没有这首", "方大同", "", 200, request);

        assertThat(afterFirst).isEqualTo(2);   // 两个关键词
        assertThat(client.lyricCandidateCalls).isEqualTo(afterFirst);
    }

    @Test
    @DisplayName("歌词用独立限流桶：歌词额度耗尽不影响搜索")
    void lyric_usesSeparateRateLimitBucket() {
        client.lyricRows = List.of();

        for (int i = 0; i < 60; i++) {
            controller.lyric("歌" + i, "方大同", "", 200, request);
        }
        Throwable t = catchThrowable(() -> controller.lyric("第61首", "方大同", "", 200, request));
        assertThat(((GlobalException) t).getCode()).isEqualTo(429);

        assertThat(controller.search("方大同", "kuwo", 1, request)).isNotNull();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(R<?> result) {
        return (Map<String, Object>) result.getData();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> songOf(Map<String, Object> data) {
        return (Map<String, Object>) data.get("song");
    }

    // ---------------- 测试替身 ----------------

    /** 可控的上游替身：记录调用参数，音频用 4KB 空流模拟。 */
    static class FakeClient extends OnlineMusicClient {
        int searches;
        int resolves;
        int covers;
        int charts;
        int lastPage;
        String lastRange;
        Quality lastQuality;
        /** 匹配用例用：默认返回这批候选；rowsByKeyword 优先，用于验证关键词退化。 */
        List<Map<String, Object>> searchRows = new ArrayList<>();
        Map<String, List<Map<String, Object>>> rowsByKeyword = new LinkedHashMap<>();
        /** 歌词用例用：候选列表与歌词原文分开给，便于单独构造「纯音乐」场景。 */
        List<Map<String, Object>> lyricRows = new ArrayList<>();
        String lyricRaw = "";
        int lyricCandidateCalls;
        int lyricCalls;
        boolean lyricFailure;

        FakeClient() {
            super(new ObjectMapper());
        }

        @Override
        public Map<String, Object> chart(String platform, String chartKey, int page) {
            charts++;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("platform", platform);
            out.put("chart", chartKey);
            out.put("chartName", "热歌榜");
            out.put("chartDesc", "云音乐热歌榜");
            out.put("page", page);
            out.put("total", 2);
            List<Map<String, Object>> records = new ArrayList<>();
            records.add(Map.of("id", "1", "songName", "第一首", "singerName", "甲"));
            records.add(Map.of("id", "2", "songName", "第二首", "singerName", "乙"));
            out.put("records", records);
            return out;
        }

        @Override
        public Map<String, Object> search(String platform, String keyword, int page) {
            searches++;
            lastPage = page;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("platform", platform);
            out.put("keyword", keyword);
            out.put("page", page);
            List<Map<String, Object>> rows = rowsByKeyword.containsKey(keyword)
                    ? rowsByKeyword.get(keyword) : searchRows;
            out.put("total", rows.size());
            out.put("records", new ArrayList<>(rows));
            return out;
        }

        @Override
        public List<Map<String, Object>> lyricCandidates(String keyword, int limit) {
            lyricCandidateCalls++;
            return new ArrayList<>(lyricRows);
        }

        @Override
        public String lyric(String songId) {
            lyricCalls++;
            if (lyricFailure) throw new GlobalException(502, "测试上游失败");
            return lyricRaw;
        }

        @Override
        public PlayInfo playInfo(String platform, String songId, Quality quality) {
            resolves++;
            lastQuality = quality;
            return new PlayInfo("https://other-lw.kuwo.cn/a/b.mp3", "mp3", 320, 259,
                    "特别的人", "方大同", System.currentTimeMillis() / 1000 + 600);
        }

        @Override
        public HttpResponse<InputStream> open(String url, String range) {
            lastRange = range;
            return new FakeResponse(range != null, "audio/mpeg");
        }

        @Override
        public HttpResponse<InputStream> openCover(String url) {
            covers++;
            return new FakeResponse(false, "image/jpeg");
        }
    }

    /** 模拟上游响应：有 Range 时返回 206 + Content-Range。 */
    static class FakeResponse implements HttpResponse<InputStream> {
        private final boolean partial;
        private final String ctype;

        FakeResponse(boolean partial, String ctype) {
            this.partial = partial;
            this.ctype = ctype;
        }

        @Override
        public int statusCode() {
            return partial ? 206 : 200;
        }

        @Override
        public HttpRequest request() {
            return null;
        }

        @Override
        public Optional<HttpResponse<InputStream>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public HttpHeaders headers() {
            Map<String, List<String>> map = new LinkedHashMap<>();
            map.put("content-type", List.of(ctype));
            map.put("content-length", List.of(partial ? "1024" : "4096"));
            if (partial) map.put("content-range", List.of("bytes 0-1023/4096"));
            return HttpHeaders.of(map, (a, b) -> true);
        }

        @Override
        public InputStream body() {
            return new ByteArrayInputStream(new byte[partial ? 1024 : 4096]);
        }

        @Override
        public Optional<javax.net.ssl.SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override
        public java.net.URI uri() {
            return java.net.URI.create("https://other-lw.kuwo.cn/a/b.mp3");
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_2;
        }
    }
}
