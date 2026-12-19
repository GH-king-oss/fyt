package com.github.tvbox.osc.player;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Surface;
import android.view.SurfaceHolder;

import com.github.tvbox.osc.enhance.EnhanceApplier;
import com.github.tvbox.osc.enhance.EnhanceSettings;
import com.github.tvbox.osc.server.ControlManager;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.LOG;
import com.orhanobut.hawk.Hawk;

import java.io.File;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import is.xyz.mpv.MPV;
import xyz.doikki.videoplayer.player.AbstractPlayer;
import xyz.doikki.videoplayer.util.PlayerUtils;

/**
 * mpv 基础播放器（player type 3），直接用 is.xyz.mpv.MPV（Kotlin object 单例）。
 *
 * 线程模型：所有 MPV 调用都进单线程 executor（AiTV 教训：mpv 调用不能堵主线程，
 * 否则按键/信息栏一起卡）；位置/时长/状态由 200ms 轮询读回并缓存，
 * getCurrentPosition()/getDuration() 只读缓存，回调统一回主线程。
 * MPV 是进程级单例，跨实例用静态锁串行化，owner 校验防止旧实例误杀新实例。
 */
public class MpvPlayer extends AbstractPlayer {

    /** MPV 是普通类（非 Kotlin object），全进程共享一个实例，owner 校验防旧实例误杀。 */
    // destroy 后不复用同一 MPV 对象（二次进入直播黑屏嫌疑），每次 init 用新实例。
    static MPV MPV_INSTANCE = new MPV();

    private static final long FIRST_FRAME_TIMEOUT_MS = 12_000; // 无进度超时
    private static final long FIRST_FRAME_CAP_MS = 60_000; // 总上限
    private static final long POLL_INTERVAL_MS = 200;
    private static final long IDLE_ERROR_GRACE_MS = 1_500;
    private static final String DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36";

    private static final Object MPV_LOCK = new Object();
    private static MpvPlayer sOwner;
    private static boolean sMpvInitialized;

    private final Context mAppContext;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();

    private String mUrl;
    private Map<String, String> mHeaders;
    private volatile Surface mSurface;
    // SurfaceHolder.getSurface() 在销毁/重建后常是同一对象，仅凭对象相同跳过 attach
    // 会在后台回来后永不重绑（黑屏有声）；用 attached 标记区分“已绑”与“同对象但已摘”。
    private volatile boolean mSurfaceAttached;
    private int mSurfaceWidth;
    private int mSurfaceHeight;

    private boolean mReleased;
    private boolean mStopped;
    private boolean mPrepared;
    private boolean mTerminal;
    private boolean mPlayWhenReady = true;
    private volatile boolean mLooping;
    private volatile float mVolume = 1f;
    private volatile float mSpeed = 1f;
    private long mPendingSeekMs = -1;

    private long mPrepareStartMs;
    private long mLastProgressMs;
    private long mPrepareCapStartMs;
    private double mLastCacheTimeSec = -1;
    private double mLastDurationSec = -1;
    private double mLastPosSec = -1;
    private boolean mForceHls;
    private boolean mRetriedDemuxer;
    private boolean mRetriedProxy;
    private String mLoadUrl;
    private String mStage = "直连";
    private boolean mRetriedSoftDecode;
    private volatile long mLoadExecutedMs;
    private boolean mRetriedLocalReload;
    public static volatile String lastFailReason = "";
    private double mFirstPosSec = -1;
    private boolean mBuffering;
    private int mVideoWidth;
    private int mVideoHeight;
    private int mRotation = -1;
    private boolean mPollInFlight;

    private volatile String mLastEnhanceSignature;
    private volatile long mPositionMs;
    private volatile long mDurationMs;
    private volatile int mBufferedPercentage;
    private volatile boolean mPausedCached;

    public MpvPlayer(Context context) {
        mAppContext = context.getApplicationContext();
    }

    // ------------------------------------------------------------------ 初始化

