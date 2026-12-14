package com.musicdreamer.song.online;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 把「Apple 目录里的一首歌」匹配到「在线音源里的一首」。
 *
 * <p>难点不在比对，而在上游字段脏。实测酷我返回的数据里同时存在：</p>
 * <ul>
 *   <li>副标题被拼进歌名：{@code 三人游-《冬季恋歌》韩剧中文版主题曲}；</li>
 *   <li>版本混排：{@code 特别的人 (live) 4:01}、{@code 特别的人 - 八面玲珑 0:54}；</li>
 *   <li>翻唱：{@code [邱邱] 特别的人 (Cover 方大同)}。</li>
 * </ul>
 *
 * <p>所以流程是「先归一化，再算分」，并且用三道硬门禁（歌手、标题、时长）
 * 把明显不是的候选先剔掉，最后才做加权。时长是最有效的判据：
 * 同一首歌的 live / 短版 / 片段，时长差往往几十秒到几分钟。</p>
 *
 * <p>写成包内可见的静态工具类而不是 {@code @Component}：它没有任何状态，
 * 注入 Controller 只会让现有测试的构造器签名跟着改，收益为零。</p>
 */
final class OnlineMatcher {

    /** 命中候选与得分。 */
    record Hit(Map<String, Object> song, double score) {}

    /** 版本类关键词：命中即降权（除非目标本身就是这个版本）。 */
    private static final List<String> VERSION_WORDS = List.of(
            "live", "remix", "cover", "instrumental", "acoustic", "demo", "dj",
            "伴奏", "纯音乐", "翻唱", "现场", "片段", "抖音");

    /** 括号族：中英小括号、方括号、书名号、粗方括号。 */
    private static final Pattern BRACKETS =
            Pattern.compile("[（(\\[【《][^）)\\]】》]*[）)\\]】》]");

    private static final String[] SEPARATORS = {"-", "–", "—", "·", ":", "：", "|", "/"};

    /** 高频繁体→简体小表。不做全量转换，缺的字靠相似度兜底。 */
    private static final String[][] T2S = {
            {"別", "别"}, {"愛", "爱"}, {"遊", "游"}, {"紅", "红"}, {"夢", "梦"}, {"險", "险"},
            {"來", "来"}, {"戀", "恋"}, {"韓", "韩"}, {"劇", "剧"}, {"國", "国"}, {"語", "语"},
            {"題", "题"}, {"會", "会"}, {"華", "华"}, {"學", "学"}, {"聲", "声"}, {"現", "现"},
            {"場", "场"}, {"錄", "录"}, {"時", "时"}, {"間", "间"}, {"過", "过"}, {"還", "还"},
            {"麼", "么"}, {"與", "与"}, {"為", "为"}, {"開", "开"}, {"關", "关"}, {"這", "这"},
            {"樣", "样"}, {"們", "们"}, {"個", "个"}, {"從", "从"}, {"說", "说"}, {"見", "见"},
            {"覺", "觉"}, {"陽", "阳"}, {"點", "点"}, {"對", "对"}, {"錯", "错"}, {"聽", "听"},
    };

    private static final Map<Character, Character> T2S_MAP = new HashMap<>();

    static {
        for (String[] pair : T2S) T2S_MAP.put(pair[0].charAt(0), pair[1].charAt(0));
    }

    private OnlineMatcher() {}

    /**
     * 搜索关键词：先用「歌手 + 歌名」精确一点，命中不够确定时再用纯歌名兜底
     * （有的源把歌手写成繁体或英文，带歌手反而搜不到）。
     */
    static List<String> keywords(String artist, String title) {
        List<String> out = new ArrayList<>(2);
        out.add((artist + " " + title).trim());
        if (!title.isBlank()) out.add(title.trim());
        return out;
    }

    /**
     * @deprecated 首页「精选」固定是方大同，保留这个两参版本给既有调用与测试；
     *             通用场景（如按歌名配歌词）请用带 {@code expectArtist} 的重载。
     */
    @Deprecated
    static Hit best(List<Map<String, Object>> rows, String title, String artist,
                    String album, int durationSeconds) {
        return best(rows, title, artist, album, durationSeconds, "方大同");
    }

