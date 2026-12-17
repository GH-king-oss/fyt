package com.github.tvbox.osc.enhance;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 音效链构建核心，逐行移植自 AiTV audio/AudioEngine.kt（V1.2 架构 +
 * 殿堂级并联干/湿 + makeup 增益），数值与图结构原样保留：
 *
 * - 音乐厅开时两层都是并联图：公共链（EQ/人声/highpass80/压缩）→
 *   extrastereo → asplit=2[dry][wet]；干声恒 1.0 直通，湿支路
 *   Tier1=highpass150+volume1.15+密抽头 aecho、Tier2=highpass150 后进
 *   afir（IR 支路 amovie 单独一段）；amix normalize=0 求和 → 去浑浊/
 *   去齿音 EQ → [声音延迟] → volume(final) → alimiter。
 * - afir 没有干声直通（输出=dry×wet×卷积声），所以必须图级并联；
 *   irnorm 必须=0（=1 时整链近乎静音 -72dB，桌面实测），勿改回 1。
 * - 湿支路 highpass=f=150 只切湿声低频；绝不挪到 IR 支路（会爆炸）。
 * - final gain = clamp(matrixComp + fallbackBonus + appliedUser, -12, +12)，
 *   只在链尾 volume 下发一次（耳机 preamp 在链头，不计入）。
 * - 用户增益 0..+12dB；空间化开时实际生效上限收紧：均衡开 +3 / 关 +6。
 * - 链非空必有 acompressor（带 makeup）+ alimiter=limit=0.95:level=false。
 * - 中型剧场/大型大厅防御性互斥：忽略存量混响延迟与声音延迟。
 * - 环绕与音乐厅互斥，环绕优先。
 * - 空字符串 "" = 清空 af（直通/无效果），audioDelaySec=0；
 *   链非空 audioDelaySec=-0.01 补偿限幅器延迟。
 *
 * 调用方职责：渲染模式解析（AUTO/COMPAT/GEEK → Tier）、IR 文件提取、
 * 把 afString 与 audioDelaySec 同步下发。Tier2 探测（afir 非静音实机
 * 测试）本移植未做：GEEK/AUTO 选 Tier2 时直接下发，IR 缺失自动降 Tier1。
 */
public final class AudioChainBuilder {

    public enum StreamKind {LIVE, VOD, UNKNOWN}

    public enum Tier {TIER0, TIER1, TIER2}

    public static class Result {
        public final String afString;
        public final double audioDelaySec;
        public final Tier tierUsed;
        public final double finalGainDb;
        public final double appliedUserGainDb;
        public final List<String> notes;

        Result(String afString, double audioDelaySec, Tier tierUsed,
               double finalGainDb, double appliedUserGainDb, List<String> notes) {
            this.afString = afString;
            this.audioDelaySec = audioDelaySec;
            this.tierUsed = tierUsed;
            this.finalGainDb = finalGainDb;
            this.appliedUserGainDb = appliedUserGainDb;
            this.notes = notes;
        }
    }

    private AudioChainBuilder() {
    }

    // Tier1 音乐厅基础档（密抽头 aecho）：in/out gain、延迟、衰减。
    private static class HallBase {
        final double inGain;
        final double outGain;
        final int[] delaysMs;
        final double[] decays;

        HallBase(double inGain, double outGain, int[] delaysMs, double[] decays) {
            this.inGain = inGain;
            this.outGain = outGain;
            this.delaysMs = delaysMs;
            this.decays = decays;
        }
    }

    private static final Map<String, HallBase> HALL_BASE = new HashMap<>();

    // 空间感对 Tier1 基础档的缩放：{延迟缩放, 衰减缩放}。
    private static final Map<String, double[]> SPACE_SCALE = new HashMap<>();

    // 参数融合矩阵一格：Tier2 湿声 send、预延迟、IR 裁剪上限、响度补偿。
    private static class MatrixCell {
        final double send;
        final int predelayMs;
        final double trimSec;
        final double compDb;