    @Override
    public void initPlayer() {
        synchronized (MPV_LOCK) {
            sOwner = this;
        }
        mLastEnhanceSignature = null; // mpv 单例可能被销毁重建，旧链不保留，强制重新应用
        final String render = validRender(Hawk.get(HawkConfig.MPV_RENDER, "gpu-next"));
        final String decode = validDecode(Hawk.get(HawkConfig.MPV_DECODE, "mediacodec-copy"));
        submit(new Runnable() {
            @Override
            public void run() {
                try {
                    MPV mpv = MPV_INSTANCE;
                    if (sMpvInitialized) {
                        // 单例被上一个未释放的实例占着，先销毁再重建
                        try { mpv.detachSurface(); } catch (Throwable ignored) {}
                        mpv.destroy();
                        sMpvInitialized = false;
                    }
                    MPV_INSTANCE = new MPV();
                    mpv = MPV_INSTANCE;
                    mpv.create(mAppContext);
                    File configDir = new File(mAppContext.getFilesDir(), "mpv");
                    File cacheDir = new File(mAppContext.getCacheDir(), "mpv");
                    //noinspection ResultOfMethodCallIgnored
                    configDir.mkdirs();
                    //noinspection ResultOfMethodCallIgnored
                    cacheDir.mkdirs();
                    opt(mpv, "config-dir", configDir.getAbsolutePath());
                    opt(mpv, "gpu-shader-cache-dir", cacheDir.getAbsolutePath());
                    opt(mpv, "icc-cache-dir", cacheDir.getAbsolutePath());
                    opt(mpv, "vo", render);
                    opt(mpv, "gpu-api", "opengl");
                    opt(mpv, "gpu-context", "android");
                    opt(mpv, "hwdec", decode);
                    opt(mpv, "ao", "aaudio,audiotrack,opensles");
                    opt(mpv, "cache", "yes");
                    opt(mpv, "cache-secs", "20");
                    opt(mpv, "demuxer-max-bytes", "67108864"); // 64MiB
                    opt(mpv, "demuxer-readahead-secs", "20");
                    // demuxer-max-back-bytes 保持默认：暂停/时移需要回退缓冲
                    opt(mpv, "scale", "spline36");
                    opt(mpv, "cscale", "spline36");
                    opt(mpv, "dscale", "mitchell");
                    opt(mpv, "sub-visibility", "no"); // 字幕走 TVBox 自己的字幕层
                    opt(mpv, "sub-auto", "no");
                    opt(mpv, "keep-open", "no");
                    opt(mpv, "idle", "yes"); // 加载前/播完后核心不退出，靠轮询判状态
                    opt(mpv, "force-window", "no");
                    opt(mpv, "network-timeout", "30");
                    opt(mpv, "tls-verify", "no"); // 网盘CDN证书/老电视CA问题，EXO/IJK能播mpv卡TLS
                    opt(mpv, "demuxer-lavf-o", "extension_picky=0,probesize=1000000,analyzeduration=1000000,reconnect=1,reconnect_streamed=1,reconnect_delay_max=5");
                    opt(mpv, "ytdl", "no");
                    opt(mpv, "volume-max", "100");
                    mpv.init();
                    sMpvInitialized = true;
                    applyRuntimeProps(mpv);
                    Surface surface = mSurface;
                    if (surface != null && surface.isValid()) {
                        mpv.attachSurface(surface);
                        if (mSurfaceWidth > 0 && mSurfaceHeight > 0) {
                            mpv.setPropertyString("android-surface-size",
                                    mSurfaceWidth + "x" + mSurfaceHeight);
                        }
                    }
                    LOG.i("echo-mpv-init vo=" + render + " hwdec=" + decode);
                } catch (Throwable th) {
                    LOG.i("echo-mpv-init-error: " + th);
                    postError();
                }
            }
        }, true);
    }

    private static String validRender(String value) {
        return "gpu".equals(value) ? "gpu" : "gpu-next";
    }

    private static String validDecode(String value) {
        return "no".equals(value) ? "no" : "mediacodec-copy";
    }

    private void opt(MPV mpv, String name, String value) {
        int ret = mpv.setOptionString(name, value);
        if (ret < 0) LOG.i("echo-mpv-option-fail " + name + "=" + value + " ret=" + ret);
    }

    /** init 后及 setOptions 时把当前音量/倍速/循环写回 mpv（executor 内调用）。 */
    private void applyRuntimeProps(MPV mpv) {
        mpv.setPropertyDouble("volume", mVolume * 100d);
        mpv.setPropertyDouble("speed", mSpeed);
        mpv.setPropertyString("loop-file", mLooping ? "inf" : "no");
    }

    @Override
    public void setOptions() {
        submit(new Runnable() {
            @Override
            public void run() {
                if (sMpvInitialized) applyRuntimeProps(MPV_INSTANCE);
            }
        }, false);
    }

    // ------------------------------------------------------------------ 音效/画质增强

    /** 当前持有 mpv 单例的实例（面板改动时应用到它）；无 mpv 在播返回 null。 */
    public static MpvPlayer currentInstance() {
        synchronized (MPV_LOCK) {
            return sMpvInitialized ? sOwner : null;
        }
    }

    /** 面板改动后调用：把最新 Hawk 增强设置应用到当前 mpv（无则只存设置）。 */
    public static void applyEnhanceToCurrent() {
        MpvPlayer current = currentInstance();
        if (current != null) current.applyEnhance();
    }

    /**
     * 应用音效/画质增强（executor 内串行执行，不堵主线程）。
     * prepared 后与面板改动时调用；同签名（设置+分辨率）跳过不重挂链。
     */
    public void applyEnhance() {
        submit(new Runnable() {
            @Override
            public void run() {
                if (!sMpvInitialized) return;
                int outW = mSurfaceWidth > 0 ? mSurfaceWidth
                        : mAppContext.getResources().getDisplayMetrics().widthPixels;
                int outH = mSurfaceHeight > 0 ? mSurfaceHeight
                        : mAppContext.getResources().getDisplayMetrics().heightPixels;
                String expected = EnhanceSettings.load().signature()
                        + '@' + mVideoWidth + 'x' + mVideoHeight + '>' + outW + 'x' + outH;
                if (expected.equals(mLastEnhanceSignature)) return;
                String signature = EnhanceApplier.apply(mAppContext, MPV_INSTANCE,
                        mVideoWidth, mVideoHeight, mSurfaceWidth, mSurfaceHeight, mDurationMs);
                mLastEnhanceSignature = signature;
            }
        }, false);
    }

    // ------------------------------------------------------------------ 数据源/准备

    @Override
    public void setDataSource(String path, Map<String, String> headers) {
        mUrl = path;
        mHeaders = headers == null ? null : new HashMap<>(headers);
        mRetriedDemuxer = false;
        mRetriedProxy = false;
        mLoadUrl = path;
        mRetriedLocalReload = false;
        mLoadExecutedMs = 0;
        mStage = isLocalProxy(path) ? "本地代理" : "直连";
        mForceHls = shouldForceHls(path, mHeaders);
    }

