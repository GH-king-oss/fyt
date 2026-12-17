package com.github.tvbox.osc.enhance;

import com.orhanobut.hawk.Hawk;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 音效 + 画质增强设置（mpv 专属），移植自 AiTV 的 AudioSettings /
 * PictureSettings（data/Models.kt），常量表数值原样保留。
 *
 * 纯手动：默认值全部关/原始，不按设备自动开任何效果；只有用户在面板里
 * 手动打开的才生效。Hawk 持久化，面板改动即 save() + 立即应用。
 */
public class EnhanceSettings {

    // ------------------------------------------------------------------ 音效字段
    /** 渲染模式 AUTO=自动 / COMPAT=兼容（锁 Tier1）/ GEEK=极客（锁 Tier2）。 */
    public String renderMode = "AUTO";
    /** 环绕 OFF/LOW=临境/MEDIUM=磅礴/HIGH=穹顶。与音乐厅互斥。 */
    public String surroundLevel = "OFF";
    /** 音乐厅 OFF/LOW=小型室内/MEDIUM=中型剧场/HIGH=大型大厅。与环绕互斥。 */
    public String concertHallLevel = "OFF";
    /** 空间感 NEAR=近场/MID=中场（默认）/FAR=远场，与音乐厅组成参数融合矩阵。 */
    public String spaceLevel = "MID";
    /** 混响延迟（预延迟）OFF/LOW=咫尺+20ms/MEDIUM=萦绕+60ms/HIGH=浩瀚+120ms。 */
    public String reverbDelay = "OFF";
    /** 声音延迟（独立单次回声）OFF/LOW=轻灵/MEDIUM=悠远/HIGH=空谷。 */
    public String echoDelay = "OFF";
    /** 人声增强 OFF/LOW=清晰/MEDIUM=透彻/HIGH=极致（3000Hz 单峰）。 */
    public String vocalBoost = "OFF";
    /** 音量均衡（常驻 acompressor 的 threshold/makeup 档位，链非空时才有意义）。 */
    public boolean volumeLeveling = false;
    /** 声音增益 0..+12dB（空间化开时实际生效上限由 AudioChainBuilder 收紧）。 */
    public int volumeGainDb = 0;
    /** 预设：通用 ORIGINAL/CINEMA/BASS/CLEAR/MUSIC/NEWS/SPORTS/GAME，
     *  或耳机 AutoEq AKG_K240/SONY_XM5/AIRPODS_PRO。 */
    public String preset = "ORIGINAL";

    // ------------------------------------------------------------------ 画质字段
    public boolean aiUpscale = false;
    /** 超分类别 LIGHT=真人 / MEDIUM=动漫 / EXTREME=怀旧。 */
    public String upscaleLevel = "LIGHT";
    /** 去色带 OFF/WEAK/MEDIUM/STRONG。 */
    public String deband = "OFF";
    /** 去色带实际参数 "it/th/range/grain"（超分类别各带一套，手动点档位用 DEBAND_PARAMS）。 */
    public String debandParams = "4/52/16/14";
    /** CAS 锐度 "0"=关 / "0.5" / "0.8" / "1.0"。 */
    public String sharpness = "0";
    public boolean sigmoid = false;
    /** S 形强度 WEAK/MEDIUM/STRONG，默认中。 */
    public String sigmoidLevel = "MEDIUM";
    /** Anime4K OFF/A=老动画/B=720p/C=干净高清。开时自动关 AI 超分。 */
    public String anime4k = "OFF";
    /** 色彩预设，见 COLOR_PRESETS。 */
    public String colorPreset = "ORIGINAL";
    /** 运动补偿（mpv interpolation 插帧，非真 MEMC）。 */
    public boolean memc = false;

    // ------------------------------------------------------------------ Hawk 持久化
    private static final String K = "enhance_";