        MatrixCell(double send, int predelayMs, double trimSec, double compDb) {
            this.send = send;
            this.predelayMs = predelayMs;
            this.trimSec = trimSec;
            this.compDb = compDb;
        }
    }

    // 行=音乐厅 LOW/MEDIUM/HIGH（小型室内/中型剧场/大型大厅），列=空间感 NEAR/MID/FAR。
    private static final Map<String, Map<String, MatrixCell>> MATRIX = new HashMap<>();

    private static final String DEMUD_EQ =
            "equalizer=f=800:t=q:w=1.5:g=-3,equalizer=f=7000:t=q:w=1:g=-4";

    // 老设备 6 段 EQ 保留频点（通用预设 10 段的子集）。
    private static boolean isLowEndBand(int freq) {
        return freq == 62 || freq == 125 || freq == 1000 || freq == 2000
                || freq == 4000 || freq == 8000;
    }

    static {
        HALL_BASE.put("LOW", new HallBase(0.9, 0.5,
                new int[]{17, 31, 47, 73, 109},
                new double[]{0.15, 0.12, 0.10, 0.07, 0.04}));
        HALL_BASE.put("MEDIUM", new HallBase(0.85, 0.65,
                new int[]{29, 53, 89, 137, 211, 307},
                new double[]{0.25, 0.20, 0.15, 0.11, 0.07, 0.04}));
        HALL_BASE.put("HIGH", new HallBase(0.8, 0.75,
                new int[]{37, 71, 127, 199, 307, 449, 631},
                new double[]{0.32, 0.26, 0.20, 0.15, 0.10, 0.06, 0.03}));

        SPACE_SCALE.put("NEAR", new double[]{0.8, 0.7});
        SPACE_SCALE.put("MID", new double[]{1.0, 1.0});
        SPACE_SCALE.put("FAR", new double[]{1.2, 1.3});

        MATRIX.put("LOW", row(
                new MatrixCell(0.03, 5, 0.30, 1.6),
                new MatrixCell(0.14, 15, 0.40, 1.2),
                new MatrixCell(0.25, 25, 0.60, 0.9)));
        MATRIX.put("MEDIUM", row(
                new MatrixCell(0.06, 15, 0.50, 1.2),
                new MatrixCell(0.33, 30, 0.80, 0.6),
                new MatrixCell(0.38, 45, 1.00, 0.4)));
        MATRIX.put("HIGH", row(
                new MatrixCell(0.12, 20, 0.80, 0.9),
                new MatrixCell(0.36, 40, 1.20, 0.5),
                new MatrixCell(0.43, 60, 1.50, 0.3)));
    }

    private static Map<String, MatrixCell> row(MatrixCell near, MatrixCell mid, MatrixCell far) {
        Map<String, MatrixCell> m = new HashMap<>();
        m.put("NEAR", near);
        m.put("MID", mid);
        m.put("FAR", far);
        return m;
    }