    /**
     * 在候选里挑分最高的一条；没有任何候选过门禁时返回 null。
     *
     * @param expectArtist 我们认定的歌手。原先这里写死成「方大同 / khalil」，
     *                     只有首页精选用得上；配歌词要对任意歌手生效，所以提成参数。
     *                     传空串表示不校验歌手（仅限确实拿不到歌手名的场景）。
     */
    static Hit best(List<Map<String, Object>> rows, String title, String artist,
                    String album, int durationSeconds, String expectArtist) {
        if (rows == null || rows.isEmpty()) return null;
        List<String> targetVariants = titleVariants(title);
        boolean targetIsVersion = isVersionVariant(title);
        String expect = normalizeArtist(expectArtist);
        Hit best = null;

        for (Map<String, Object> row : rows) {
            String name = text(row.get("songName"));
            String singer = text(row.get("singerName"));

            // 门禁①：歌手必须是我们认的那个人。
            // 用双向包含而不是相等：「方大同/薛凯琪」这类合唱写法能过，
            // 反过来上游只写了「方大同」而目标是「方大同 feat. 某人」也能过。
            // 候选歌手为空时直接判负——否则 expect.contains("") 恒为真，等于没校验。
            String ns = normalizeArtist(singer);
            if (!expect.isEmpty() && (ns.isEmpty() || (!ns.contains(expect) && !expect.contains(ns)))) continue;

            // 门禁②：标题相似度
            double titleSim = 0;
            for (String candidate : titleVariants(name)) {
                for (String target : targetVariants) {
                    titleSim = Math.max(titleSim, similarity(candidate, target));
                }
            }
            if (titleSim < 0.75) continue;

            // 门禁③：时长（最有效的判据）
            int dur = (int) number(row.get("duration"));
            if (durationSeconds > 0 && Math.abs(dur - durationSeconds) > 20) continue;
            double durationSim;
            if (durationSeconds <= 0) durationSim = 0.6;
            else {
                int delta = Math.abs(dur - durationSeconds);
                durationSim = delta <= 5 ? 1.0 : delta <= 10 ? 0.7 : 0.3;
            }

            // 歌手写法完全一致再加一点，避免「方大同 feat. 某人」占便宜
            double artistExact = ns.equals(expect) ? 1.0 : 0.7;

            double score = 0.55 * titleSim + 0.30 * durationSim + 0.15 * artistExact;

            String candidateAlbum = normalize(text(row.get("albumName")));
            String targetAlbum = normalize(album);
            if (!targetAlbum.isEmpty() && (candidateAlbum.equals(targetAlbum)
                    || candidateAlbum.contains(targetAlbum) || targetAlbum.contains(candidateAlbum))) {
                score += 0.08;
            }

            // 版本降权：候选是 live/翻唱，而我们要的是原版
            if (isVersionVariant(name) && !targetIsVersion) score *= 0.6;

            // 专辑加分可能把总分推过 1，对外是个「置信度」，收敛到 0~1 更好读
            score = Math.min(1.0, score);

            if (best == null || score > best.score()) best = new Hit(row, score);
        }

        return best != null && best.score() >= 0.70 ? best : null;
    }

    /** 仅归一化明确的歌手别名；合唱署名逐段处理，不把陌生英文姓名当成别名。 */
    private static String normalizeArtist(String raw) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder();
        for (String part : raw.split("(?i)\\s*(?:[/、&,，;；]|\\bfeat\\.?\\s+|\\bft\\.?\\s+|\\bfeaturing\\s+)\\s*")) {
            String name = normalize(part);
            out.append(name.equals("khalil") || name.equals("khalilfong") ? "方大同" : name);
        }
        return out.toString();
    }

    /** 去括号 → 去版本词 → 繁转简 → 只保留中文/字母/数字。 */
    static String normalize(String raw) {
        if (raw == null) return "";
        String s = BRACKETS.matcher(raw.trim().toLowerCase(Locale.ROOT)).replaceAll(" ");
        for (String word : VERSION_WORDS) s = s.replace(word, " ");
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            Character mapped = T2S_MAP.get(c);
            char ch = mapped == null ? c : mapped;
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
                    || (ch >= 0x4e00 && ch <= 0x9fff)) {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    /**
     * 标题变体：归一化全串 + 按分隔符取前缀。
     *
     * <p>「三人游-《冬季恋歌》韩剧中文版主题曲」靠这一步才能得到可以比对的「三人游」。
     * 切分必须在去括号之后、去标点之前做，否则分隔符已经被 normalize 吃掉了。</p>
     */
    static List<String> titleVariants(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        String cleaned = BRACKETS.matcher(raw).replaceAll(" ");
        LinkedHashSet<String> out = new LinkedHashSet<>();
        String full = normalize(cleaned);
        if (!full.isEmpty()) out.add(full);
        for (String sep : SEPARATORS) {
            String head = cleaned.split(Pattern.quote(sep))[0];
            String variant = normalize(head);
            if (variant.length() >= 2) out.add(variant);
        }
        return new ArrayList<>(out);
    }

    /** 1 - 编辑距离/较长长度；空串按 0 处理，避免除零。 */
    static double similarity(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return 0;
        if (a.equals(b)) return 1.0;
        int max = Math.max(a.length(), b.length());
        return 1.0 - (double) levenshtein(a, b) / max;
    }

    /** 歌名里是否带 live / 翻唱 / 伴奏这类版本标记。 */
    static boolean isVersionVariant(String raw) {
        if (raw == null) return false;
        String s = raw.toLowerCase(Locale.ROOT);
        for (String word : VERSION_WORDS) {
            if (s.contains(word)) return true;
        }
        return false;
    }

    private static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] swap = prev;
            prev = cur;
            cur = swap;
        }
        return prev[b.length()];
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static double number(Object value) {
        if (value instanceof Number n) return n.doubleValue();
        try {
            return Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
