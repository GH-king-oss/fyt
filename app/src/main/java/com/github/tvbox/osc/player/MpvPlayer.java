package com.github.tvbox.osc.player;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.os.Build;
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
    private static final long POLL_INTERVAL_MS = 100;
    private static final long IDLE_ERROR_GRACE_MS = 1_500;
    private static final String DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36";

    private static final Object MPV_LOCK = new Object();
    private static MpvPlayer sOwner;
    private static boolean sMpvInitialized;
    // 预热常驻：详情页提前建好 mpv 核心，点播直接 loadfile，省 create/init 时间；
    // 不预拉任何媒体数据，不增加连接，不影响单代理满速与网盘设备计数。
    private static boolean sPrewarmed;
    private static boolean sPrewarming;
    private static String sPrewarmRender;
    private static String sPrewarmDecode;
    // 硬解直连试验黑名单：直连失败一次，本进程不再试，直接走 copy。
    private static volatile boolean sDirectHwdecBlacklisted;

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
    // v1.54 后台返回卡画面：播放中 Surface 被销毁（切后台）置标记，
    // 回前台重绑时发 video-reload 强制 vo/硬解重配到新 Surface；
    // 代次作废切集/再次切后台后的旧兜底检查。
    private volatile boolean mRebindReloadNeeded;
    private volatile int mRebindGeneration;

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
    private boolean mAudioOnly;
    private boolean mEncryptedFormat;
    private boolean mBigProbe;
    private boolean mRetriedProbe;
    private volatile TrackInfo mCachedTrackInfo;
    private long mTrackInfoAtMs;
    private boolean mRetriedDemuxer;
    private boolean mRetriedProxy;
    private boolean mDirectRetried;
    private boolean mDirectFirst;
    private String mLoadUrl;
    private String mStage = "直连";
    private boolean mRetriedSoftDecode;
    private volatile long mLoadExecutedMs;
    private volatile boolean mStartAppliedInLoad;
    private boolean mRetriedLocalReload;
    private int mProxyReloadCount;
    private long mIdleSinceMs;
    public static volatile String lastFailReason = "";
    private double mFirstPosSec = -1;
    private boolean mBuffering;
    private int mVideoWidth;
    private int mVideoHeight;
    private int mRotation = -1;
    private boolean mPollInFlight;

    private volatile String mLastEnhanceSignature;
    // 增强挂载可靠性：代次标记作废切集后的旧延后任务；失败有界重试；
    // mEnhanceChainMounted 记录链是否可能已挂（含部分挂载），全关跳过
    // 清除前必须确认没挂过，否则残留链清不掉。
    private volatile int mEnhanceGeneration;
    private volatile boolean mEnhanceChainMounted;
    private int mEnhanceRetryCount;
    private String mLastEnhanceAttempt;
    // 硬解直连（hwdec=mediacodec）试验状态：画质全关时绕过 copy 回拷，
    // 对齐 EXO 直连 Surface；看门狗发现无画面推进自动回 copy 重载。
    private volatile boolean mDirectHwdecActive;
    private long mPreparedAtMs;
    private double mPreparedPosSec = -1;
    private volatile long mPositionMs;
    private volatile long mDurationMs;
    private volatile int mBufferedPercentage;
    private volatile boolean mPausedCached;

    public MpvPlayer(Context context) {
        mAppContext = context.getApplicationContext();
    }

    // ------------------------------------------------------------------ 初始化

    /** 后台预热 mpv 核心（详情页调用）；已初始化/正在预热时直接返回。 */
    public static void prewarm(final Context context) {
        if (context == null) return;
        synchronized (MPV_LOCK) {
            if (sMpvInitialized || sPrewarming) return;
            sPrewarming = true;
        }
        final Context appContext = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                synchronized (MPV_LOCK) {
                    try {
                        if (sMpvInitialized) return;
                        String render = validRender(Hawk.get(HawkConfig.MPV_RENDER, "gpu-next"));
                        String decode = validDecode(Hawk.get(HawkConfig.MPV_DECODE, "mediacodec-copy"));
                        MPV_INSTANCE = createMpv(appContext, render, decode);
                        sMpvInitialized = true;
                        sPrewarmed = true;
                        sPrewarmRender = render;
                        sPrewarmDecode = decode;
                        LOG.i("echo-mpv-prewarmed");
                    } catch (Throwable th) {
                        sMpvInitialized = false;
                        sPrewarmed = false;
                        LOG.i("echo-mpv-prewarm-error: " + th);
                    } finally {
                        sPrewarming = false;
                    }
                }
            }
        }, "mpv-prewarm").start();
    }

    private static MPV createMpv(Context context, String render, String decode) {
        MPV mpv = new MPV();
        mpv.create(context);
        File configDir = new File(context.getFilesDir(), "mpv");
        File cacheDir = new File(context.getCacheDir(), "mpv");
        //noinspection ResultOfMethodCallIgnored
        configDir.mkdirs();
        //noinspection ResultOfMethodCallIgnored
        cacheDir.mkdirs();
        optStatic(mpv, "config-dir", configDir.getAbsolutePath());
        optStatic(mpv, "gpu-shader-cache-dir", cacheDir.getAbsolutePath());
        optStatic(mpv, "icc-cache-dir", cacheDir.getAbsolutePath());
        optStatic(mpv, "vo", render);
        optStatic(mpv, "gpu-api", "opengl");
        optStatic(mpv, "gpu-context", "android");
        optStatic(mpv, "hwdec", decode);
        // 安卓6/7 无 AAudio，先试 aaudio 只会多一次失败探测；按系统版本排序。
        optStatic(mpv, "ao", Build.VERSION.SDK_INT >= 26
                ? "aaudio,audiotrack,opensles" : "audiotrack,opensles");
        optStatic(mpv, "cache", "yes");
        // 1.18 seek 回归修复：缓存恢复 1.14 的 20 秒/64MiB 全程档。
        // 1.15 起播小缓存（2 秒/16MiB，1.17 压到 0.5 秒/8MiB）后，
        // 出画虽快，但拖动时前方缓存只有小档填充量，seek 落在缓存外
        // 触发 Range 首字节等待，卡约 1 秒；1.14 出画慢但缓存已填满
        // 20 秒，拖动落在缓存内不卡。首帧收益靠 prepared 门槛/start
        // 定位/增强延后/小探测保留，cache-pause-initial=no +
        // demuxer-cache-wait=no 保证大缓存目标不挡首帧出画。
        optStatic(mpv, "cache-secs", "20");
        optStatic(mpv, "demuxer-max-bytes", "67108864"); // 64MiB
        optStatic(mpv, "demuxer-readahead-secs", "20");
        optStatic(mpv, "scale", "bilinear");
        optStatic(mpv, "cscale", "bilinear");
        optStatic(mpv, "dscale", "bilinear");
        // 画质增强默认全关：GPU 管线默认就轻量，不让 sigmoid/去色带/
        // 插帧等额外 pass 拖首帧；开增强时 EnhanceApplier 再挂链。
        optStatic(mpv, "sigmoid-upscaling", "no");
        optStatic(mpv, "correct-downscaling", "no");
        optStatic(mpv, "linear-downscaling", "no");
        optStatic(mpv, "deband", "no");
        optStatic(mpv, "interpolation", "no");
        // 画面先出不等音频时钟：display-desync 以显示刷新为准呈现首帧，
        // 音频独立跟随；video-sync=audio 时音频启动慢会拖住首帧上屏。
        // 运动补偿开启时 EnhanceApplier 会切 display-resample，关时恢复此值。
        optStatic(mpv, "video-sync", "display-desync");
        // hr-seek 不设置，恢复 1.14 默认精确 seek；1.15 的 hr-seek=no
        // 与 1.17 的 absolute+keyframes 均未消除拖动卡 1 秒，一并回退。
        optStatic(mpv, "sub-visibility", "no");
        optStatic(mpv, "sub-auto", "no");
        optStatic(mpv, "keep-open", "no");
        optStatic(mpv, "idle", "yes");
        optStatic(mpv, "force-window", "no");
        optStatic(mpv, "network-timeout", "30");
        // stream 层缓冲与探测同量级即可；大缓冲只会让首批数据多等填充。
        optStatic(mpv, "stream-buffer-size", "262144");
        optStatic(mpv, "cache-pause-initial", "no");
        // EXO 缓冲 0.5 秒即 READY 出画；mpv 默认 demuxer-cache-wait=yes
        // 会等 cache 填到目标才起播，是起播慢 EXO 数秒的时间线项之一。
        optStatic(mpv, "demuxer-cache-wait", "no");
        // 再缓冲恢复门槛保持 0：拖动 seek 后有数据立即续播。
        // 若按 EXO 再缓冲设 2.5 秒缓存才恢复，seek 会多等约 1 秒；
        // 防反复卡靠 prepared 后 20 秒/64MiB 大缓存满速填充。
        optStatic(mpv, "cache-pause-wait", "0");
        optStatic(mpv, "tls-verify", "no");
        optStatic(mpv, "demuxer-lavf-o", "extension_picky=0,allowed_extensions=ALL,allowed_segment_extensions=ALL,probesize=262144,analyzeduration=300000,fflags=+nobuffer,reconnect=1,reconnect_streamed=1,reconnect_delay_max=5");
        optStatic(mpv, "ytdl", "no");
        optStatic(mpv, "volume-max", "100");
        // 新内核（mpv-build Run #10，API23）：解复用独立线程，网络抖动不堵解码；
        // 其余参数保持 1.52 已验证值不变，画质/音效链属性均为标准选项。
        optStatic(mpv, "demuxer-thread", "yes");
        mpv.init();
        try {
            LOG.i("echo-mpv-version " + mpv.getPropertyString("mpv-version")
                    + " ffmpeg " + mpv.getPropertyString("ffmpeg-version"));
        } catch (Throwable ignored) {
        }
        return mpv;
    }

    private static void optStatic(MPV mpv, String name, String value) {
        int ret = mpv.setOptionString(name, value);
        if (ret < 0) LOG.i("echo-mpv-option-fail " + name + "=" + value + " ret=" + ret);
    }

    @Override
    public void initPlayer() {
        synchronized (MPV_LOCK) {
            sOwner = this;
        }
        mLastEnhanceSignature = null;
        final String render = validRender(Hawk.get(HawkConfig.MPV_RENDER, "gpu-next"));
        final String decode = validDecode(Hawk.get(HawkConfig.MPV_DECODE, "mediacodec-copy"));
        submit(new Runnable() {
            @Override
            public void run() {
                synchronized (MPV_LOCK) {
                try {
                    boolean reuse = sMpvInitialized && sPrewarmed
                            && render.equals(sPrewarmRender) && decode.equals(sPrewarmDecode);
                    if (!reuse) {
                        if (sMpvInitialized) {
                            try { MPV_INSTANCE.detachSurface(); } catch (Throwable ignored) {}
                            MPV_INSTANCE.destroy();
                            sMpvInitialized = false;
                        }
                        MPV_INSTANCE = createMpv(mAppContext, render, decode);
                        sMpvInitialized = true;
                    }
                    sPrewarmed = false;
                    MPV mpv = MPV_INSTANCE;
                    applyRuntimeProps(mpv);
                    Surface surface = mSurface;
                    if (surface != null && surface.isValid()) {
                        mpv.attachSurface(surface);
                        mSurfaceAttached = true;
                        if (mSurfaceWidth > 0 && mSurfaceHeight > 0) {
                            mpv.setPropertyString("android-surface-size",
                                    mSurfaceWidth + "x" + mSurfaceHeight);
                        }
                    }
                    LOG.i("echo-mpv-init vo=" + render + " hwdec=" + decode + " reuse=" + reuse);
                } catch (Throwable th) {
                    LOG.i("echo-mpv-init-error: " + th);
                    postError();
                }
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
        final int generation = mEnhanceGeneration;
        submit(new Runnable() {
            @Override
            public void run() {
                if (!sMpvInitialized) return;
                int outW = mSurfaceWidth > 0 ? mSurfaceWidth
                        : mAppContext.getResources().getDisplayMetrics().widthPixels;
                int outH = mSurfaceHeight > 0 ? mSurfaceHeight
                        : mAppContext.getResources().getDisplayMetrics().heightPixels;
                EnhanceSettings settings = EnhanceSettings.load();
                String expected = settings.signature()
                        + '@' + mVideoWidth + 'x' + mVideoHeight + '>' + outW + 'x' + outH;
                if (expected.equals(mLastEnhanceSignature)) return;
                if (!expected.equals(mLastEnhanceAttempt)) {
                    mLastEnhanceAttempt = expected;
                    mEnhanceRetryCount = 0;
                }
                // 增强全关（默认）且链从未挂过：整段跳过，零成本。
                // 链挂过（含部分挂载失败）必须走完整清除，不留残留。
                if (isEnhanceAllOff(settings) && !mEnhanceChainMounted) {
                    mLastEnhanceSignature = expected;
                    return;
                }
                if (!isEnhanceAllOff(settings)) mEnhanceChainMounted = true;
                // 开画质增强必须切回 mediacodec-copy（滤镜链前提）；
                // 直连状态下先切 copy 再挂链，关增强后保持 copy 到下次 load。
                if (!isPictureAllOff(settings) && mDirectHwdecActive) {
                    mDirectHwdecActive = false;
                    MPV_INSTANCE.setPropertyString("hwdec", "mediacodec-copy");
                    LOG.i("echo-mpv-hwdec-copy-for-picture");
                }
                String signature = EnhanceApplier.apply(mAppContext, MPV_INSTANCE,
                        mVideoWidth, mVideoHeight, mSurfaceWidth, mSurfaceHeight, mDurationMs);
                if (mAudioOnly) MPV_INSTANCE.setPropertyString("video-sync", "audio");
                if (signature != null) {
                    // 真成功才记签名；全关清除成功后链标记复位。
                    mLastEnhanceSignature = signature;
                    if (isEnhanceAllOff(settings)) mEnhanceChainMounted = false;
                    mEnhanceRetryCount = 0;
                    return;
                }
                // 失败不记签名，有界重试（最多 3 次，间隔递增）；
                // 切集代次变化后旧重试作废，不打到新集上。
                mLastEnhanceSignature = null;
                if (mEnhanceRetryCount < 3 && generation == mEnhanceGeneration
                        && !mReleased && !mStopped && !mTerminal) {
                    mEnhanceRetryCount++;
                    final long delay = 800L * mEnhanceRetryCount;
                    LOG.i("echo-enhance-retry " + mEnhanceRetryCount + " in " + delay + "ms");
                    mMainHandler.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (generation == mEnhanceGeneration
                                    && !mReleased && !mStopped && !mTerminal) {
                                applyEnhance();
                            }
                        }
                    }, delay);
                }
            }
        }, false);
    }

    /** 画质增强是否全关（音效不影响硬解直连，af 链与直连可共存）。 */
    private static boolean isPictureAllOff(EnhanceSettings s) {
        return !s.aiUpscale && "OFF".equals(s.deband)
                && ("0".equals(s.sharpness) || s.sharpness == null)
                && !s.sigmoid && "OFF".equals(s.anime4k)
                && "ORIGINAL".equals(s.colorPreset) && !s.memc;
    }

    /** 增强是否全关（只看生效字段，渲染模式/空间感等从属字段不算）。 */
    private static boolean isEnhanceAllOff(EnhanceSettings s) {
        return "OFF".equals(s.surroundLevel) && "OFF".equals(s.concertHallLevel)
                && "OFF".equals(s.reverbDelay) && "OFF".equals(s.echoDelay)
                && "OFF".equals(s.vocalBoost) && !s.volumeLeveling
                && s.volumeGainDb == 0 && "ORIGINAL".equals(s.preset)
                && !s.aiUpscale && "OFF".equals(s.deband)
                && ("0".equals(s.sharpness) || s.sharpness == null)
                && !s.sigmoid && "OFF".equals(s.anime4k)
                && "ORIGINAL".equals(s.colorPreset) && !s.memc;
    }

    // ------------------------------------------------------------------ 数据源/准备

    @Override
    public void setDataSource(String path, Map<String, String> headers) {
        mUrl = path;
        mHeaders = headers == null ? null : new HashMap<>(headers);
        mRetriedDemuxer = false;
        mRetriedProxy = false;
        mDirectRetried = false;
        mDirectFirst = false;
        mLoadUrl = path;
        mRetriedLocalReload = false;
        mProxyReloadCount = 0;
        mIdleSinceMs = 0;
        mLoadExecutedMs = 0;
        mStartAppliedInLoad = false;
        mStage = isLocalProxy(path) ? "本地代理" : "直连";
        mForceHls = shouldForceHls(path, mHeaders);
        mAudioOnly = isAudioUrl(path, mHeaders);
        mEncryptedFormat = isEncryptedUrl(path);
        mBigProbe = false;
        mRetriedProbe = false;
        mCachedTrackInfo = null;
        mTrackInfoAtMs = 0;
        preResolveDns(path);
        // 预建连保活：后台 DNS+TCP/TLS 握手暖连接，不发媒体请求、
        // 不增加网盘设备计数；正式拉流走连接池复用。
        com.github.tvbox.osc.util.Proxy.preconnect(path, mHeaders);
        // 直连 HLS 首帧前不预取分片：预取缓存直连路径用不上，还与直连
        // 抢同一 token/带宽（.png 伪装分片源实测拖慢首帧）。prepared
        // 出画后再多链预取叠加（onPreparedInternal），回落代理/seek
        // 重载仍可命中缓存。网盘单连接不动。
    }

    private boolean isOrdinaryHls() {
        return mForceHls && mUrl != null
                && (mUrl.startsWith("http://") || mUrl.startsWith("https://"))
                && !isLocalProxy(mUrl) && !isKnownNetdiskHost(mUrl);
    }

    private static boolean isKnownNetdiskHost(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains("quark.cn") || lower.contains("aliyundrive")
                || lower.contains("alipan") || lower.contains("115.com")
                || lower.contains("pan.baidu") || lower.contains("uc.cn")
                || lower.contains("xunlei") || lower.contains("123pan")
                || lower.contains("pikpak");
    }

    /** 音频扩展名识别（借鉴 EXO isAudioUri）：含 query 的地址先剥 query 再判后缀。 */
    static boolean isAudioUrl(String url, Map<String, String> headers) {
        if (headers != null) {
            String format = headers.get("TVBox-Format");
            if (format != null && format.trim().toLowerCase(Locale.ROOT).startsWith("audio")) return true;
        }
        String path = urlPathLower(url);
        return path.endsWith(".mp3") || path.endsWith(".flac") || path.endsWith(".m4a")
                || path.endsWith(".aac") || path.endsWith(".ogg") || path.endsWith(".wav")
                || path.endsWith(".opus") || path.endsWith(".amr") || path.endsWith(".mka")
                || path.endsWith(".weba") || path.endsWith(".ape") || path.endsWith(".wma");
    }

    /** 加密专有格式（酷我 mflac/QQ mgg/酷狗 kgm 等）：无密钥 ffmpeg/EXO 都解不了。 */
    static boolean isEncryptedUrl(String url) {
        String path = urlPathLower(url);
        return path.endsWith(".mflac") || path.endsWith(".mgg") || path.endsWith(".kgm")
                || path.endsWith(".kgma") || path.endsWith(".kwm") || path.endsWith(".ncm")
                || path.endsWith(".qmc") || path.endsWith(".qmcflac") || path.endsWith(".qmcogg");
    }

    private static String urlPathLower(String url) {
        if (url == null) return "";
        String lower = url.toLowerCase(Locale.ROOT);
        int query = lower.indexOf('?');
        if (query >= 0) lower = lower.substring(0, query);
        int hash = lower.indexOf('#');
        if (hash >= 0) lower = lower.substring(0, hash);
        return lower;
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
        mRebindReloadNeeded = false;
        mRebindGeneration++; // 切集作废旧的后台返回兜底检查
        mEnhanceGeneration++; // 切集作废旧的 600ms 延后挂载/重试任务
        mEnhanceRetryCount = 0;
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
        // 与 EXO 完全同链路：常规直链/HLS、网盘 spider 本地代理（夸克 kaiser）
        // 全部首选自有 OkHttp 代理取流（连接复用/代理规则/DNS/headers 对齐，
        // 单连接直通）。MPV ffmpeg 直连实测被限速/起播慢 EXO 数秒：
        // 直链 85Kbps vs EXO 11.4Mbps，夸克直连 kaiser 10 秒 vs EXO 3 秒。
        // HLS 由代理改写分片地址同样走 OkHttp；代理失败再回直连一次。
        boolean http = mUrl.startsWith("http://") || mUrl.startsWith("https://");
        if (mEncryptedFormat) {
            // 加密格式无密钥解不了，快速失败切 EXO/提示，不烧 12 秒超时。
            lastFailReason = "加密格式不支持（需蜘蛛解密）";
            LOG.i("echo-mpv-encrypted-format url=" + mUrl);
            postError();
            return;
        }
        if (mAudioOnly && http && !isLocalProxy(mUrl) && !isKnownNetdiskHost(mUrl)) {
            // 普通音频直连优先（借鉴 EXO OkHttp 直连+内容嗅探）；
            // 网盘/spider 本地代理仍走代理防限速。失败 idle 回落代理。
            mDirectFirst = true;
            mStage = "直连音频";
            loadCurrent();
            startPolling();
            return;
        }
        // 路由分开：普通 HLS（无鉴权头、非 spider 本地代理）不需要防限速，
        // 绕自有代理逐环改写列表/分片/密钥是串行等待主因，改为 MPV 直连
        // 优先（headers 完整透传），403/idle 无数据再快速回落代理。
        // 网盘/带鉴权/夸克 kaiser（本地代理）仍代理优先，单连接满速不动。
        // 1.21 放宽：普通网站 HLS 即使带 Cookie/Auth/x-* 也直连优先
        // （headers 完整透传），此前带鉴权头被判代理，普通站仍绕代理
        // 串行改写列表/分片，是 1.20 仍慢主因。仅网盘主机/spider
        // 本地代理（夸克 kaiser）保持代理优先单连接满速。
        // 1.48 回滚 1.44 代理优先：真机证明代理链路流量不起（几十~
        // 几百 Kbps）、选集从 1.23 的约 6 秒退步到 8-20 秒。恢复
        // 1.23 普通 HLS 直连优先，代理只作 idle/403 兜底，不再叠补丁。
        boolean ordinaryHls = http && mForceHls && !isLocalProxy(mUrl)
                && !isKnownNetdiskHost(mUrl);
        if (ordinaryHls) {
            // 1.51 画面优先：1.49/1.50 异步代理流量有了但很久不出
            // 画面、选集 10 多秒；1.48 直连 6-7 秒出画。主路径回
            // 直连出画，异步缓存只在 prepared 出画后后台预取
            // （onPreparedInternal），不挡首帧。代理只作 idle/403
            // 兜底，命中后台缓存。网盘不走此路。
            // 1.52 首播提速：详情预解析+首片已入缓存才走代理命中
            // 缓存出画；未命中保持 1.51 直连出画不挡首帧。
            if (com.github.tvbox.osc.util.Proxy.hasFirstSegmentCached(mUrl, mHeaders)
                    && retryViaLocalProxy()) {
                mStage = "缓存HLS";
                startPolling();
                return;
            }
            mDirectFirst = true;
            mStage = "直连HLS";
            loadCurrent();
            startPolling();
            return;
        }
        if ((http || hasAuthHeaders(mHeaders))
                && retryViaLocalProxy()) {
            startPolling();
            return;
        }
        loadCurrent();
        startPolling();
    }

    /** DNS 预解析：后台提前查主机名，正式拉流少等一次解析；不发媒体请求。 */
    private static void preResolveDns(final String url) {
        if (url == null || isLocalProxy(url)) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String host = new java.net.URL(url).getHost();
                    if (host != null && host.length() > 0) {
                        java.net.InetAddress.getAllByName(host);
                    }
                } catch (Throwable ignored) {}
            }
        }, "mpv-dns-pre").start();
    }

    static boolean isLocalProxy(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains("://127.0.0.1") || lower.contains("://localhost");
    }

    private void loadCurrent() {
        mIdleSinceMs = 0;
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
                    applyHeaders(mpv, headers, url != null && url.contains("proxy?go=live"));
                    // 缓存全程 20 秒/64MiB（1.14 档），load/seek/prepared
                    // 前后不再写缓存属性，避免属性变更扰动 demuxer 缓存。
                    // 续播位置用 mpv start 属性在 loadfile 时直接定位，
                    // 不再 prepared 后 seek 二次缓冲（EXO 也是准备前定位）。
                    long startMs = mPendingSeekMs >= 0 ? mPendingSeekMs : getStartPosition();
                    mStartAppliedInLoad = startMs > 0;
                    mpv.setPropertyString("start", startMs > 0
                            ? Double.toString(startMs / 1000d) : "none");
                    mpv.setPropertyString("demuxer-lavf-format", forceHls ? "hls" : "");
                    // HLS 起播先最低码率变体出画（对齐 EXO 自适应先低后高），
                    // prepared 后放开最高档；单变体列表无影响。
                    mpv.setPropertyString("hls-bitrate", forceHls ? "min" : "max");
                    // 探测统一最小化 256KB/0.3s（HLS 与直链一致，对齐 EXO
                    // 小探测 READY）；TS 的 PAT/PMT+首包远小于 256KB。
                    // 探测：视频小探测秒播；音频放大（大 ID3/封面标签可能超
                    // 256KB）；探测失败重试时放大到 2MB/2s 再试一次。
                    boolean bigProbe = mAudioOnly || mBigProbe;
                    mpv.setPropertyString("demuxer-lavf-o",
                            "extension_picky=0,allowed_extensions=ALL,allowed_segment_extensions=ALL,probesize="
                            + (bigProbe ? "2097152" : "262144")
                            + ",analyzeduration=" + (bigProbe ? "2000000" : "300000")
                            + ",fflags=+nobuffer,reconnect=1,reconnect_streamed=1,reconnect_delay_max=5");
                    // 纯音频以音频时钟为准；视频画面先出不等音频（display-desync）。
                    mpv.setPropertyString("video-sync", mAudioOnly ? "audio" : "display-desync");
                    // 硬解直连试验：用户选硬解且画质全关时 hwdec=mediacodec
                    // 绕过 copy 回拷对齐 EXO；开画质/软解重试/黑名单走原设置。
                    // 直连无画面推进由看门狗回 copy 重载并拉黑本进程。
                    String decode = validDecode(Hawk.get(HawkConfig.MPV_DECODE, "mediacodec-copy"));
                    boolean direct = !mAudioOnly && "mediacodec-copy".equals(decode)
                            && !sDirectHwdecBlacklisted && !mRetriedSoftDecode
                            && isPictureAllOff(EnhanceSettings.load());
                    mDirectHwdecActive = direct;
                    // 纯音频无视频轨，硬解用不上且看门狗可能误重载，直接关。
                    mpv.setPropertyString("hwdec", mAudioOnly ? "no"
                            : (direct ? "mediacodec"
                            : (mRetriedSoftDecode ? "no" : decode)));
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

    private boolean retryDirect() {
        if (mDirectRetried || mDirectFirst || !mRetriedProxy || mUrl == null) return false;
        // 代理只是慢（请求在途）时绝不回直连：直连 ffmpeg 是已验证的慢/限速链，
        // 回退只会更慢。只有代理真报错才回直连兜底。
        String proxyErr = com.github.tvbox.osc.util.Proxy.lastError;
        if (com.github.tvbox.osc.util.Proxy.pendingHeaders.get() > 0
                && (proxyErr == null || proxyErr.length() == 0)) return false;
        mDirectRetried = true;
        mLoadUrl = mUrl;
        mStage = "直连";
        mFirstPosSec = -1;
        mPrepareCapStartMs = System.currentTimeMillis();
        loadCurrent();
        return true;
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

    private void applyHeaders(MPV mpv, Map<String, String> headers, boolean viaOwnProxy) {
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
        // 无蜘蛛 UA 时对齐 EXO 的 okhttp UA（桌面 Chrome UA 可能被源站
        // 区别对待）；蜘蛛 UA 仍赢，网盘路径本就走 okhttp 不回归。
        mpv.setPropertyString("user-agent", TextUtils.isEmpty(userAgent) ? "okhttp/3.12.11" : userAgent);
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
                                snapshot = sOwner == MpvPlayer.this ? readSnapshot(mPrepared) : null;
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
            mMainHandler.postDelayed(this, mPrepared ? POLL_INTERVAL_MS : 30);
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
        boolean hasAudioTrack;
        int rotation = -1;
    }

    private Snapshot readSnapshot(boolean prepared) {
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
        s.idleActive = safeBoolean(mpv, "idle-active");
        s.hasPath = safeString(mpv, "path") != null;
        String aid = safeString(mpv, "aid");
        s.hasAudioTrack = aid != null && !"no".equals(aid) && aid.length() > 0;
        if (prepared) updateTrackInfoCache(mpv);
        // 起播前只读判定 prepared 必需项：每轮少 5 次 JNI 属性读，
        // 不与 demuxer 探测抢 mpv core 锁，prepared 感知更快。
        if (prepared) {
            s.paused = safeBoolean(mpv, "pause");
            s.pausedForCache = safeBoolean(mpv, "paused-for-cache");
            s.cacheBufferingState = safeInt(mpv, "cache-buffering-state");
            s.eof = safeBoolean(mpv, "eof-reached");
            s.rotation = safeInt(mpv, "video-params/rotate");
        }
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
            // 换集分辨率变化重挂增强（超分变体按新分辨率判定）；
            // 签名去重挡无变化重复调用，全关零成本。
            if (mPrepared) applyEnhance();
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
            // prepared 按证据（借鉴 EXO READY 不卡 duration）：视频有尺寸
            // 即出画；纯音频 pos 推进/cache/音频轨任一即出声，流式/VBR
            // MP3 duration 未知（00:00）也照样 prepared。
            boolean audioEvidence = s.width == 0 && s.hasPath
                    && (s.posSec > 0.05 || s.cacheTimeSec > 0
                    || (s.hasAudioTrack && s.posSec >= 0 && s.cacheTimeSec >= 0)
                    || (s.durationSec > 0 && (s.posSec >= 0 || s.cacheTimeSec > 0)));
            if ((s.width > 0 && s.height > 0 && (s.durationSec > 0 || s.hasPath))
                    || audioEvidence) {
                onPreparedInternal();
                return;
            }
            // idle 判定必须区分“慢”与“真失败”：代理请求已发出、响应头未回
            // （pendingHeaders>0）是上游冷启动慢（夸克 kaiser/网盘常见 3-8 秒），
            // EXO 这时就是等。此时重载=把已等的时间清零重来，之后再回直连慢链，
            // 正是 MPV 比 EXO 慢 5-8 秒的时间线。慢时只等（无进度超时 12 秒兜底）；
            // 请求已结束/报错且仍 idle 才是真失败，1 秒即重载兜底。
            boolean proxyPending = isLocalProxy(mLoadUrl)
                    && (com.github.tvbox.osc.util.Proxy.pendingHeaders.get() > 0
                    || com.github.tvbox.osc.util.Proxy.activeRequests.get() > 0);
            // EXO 启动期没有 idle 快失败：OkHttp 自动重试 + HLS 分片重试，慢就等。
            // 旧判定从 loadfile 时刻计时，load 后任意时刻闪现 idle（换分片/重定向/
            // 探测间隙）立刻误判，代理重载 1 次+回直连又立刻 idle 就弹失败切 EXO。
            // 改为 idle 连续持续才算数；代理真报错（403/404）才快判，无报错是慢，
            // 代理重载最多 3 次（对齐 EXO 内部重试）再回直连、最后才失败。
            boolean idleNow = s.idleActive && !s.hasPath && mLoadExecutedMs > 0;
            if (s.durationSec > 0 || s.cacheTimeSec > 0 || s.posSec > 0) {
                // 列表/首分片已有进度（duration/cache/pos 任一回报），
                // idle 计时清零，不因探测间隙误回落代理。
                mIdleSinceMs = 0;
            }
            if (idleNow) {
                if (mIdleSinceMs == 0) mIdleSinceMs = now;
            } else {
                mIdleSinceMs = 0;
            }
            String proxyErrNow = com.github.tvbox.osc.util.Proxy.lastError;
            boolean hardProxyErr = proxyErrNow != null && (proxyErrNow.contains("403")
                    || proxyErrNow.contains("404") || proxyErrNow.contains("410"));
            // 直连 HLS 宽限放宽到 4 秒：长列表（千级分片）下载+解析+首分片
            // 正常也可能超 1.2 秒，过早回落代理走改写串行链反而 10-20 秒；
            // 真 403/404 硬错误仍 800ms 快判回落，不烧等待。
            long idleGrace = hardProxyErr ? 800
                    : (mDirectFirst && mForceHls ? 4_000
                    : (isLocalProxy(mLoadUrl) || mDirectFirst ? 1_200 : 2_000));
            if (!proxyPending && idleNow && mIdleSinceMs > 0
                    && now - mIdleSinceMs > idleGrace
                    && now - Math.max(mPrepareStartMs, mLoadExecutedMs) > 1_000) {
                if (isLocalProxy(mLoadUrl) && !hardProxyErr && mProxyReloadCount < 3) {
                    mProxyReloadCount++;
                    mRetriedLocalReload = true;
                    mFirstPosSec = -1;
                    LOG.i("echo-mpv-idle-reload-local-proxy count=" + mProxyReloadCount);
                    loadCurrent();
                } else if (retryViaLocalProxy()) {
                    LOG.i("echo-mpv-idle-retry-proxy");
                } else if (com.github.tvbox.osc.util.Proxy.pendingHeaders.get() > 0
                        && !hardProxyErr) {
                    // 代理请求还在途只是慢，等它回来，绝不因此判失败
                    return;
                } else if (retryDirect()) {
                    LOG.i("echo-mpv-idle-retry-direct");
                } else if (!hardProxyErr && !mRetriedDemuxer && mForceHls && mUrl != null
                        && (mUrl.startsWith("http://") || mUrl.startsWith("https://"))) {
                    // 403/404 是鉴权/源站问题不是格式问题，翻转 demuxer 只烧一轮等待
                    mRetriedDemuxer = true;
                    mForceHls = false;
                    mFirstPosSec = -1;
                    LOG.i("echo-mpv-retry-demuxer forceHls=" + mForceHls);
                    loadCurrent();
                } else if (retryBigProbe()) {
                    LOG.i("echo-mpv-idle-retry-bigprobe");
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
                String timeoutProxyErr = com.github.tvbox.osc.util.Proxy.lastError;
                boolean timeoutHardErr = timeoutProxyErr != null
                        && (timeoutProxyErr.contains("403") || timeoutProxyErr.contains("404")
                        || timeoutProxyErr.contains("410"));
                if (!timeoutHardErr && !mRetriedDemuxer && mForceHls && mUrl != null
                        && (mUrl.startsWith("http://") || mUrl.startsWith("https://"))) {
                    mRetriedDemuxer = true;
                    mForceHls = false;
                    mFirstPosSec = -1;
                    LOG.i("echo-mpv-timeout-retry-nonhls url=" + mUrl);
                    loadCurrent();
                } else if (!retryViaLocalProxy() && !retryDirect() && !retryBigProbe()
                        && !retrySoftDecode(s)) {
                    failReason("无进度超时", s);
                    onErrorInternal();
                }
            }
            return;
        }

        // 已 prepared
        // 硬解直连看门狗：prepared 后 3 秒位置不推进（非暂停/非缓存等待）
        // 判定直连无画面，回 copy 重载并拉黑本进程，不锁死黑屏。
        if (mDirectHwdecActive && mPlayWhenReady && !s.pausedForCache
                && now - mPreparedAtMs > 3_000
                && s.posSec >= 0 && s.posSec <= mPreparedPosSec + 0.05) {
            sDirectHwdecBlacklisted = true;
            mDirectHwdecActive = false;
            mPrepared = false;
            mFirstPosSec = -1;
            mPendingSeekMs = mPositionMs > 0 ? mPositionMs : -1;
            mStage = mStage + "+直连回退";
            LOG.i("echo-mpv-direct-hwdec-fallback-copy pos=" + s.posSec);
            loadCurrent();
            return;
        }
        if (s.pausedForCache && !mBuffering) {
            mBuffering = true;
            // 缓冲不暂停预取，普通 HLS 多链叠加提速（网盘单连接不动）
            if (isOrdinaryHls()) {
                com.github.tvbox.osc.util.Proxy.prefetchAround(
                        mUrl, mHeaders, mPositionMs / 1000d, true);
            }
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
        if (mForceHls) {
            // 出画后放开最高码率变体，后续分片自动升档
            submit(new Runnable() {
                @Override public void run() {
                    if (sMpvInitialized) MPV_INSTANCE.setPropertyString("hls-bitrate", "max");
                }
            }, false);
        }
        // 播放后多链叠加：普通 HLS 直连出画后，后台预取当前位置后续
        // 分片进本地缓存（默认 2 路，慢/缓冲叠加 4 路），回落代理或
        // seek 重载直接命中。网盘单连接不动。
        if (isOrdinaryHls()) {
            com.github.tvbox.osc.util.Proxy.prefetchAround(
                    mUrl, mHeaders, mPositionMs / 1000d, false);
        }
        mPreparedAtMs = System.currentTimeMillis();
        mPreparedPosSec = mPositionMs / 1000d;
        long startPosition = mPendingSeekMs >= 0 ? mPendingSeekMs : getStartPosition();
        mPendingSeekMs = -1;
        if (!mStartAppliedInLoad && startPosition > 0
                && (mDurationMs <= 0 || startPosition < mDurationMs)) {
            seekInternal(startPosition);
        }
        markStartPositionApplied();
        LOG.i("echo-mpv-prepared " + mVideoWidth + "x" + mVideoHeight
                + " dur=" + mDurationMs + " startPos=" + startPosition);
        if (mPlayerEventListener != null) {
            mPlayerEventListener.onPrepared();
            mPlayerEventListener.onInfo(MEDIA_INFO_RENDERING_START, 0);
        }
        // 音效/画质滤镜延后 600ms 挂载，不与首帧解码/渲染抢管线；
        // 手动开增强仍生效（签名去重）。
        final int generation = mEnhanceGeneration;
        mMainHandler.postDelayed(new Runnable() {
            @Override public void run() {
                // 代次标记：600ms 内切集，旧任务作废，不以 0x0 提前挂链拖首帧
                if (generation == mEnhanceGeneration
                        && !mReleased && !mStopped && !mTerminal) applyEnhance();
            }
        }, 600);
    }

    /** 探测失败放大重试：小探测秒播优先，失败一次放大到 2MB/2s 再试。 */
    private boolean retryBigProbe() {
        if (mRetriedProbe || mAudioOnly) return false;
        mRetriedProbe = true;
        mBigProbe = true;
        mFirstPosSec = -1;
        mStage = mStage + "+大探测";
        loadCurrent();
        return true;
    }

    /** 读 mpv track-list 建 TrackInfo（轮询 executor 内调用，缓存 5 秒）。 */
    private void updateTrackInfoCache(MPV mpv) {
        long now = System.currentTimeMillis();
        if (mCachedTrackInfo != null && now - mTrackInfoAtMs < 5_000) return;
        mTrackInfoAtMs = now;
        try {
            int count = safeInt(mpv, "track-list/count");
            if (count <= 0) return;
            TrackInfo data = new TrackInfo();
            for (int i = 0; i < count; i++) {
                String prefix = "track-list/" + i + "/";
                String type = safeString(mpv, prefix + "type");
                if (type == null) continue;
                // 封面图是 albumart 视频轨，不算真视频，否则纯音频识别失败。
                if ("video".equals(type) && safeBoolean(mpv, prefix + "albumart")) continue;
                TrackInfoBean bean = new TrackInfoBean();
                bean.trackId = safeInt(mpv, prefix + "id");
                bean.index = i;
                bean.language = safeString(mpv, prefix + "lang");
                String codec = safeString(mpv, prefix + "codec");
                String title = safeString(mpv, prefix + "title");
                bean.selected = safeBoolean(mpv, prefix + "selected");
                String label = "audio".equals(type) ? "音轨"
                        : "video".equals(type) ? "视轨" : "字幕";
                int ordinal = "audio".equals(type) ? data.getAudio().size() + 1
                        : "video".equals(type) ? data.getVideo().size() + 1
                        : data.getSubtitle().size() + 1;
                bean.name = label + ordinal
                        + (codec != null ? " " + codec : "")
                        + (title != null && title.length() > 0 ? " " + title : "");
                if ("audio".equals(type)) data.addAudio(bean);
                else if ("video".equals(type)) data.addVideo(bean);
                else if ("sub".equals(type)) data.addSubtitle(bean);
            }
            mCachedTrackInfo = data;
        } catch (Throwable ignored) {
        }
    }

    /** 上层音乐会话/音轨 UI 用；未 prepared 或无轨返回空 TrackInfo。 */
    public TrackInfo getTrackInfo() {
        TrackInfo cached = mCachedTrackInfo;
        return cached != null ? cached : new TrackInfo();
    }

    /** 有时长/缓存但无画面：多半硬解/vo 出问题（4K60），软解重试一次。 */
    private boolean retrySoftDecode(Snapshot s) {
        // 直连状态下无画面：先回 copy 重载（拉黑直连），不直接降软解。
        if (mDirectHwdecActive && s.durationSec > 0) {
            sDirectHwdecBlacklisted = true;
            mDirectHwdecActive = false;
            mFirstPosSec = -1;
            mStage = mStage + "+直连回退";
            LOG.i("echo-mpv-direct-hwdec-fallback-copy-prepared");
            loadCurrent();
            return true;
        }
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
        mRebindReloadNeeded = false;
        mRebindGeneration++;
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
        mRebindReloadNeeded = false;
        mRebindGeneration++;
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
        // 远处 seek：目标分片+后续片多链预取进缓存，解析缓存复用，
        // 不再等列表定位+分片首字节串行。seek 命令本身不变。
        if (isOrdinaryHls()) {
            com.github.tvbox.osc.util.Proxy.prefetchAround(
                    mUrl, mHeaders, Math.max(0, timeMs) / 1000d, true);
        }
        mPositionMs = Math.max(0, timeMs);
        submit(new Runnable() {
            @Override
            public void run() {
                if (sMpvInitialized) {
                    // seek 路径与 1.14 完全一致：只发 absolute seek，
                    // 不写任何缓存属性。
                    MPV_INSTANCE.command(new String[]{
                            "seek", Double.toString(Math.max(0, timeMs) / 1000d),
                            "absolute"});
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
                            sPrewarmed = false;
                            sOwner = null;
                        }
                    }
                    // 销毁完成后后台再预热，下次点播/下一集直接 loadfile
                    prewarm(mAppContext);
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
        if (mSurface == surface && (surface == null || mSurfaceAttached)) {
            // 同一 Surface 已绑但后台返回标记还在（尺寸当时为 0 未消费）：
            // setDisplay 后续带尺寸调用时补走重绑 reload。
            if (surface != null && mRebindReloadNeeded
                    && mSurfaceWidth > 0 && mSurfaceHeight > 0) {
                scheduleRebindReload(surface);
            }
            return;
        }
        mSurface = surface;
        if (surface == null) {
            mSurfaceAttached = false;
            // v1.53 清尺寸 + v1.54 标记：切后台 Surface 销毁走
            // setDisplay(null)->setSurface(null)。清零让回前台判定尺寸
            // 变化；但真机 1.53 仍冻帧——写回的是同一个尺寸字符串，
            // mpv 侧去重不重配 vo，hwdec=mediacodec 直连还连着已销毁
            // 的旧 Surface，新帧送进死 Surface，有声冻帧。窗口/PiP
            // 正常是因为 Surface 没销毁、尺寸真变触发重配。
            // 故播放中 detach 置标记，回前台重绑时 video-reload。
            if (mPrepared && !mAudioOnly && !mStopped && !mTerminal) {
                mRebindReloadNeeded = true;
                mRebindGeneration++;
            }
            mSurfaceWidth = 0;
            mSurfaceHeight = 0;
        }
        final Surface target = surface;
        submit(new Runnable() {
            @Override
            public void run() {
                if (!sMpvInitialized) return;
                if (target != null && target.isValid()) {
                    MPV_INSTANCE.attachSurface(target);
                    if (mSurface == target) mSurfaceAttached = true;
                    // 首播/PiP/翻转（无标记）：恢复 1.23 路径，attach 后
                    // 不写 android-surface-size，尺寸只由 setDisplay 的
                    // sizeChanged 分支写入，避免 vo 重配黑屏/起播变慢。
                    // 后台返回（有标记且尺寸已知）：attach 后写尺寸 +
                    // video-reload，强制 vo/硬解重配到新 Surface，
                    // 不重载文件、不丢位置、不重新缓冲。
                    if (mRebindReloadNeeded && mPrepared && !mAudioOnly
                            && mSurfaceWidth > 0 && mSurfaceHeight > 0) {
                        mRebindReloadNeeded = false;
                        final int generation = ++mRebindGeneration;
                        MPV_INSTANCE.setPropertyString("android-surface-size",
                                mSurfaceWidth + "x" + mSurfaceHeight);
                        MPV_INSTANCE.command(new String[]{"video-reload"});
                        LOG.i("echo-mpv-rebind-video-reload direct="
                                + mDirectHwdecActive);
                        scheduleRebindFallback(generation);
                    }
                } else {
                    MPV_INSTANCE.detachSurface();
                    // 目标当时无效不算已绑：保留 mSurface，下次 setDisplay 同一对象会重试 attach。
                    mSurfaceAttached = false;
                }
            }
        }, false);
    }

    /** 尺寸后到时补发后台返回 reload（executor 串行，attach 已完成）。 */
    private void scheduleRebindReload(final Surface target) {
        submit(new Runnable() {
            @Override
            public void run() {
                if (!sMpvInitialized || mSurface != target
                        || !mRebindReloadNeeded || !mPrepared || mAudioOnly
                        || mSurfaceWidth <= 0 || mSurfaceHeight <= 0) return;
                mRebindReloadNeeded = false;
                final int generation = ++mRebindGeneration;
                MPV_INSTANCE.setPropertyString("android-surface-size",
                        mSurfaceWidth + "x" + mSurfaceHeight);
                MPV_INSTANCE.command(new String[]{"video-reload"});
                LOG.i("echo-mpv-rebind-video-reload-late direct="
                        + mDirectHwdecActive);
                scheduleRebindFallback(generation);
            }
        }, false);
    }

    /**
     * 后台返回兜底：video-reload 后 2 秒查帧号。estimated-frame-number
     * 由视频时间戳推算，解码冻住时帧号不动而音频位置照走；位置推进
     * 超 0.5 秒且帧号几乎不动（或帧号读不到无法验证）判定仍冻帧，
     * 直连切 mediacodec-copy 再 video-reload（copy 经 vo 渲染到新
     * Surface，不依赖旧直连 Surface）；已是 copy 则再 reload 一次。
     * 暂停/缓冲等待不判，切集/再次切后台由代次作废。
     */
    private void scheduleRebindFallback(final int generation) {
        scheduleRebindFallback(generation,
                safePropertyInt("estimated-frame-number"), mPositionMs, 0);
    }

    private void scheduleRebindFallback(final int generation,
            final Integer frame0, final long pos0, final int retries) {
        mMainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (generation != mRebindGeneration || mReleased || mStopped
                        || mTerminal || !mPrepared || mAudioOnly
                        || !mSurfaceAttached || mRebindReloadNeeded) return;
                // 暂停/缓冲时帧号本就不动：延后复查（上限约 30 秒），
                // 恢复播放后仍能兜底，不误切 copy。
                if ((!mPlayWhenReady || mPausedCached) && retries < 15) {
                    scheduleRebindFallback(generation, frame0, pos0,
                            retries + 1);
                    return;
                }
                if (!mPlayWhenReady || mPausedCached) return;
                submit(new Runnable() {
                    @Override
                    public void run() {
                        if (!sMpvInitialized
                                || generation != mRebindGeneration) return;
                        Integer frame1 = safePropertyInt(
                                "estimated-frame-number");
                        long posAdvance = mPositionMs - pos0;
                        boolean frameStuck = frame0 == null || frame1 == null
                                || frame1 - frame0 < 5;
                        if (posAdvance <= 500 || !frameStuck) {
                            LOG.i("echo-mpv-rebind-ok frame=" + frame0
                                    + "->" + frame1 + " posAdv=" + posAdvance);
                            return;
                        }
                        if (mDirectHwdecActive) {
                            mDirectHwdecActive = false;
                            MPV_INSTANCE.setPropertyString("hwdec",
                                    "mediacodec-copy");
                            LOG.i("echo-mpv-rebind-fallback-copy frame="
                                    + frame0 + "->" + frame1
                                    + " posAdv=" + posAdvance);
                        } else {
                            LOG.i("echo-mpv-rebind-fallback-reload frame="
                                    + frame0 + "->" + frame1
                                    + " posAdv=" + posAdvance);
                        }
                        if (mSurfaceWidth > 0 && mSurfaceHeight > 0) {
                            MPV_INSTANCE.setPropertyString(
                                    "android-surface-size",
                                    mSurfaceWidth + "x" + mSurfaceHeight);
                        }
                        MPV_INSTANCE.command(new String[]{"video-reload"});
                    }
                }, false);
            }
        }, 2000);
    }

    private Integer safePropertyInt(String name) {
        try {
            return sMpvInitialized ? MPV_INSTANCE.getPropertyInt(name) : null;
        } catch (Throwable ignored) {
            return null;
        }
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
            // 恢复 1.23 路径：尺寸变化只写 android-surface-size，绝不
            // detach->attach 同一 Surface。已出画后摘绑会把硬解/vo 的
            // Surface 摘掉，同对象 reattach 恢复不了，造成 MPV 没画面
            // 只有声音（1.42 真机）。PiP 双向/翻转靠尺寸写入重绘。
            submit(new Runnable() {
                @Override
                public void run() {
                    if (sMpvInitialized) {
                        MPV_INSTANCE.setPropertyString("android-surface-size", size);
                    }
                }
            }, false);
            // 输出尺寸变化（预览进全屏）重挂增强变体；签名去重，
            // 全关零成本，未 prepared 不提前挂链拖首帧。
            if (mPrepared) applyEnhance();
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