    /**
     * 按设置构建完整 af 链，一次下发。
     *
     * @param tier        已解析层级（渲染模式由调用方决定）；TIER0=强制直通。
     * @param irPath      Tier2 的 IR 文件绝对路径；null/空自动降 Tier1，绝不下发缺 IR 的 afir 链。
     * @param outputChannels mpv 实际输出声道数：>2 环绕走 pan 5.1 上混，<=2 走 extrastereo 加宽。
     * @param lowEndDevice 老设备标志：通用预设 EQ 只下发 6 段；耳机预设不缩减。
     * @param tier1ParallelFallback Tier1 并联图被设备拒绝时传 true 改串行链
     *                    （本移植无探测，调用方恒传 false，保留参数与 AiTV 对齐）。
     */
    public static Result build(EnhanceSettings s, StreamKind streamKind, Tier tier,
                               String irPath, int outputChannels,
                               boolean lowEndDevice, boolean tier1ParallelFallback) {
        List<String> notes = new ArrayList<>();

        // ---- 档位归一化：未知值一律按关/默认处理并记 notes，绝不拼出坏链 ----
        boolean surroundOn = EnhanceSettings.SURROUND_REAR_GAIN.containsKey(s.surroundLevel);
        if (!surroundOn && !"OFF".equals(s.surroundLevel)) {
            notes.add("invalid surroundLevel '" + s.surroundLevel + "' treated as OFF");
        }
        boolean hallOn = HALL_BASE.containsKey(s.concertHallLevel);
        if (!hallOn && !"OFF".equals(s.concertHallLevel)) {
            notes.add("invalid concertHallLevel '" + s.concertHallLevel + "' treated as OFF");
        }
        // 环绕与音乐厅互斥：面板保证不同时开；万一同时开，环绕优先、音乐厅忽略。
        boolean effectiveHall = hallOn && !surroundOn;
        if (hallOn && surroundOn) {
            notes.add("surround and concert hall both on: surround wins, hall ignored (mutual exclusion)");
        }
        String rawEchoAecho = EnhanceSettings.ECHO_DELAY_AECHO.get(s.echoDelay);
        if (rawEchoAecho == null && !"OFF".equals(s.echoDelay)) {
            notes.add("invalid echoDelay '" + s.echoDelay + "' treated as OFF");
        }
        // 防御性互斥：中型剧场/大型大厅时忽略存量混响延迟+声音延迟。
        boolean hallBlocksDelays = effectiveHall
                && ("MEDIUM".equals(s.concertHallLevel) || "HIGH".equals(s.concertHallLevel));
        String echoAecho = hallBlocksDelays ? null : rawEchoAecho;
        if (hallBlocksDelays && rawEchoAecho != null) {
            notes.add("echoDelay '" + s.echoDelay + "' ignored: concert hall "
                    + s.concertHallLevel + " blocks sound delay");
        }
        int reverbDelayMs;
        if (hallBlocksDelays) {
            if (!"OFF".equals(s.reverbDelay)) {
                notes.add("reverbDelay '" + s.reverbDelay + "' ignored: concert hall "
                        + s.concertHallLevel + " blocks reverb delay");
            }
            reverbDelayMs = 0;
        } else {
            Integer v = EnhanceSettings.REVERB_DELAY_MS.get(s.reverbDelay);
            reverbDelayMs = v == null ? 0 : v;
        }
        Double vocalGain = EnhanceSettings.VOCAL_BOOST_GAIN.get(s.vocalBoost);
        if (vocalGain == null && !"OFF".equals(s.vocalBoost)) {
            notes.add("invalid vocalBoost '" + s.vocalBoost + "' treated as OFF");
        }
        EnhanceSettings.HeadphonePreset headphone = EnhanceSettings.HEADPHONE_PRESETS.get(s.preset);
        double[] genericGains = EnhanceSettings.GENERIC_PRESET_GAINS.get(s.preset);
        boolean presetActive = headphone != null
                || (genericGains != null && anyNonZero(genericGains));
        if (headphone == null && genericGains == null) {
            notes.add("invalid preset '" + s.preset + "' treated as ORIGINAL");
        }
        // 空间感未知值回落中场（默认）。
        String space = SPACE_SCALE.containsKey(s.spaceLevel) ? s.spaceLevel : "MID";
        if (effectiveHall && !space.equals(s.spaceLevel)) {
            notes.add("invalid spaceLevel '" + s.spaceLevel + "' treated as MID");
        }
        int userGainRaw = Math.max(0, Math.min(12, s.volumeGainDb));
        if (userGainRaw != s.volumeGainDb) {
            notes.add("volumeGainDb " + s.volumeGainDb + " clamped to " + userGainRaw
                    + " (slider range 0..12)");
        }

        // ---- 全关直通：af 清空、audio-delay 归零 ----
        boolean anyEffect = surroundOn || effectiveHall || echoAecho != null
                || vocalGain != null || presetActive || s.volumeLeveling || userGainRaw > 0;
        if (!anyEffect) {
            return new Result("", 0.0, Tier.TIER0, 0.0, 0.0, notes);
        }
        if (tier == Tier.TIER0) {
            notes.add("TIER0 requested: passthrough, all effects bypassed");
            return new Result("", 0.0, Tier.TIER0, 0.0, 0.0, notes);
        }

        // ---- 增益 ----
        MatrixCell cell = effectiveHall ? MATRIX.get(s.concertHallLevel).get(space) : null;
        double matrixComp = cell == null ? 0.0 : cell.compDb;
        boolean spatialOn = surroundOn || effectiveHall;
        int userCap = !spatialOn ? 12 : (s.volumeLeveling ? 3 : 6);
        double appliedUser = Math.min(userGainRaw, userCap);
        if (appliedUser < userGainRaw) {
            notes.add("user gain +" + userGainRaw + "dB clamped to +" + fmt(appliedUser)
                    + "dB (spatial on, leveling "
                    + (s.volumeLeveling ? "on: cap +3dB" : "off: cap +6dB") + ")");
        }

        // ---- 决定实际层级：Tier2 只服务音乐厅卷积 ----
        boolean irMissing = irPath == null || irPath.trim().isEmpty();
        boolean useTier2;
        if (tier != Tier.TIER2) {
            useTier2 = false;
        } else if (!effectiveHall) {
            notes.add(surroundOn
                    ? "surround is Tier1 (pan/extrastereo); Tier2 convolution not used"
                    : "Tier2 not needed without concert hall; Tier1 chain used");
            useTier2 = false;
        } else if (irMissing) {
            notes.add("IR missing, Tier1 fallback");
            useTier2 = false;
        } else {
            useTier2 = true;
        }
        double fallbackBonus = (tier1ParallelFallback && effectiveHall && !useTier2) ? 3.0 : 0.0;
        if (fallbackBonus != 0.0) {
            notes.add("Tier1 serial fallback chain: +3dB pre-aecho and +3dB tail compensation");
        }
        double finalGainRaw = matrixComp + fallbackBonus + appliedUser;
        double finalGain = Math.max(-12.0, Math.min(12.0, finalGainRaw));
        if (finalGain != finalGainRaw) {
            notes.add("final gain " + fmt(finalGainRaw) + "dB clamped to " + fmt(finalGain)
                    + "dB (range -12..+12)");
        }

        // ---- 公共链头：aformat → preamp → EQ → 人声 → highpass80 → acompressor ----
        List<String> head = new ArrayList<>();
        head.add("aformat=sample_fmts=fltp:sample_rates=48000:channel_layouts=stereo");
        if (headphone != null && headphone.preampDb != 0.0) {
            head.add("volume=" + fmt(headphone.preampDb) + "dB");
        }
        if (headphone != null) {
            for (EnhanceSettings.EqFilter f : headphone.filters) {
                if (f.gain == 0.0) continue;
                if ("LS".equals(f.type)) {
                    head.add("lowshelf=f=" + f.freq + ":width_type=q:width=" + fmt(f.q)
                            + ":g=" + fmt(f.gain));
                } else if ("HS".equals(f.type)) {
                    head.add("highshelf=f=" + f.freq + ":width_type=q:width=" + fmt(f.q)
                            + ":g=" + fmt(f.gain));
                } else {
                    head.add("equalizer=f=" + f.freq + ":width_type=q:width=" + fmt(f.q)
                            + ":g=" + fmt(f.gain));
                }
            }
        } else if (genericGains != null) {
            for (int i = 0; i < genericGains.length; i++) {
                double g = genericGains[i];
                if (g == 0.0) continue;
                int freq = EnhanceSettings.GENERIC_BAND_FREQS[i];
                if (lowEndDevice && !isLowEndBand(freq)) continue;
                head.add("equalizer=f=" + freq + ":width_type=q:width=1:g=" + fmt(g));
            }
            if (lowEndDevice) {
                notes.add("low-end device: generic EQ reduced to 6 bands (62/125/1k/2k/4k/8k)");
            }
        }
        if (vocalGain != null) {
            head.add("equalizer=f=3000:width_type=q:width=1.2:g=" + fmt(vocalGain));
        }
        head.add("highpass=f=80");
        if (effectiveHall) {
            head.add("acompressor=threshold=0.1:ratio=4:attack=15:release=200:makeup=1.8");
        } else if (s.volumeLeveling) {
            head.add("acompressor=threshold=0.25:ratio=3:attack=20:release=250:makeup=1.4");
        } else {
            head.add("acompressor=threshold=0.5:ratio=3:attack=20:release=250:makeup=1.3");
        }

        // 求和后链尾：[去浑浊/去齿音 EQ] → [声音延迟] → volume(final) → alimiter。
        List<String> post = new ArrayList<>();
        if (effectiveHall) post.add(DEMUD_EQ);
        if (echoAecho != null) post.add(echoAecho);
        if (finalGain != 0.0) post.add("volume=" + fmt(finalGain) + "dB");
        post.add("alimiter=limit=0.95:level=false");

        String af = useTier2
                ? buildTier2Graph(head, post, cell, streamKind, irPath, reverbDelayMs, notes)
                : buildTier1Chain(head, post, s, surroundOn, effectiveHall, space,
                        outputChannels, reverbDelayMs, tier1ParallelFallback);
        return new Result(af, -0.01, useTier2 ? Tier.TIER2 : Tier.TIER1,
                finalGain, appliedUser, notes);
    }