    public static EnhanceSettings load() {
        EnhanceSettings s = new EnhanceSettings();
        s.renderMode = Hawk.get(K + "render_mode", s.renderMode);
        s.surroundLevel = Hawk.get(K + "surround", s.surroundLevel);
        s.concertHallLevel = Hawk.get(K + "hall", s.concertHallLevel);
        s.spaceLevel = Hawk.get(K + "space", s.spaceLevel);
        s.reverbDelay = Hawk.get(K + "reverb_delay", s.reverbDelay);
        s.echoDelay = Hawk.get(K + "echo_delay", s.echoDelay);
        s.vocalBoost = Hawk.get(K + "vocal", s.vocalBoost);
        s.volumeLeveling = Hawk.get(K + "leveling", s.volumeLeveling);
        s.volumeGainDb = Hawk.get(K + "gain_db", s.volumeGainDb);
        s.preset = Hawk.get(K + "preset", s.preset);
        s.aiUpscale = Hawk.get(K + "ai_upscale", s.aiUpscale);
        s.upscaleLevel = Hawk.get(K + "upscale_level", s.upscaleLevel);
        s.deband = Hawk.get(K + "deband", s.deband);
        s.debandParams = Hawk.get(K + "deband_params", s.debandParams);
        s.sharpness = Hawk.get(K + "sharpness", s.sharpness);
        s.sigmoid = Hawk.get(K + "sigmoid", s.sigmoid);
        s.sigmoidLevel = Hawk.get(K + "sigmoid_level", s.sigmoidLevel);
        s.anime4k = Hawk.get(K + "anime4k", s.anime4k);
        s.colorPreset = Hawk.get(K + "color_preset", s.colorPreset);
        s.memc = Hawk.get(K + "memc", s.memc);
        return s;
    }

    public void save() {
        Hawk.put(K + "render_mode", renderMode);
        Hawk.put(K + "surround", surroundLevel);
        Hawk.put(K + "hall", concertHallLevel);
        Hawk.put(K + "space", spaceLevel);
        Hawk.put(K + "reverb_delay", reverbDelay);
        Hawk.put(K + "echo_delay", echoDelay);
        Hawk.put(K + "vocal", vocalBoost);
        Hawk.put(K + "leveling", volumeLeveling);
        Hawk.put(K + "gain_db", volumeGainDb);
        Hawk.put(K + "preset", preset);
        Hawk.put(K + "ai_upscale", aiUpscale);
        Hawk.put(K + "upscale_level", upscaleLevel);
        Hawk.put(K + "deband", deband);
        Hawk.put(K + "deband_params", debandParams);
        Hawk.put(K + "sharpness", sharpness);
        Hawk.put(K + "sigmoid", sigmoid);
        Hawk.put(K + "sigmoid_level", sigmoidLevel);
        Hawk.put(K + "anime4k", anime4k);
        Hawk.put(K + "color_preset", colorPreset);
        Hawk.put(K + "memc", memc);
    }

    /** 音效恢复默认（全关/原声；渲染模式回自动、空间感回中场）。 */
    public void resetAudio() {
        EnhanceSettings d = new EnhanceSettings();
        renderMode = d.renderMode;
        surroundLevel = d.surroundLevel;
        concertHallLevel = d.concertHallLevel;
        spaceLevel = d.spaceLevel;
        reverbDelay = d.reverbDelay;
        echoDelay = d.echoDelay;
        vocalBoost = d.vocalBoost;
        volumeLeveling = d.volumeLeveling;
        volumeGainDb = d.volumeGainDb;
        preset = d.preset;
    }

    /** 画质恢复默认（全部关，含 CAS 锐度 "0"、色彩原始）。 */
    public void resetPicture() {
        EnhanceSettings d = new EnhanceSettings();
        aiUpscale = d.aiUpscale;
        upscaleLevel = d.upscaleLevel;
        deband = d.deband;
        debandParams = d.debandParams;
        sharpness = d.sharpness;
        sigmoid = d.sigmoid;
        sigmoidLevel = d.sigmoidLevel;
        anime4k = d.anime4k;
        colorPreset = d.colorPreset;
        memc = d.memc;
    }

    /** 应用签名：设置全字段拼串，同签名重复应用可跳过（不重挂链）。 */
    public String signature() {
        return renderMode + '|' + surroundLevel + '|' + concertHallLevel + '|' + spaceLevel
                + '|' + reverbDelay + '|' + echoDelay + '|' + vocalBoost + '|' + volumeLeveling
                + '|' + volumeGainDb + '|' + preset + '|' + aiUpscale + '|' + upscaleLevel
                + '|' + deband + '|' + debandParams + '|' + sharpness + '|' + sigmoid
                + '|' + sigmoidLevel + '|' + anime4k + '|' + colorPreset + '|' + memc;
    }

