package com.github.tvbox.osc.enhance;

import android.app.ActivityManager;
import android.content.Context;

import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.LOG;
import com.orhanobut.hawk.Hawk;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import is.xyz.mpv.MPV;

/**
 * 把 EnhanceSettings 应用到 mpv 实例（音效 af + 画质 glsl 链/去色带/
 * 色彩均衡器/插帧），逻辑移植自 AiTV MpvEngine 的 applyAudioSettingsOnIo
 * 与 applyPictureSettingsNow（简化版，差异见下）。
 *
 * 画质链顺序固定：超分（Anime4K Clamp→Restore→Upscale 与 RAVU Lite+
 * KrigBilateral 二选一）→ S 形着色器 → CAS 锐化。RAVU 原版带 WHEN
 * 门控，放大倍数 ≤1.414 时会被 mpv 跳过；源 ≤1920x1200 且 RAVU 本会
 * 跳过时改用去 WHEN 的 force 版做 2x 往返（手动开必生效），强制往返
 * 时省 Krig。单独开 S 形不借 RAVU 载体。内置 sigmoid-upscaling 恒关。
 * glsl 写入用先 set 第一个、其余 change-list append（AiTV 真机验证写法，
 * 冒号拼接在 mpv 属性写入路径上会静默整链不挂）。
 *
 * 与 AiTV 的简化差异（如实）：
 * - 无 Tier2/Tier1 并联图探测：渲染模式 AUTO 按总内存 ≥2GB 选 Tier2、
 *   否则 Tier1；COMPAT 锁 Tier1，GEEK 锁 Tier2；IR 缺失自动降 Tier1。
 *   afir 若被设备拒绝，mpv 会静默丢链（无声风险靠真机验证）。
 * - 输出声道恒按立体声（环绕走 extrastereo 加宽，不做 5.1 上混探测）。
 * - 无首帧门控/换台保留链签名机：prepared 后与面板改动时直接应用，
 *   同签名（设置+源分辨率+输出尺寸）跳过；分辨率未知时先上轻量项
 *   （音效/色彩/去色带/插帧）+ 非强制链，prepared 后按真实分辨率重挂。
 * - 无按住对比原片、无 HDR 条件 profile。
 *
 * 线程：apply() 必须在 MpvPlayer 的 executor（mpv 串行线程）上调用。
 */
public final class EnhanceApplier {

    private static final String SHADER_VERSION = "1";
    private static final String[] SHADER_ASSETS = {
            "shaders/KrigBilateral.glsl",
            "shaders/ravu-lite-ar-r4.glsl",
            "shaders/ravu-lite-ar-r4-force.glsl",
            "shaders/sigmoid-weak.glsl",
            "shaders/sigmoid-mid.glsl",
            "shaders/sigmoid-strong.glsl",
            "shaders/CAS_0.5.glsl",
            "shaders/CAS_0.8.glsl",
            "shaders/CAS_1.0.glsl",
            "shaders/anime4k/Anime4K_Clamp_Highlights.glsl",
            "shaders/anime4k/Anime4K_Restore_CNN_M.glsl",
            "shaders/anime4k/Anime4K_Restore_CNN_Soft_M.glsl",
            "shaders/anime4k/Anime4K_Upscale_CNN_x2_M.glsl",
    };
    private static volatile boolean sShadersCopied;

    private EnhanceApplier() {
    }

    /**
     * 应用当前 Hawk 设置。srcW/srcH 为源分辨率（未知传 0），outW/outH
     * 为输出（Surface）尺寸（未知传 0，内部回退屏幕尺寸）。
     * 返回本次应用签名，调用方存下做同值短路。
     */
    public static String apply(Context context, MPV mpv, int srcW, int srcH,
                               int outW, int outH, long durationMs) {
        EnhanceSettings s = EnhanceSettings.load();
        if (outW <= 0 || outH <= 0) {
            outW = context.getResources().getDisplayMetrics().widthPixels;
            outH = context.getResources().getDisplayMetrics().heightPixels;
        }
        applyAudio(context, mpv, s, durationMs);
        applyPicture(context, mpv, s, srcW, srcH, outW, outH);
        return s.signature() + '@' + srcW + 'x' + srcH + '>' + outW + 'x' + outH;
    }