    @Override
    public void setDataSource(AssetFileDescriptor fd) {
        // 不支持 AssetFileDescriptor（与 Exo 实现一致），prepareAsync 时报错
        mUrl = null;
        mHeaders = null;
    }

    @Override
    public void prepareAsync() {
        if (TextUtils.isEmpty(mUrl)) {
            postError();
            return;
        }
        mStopped = false;
        mTerminal = false;
        mPrepared = false;
        mBuffering = false;
        mFirstPosSec = -1;
        mVideoWidth = 0;
        mVideoHeight = 0;
        mRotation = -1;
        mPositionMs = 0;
        mDurationMs = 0;
        mBufferedPercentage = 0;
        mPrepareCapStartMs = 0;
        // AList/网盘：阿里需 headers、夸克/UC/115 需 Cookie，mpv 直连重定向丢认证；
        // 带认证头的链接直接走本地代理（EXO 同链路），不等直连快速失败。
        if (hasAuthHeaders(mHeaders) && retryViaLocalProxy()) {
            startPolling();
            return;
        }
        loadCurrent();
        startPolling();
    }

    static boolean isLocalProxy(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains("://127.0.0.1") || lower.contains("://localhost");
    }

    private static boolean isTrackSelected(String trackId) {
        return trackId != null && trackId.length() > 0
                && !"no".equalsIgnoreCase(trackId.trim());
    }

    private static String urlPathLower(String url) {
        if (url == null) return "";
        String lower = url.toLowerCase(Locale.ROOT);
        int query = lower.indexOf('?');
        if (query >= 0) lower = lower.substring(0, query);
        int fragment = lower.indexOf('#');
        if (fragment >= 0) lower = lower.substring(0, fragment);
        return lower;
    }

    private static boolean isAudioOnlyUrl(String url) {
        String path = urlPathLower(url);
        return path.endsWith(".mp3") || path.endsWith(".m4a") || path.endsWith(".aac")
                || path.endsWith(".flac") || path.endsWith(".wav") || path.endsWith(".ogg")
                || path.endsWith(".opus") || path.endsWith(".amr") || path.endsWith(".wma");
    }

    /** 视频容器后缀：这类源 vid=no 多半是视频轨探测/解码失败，不能按纯音频放行。 */
    private static boolean isVideoContainerUrl(String url) {
        String path = urlPathLower(url);
        return path.endsWith(".mpg") || path.endsWith(".mpeg") || path.endsWith(".vob")
                || path.endsWith(".m2ts") || path.endsWith(".mts") || path.endsWith(".ts")
                || path.endsWith(".mp4") || path.endsWith(".m4v") || path.endsWith(".mkv")
                || path.endsWith(".avi") || path.endsWith(".mov") || path.endsWith(".wmv")
                || path.endsWith(".flv") || path.endsWith(".rm") || path.endsWith(".rmvb")
                || path.endsWith(".webm");
    }

