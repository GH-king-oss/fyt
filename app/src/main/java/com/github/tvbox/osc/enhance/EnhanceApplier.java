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
 * - 渲染模式 AUTO 按总内存 ≥2GB 选 Tier2、否则 Tier1；COMPAT 锁
 *   Tier1，GEEK 锁 Tier2；IR 缺失自动降 Tier1。af/glsl 写入后读回
 *   校验，Tier2 被设备拒绝自动降 Tier1 重挂；失败不记签名、调用方
 *   有界重试，不再静默丢链装作成功。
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
     * 真成功（写入返回值正常且 af/glsl 读回校验通过）才返回签名，
     * 调用方存下做同值短路；任一失败返回 null，调用方不存签名、
     * 有界重试。旧逻辑无条件返回签名，挂载失败也记成功永不重试，
     * 用户只会觉得“开了没效果”。
     */
    public static String apply(Context context, MPV mpv, int srcW, int srcH,
                               int outW, int outH, long durationMs) {
        EnhanceSettings s = EnhanceSettings.load();
        if (outW <= 0 || outH <= 0) {
            outW = context.getResources().getDisplayMetrics().widthPixels;
            outH = context.getResources().getDisplayMetrics().heightPixels;
        }
        boolean audioOk = applyAudio(context, mpv, s, durationMs);
        boolean pictureOk = applyPicture(context, mpv, s, srcW, srcH, outW, outH);
        if (!audioOk || !pictureOk) {
            LOG.i("echo-enhance-apply-failed audioOk=" + audioOk + " pictureOk=" + pictureOk);
            return null;
        }
        return s.signature() + '@' + srcW + 'x' + srcH + '>' + outW + 'x' + outH;
    }

    /** 写属性并检查返回值；mpv 拒绝（<0）即失败，不再静默丢链。 */
    private static boolean setProp(MPV mpv, String name, String value) {
        try {
            int ret = mpv.setPropertyString(name, value);
            if (ret < 0) {
                LOG.i("echo-enhance-set-fail " + name + " ret=" + ret);
                return false;
            }
            return true;
        } catch (Throwable th) {
            LOG.i("echo-enhance-set-error " + name + ": " + th);
            return false;
        }
    }

    private static String readProp(MPV mpv, String name) {
        try {
            String v = mpv.getPropertyString(name);
            return v == null ? "" : v;
        } catch (Throwable th) {
            return "";
        }
    }

    // ------------------------------------------------------------------ 音效

    private static boolean applyAudio(Context context, MPV mpv, EnhanceSettings s, long durationMs) {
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
            if (!writeAudioChain(mpv, result)) {
                // Tier2（afir 卷积）被设备拒绝时降 Tier1 重挂一次，
                // 不能静默丢链装作成功；Tier1 再失败才报失败等重试。
                if (result.tierUsed == AudioChainBuilder.Tier.TIER2) {
                    LOG.i("echo-enhance-audio-tier2-rejected, fallback tier1");
                    AudioChainBuilder.Result fallback = AudioChainBuilder.build(
                            s, kind, AudioChainBuilder.Tier.TIER1, null, 2, lowEnd, false);
                    if (!writeAudioChain(mpv, fallback)) return false;
                    result = fallback;
                } else {
                    return false;
                }
            }
            LOG.i("echo-enhance-audio tier=" + result.tierUsed + " kind=" + kind
                    + " gain=" + result.finalGainDb + "dB delay=" + result.audioDelaySec
                    + " notes=" + result.notes);
            return true;
        } catch (Throwable th) {
            LOG.i("echo-enhance-audio-error: " + th);
            return false;
        }
    }

    /** 写 af + audio-delay 并读回校验：开音效时 af 读回必须非空。 */
    private static boolean writeAudioChain(MPV mpv, AudioChainBuilder.Result result) {
        if (!setProp(mpv, "af", result.afString)) return false;
        if (!setProp(mpv, "audio-delay", String.valueOf(result.audioDelaySec))) return false;
        String readback = readProp(mpv, "af");
        if (result.afString == null || result.afString.length() == 0) {
            return readback.length() == 0;
        }
        if (readback.length() == 0) {
            LOG.i("echo-enhance-audio-readback-empty tier=" + result.tierUsed);
            return false;
        }
        return true;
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

    private static boolean applyPicture(Context context, MPV mpv, EnhanceSettings s,
                                        int srcW, int srcH, int outW, int outH) {
        try {
            boolean anime4kOn = !"OFF".equals(s.anime4k);
            boolean upscaleOn = s.aiUpscale && !anime4kOn;
            boolean sigmoidOn = s.sigmoid;
            String casShader = casShaderName(s.sharpness);
            if (anime4kOn || upscaleOn || sigmoidOn || casShader != null) {
                // shader 缺失/损坏先补拷；补不齐报失败等重试，
                // 不能把缺失路径写进 glsl-shaders 让整链被 mpv 拒绝。
                if (!ensureShadersCopied(context)) {
                    LOG.i("echo-enhance-shader-incomplete");
                    return false;
                }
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
            boolean ok = setProp(mpv, "glsl-shader-opts", "");
            ok = setProp(mpv, "vf", "") && ok;
            if (shaderList.isEmpty()) {
                ok = setProp(mpv, "glsl-shaders", "") && ok;
            } else {
                ok = setProp(mpv, "glsl-shaders", shaderList.get(0)) && ok;
                for (int i = 1; i < shaderList.size(); i++) {
                    try {
                        int ret = mpv.command(new String[]{"change-list", "glsl-shaders",
                                "append", shaderList.get(i)});
                        if (ret < 0) {
                            LOG.i("echo-enhance-glsl-append-fail ret=" + ret);
                            ok = false;
                        }
                    } catch (Throwable th) {
                        LOG.i("echo-enhance-glsl-append-error: " + th);
                        ok = false;
                    }
                }
            }
            if (!ok) return false;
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

            String readback = readProp(mpv, "glsl-shaders");
            LOG.i("echo-enhance-picture upscale=" + s.aiUpscale + " level=" + s.upscaleLevel
                    + " deband=" + s.deband + " sigmoid=" + s.sigmoid + "/" + s.sigmoidLevel
                    + " sharpness=" + s.sharpness + " anime4k=" + s.anime4k
                    + " color=" + s.colorPreset + " memc=" + s.memc
                    + " src=" + srcW + "x" + srcH + " out=" + outW + "x" + outH
                    + " forced2x=" + forcedRoundtrip + " shaders=" + shaderList
                    + " readback=" + readback);
            // 读回校验：目标链每个 shader 文件名都必须在读回里；
            // 空链读回必须为空。mpv 静默丢链时这里判失败，调用方重试。
            if (shaderList.isEmpty()) return readback.length() == 0;
            for (String path : shaderList) {
                String name = path.substring(path.lastIndexOf('/') + 1);
                if (!readback.contains(name)) {
                    LOG.i("echo-enhance-glsl-readback-missing " + name);
                    return false;
                }
            }
            return true;
        } catch (Throwable th) {
            LOG.i("echo-enhance-picture-error: " + th);
            return false;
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

    /**
     * assets/shaders 平铺拷到 filesDir/shaders。按 asset 实际字节数校验
     * 落盘文件，缺失/截断/损坏自动补拷；全部齐全才返回 true。
     * 旧逻辑只验存在+非空+版本号，损坏的 shader 永远不刷新。
     */
    private static boolean ensureShadersCopied(Context context) {
        if (sShadersCopied) return true;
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
            long assetSize = assetSize(context, asset);
            if (versionOk && assetSize > 0 && dest.exists()
                    && dest.length() == assetSize) continue;
            boolean copied = false;
            try {
                InputStream in = context.getAssets().open(asset);
                File tmp = new File(dir, name + ".tmp");
                FileOutputStream out = new FileOutputStream(tmp);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.close();
                in.close();
                if (assetSize > 0 && tmp.length() == assetSize) {
                    if (dest.exists() && !dest.delete()) {
                        // 删不掉旧文件就直接覆盖写 dest
                        InputStream in2 = context.getAssets().open(asset);
                        FileOutputStream out2 = new FileOutputStream(dest);
                        while ((n = in2.read(buf)) > 0) out2.write(buf, 0, n);
                        out2.close();
                        in2.close();
                        copied = dest.length() == assetSize;
                    } else {
                        copied = tmp.renameTo(dest) && dest.length() == assetSize;
                    }
                }
                if (tmp.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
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
        return complete;
    }

    /** asset 实际字节数（读流计数）；失败返回 -1。只在补拷校验时调用。 */
    private static long assetSize(Context context, String asset) {
        try {
            InputStream in = context.getAssets().open(asset);
            long total = 0;
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) total += n;
            in.close();
            return total;
        } catch (Throwable th) {
            return -1;
        }
    }
}