    private static boolean anyNonZero(double[] gains) {
        for (double g : gains) if (g != 0.0) return true;
        return false;
    }

    private static String buildTier1Chain(List<String> head, List<String> post,
                                          EnhanceSettings s, boolean surroundOn,
                                          boolean effectiveHall, String space,
                                          int outputChannels, int reverbDelayMs,
                                          boolean tier1ParallelFallback) {
        if (surroundOn) {
            List<String> stages = new ArrayList<>(head);
            if (outputChannels > 2) {
                double rear = EnhanceSettings.SURROUND_REAR_GAIN.get(s.surroundLevel);
                stages.add("pan=5.1|FL=c0|FR=c1|FC=0.5*c0+0.5*c1|LFE=0*c0|BL="
                        + fmt(rear) + "*c0|BR=" + fmt(rear) + "*c1");
            } else {
                Double m = EnhanceSettings.SURROUND_WIDEN_M.get(s.surroundLevel);
                stages.add("extrastereo=m=" + fmt(m == null ? 2.5 : m));
            }
            stages.addAll(post);
            return "lavfi=[" + join(stages) + "]";
        }
        if (!effectiveHall) {
            List<String> stages = new ArrayList<>(head);
            stages.addAll(post);
            return "lavfi=[" + join(stages) + "]";
        }
        String aecho = hallAecho(s, space, reverbDelayMs);
        if (tier1ParallelFallback) {
            List<String> stages = new ArrayList<>(head);
            stages.add("extrastereo=m=1.15");
            stages.add("volume=3dB");
            stages.add(aecho);
            stages.addAll(post);
            return "lavfi=[" + join(stages) + "]";
        }
        List<String> mainStages = new ArrayList<>(head);
        mainStages.add("extrastereo=m=1.15");
        String main = join(mainStages) + ",asplit=2[dry][wet]";
        String wet = "[wet]highpass=f=150,volume=1.15," + aecho + "[wetout]";
        List<String> outStages = new ArrayList<>();
        outStages.add("[dry][wetout]amix=inputs=2:duration=first:normalize=0");
        outStages.addAll(post);
        return "lavfi=[" + main + ";" + wet + ";" + join(outStages) + "]";
    }