    // ------------------------------------------------------------------ 音效

    private static void applyAudio(Context context, MPV mpv, EnhanceSettings s, long durationMs) {
        try {
            boolean isLive = Hawk.get(HawkConfig.PLAYER_IS_LIVE, false);
            AudioChainBuilder.StreamKind kind = (!isLive && durationMs > 0)
                    ? AudioChainBuilder.StreamKind.VOD
                    : AudioChainBuilder.StreamKind.LIVE;
            long totalMem = totalMemBytes(context);
            AudioChainBuilder.Tier tier;
            if ("COMPAT".equals(s.renderMode)) {
                tier = AudioChainBuilder.Tier.TIER1;
            } else if ("GEEK".equals(s.renderMode)) {
                tier = AudioChainBuilder.Tier.TIER2;
            } else { // AUTO：RAM>=2GB 走 Tier2 卷积，否则 Tier1（无探测，见类注释）
                tier = totalMem >= 2L * 1024 * 1024 * 1024
                        ? AudioChainBuilder.Tier.TIER2 : AudioChainBuilder.Tier.TIER1;
            }
            String irPath = tier == AudioChainBuilder.Tier.TIER2
                    ? ensureEmbeddedIr(context) : null;
            boolean lowEnd = totalMem > 0 && totalMem < 2L * 1024 * 1024 * 1024;
            AudioChainBuilder.Result result = AudioChainBuilder.build(
                    s, kind, tier, irPath, 2, lowEnd, false);
            mpv.setPropertyString("af", result.afString);
            mpv.setPropertyString("audio-delay", String.valueOf(result.audioDelaySec));
            LOG.i("echo-enhance-audio tier=" + result.tierUsed + " kind=" + kind
                    + " gain=" + result.finalGainDb + "dB delay=" + result.audioDelaySec
                    + " notes=" + result.notes);
        } catch (Throwable th) {
            LOG.i("echo-enhance-audio-error: " + th);
        }
    }

