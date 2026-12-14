package com.musicdreamer.song.online;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 精选音源匹配算法。
 *
 * <p>样本全部来自实测的酷我返回数据：歌名带副标题、live 版、短版、翻唱混在一页里。
 * 这几种正是会把匹配带偏的情况，所以测试直接照着它们写。</p>
 */
@DisplayName("在线音源匹配：归一化 / 变体 / 评分")
class OnlineMatcherTest {

    private static Map<String, Object> row(String songName, String singerName, String albumName, int duration) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("songName", songName);
        m.put("singerName", singerName);
        m.put("albumName", albumName);
        m.put("duration", duration);
        m.put("id", String.valueOf(Math.abs(songName.hashCode())));
        return m;
    }

    // ---------- 归一化 ----------

    @Test
    @DisplayName("去括号、去版本词、繁转简、只留中文和字母数字")
    void normalize_stripsBracketsVersionsAndTraditional() {
        assertThat(OnlineMatcher.normalize("特別的人")).isEqualTo("特别的人");
        assertThat(OnlineMatcher.normalize("特别的人 (Live)")).isEqualTo("特别的人");
        assertThat(OnlineMatcher.normalize("三人游-《冬季恋歌》韩剧中文版主题曲")).isEqualTo("三人游韩剧中文版主题曲");
        assertThat(OnlineMatcher.normalize("Love Song")).isEqualTo("lovesong");
        assertThat(OnlineMatcher.normalize(null)).isEmpty();
    }

    @Test
    @DisplayName("标题变体能从「歌名-副标题」里切出干净的歌名")
    void titleVariants_splitsSubtitle() {
        List<String> variants = OnlineMatcher.titleVariants("三人游-《冬季恋歌》韩剧中文版主题曲");

        assertThat(variants).contains("三人游");
    }

    @Test
    @DisplayName("变体也会从繁体歌名得到简体形式")
    void titleVariants_convertsTraditional() {
        assertThat(OnlineMatcher.titleVariants("愛愛愛")).contains("爱爱爱");
    }

    // ---------- 相似度 ----------

    @Test
    @DisplayName("相似度：完全相同为 1，空串为 0，差一个字符约为 2/3")
    void similarity_basics() {
        assertThat(OnlineMatcher.similarity("特别的人", "特别的人")).isEqualTo(1.0);
        assertThat(OnlineMatcher.similarity("", "特别的人")).isZero();
        assertThat(OnlineMatcher.similarity("abc", "abd")).isCloseTo(0.667, org.assertj.core.data.Offset.offset(0.01));
    }

    // ---------- 打分与门禁 ----------

    @Test
    @DisplayName("原版、live、短版、翻唱混在一起时只选原版")
    void best_picksOriginalAmongNoise() {
        List<Map<String, Object>> rows = new ArrayList<>(List.of(
                row("特别的人 (live)", "方大同", "危险世界", 241),
                row("特别的人 - 八面玲珑", "方大同", "八面玲珑", 54),
                row("特别的人 (Cover 方大同)", "邱邱", "翻唱合集", 250),
                row("特别的人", "方大同", "危险世界", 259)));

        OnlineMatcher.Hit hit = OnlineMatcher.best(rows, "特别的人", "方大同", "危险世界", 259);

        assertThat(hit).isNotNull();
        assertThat(hit.song().get("songName")).isEqualTo("特别的人");
        assertThat(hit.score()).isGreaterThanOrEqualTo(0.95);
    }

    @Test
    @DisplayName("方大同的中文、英文及合唱署名均能匹配")
    void best_matchesKnownArtistAliases() {
        for (String candidate : List.of("方大同", "Khalil Fong", "Khalil", "Khalil Fong/薛凯琪")) {
            assertThat(OnlineMatcher.best(List.of(row("Love Song", candidate, "未来", 239)),
                    "Love Song", "方大同", "未来", 239)).as(candidate).isNotNull();
        }
        assertThat(OnlineMatcher.best(List.of(row("Love Song", "方大同", "未来", 239)),
                "Love Song", "Khalil Fong", "未来", 239, "Khalil Fong")).isNotNull();
    }

    @Test
    @DisplayName("别名兼容不放过未知歌手或英文翻唱署名")
    void best_rejectsUnrelatedAliasNames() {
        for (String candidate : List.of("Unknown Khalil Fong Cover", "Khalil Somebody", "某翻唱歌手")) {
            assertThat(OnlineMatcher.best(List.of(row("Love Song", candidate, "未来", 239)),
                    "Love Song", "方大同", "未来", 239)).as(candidate).isNull();
        }
    }

    @Test
    @DisplayName("只有 live 版时不硬凑：时长差 18 秒 + 版本降权后低于阈值")
    void best_rejectsLiveOnly() {
        List<Map<String, Object>> rows = List.of(row("特别的人 (live)", "方大同", "危险世界", 241));

        assertThat(OnlineMatcher.best(rows, "特别的人", "方大同", "危险世界", 259)).isNull();
    }

    @Test
    @DisplayName("翻唱一律拒绝：歌手门禁先于一切")
    void best_rejectsCoverByOtherSinger() {
        List<Map<String, Object>> rows = List.of(row("特别的人", "邱邱", "翻唱合集", 259));

        assertThat(OnlineMatcher.best(rows, "特别的人", "方大同", "危险世界", 259)).isNull();
    }

    @Test
    @DisplayName("时长差超过 20 秒直接淘汰，哪怕歌名完全一样")
    void best_rejectsByDurationGate() {
        List<Map<String, Object>> rows = List.of(row("特别的人", "方大同", "危险世界", 54));

        assertThat(OnlineMatcher.best(rows, "特别的人", "方大同", "危险世界", 259)).isNull();
    }

    @Test
    @DisplayName("名字带《冬季恋歌》副标题也能命中《三人游》")
    void best_matchesSubtitleVariant() {
        List<Map<String, Object>> rows = List.of(
                row("三人游-《冬季恋歌》韩剧中文版主题曲", "方大同", "橙月", 237));

        OnlineMatcher.Hit hit = OnlineMatcher.best(rows, "三人游", "方大同", "橙月", 237);

        assertThat(hit).isNotNull();
        assertThat(hit.song().get("songName")).asString().contains("三人游");
    }

    @Test
    @DisplayName("歌名完全不相关时返回 null，不硬凑")
    void best_returnsNullWhenNothingMatches() {
        List<Map<String, Object>> rows = List.of(row("橙月", "方大同", "橙月", 210));

        assertThat(OnlineMatcher.best(rows, "特别的人", "方大同", "危险世界", 259)).isNull();
    }

    @Test
    @DisplayName("空候选列表返回 null")
    void best_handlesEmptyRows() {
        assertThat(OnlineMatcher.best(List.of(), "特别的人", "方大同", "", 259)).isNull();
        assertThat(OnlineMatcher.best(null, "特别的人", "方大同", "", 259)).isNull();
    }

    @Test
    @DisplayName("不传时长时不做时长门禁，纯靠歌名与歌手判断")
    void best_withoutDurationSkipsDurationGate() {
        List<Map<String, Object>> rows = List.of(row("爱爱爱", "方大同", "爱爱爱", 200));

        assertThat(OnlineMatcher.best(rows, "爱爱爱", "方大同", "", 0)).isNotNull();
    }

    @Test
    @DisplayName("搜索关键词先带歌手，再退化为纯歌名")
    void keywords_artistFirstThenTitle() {
        assertThat(OnlineMatcher.keywords("方大同", "特别的人"))
                .containsExactly("方大同 特别的人", "特别的人");
    }
}