    private static String buildTier2Graph(List<String> head, List<String> post,
                                          MatrixCell cell, StreamKind streamKind,
                                          String irPath, int reverbDelayMs,
                                          List<String> notes) {
        boolean liveSafe = streamKind != StreamKind.VOD;
        double trimSec = cell.trimSec;
        if (liveSafe && trimSec > 1.0) {
            notes.add("live-safe IR trim clamped " + fmt2(trimSec) + "s -> 1.00s (streamKind="
                    + streamKind + ")");
            trimSec = 1.0;
        }
        int minp = liveSafe ? 256 : 512;
        int maxp = liveSafe ? 512 : 1024;
        int predelayMs = cell.predelayMs + reverbDelayMs;
        if (reverbDelayMs > 0) {
            notes.add("reverb pre-delay +" + reverbDelayMs
                    + "ms added to matrix predelay: adelay=" + predelayMs + "ms");
        }
        List<String> mainStages = new ArrayList<>(head);
        mainStages.add("extrastereo=m=1.15");
        String main = join(mainStages) + ",asplit=2[dry][wetsig]";
        String ir = "amovie=" + escapeLavfiPath(irPath) + ",aresample=48000,"
                + "aformat=channel_layouts=stereo,atrim=0:" + fmt2(trimSec) + ","
                + "asetpts=N/SR/TB,adelay=" + predelayMs + "|" + predelayMs + "[ir]";
        // irnorm=0 是实测钉死值（=1 近乎静音），见类注释，勿改。
        String wet = "[wetsig]highpass=f=150[wetsig2];"
                + "[wetsig2][ir]afir=dry=1:wet=" + fmt(cell.send)
                + ":irnorm=0:minp=" + minp + ":maxp=" + maxp + "[wetout]";
        List<String> outStages = new ArrayList<>();
        outStages.add("[dry][wetout]amix=inputs=2:duration=first:normalize=0");
        outStages.addAll(post);
        return "lavfi=[" + main + ";" + ir + ";" + wet + ";" + join(outStages) + "]";
    }