    private static long totalMemBytes(Context context) {
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return 0;
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            return info.totalMem;
        } catch (Throwable th) {
            return 0;
        }
    }

    /** 内嵌 IR 提取到 filesDir/audio-ir/hall_mid.flac；失败返回 null（降 Tier1）。 */
    private static String ensureEmbeddedIr(Context context) {
        try {
            File dir = new File(context.getFilesDir(), "audio-ir");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File dest = new File(dir, EmbeddedIr.FILE_NAME);
            if (dest.exists() && dest.length() == EmbeddedIr.BYTE_COUNT) {
                return dest.getAbsolutePath();
            }
            File tmp = new File(dir, EmbeddedIr.FILE_NAME + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(EmbeddedIr.irBytes());
            } finally {
                out.close();
            }
            if (tmp.length() != EmbeddedIr.BYTE_COUNT) return null;
            if (dest.exists() && !dest.delete()) return null;
            if (!tmp.renameTo(dest)) return null;
            LOG.i("echo-enhance-ir extracted " + dest.getAbsolutePath()
                    + " (" + EmbeddedIr.BYTE_COUNT + " bytes)");
            return dest.getAbsolutePath();
        } catch (Throwable th) {
            LOG.i("echo-enhance-ir-error: " + th);
            return null;
        }
    }

    // ------------------------------------------------------------------ 画质

    private static void applyPicture(Context context, MPV mpv, EnhanceSettings s,
                                     int srcW, int srcH, int outW, int outH) {
        try {
            boolean anime4kOn = !"OFF".equals(s.anime4k);
            boolean upscaleOn = s.aiUpscale && !anime4kOn;
            boolean sigmoidOn = s.sigmoid;
            String casShader = casShaderName(s.sharpness);
            if (anime4kOn || upscaleOn || sigmoidOn || casShader != null) {
                ensureShadersCopied(context);
            }

            // 强制 2x 往返判定（与 AiTV computeForcedRoundtrip 一致）：
            // RAVU 本会跳过、源不超 1920x1200、force 文件齐全且超分开时才强制。
            boolean forcedRoundtrip = false;
            if (upscaleOn && srcW > 0 && srcH > 0 && outW > 0 && outH > 0) {
                boolean ravuWouldSkip = !(srcW / (float) outW < 0.707106f
                        && srcH / (float) outH < 0.707106f);
                File forceFile = new File(shaderDir(context), "ravu-lite-ar-r4-force.glsl");
                forcedRoundtrip = ravuWouldSkip && srcW <= 1920 && srcH <= 1200
                        && forceFile.exists() && forceFile.length() > 0;
            }

            List<String> shaderList = new ArrayList<>();
            if (anime4kOn) {
                for (String name : anime4kShaderNames(s.anime4k)) {
                    shaderList.add(shaderPath(context, name));
                }
            } else if (upscaleOn) {
                shaderList.add(shaderPath(context, forcedRoundtrip
                        ? "ravu-lite-ar-r4-force.glsl" : "ravu-lite-ar-r4.glsl"));
                if (!forcedRoundtrip) shaderList.add(shaderPath(context, "KrigBilateral.glsl"));
            }
            if (sigmoidOn) shaderList.add(shaderPath(context, sigmoidShaderName(s.sigmoidLevel)));
            if (casShader != null) shaderList.add(shaderPath(context, casShader));

            // CAS 强度已烘焙进预烘焙文件，opts 恒清空防残留；vf 清掉旧锐化残留。
            mpv.setPropertyString("glsl-shader-opts", "");
            mpv.setPropertyString("vf", "");
            if (shaderList.isEmpty()) {
                mpv.setPropertyString("glsl-shaders", "");
            } else {
                mpv.setPropertyString("glsl-shaders", shaderList.get(0));
                for (int i = 1; i < shaderList.size(); i++) {
                    mpv.command(new String[]{"change-list", "glsl-shaders", "append",
                            shaderList.get(i)});
                }
            }
            // 无着色器链且去色带关时保持 createMpv 的 bilinear 快起播，
            // 不被这里改回 spline36 重配 vo；开链时才用 spline36 保画质。
            mpv.setPropertyString("scale",
                    shaderList.isEmpty() && "OFF".equals(s.deband) ? "bilinear" : "spline36");

            // 去色带
            if ("OFF".equals(s.deband)) {
                mpv.setPropertyString("deband", "no");
            } else {
                int[] p = EnhanceSettings.parseDebandParams(s.debandParams);
                if (p == null) p = EnhanceSettings.DEBAND_PARAMS.get(s.deband);
                if (p == null) p = EnhanceSettings.DEBAND_PARAMS.get("MEDIUM");
                mpv.setPropertyString("deband", "yes");
                mpv.setPropertyString("deband-iterations", String.valueOf(p[0]));
                mpv.setPropertyString("deband-threshold", String.valueOf(p[1]));
                mpv.setPropertyString("deband-range", String.valueOf(p[2]));
                mpv.setPropertyString("deband-grain", String.valueOf(p[3]));
            }
            // S 形走着色器；内置 sigmoid-upscaling 恒关防双重效果。
            mpv.setPropertyString("sigmoid-upscaling", "no");

            // 色彩预设：mpv 原生均衡器（亮度/对比度/饱和度/伽马）。
            int[] color = EnhanceSettings.COLOR_PRESETS.get(s.colorPreset);
            if (color == null) color = EnhanceSettings.COLOR_PRESETS.get("ORIGINAL");
            mpv.setPropertyString("brightness", String.valueOf(color[0]));
            mpv.setPropertyString("contrast", String.valueOf(color[1]));
            mpv.setPropertyString("saturation", String.valueOf(color[2]));
            mpv.setPropertyString("gamma", String.valueOf(color[3]));

            // 运动补偿：interpolation 插帧（非真 MEMC），纯手动开关。
            mpv.setPropertyString("video-sync", s.memc ? "display-resample" : "audio");
            mpv.setPropertyString("interpolation", s.memc ? "yes" : "no");

            String readback = null;
            try {
                readback = mpv.getPropertyString("glsl-shaders");
            } catch (Throwable ignored) {
            }
            LOG.i("echo-enhance-picture upscale=" + s.aiUpscale + " level=" + s.upscaleLevel
                    + " deband=" + s.deband + " sigmoid=" + s.sigmoid + "/" + s.sigmoidLevel
                    + " sharpness=" + s.sharpness + " anime4k=" + s.anime4k
                    + " color=" + s.colorPreset + " memc=" + s.memc
                    + " src=" + srcW + "x" + srcH + " out=" + outW + "x" + outH
                    + " forced2x=" + forcedRoundtrip + " shaders=" + shaderList
                    + " readback=" + readback);
        } catch (Throwable th) {
            LOG.i("echo-enhance-picture-error: " + th);
        }
    }

    private static String casShaderName(String sharpness) {
        if (sharpness == null || "0".equals(sharpness.trim())) return null;
        String option = EnhanceSettings.closestSharpnessOption(sharpness);
        if ("0".equals(option)) return null;
        return "CAS_" + option + ".glsl";
    }

    private static String sigmoidShaderName(String level) {
        if ("WEAK".equals(level)) return "sigmoid-weak.glsl";
        if ("STRONG".equals(level)) return "sigmoid-strong.glsl";
        return "sigmoid-mid.glsl";
    }

    /** Anime4K v4.0.1 M 档链：Clamp_Highlights → Restore → Upscale（C 模式无 Restore）。 */
    private static String[] anime4kShaderNames(String mode) {
        if ("A".equals(mode)) {
            return new String[]{"Anime4K_Clamp_Highlights.glsl",
                    "Anime4K_Restore_CNN_M.glsl", "Anime4K_Upscale_CNN_x2_M.glsl"};
        }
        if ("B".equals(mode)) {
            return new String[]{"Anime4K_Clamp_Highlights.glsl",
                    "Anime4K_Restore_CNN_Soft_M.glsl", "Anime4K_Upscale_CNN_x2_M.glsl"};
        }
        if ("C".equals(mode)) {
            return new String[]{"Anime4K_Clamp_Highlights.glsl",
                    "Anime4K_Upscale_CNN_x2_M.glsl"};
        }
        return new String[0];
    }

    // ------------------------------------------------------------------ 着色器落盘

    private static File shaderDir(Context context) {
        File dir = new File(context.getFilesDir(), "shaders");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    private static String shaderPath(Context context, String name) {
        return new File(shaderDir(context), name).getAbsolutePath();
    }

    /** assets/shaders 平铺拷到 filesDir/shaders（只拷一次；版本对上也要核文件齐全，缺哪补哪）。 */
    private static void ensureShadersCopied(Context context) {
        if (sShadersCopied) return;
        File dir = shaderDir(context);
        File versionFile = new File(dir, "version.txt");
        boolean versionOk = false;
        if (versionFile.exists()) {
            try {
                byte[] buf = new byte[16];
                java.io.FileInputStream in = new java.io.FileInputStream(versionFile);
                int n = in.read(buf);
                in.close();
                versionOk = n > 0 && SHADER_VERSION.equals(new String(buf, 0, n).trim());
            } catch (Throwable ignored) {
            }
        }
        boolean complete = true;
        for (String asset : SHADER_ASSETS) {
            String name = asset.substring(asset.lastIndexOf('/') + 1);
            File dest = new File(dir, name);
            if (versionOk && dest.exists() && dest.length() > 0) continue;
            boolean copied = false;
            try {
                InputStream in = context.getAssets().open(asset);
                FileOutputStream out = new FileOutputStream(dest);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.close();
                in.close();
                copied = dest.exists() && dest.length() > 0;
            } catch (Throwable th) {
                LOG.i("echo-enhance-shader-copy-fail " + asset + ": " + th);
            }
            if (!copied) complete = false;
        }
        if (complete) {
            sShadersCopied = true;
            try {
                FileOutputStream out = new FileOutputStream(versionFile);
                out.write(SHADER_VERSION.getBytes("UTF-8"));
                out.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