    // ------------------------------------------------------------------ 选项表（顺序即面板展示顺序）
    public static final String[][] RENDER_MODES = {
            {"AUTO", "自动"}, {"COMPAT", "兼容"}, {"GEEK", "极客"}};
    public static final String[][] SURROUND_LEVELS = {
            {"OFF", "关"}, {"LOW", "临境"}, {"MEDIUM", "磅礴"}, {"HIGH", "穹顶"}};
    public static final String[][] CONCERT_HALL_LEVELS = {
            {"OFF", "关"}, {"LOW", "小型室内"}, {"MEDIUM", "中型剧场"}, {"HIGH", "大型大厅"}};
    public static final String[][] SPACE_LEVELS = {
            {"NEAR", "近场"}, {"MID", "中场"}, {"FAR", "远场"}};
    public static final String[][] REVERB_DELAY_LEVELS = {
            {"OFF", "关"}, {"LOW", "咫尺"}, {"MEDIUM", "萦绕"}, {"HIGH", "浩瀚"}};
    public static final String[][] ECHO_DELAY_LEVELS = {
            {"OFF", "关"}, {"LOW", "轻灵"}, {"MEDIUM", "悠远"}, {"HIGH", "空谷"}};
    public static final String[][] VOCAL_BOOST_LEVELS = {
            {"OFF", "关"}, {"LOW", "清晰"}, {"MEDIUM", "透彻"}, {"HIGH", "极致"}};
    /** 通用预设面板顺序：影院/原声/低音/清澈/音乐/新闻/体育/游戏（与 AiTV 一致）。 */
    public static final String[][] GENERIC_PRESET_LABELS = {
            {"CINEMA", "影院"}, {"ORIGINAL", "原声"}, {"BASS", "低音"}, {"CLEAR", "清澈"},
            {"MUSIC", "音乐"}, {"NEWS", "新闻"}, {"SPORTS", "体育"}, {"GAME", "游戏"}};
    public static final String[][] HEADPHONE_PRESET_LABELS = {
            {"AKG_K240", "AKG K240 MKII"}, {"SONY_XM5", "Sony XM5"}, {"AIRPODS_PRO", "AirPods Pro"}};
    public static final String[][] UPSCALE_LEVELS = {
            {"LIGHT", "真人"}, {"MEDIUM", "动漫"}, {"EXTREME", "怀旧"}};
    public static final String[][] DEBAND_LEVELS = {
            {"OFF", "关"}, {"WEAK", "弱"}, {"MEDIUM", "中"}, {"STRONG", "强"}};
    public static final String[][] SIGMOID_LEVELS = {
            {"WEAK", "弱"}, {"MEDIUM", "中"}, {"STRONG", "强"}};
    public static final String[][] ANIME4K_MODES = {
            {"OFF", "关"}, {"A", "A·老动画"}, {"B", "B·720p"}, {"C", "C·干净高清"}};
    public static final String[] SHARPNESS_OPTIONS = {"0", "0.5", "0.8", "1.0"};
    public static final String[][] COLOR_PRESET_LABELS = {
            {"ORIGINAL", "原始"}, {"NATURAL", "自然"}, {"VIVID", "艳丽"}, {"CLEAR", "清晰"},
            {"CINEMA", "影院"}, {"EYE", "护眼"}, {"ANIME", "动漫"}, {"SPORT", "运动"}};

    public static String labelOf(String[][] options, String key) {
        for (String[] o : options) if (o[0].equals(key)) return o[1];
        return key;
    }

    /** 在选项表里按 dir（+1/-1）循环取下一个 key；当前 key 不在表里从头开始。 */
    public static String cycle(String[][] options, String current, int dir) {
        int idx = -1;
        for (int i = 0; i < options.length; i++) {
            if (options[i][0].equals(current)) { idx = i; break; }
        }
        if (idx < 0) idx = dir > 0 ? -1 : 0;
        int next = ((idx + dir) % options.length + options.length) % options.length;
        return options[next][0];
    }

    // ------------------------------------------------------------------ 音效常量表（AiTV 原值）
    public static final Map<String, Integer> REVERB_DELAY_MS = new LinkedHashMap<>();
    public static final Map<String, String> ECHO_DELAY_AECHO = new LinkedHashMap<>();
    public static final Map<String, Double> VOCAL_BOOST_GAIN = new LinkedHashMap<>();
    public static final int[] GENERIC_BAND_FREQS = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    public static final Map<String, double[]> GENERIC_PRESET_GAINS = new LinkedHashMap<>();
    public static final Map<String, Double> SURROUND_REAR_GAIN = new LinkedHashMap<>();
    public static final Map<String, Double> SURROUND_WIDEN_M = new LinkedHashMap<>();
    public static final Map<String, HeadphonePreset> HEADPHONE_PRESETS = new LinkedHashMap<>();

    /** 单只 AutoEq 滤波器：type=LS 低架 / HS 高架 / PK 峰值，freq Hz，gain dB，Q。 */
    public static class EqFilter {
        public final String type;
        public final int freq;
        public final double gain;
        public final double q;