    private static String hallAecho(EnhanceSettings s, String space, int reverbDelayMs) {
        HallBase base = HALL_BASE.get(s.concertHallLevel);
        double[] scale = SPACE_SCALE.get(space);
        StringBuilder delays = new StringBuilder();
        for (int i = 0; i < base.delaysMs.length; i++) {
            if (i > 0) delays.append('|');
            delays.append(Math.round(base.delaysMs[i] * scale[0]) + reverbDelayMs);
        }
        StringBuilder decays = new StringBuilder();
        for (int i = 0; i < base.decays.length; i++) {
            if (i > 0) decays.append('|');
            decays.append(fmt(Math.min(base.decays[i] * scale[1], 0.95)));
        }
        return "aecho=in_gain=" + fmt2(base.inGain) + ":out_gain=" + fmt2(base.outGain)
                + ":delays=" + delays + ":decays=" + decays;
    }

    private static String escapeLavfiPath(String path) {
        boolean safe = true;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '/' && c != '.' && c != '_' && c != '-') {
                safe = false;
                break;
            }
        }
        if (safe) return path;
        return "'" + path.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    private static String join(List<String> stages) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < stages.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(stages.get(i));
        }
        return sb.toString();
    }

    /** 小数格式化（Locale.US）：最多 3 位小数、去尾零。 */
    private static String fmt(double v) {
        String text = String.format(Locale.US, "%.3f", v);
        if (text.indexOf('.') >= 0) {
            int end = text.length();
            while (end > 0 && text.charAt(end - 1) == '0') end--;
            if (end > 0 && text.charAt(end - 1) == '.') end--;
            text = text.substring(0, end);
        }
        return "-0".equals(text) ? "0" : text;
    }

    private static String fmt2(double v) {
        return String.format(Locale.US, "%.2f", v);
    }
}