    private void loadCurrent() {
        mLoadExecutedMs = 0; // 清掉上一次 loadfile 的执行时刻，idle 宽限从本次真正执行后计
        mPrepareStartMs = System.currentTimeMillis();
        mLastProgressMs = mPrepareStartMs;
        if (mPrepareCapStartMs == 0) mPrepareCapStartMs = mPrepareStartMs;
        mLastCacheTimeSec = -1; mLastDurationSec = -1; mLastPosSec = -1;
        final String url = mLoadUrl != null ? mLoadUrl : mUrl;
        final Map<String, String> headers = mHeaders;
        final boolean forceHls = mForceHls;
        final boolean playWhenReady = mPlayWhenReady;
        submit(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!sMpvInitialized) {
                        postError();
                        return;
                    }
                    MPV mpv = MPV_INSTANCE;
                    // 本地 spider 代理（夸克 kaiser 等）已注入认证；再带 Cookie/Auth
                    // 会双重注入被上游拒。只保留 UA，其余 header-fields 清空。
                    // 与 EXO/IJK 对齐：本地 spider 代理也带全部 headers（含 UA/Cookie），
                    // 清空 header-fields 后 kaiser 可能因缺会话头快速拒连（idle 无数据）。
                    applyHeaders(mpv, headers);
                    // MPG/MPEG-PS 等老封装 1MB/1s 探测常不够（百度网盘 MPG dur=-1）；
                    // 仅这类后缀放大探测，其余保持 1MB/1s 不拖慢夸克等已通链路。
                    String probeUrl = (mUrl == null ? url : mUrl).toLowerCase(Locale.ROOT);
                    boolean bigProbe = probeUrl.contains(".mpg") || probeUrl.contains(".mpeg")
                            || probeUrl.contains(".vob") || probeUrl.contains(".m2ts")
                            || probeUrl.contains(".mts") || probeUrl.contains(".ts?");
                    mpv.setPropertyString("demuxer-lavf-o", bigProbe
                            ? "extension_picky=0,probesize=8000000,analyzeduration=8000000,reconnect=1,reconnect_streamed=1,reconnect_delay_max=5"
                            : "extension_picky=0,probesize=1000000,analyzeduration=1000000,reconnect=1,reconnect_streamed=1,reconnect_delay_max=5");
                    mpv.setPropertyString("demuxer-lavf-format", forceHls ? "hls" : "");
                    mpv.setPropertyBoolean("pause", !playWhenReady);
                    mpv.command(new String[]{"loadfile", sanitizeUrl(url), "replace"});
                    mLoadExecutedMs = System.currentTimeMillis();
                    LOG.i("echo-mpv-loadfile forceHls=" + forceHls + " url=" + url);
                } catch (Throwable th) {
                    LOG.i("echo-mpv-loadfile-error: " + th);
                    postError();
                }
            }
        }, false);
    }


    /** 网盘直链兜底：直连失败后改走本地代理，代理用 OkHttp 注入完整 headers、
     *  跟随重定向保留认证、转发 Range，mpv 只播干净流（EXO 能播的链路）。 */
    private static boolean hasAuthHeaders(Map<String, String> headers) {
        if (headers == null) return false;
        for (String k : headers.keySet()) {
            if (k == null) continue;
            String lk = k.toLowerCase(Locale.ROOT);
            if (lk.equals("authorization") || lk.equals("cookie") || lk.startsWith("x-")) return true;
        }
        return false;
    }

    private boolean retryViaLocalProxy() {
        if (mRetriedProxy || mUrl == null) return false;
        String lower = mUrl.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;
        if (lower.contains("proxy?go=live")) return false; // 已是自有代理，不套娃
        // spider 本地代理（夸克 kaiser）也允许套自有 OkHttp 代理重试：
        // mpv ffmpeg 直连 kaiser 快速 idle 时，改由 OkHttp（EXO 同链路）取流。
        try {
            StringBuilder sb = new StringBuilder();
            sb.append(ControlManager.get().getAddress(true));
            sb.append("proxy?go=live&type=").append(mForceHls ? "m3u8" : "media");
            if (mHeaders != null) {
                for (Map.Entry<String, String> e : mHeaders.entrySet()) {
                    if (e.getKey() == null || e.getValue() == null) continue;
                    String k = e.getKey().toLowerCase(Locale.ROOT);
                    if (k.equals("tvbox-format") || k.equals("range")) continue;
                    sb.append('&').append(URLEncoder.encode(k, "UTF-8"))
                      .append('=').append(URLEncoder.encode(e.getValue(), "UTF-8"));
                }
            }
            sb.append("&url=").append(URLEncoder.encode(URLEncoder.encode(mUrl, "UTF-8"), "UTF-8")); // Nano+Proxy 各解码一次
            mRetriedProxy = true;
            mStage = "代理";
            com.github.tvbox.osc.util.Proxy.lastError = "";
            mPrepareCapStartMs = System.currentTimeMillis(); // 代理重试重新计上限
            mLoadUrl = sb.toString();
            mFirstPosSec = -1;
            LOG.i("echo-mpv-retry-local-proxy");
            loadCurrent();
            return true;
        } catch (Throwable th) {
            LOG.i("echo-mpv-proxy-retry-error: " + th);
            return false;
        }
    }


    /** 路径带空格/中文等特殊字符时 mpv 会报无法识别格式；loadfile 前做百分号编码，
     *  已编码的 %XX 保留不重复编码，结构字符 :/?&=#@ 等不动。 */
    static String sanitizeUrl(String url) {
        if (url == null) return null;
        StringBuilder sb = new StringBuilder(url.length());
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c == '%' && i + 2 < url.length()
                    && Character.digit(url.charAt(i + 1), 16) >= 0
                    && Character.digit(url.charAt(i + 2), 16) >= 0) {
                sb.append(url, i, i + 3); i += 2; continue;
            }
            if (c <= 0x20 || c > 0x7E || c == '"' || c == '<' || c == '>' || c == '\\'
                    || c == '^' || c == '`' || c == '{' || c == '|' || c == '}') {
                try {
                    for (byte b : String.valueOf(c).getBytes("UTF-8")) {
                        sb.append(String.format(Locale.ROOT, "%%%02X", b & 0xFF));
                    }
                } catch (Exception e) { sb.append(c); }
            } else sb.append(c);
        }
        return sb.toString();
    }

    private void applyHeaders(MPV mpv, Map<String, String> headers) {
        String userAgent = null;
        boolean hasAccept = false;
        StringBuilder fields = new StringBuilder();
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();
                if (TextUtils.isEmpty(key) || TextUtils.isEmpty(value)) continue;
                if ("TVBox-Format".equalsIgnoreCase(key)) continue;
                if ("User-Agent".equalsIgnoreCase(key)) {
                    userAgent = value.trim();
                    continue;
                }
                if ("Accept".equalsIgnoreCase(key)) hasAccept = true;
                // mpv list 选项用 %长度% 前缀转义，值里带逗号（Accept/Cookie）才不会被拆错
                String field = key.trim() + ": " + value.trim();
                if (fields.length() > 0) fields.append(',');
                fields.append('%').append(utf8Length(field)).append('%').append(field);
            }
        }
        if (!hasAccept) {
            String field = "Accept: text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8,application/json;q=0.9";
            if (fields.length() > 0) fields.append(',');
            fields.append('%').append(utf8Length(field)).append('%').append(field);
        }
        // 百度直链 >50MB 校验 UA=pan.baidu.com；直连阶段就补上，免首试 403。
        // 只认真实 host 是百度域名：本地 spider 代理（夸克等）/query 里带
        // baidu 字样不触发，spider UA 原样保留，代理上游由 Proxy 再判。
        if (com.github.tvbox.osc.util.Proxy.isBaiduHost(mUrl)
                && (userAgent == null || !userAgent.contains("pan.baidu.com"))) {
            userAgent = "pan.baidu.com";
        }
        mpv.setPropertyString("user-agent", TextUtils.isEmpty(userAgent) ? DEFAULT_USER_AGENT : userAgent);
        mpv.setPropertyString("http-header-fields", fields.toString());
    }

    private static int utf8Length(String s) {
        try { return s.getBytes("UTF-8").length; } catch (Exception e) { return s.length(); }
    }

    private boolean shouldForceHls(String url, Map<String, String> headers) {
        if (headers != null) {
            String format = headers.get("TVBox-Format");
            if (format != null) {
                String f = format.trim().toLowerCase(Locale.ROOT);
                if (f.equals("hls") || f.contains("mpegurl") || f.contains("m3u8")) return true;
                if (f.equals("dash") || f.contains("mpd")) return false;
            }
        }
        if (TextUtils.isEmpty(url)) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains(".m3u8") || lower.contains("type=hls") || lower.contains("format=hls")) return true;
        String path = lower.split("\\?")[0];
        if (path.endsWith("/live.php") || path.contains("/live/")) return true;
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;
        if (lower.contains("://127.0.0.1") || lower.contains("://localhost")) return false;
        // 无后缀不猜 HLS：网盘直链无后缀，强制 hls 解复用会播不了（EXO/IJK 不猜）
        return false;
    }

    // ------------------------------------------------------------------ 轮询判状态

    private final Runnable mPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (mReleased || mStopped || mTerminal) return;
            if (!mPollInFlight) {
                mPollInFlight = true;
                try {
                    mExecutor.execute(new Runnable() {
                        @Override
                        public void run() {
                            final Snapshot snapshot;
                            synchronized (MPV_LOCK) {
                                snapshot = sOwner == MpvPlayer.this ? readSnapshot() : null;
                            }
                            mMainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    mPollInFlight = false;
                                    if (snapshot == null) {
                                        if (!mReleased && !mStopped) onErrorInternal();
                                    } else {
                                        handleSnapshot(snapshot);
                                    }
                                }
                            });
                        }
                    });
                } catch (RejectedExecutionException e) {
                    mPollInFlight = false;
                }
            }
            mMainHandler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    private void startPolling() {
        mMainHandler.removeCallbacks(mPollRunnable);
        mMainHandler.post(mPollRunnable);
    }

    private void stopPolling() {
        mMainHandler.removeCallbacks(mPollRunnable);
    }

    private static class Snapshot {
        int width;
        int height;
        double posSec = -1;
        double durationSec = -1;
        double cacheTimeSec = -1;
        boolean paused;
        boolean pausedForCache;
        int cacheBufferingState = -1;
        boolean eof;
        boolean idleActive;
        boolean hasPath;
        int rotation = -1;
        boolean hasAudioTrack;
        boolean hasVideoTrack;
    }

    private Snapshot readSnapshot() {
        Snapshot s = new Snapshot();
        if (!sMpvInitialized) return s;
        MPV mpv = MPV_INSTANCE;
        int dwidth = safeInt(mpv, "dwidth");
        int dheight = safeInt(mpv, "dheight");
        s.width = dwidth > 0 ? dwidth : safeInt(mpv, "width");
        s.height = dheight > 0 ? dheight : safeInt(mpv, "height");
        s.posSec = safeDouble(mpv, "time-pos");
        s.durationSec = safeDouble(mpv, "duration");
        s.cacheTimeSec = safeDouble(mpv, "demuxer-cache-time");
        s.paused = safeBoolean(mpv, "pause");
        s.pausedForCache = safeBoolean(mpv, "paused-for-cache");
        s.cacheBufferingState = safeInt(mpv, "cache-buffering-state");
        s.eof = safeBoolean(mpv, "eof-reached");
        s.idleActive = safeBoolean(mpv, "idle-active");
        s.hasPath = safeString(mpv, "path") != null;
        s.rotation = safeInt(mpv, "video-params/rotate");
        // aid/vid：选中轨道 id，无此轨道时为 "no"。纯音频源靠它与
        // “有视频轨但解不出画面（网盘 MPG 等）”区分，后者不能按音频放行。
        s.hasAudioTrack = isTrackSelected(safeString(mpv, "aid"));
        s.hasVideoTrack = isTrackSelected(safeString(mpv, "vid"));
        return s;
    }

    private void handleSnapshot(Snapshot s) {
        if (mReleased || mStopped || mTerminal) return;
        long now = System.currentTimeMillis();

        if (s.posSec >= 0 && isFinite(s.posSec)) mPositionMs = (long) (s.posSec * 1000);
        if (s.durationSec > 0 && isFinite(s.durationSec)) mDurationMs = (long) (s.durationSec * 1000);
        mPausedCached = s.paused;
        if (mDurationMs > 0 && s.cacheTimeSec > 0 && isFinite(s.cacheTimeSec)) {
            mBufferedPercentage = clampPercent((int) (s.cacheTimeSec * 1000 * 100 / mDurationMs));
        } else if (s.pausedForCache && s.cacheBufferingState >= 0) {
            mBufferedPercentage = clampPercent(s.cacheBufferingState);
        }

        if (s.width > 0 && s.height > 0 && (s.width != mVideoWidth || s.height != mVideoHeight)) {
            mVideoWidth = s.width;
            mVideoHeight = s.height;
            if (mPlayerEventListener != null) {
                mPlayerEventListener.onVideoSizeChanged(s.width, s.height);
            }
        }
        if (s.rotation >= 0 && s.rotation != mRotation) {
            boolean first = mRotation < 0;
            mRotation = s.rotation;
            if (!first && s.rotation > 0 && mPlayerEventListener != null) {
                mPlayerEventListener.onInfo(MEDIA_INFO_VIDEO_ROTATION_CHANGED, s.rotation);
            }
        }

        // 只有数值真的推进才算进度；width>0 本身每轮都成立，不能拿来续命，
        // 否则卡住的流要等满 60 秒上限才切走。
        if ((s.width > 0 && mVideoWidth == 0) || s.durationSec != mLastDurationSec
                || s.cacheTimeSec != mLastCacheTimeSec || s.posSec != mLastPosSec) {
            if (s.width > 0 || s.durationSec > 0 || s.cacheTimeSec > 0 || s.posSec > 0) {
                mLastProgressMs = now;
            }
            mLastDurationSec = s.durationSec;
            mLastCacheTimeSec = s.cacheTimeSec;
            mLastPosSec = s.posSec;
        }
        if (!mPrepared) {
            // 纯音频源（mp3/电台等）永远没有 width：有音频轨、无视频轨、
            // 非视频容器后缀，且位置在推进，按 prepared 放行。
            // 有视频轨但 width=0 的网盘文件不在此列——仍走下面的无进度/
            // 总上限阈值（12s/60s 不变），超时后软解/代理/切 EXO，不会被
            // 误判成“音频播上了”而放弃画面。aid/vid 读不到时只认音频后缀。
            boolean audioOnly = s.width <= 0 && s.posSec >= 0
                    && !isVideoContainerUrl(mUrl)
                    && ((s.hasAudioTrack && !s.hasVideoTrack)
                        || (!s.hasAudioTrack && !s.hasVideoTrack
                            && s.durationSec > 0 && isAudioOnlyUrl(mUrl)));
            if ((s.width > 0 || audioOnly) && s.posSec >= 0) {
                if (mFirstPosSec < 0) {
                    mFirstPosSec = s.posSec;
                }
                // 无时长佐证的直播音频多等一会儿位置推进，防刚起播误判。
                double advanceNeeded = audioOnly && s.durationSec <= 0
                        && !isAudioOnlyUrl(mUrl) ? 1.0 : 0.1;
                boolean advancing = s.posSec - mFirstPosSec >= advanceNeeded;
                boolean settledPaused = !mPlayWhenReady;
                if (advancing || settledPaused) {
                    onPreparedInternal();
                    return;
                }
            }
            long idleGrace = isLocalProxy(mLoadUrl) ? 8_000 : IDLE_ERROR_GRACE_MS;
            if (s.idleActive && !s.hasPath && mLoadExecutedMs > 0
                    && now - Math.max(mPrepareStartMs, mLoadExecutedMs) > idleGrace) {
                // 快速失败（网盘403等）：先走本地代理兜底；翻转 demuxer 只在
                // 原本强制 HLS 时才有意义，mp4 翻成 HLS 只会再快速失败一次。
                if (isLocalProxy(mLoadUrl) && !mRetriedLocalReload) {
                    // spider 代理冷启动：首请求可能触发取直链后断开，重载一次再判
                    mRetriedLocalReload = true;
                    mFirstPosSec = -1;
                    LOG.i("echo-mpv-idle-reload-local-proxy");
                    loadCurrent();
                } else if (retryViaLocalProxy()) {
                    LOG.i("echo-mpv-idle-retry-proxy");
                } else if (!mRetriedDemuxer && mForceHls && mUrl != null
                        && (mUrl.startsWith("http://") || mUrl.startsWith("https://"))) {
                    mRetriedDemuxer = true;
                    mForceHls = false;
                    mFirstPosSec = -1;
                    LOG.i("echo-mpv-retry-demuxer forceHls=" + mForceHls);
                    loadCurrent();
                } else if (!retrySoftDecode(s)) {
                    failReason("idle无数据", s);
                    onErrorInternal();
                }
                return;
            }
            if (!mPlayWhenReady) {
                mPrepareStartMs = now; mLastProgressMs = now; mPrepareCapStartMs = now;
            } else if (now - mLastProgressMs > FIRST_FRAME_TIMEOUT_MS
                    || now - mPrepareCapStartMs > FIRST_FRAME_CAP_MS) {
                // 网盘直链无后缀被猜成HLS时，hls解复用可能一直等到超时都不回idle，
                // 先翻转重试一次（普通文件），再报错切走。
                if (!mRetriedDemuxer && mForceHls && mUrl != null
                        && (mUrl.startsWith("http://") || mUrl.startsWith("https://"))) {
                    mRetriedDemuxer = true;
                    mForceHls = false;
                    mFirstPosSec = -1;
                    LOG.i("echo-mpv-timeout-retry-nonhls url=" + mUrl);
                    loadCurrent();
                } else if (!retryViaLocalProxy() && !retrySoftDecode(s)) {
                    failReason("无进度超时", s);
                    onErrorInternal();
                }
            }
            return;
        }

        // 已 prepared
        if (s.pausedForCache && !mBuffering) {
            mBuffering = true;
            if (mPlayerEventListener != null) {
                mPlayerEventListener.onInfo(MEDIA_INFO_BUFFERING_START, mBufferedPercentage);
            }
        } else if (!s.pausedForCache && mBuffering) {
            mBuffering = false;
            if (mPlayerEventListener != null) {
                mPlayerEventListener.onInfo(MEDIA_INFO_BUFFERING_END, mBufferedPercentage);
            }
        }
        if (!mLooping && s.eof) {
            onCompletionInternal();
        } else if (s.idleActive && !s.hasPath) {
            // keep-open=no 时播完文件会卸载，eof 可能一闪而过；位置贴近结尾按完成算，否则按断流报错
            if (!mLooping && mDurationMs > 0 && mPositionMs >= mDurationMs - 2000) {
                onCompletionInternal();
            } else {
                LOG.i("echo-mpv-stream-dropped pos=" + mPositionMs + " dur=" + mDurationMs);
                onErrorInternal();
            }
        }
    }

    private void onPreparedInternal() {
        mPrepared = true;
        long startPosition = mPendingSeekMs >= 0 ? mPendingSeekMs : getStartPosition();
        mPendingSeekMs = -1;
        if (startPosition > 0 && (mDurationMs <= 0 || startPosition < mDurationMs)) {
            seekInternal(startPosition);
        }
        markStartPositionApplied();
        LOG.i("echo-mpv-prepared " + mVideoWidth + "x" + mVideoHeight
                + " dur=" + mDurationMs + " startPos=" + startPosition);
        applyEnhance();
        if (mPlayerEventListener != null) {
            mPlayerEventListener.onPrepared();
            mPlayerEventListener.onInfo(MEDIA_INFO_RENDERING_START, 0);
        }
    }

    /** 有时长/缓存但无画面：多半硬解/vo 出问题（4K60），软解重试一次。 */
    private boolean retrySoftDecode(Snapshot s) {
        if (mRetriedSoftDecode || s.durationSec <= 0) return false;
        mRetriedSoftDecode = true;
        mStage = mStage + "+软解";
        mPrepareCapStartMs = System.currentTimeMillis();
        submit(new Runnable() {
            @Override public void run() {
                if (sMpvInitialized) MPV_INSTANCE.setPropertyString("hwdec", "no");
            }
        }, false);
        mFirstPosSec = -1;
        loadCurrent();
        return true;
    }

    private void failReason(String what, Snapshot s) {
        String proxyErr = com.github.tvbox.osc.util.Proxy.lastError;
        lastFailReason = mStage + what
                + (proxyErr != null && proxyErr.length() > 0 ? " " + proxyErr : "")
                + " " + s.width + "x" + s.height
                + " dur=" + (int) s.durationSec + " cache=" + (int) s.cacheTimeSec;
        LOG.i("echo-mpv-fail " + lastFailReason + " url=" + mUrl);
    }

    private void onErrorInternal() {
        if (mTerminal) return;
        mTerminal = true;
        stopPolling();
        if (mPlayerEventListener != null) mPlayerEventListener.onError();
    }

    private void onCompletionInternal() {
        if (mTerminal) return;
        mTerminal = true;
        stopPolling();
        if (mPlayerEventListener != null) mPlayerEventListener.onCompletion();
    }

    private void postError() {
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!mReleased) onErrorInternal();
            }
        });
    }

    // ------------------------------------------------------------------ 控制

    @Override
    public void start() {
        mPlayWhenReady = true;
        submit(new Runnable() {
            @Override
            public void run() {
                if (sMpvInitialized) MPV_INSTANCE.setPropertyBoolean("pause", false);
            }
        }, false);
    }

    @Override
    public void pause() {
        mPlayWhenReady = false;
        submit(new Runnable() {
            @Override
            public void run() {
                if (sMpvInitialized) MPV_INSTANCE.setPropertyBoolean("pause", true);
            }
        }, false);
    }

    @Override
    public void stop() {
        mStopped = true;
        mPrepared = false;
        stopPolling();
        submit(new Runnable() {
            @Override
            public void run() {
                if (sMpvInitialized) MPV_INSTANCE.command(new String[]{"stop"});
            }
        }, false);
    }

    @Override
    public void reset() {
        mStopped = true;
        mPrepared = false;
        mTerminal = false;
        mBuffering = false;
        mPositionMs = 0;
        mDurationMs = 0;
        mBufferedPercentage = 0;
        stopPolling();
        submit(new Runnable() {
            @Override
            public void run() {
                if (sMpvInitialized) MPV_INSTANCE.command(new String[]{"stop"});
            }
        }, false);
    }

    @Override
    public boolean keepRenderViewOnReset() {
        return true;
    }

    @Override
    public boolean isPlaying() {
        return mPrepared && !mTerminal && mPlayWhenReady && !mPausedCached;
    }

    @Override
    public void seekTo(long time) {
        if (!mPrepared) {
            mPendingSeekMs = Math.max(0, time);
            return;
        }
        seekInternal(time);
    }

    private void seekInternal(final long timeMs) {
        mPositionMs = Math.max(0, timeMs);
        submit(new Runnable() {
            @Override
            public void run() {
                if (sMpvInitialized) {
                    MPV_INSTANCE.command(new String[]{
                            "seek", Double.toString(Math.max(0, timeMs) / 1000d), "absolute"});
                }
            }
        }, false);
    }

    @Override
    public void release() {
        if (mReleased) return;
        mReleased = true;
        mSurfaceAttached = false;
        mStopped = true;
        stopPolling();
        try {
            mExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    synchronized (MPV_LOCK) {
                        if (sOwner == MpvPlayer.this && sMpvInitialized) {
                            try { MPV_INSTANCE.detachSurface(); } catch (Throwable ignored) {}
                            try { MPV_INSTANCE.destroy(); } catch (Throwable th) {
                                LOG.i("echo-mpv-destroy-error: " + th);
                            }
                            sMpvInitialized = false;
                            sOwner = null;
                        }
                    }
                }
            });
        } catch (RejectedExecutionException ignored) {
        }
        mExecutor.shutdown();
    }

    @Override
    public long getCurrentPosition() {
        return mPositionMs;
    }

    @Override
    public long getDuration() {
        return mDurationMs;
    }

    @Override
    public int getBufferedPercentage() {
        return mBufferedPercentage;
    }

    @Override
    public void setVolume(float leftVolume, float rightVolume) {
        mVolume = Math.max(0f, Math.min(1f, (leftVolume + rightVolume) / 2f));
        submit(new Runnable() {
            @Override
            public void run() {
                if (sMpvInitialized) MPV_INSTANCE.setPropertyDouble("volume", mVolume * 100d);
            }
        }, false);
    }

    @Override
    public void setLooping(boolean isLooping) {
        mLooping = isLooping;
        submit(new Runnable() {
            @Override
            public void run() {
                if (sMpvInitialized) {
                    MPV_INSTANCE.setPropertyString("loop-file", mLooping ? "inf" : "no");
                }
            }
        }, false);
    }

    @Override
    public void setSpeed(float speed) {
        mSpeed = speed > 0 ? speed : 1f;
        submit(new Runnable() {
            @Override
            public void run() {
                if (sMpvInitialized) MPV_INSTANCE.setPropertyDouble("speed", mSpeed);
            }
        }, false);
    }

    @Override
    public float getSpeed() {
        return mSpeed;
    }

    @Override
    public long getTcpSpeed() {
        return PlayerUtils.getNetSpeed(mAppContext);
    }

    // ------------------------------------------------------------------ Surface

    @Override
    public void setSurface(Surface surface) {
        if (mSurface == surface && (surface == null || mSurfaceAttached)) return;
        mSurface = surface;
        if (surface == null) mSurfaceAttached = false;
        final Surface target = surface;
        submit(new Runnable() {
            @Override
            public void run() {
                if (!sMpvInitialized) return;
                if (target != null && target.isValid()) {
                    MPV_INSTANCE.attachSurface(target);
                    if (mSurface == target) mSurfaceAttached = true;
                } else {
                    MPV_INSTANCE.detachSurface();
                    // 目标当时无效不算已绑：保留 mSurface，下次 setDisplay 同一对象会重试 attach。
                    mSurfaceAttached = false;
                }
            }
        }, false);
    }

    @Override
    public void setDisplay(SurfaceHolder holder) {
        if (holder == null) {
            setSurface(null);
            return;
        }
        int width = holder.getSurfaceFrame() != null ? holder.getSurfaceFrame().width() : 0;
        int height = holder.getSurfaceFrame() != null ? holder.getSurfaceFrame().height() : 0;
        Surface surface = holder.getSurface();
        boolean sizeChanged = width > 0 && height > 0
                && (width != mSurfaceWidth || height != mSurfaceHeight);
        mSurfaceWidth = width;
        mSurfaceHeight = height;
        setSurface(surface);
        if (sizeChanged) {
            final String size = width + "x" + height;
            submit(new Runnable() {
                @Override
                public void run() {
                    if (sMpvInitialized) {
                        MPV_INSTANCE.setPropertyString("android-surface-size", size);
                    }
                }
            }, false);
        }
    }

    // ------------------------------------------------------------------ 工具

    /**
     * 在 executor 里串行执行 MPV 调用。allowTakeover=false 时若单例已被新实例接管则跳过，
     * 防止旧实例的迟到命令打到新实例上。
     */
    private void submit(final Runnable task, final boolean allowTakeover) {
        if (mReleased) return;
        try {
            mExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    synchronized (MPV_LOCK) {
                        if (!allowTakeover && sOwner != MpvPlayer.this) return;
                        task.run();
                    }
                }
            });
        } catch (RejectedExecutionException ignored) {
        }
    }

    private static boolean isFinite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }

    private static int clampPercent(int percent) {
        return Math.max(0, Math.min(100, percent));
    }

    private static int safeInt(MPV mpv, String name) {
        try {
            Integer value = mpv.getPropertyInt(name);
            return value == null ? -1 : value;
        } catch (Throwable th) {
            return -1;
        }
    }

    private static double safeDouble(MPV mpv, String name) {
        try {
            Double value = mpv.getPropertyDouble(name);
            return value == null ? -1 : value;
        } catch (Throwable th) {
            return -1;
        }
    }

    private static boolean safeBoolean(MPV mpv, String name) {
        try {
            Boolean value = mpv.getPropertyBoolean(name);
            return value != null && value;
        } catch (Throwable th) {
            return false;
        }
    }

    private static String safeString(MPV mpv, String name) {
        try {
            return mpv.getPropertyString(name);
        } catch (Throwable th) {
            return null;
        }
    }
}