        public EqFilter(String type, int freq, double gain, double q) {
            this.type = type;
            this.freq = freq;
            this.gain = gain;
            this.q = q;
        }
    }

    /** AutoEq 耳机预设：preamp（负增益防削波）+ 10 只滤波器。 */
    public static class HeadphonePreset {
        public final double preampDb;
        public final EqFilter[] filters;

        public HeadphonePreset(double preampDb, EqFilter[] filters) {
            this.preampDb = preampDb;
            this.filters = filters;
        }
    }

    // ------------------------------------------------------------------ 画质常量表（AiTV 原值）
    /** mpv 均衡器：亮度/对比度/饱和度/伽马。 */
    public static final Map<String, int[]> COLOR_PRESETS = new LinkedHashMap<>();
    /** 去色带手动档位：迭代次数/阈值/范围/颗粒。 */
    public static final Map<String, int[]> DEBAND_PARAMS = new LinkedHashMap<>();
    /** 超分类别自带去色带参数 "it/th/range/grain"。 */
    public static final Map<String, String> UPSCALE_GROUP_DEBAND = new LinkedHashMap<>();
    /** 超分类别自带锐度（面板选项就近取：0.85→0.8，1.0→1.0，0.75→0.8）。 */
    public static final Map<String, String> UPSCALE_GROUP_SHARPNESS = new LinkedHashMap<>();

    static {
        REVERB_DELAY_MS.put("LOW", 20);
        REVERB_DELAY_MS.put("MEDIUM", 60);
        REVERB_DELAY_MS.put("HIGH", 120);

        ECHO_DELAY_AECHO.put("LOW", "aecho=0.85:0.50:113:0.25");
        ECHO_DELAY_AECHO.put("MEDIUM", "aecho=0.85:0.55:211:0.30");
        ECHO_DELAY_AECHO.put("HIGH", "aecho=0.80:0.60:337:0.35");

        VOCAL_BOOST_GAIN.put("LOW", 2.5);
        VOCAL_BOOST_GAIN.put("MEDIUM", 4.0);
        VOCAL_BOOST_GAIN.put("HIGH", 5.5);

        GENERIC_PRESET_GAINS.put("ORIGINAL", new double[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
        GENERIC_PRESET_GAINS.put("CINEMA", new double[]{-4, 2, 2.5, -2, 0, 2, 3, 1.5, 0, -2});
        GENERIC_PRESET_GAINS.put("BASS", new double[]{-3, 7.5, 8, 1.5, -2, -1.5, 1, 2, 2.5, 1.5});
        GENERIC_PRESET_GAINS.put("CLEAR", new double[]{-4, -2, -1, -3, 1, 2, 4, 5, 5, 4.5});
        GENERIC_PRESET_GAINS.put("MUSIC", new double[]{-4, 3, 3, -1, 0, 1, 2, 2, 1, 1});
        GENERIC_PRESET_GAINS.put("NEWS", new double[]{-6, -6, -3, 1, 0, 3, 3, 1, -2, -2});
        GENERIC_PRESET_GAINS.put("SPORTS", new double[]{-6, -4, -2, -2, 0, 3, 3, 2, -3, -2});
        GENERIC_PRESET_GAINS.put("GAME", new double[]{-6, -4, -2, -1, 0, 2, 3, 2, -3, -2});

        SURROUND_REAR_GAIN.put("LOW", 0.35);
        SURROUND_REAR_GAIN.put("MEDIUM", 0.6);
        SURROUND_REAR_GAIN.put("HIGH", 0.9);

        SURROUND_WIDEN_M.put("LOW", 1.5);
        SURROUND_WIDEN_M.put("MEDIUM", 2.5);
        SURROUND_WIDEN_M.put("HIGH", 4.0);

        // AutoEq 耳机预设（AiTV 原值，滤波器按 AutoEq 原顺序，勿重排）：
        // AKG=Headphone.com Legacy，Sony=oratory1990，AirPods Pro 2=crinacle，
        // Harman over-ear 2018 目标。
        HEADPHONE_PRESETS.put("AKG_K240", new HeadphonePreset(-6.2, new EqFilter[]{
                new EqFilter("LS", 105, 6.5, 0.70),
                new EqFilter("PK", 111, -5.6, 0.48),
                new EqFilter("PK", 1260, 3.2, 0.51),
                new EqFilter("PK", 8992, -4.8, 2.72),
                new EqFilter("PK", 52, 2.3, 0.94),
                new EqFilter("HS", 10000, -2.7, 0.70),
                new EqFilter("PK", 5252, 2.3, 4.64),
                new EqFilter("PK", 2390, -1.4, 4.45),
                new EqFilter("PK", 1544, 0.5, 2.75),
                new EqFilter("PK", 447, -0.6, 5.34),
        }));
        HEADPHONE_PRESETS.put("SONY_XM5", new HeadphonePreset(-6.2, new EqFilter[]{
                new EqFilter("LS", 105, -3.2, 0.70),
                new EqFilter("PK", 2448, 6.9, 2.46),
                new EqFilter("PK", 173, -5.6, 0.96),
                new EqFilter("PK", 3028, -5.4, 2.03),
                new EqFilter("PK", 1327, 3.3, 0.58),
                new EqFilter("HS", 10000, 4.9, 0.70),
                new EqFilter("PK", 6100, -2.3, 5.81),
                new EqFilter("PK", 875, -1.2, 4.07),
                new EqFilter("PK", 1200, 1.0, 3.28),
                new EqFilter("PK", 63, 0.4, 2.13),
        }));
        HEADPHONE_PRESETS.put("AIRPODS_PRO", new HeadphonePreset(-3.0, new EqFilter[]{
                new EqFilter("LS", 105, 0.4, 0.70),
                new EqFilter("PK", 428, -2.6, 0.73),
                new EqFilter("PK", 3442, 2.1, 0.66),
                new EqFilter("PK", 9534, 2.8, 3.14),
                new EqFilter("PK", 76, 1.8, 1.34),
                new EqFilter("HS", 10000, -1.9, 0.70),
                new EqFilter("PK", 6065, 2.6, 1.35),
                new EqFilter("PK", 6487, -5.9, 5.95),
                new EqFilter("PK", 1149, 1.0, 4.85),
                new EqFilter("PK", 3243, -1.6, 4.39),
        }));

        COLOR_PRESETS.put("ORIGINAL", new int[]{0, 0, 0, 0});
        COLOR_PRESETS.put("NATURAL", new int[]{0, 4, 6, 2});
        COLOR_PRESETS.put("VIVID", new int[]{0, 8, 14, 0});
        COLOR_PRESETS.put("CLEAR", new int[]{0, 8, 4, -3});
        COLOR_PRESETS.put("CINEMA", new int[]{0, 5, -5, 5});
        COLOR_PRESETS.put("EYE", new int[]{0, -5, -10, 4});
        COLOR_PRESETS.put("ANIME", new int[]{0, 6, 16, 2});
        COLOR_PRESETS.put("SPORT", new int[]{0, 9, 10, -2});

        DEBAND_PARAMS.put("WEAK", new int[]{2, 40, 16, 16});
        DEBAND_PARAMS.put("MEDIUM", new int[]{4, 48, 16, 16});
        DEBAND_PARAMS.put("STRONG", new int[]{4, 64, 16, 12});

        UPSCALE_GROUP_DEBAND.put("LIGHT", "4/52/16/14");   // 真人
        UPSCALE_GROUP_DEBAND.put("MEDIUM", "4/45/16/16");  // 动漫
        UPSCALE_GROUP_DEBAND.put("EXTREME", "4/58/16/12"); // 怀旧
        UPSCALE_GROUP_SHARPNESS.put("LIGHT", "0.85");
        UPSCALE_GROUP_SHARPNESS.put("MEDIUM", "1.0");
        UPSCALE_GROUP_SHARPNESS.put("EXTREME", "0.75");
    }

    /** 把 "it/th/range/grain" 解析成 4 个数，解析失败返回 null。 */
    public static int[] parseDebandParams(String s) {
        if (s == null) return null;
        String[] parts = s.split("/");
        if (parts.length != 4) return null;
        int[] out = new int[4];
        try {
            for (int i = 0; i < 4; i++) out[i] = Integer.parseInt(parts[i].trim());
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }

    /** 锐度找最接近的面板选项：解析失败或 ≤0 一律 "0"（CAS 关，绝不把 "0" 映射成 0.5）。 */
    public static String closestSharpnessOption(String value) {
        float v;
        try {
            v = Float.parseFloat(value);
        } catch (Exception e) {
            return "0";
        }
        if (Float.isNaN(v) || v <= 0f) return "0";
        if (v >= 1f) return "1.0";
        String best = "0.5";
        float bestDist = Float.MAX_VALUE;
        for (int i = 1; i < SHARPNESS_OPTIONS.length; i++) {
            float dist = Math.abs(Float.parseFloat(SHARPNESS_OPTIONS[i]) - v);
            if (dist < bestDist) {
                bestDist = dist;
                best = SHARPNESS_OPTIONS[i];
            }
        }
        return best;
    }
}
