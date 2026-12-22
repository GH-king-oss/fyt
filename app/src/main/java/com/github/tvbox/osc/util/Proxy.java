package com.github.tvbox.osc.util;
import com.github.catvod.crawler.SpiderDebug;
import com.github.tvbox.osc.server.ControlManager;
import com.github.tvbox.osc.util.parser.SuperParse;

import java.io.FilterInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.orhanobut.hawk.Hawk;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class Proxy {
    public static volatile String lastError = "";
    // 已发出、响应头未回的代理请求数：>0 说明上游在冷启动（慢），不是失败。
    // MpvPlayer 的 idle 判定据此区分“慢”与“真失败”，慢时绝不重载/回直连，
    // 否则 1 秒误杀重载 + 回直连慢链，起播比 EXO 慢 5-8 秒。
    public static final java.util.concurrent.atomic.AtomicInteger pendingHeaders =
            new java.util.concurrent.atomic.AtomicInteger(0);
    // 代理请求全程计数（含响应体下载/列表改写）：pendingHeaders 只到响应头，
    // 千级列表体+改写+首分片体期间为 0，idle 误判重载回直连慢链（20 秒）。
    public static final java.util.concurrent.atomic.AtomicInteger activeRequests =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private static final java.util.Set<String> sSegInFlight =
            java.util.Collections.newSetFromMap(
                    new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    private static final Pattern URI_ATTR = Pattern.compile("URI=\"([^\"]+)\"");

    // 首段缓存复用：详情预览/上次播放已下载的媒体头部（最多 1MiB）留在
    // 本地，同一地址再次从头请求（重进/重载/seek 回开头）时先喂缓存、
    // 再单连接 Range 续传，不重新等夸克/CDN 首字节。不新增并行连接，
    // 不触发网盘设备计数；任何异常都回落普通单连接直通。
    private static final int HEAD_CACHE_MAX = 4 * 1024 * 1024; // 2.05 统一 4MB（用户定：资源占用小效果优先）
    private static final long HEAD_CACHE_TTL_MS = 10 * 60 * 1000L;
    private static volatile HeadCache sHeadCache;
    // 2.05 网盘命中率埋点计数（logcat fyt-ttff）
    private static final java.util.concurrent.atomic.AtomicLong sNdTrigger =
            new java.util.concurrent.atomic.AtomicLong(0);
    private static final java.util.concurrent.atomic.AtomicLong sNdComplete =
            new java.util.concurrent.atomic.AtomicLong(0);
    private static final java.util.concurrent.atomic.AtomicLong sNdHit =
            new java.util.concurrent.atomic.AtomicLong(0);
    private static final java.util.concurrent.atomic.AtomicLong sNdMiss =
            new java.util.concurrent.atomic.AtomicLong(0);
    private static void ndLog(String event, long bytes) {
        long hit = sNdHit.get(), miss = sNdMiss.get();
        long rate = (hit + miss) > 0 ? hit * 100 / (hit + miss) : 0;
        android.util.Log.i("fyt-ttff", "netdisk_" + event + " bytes=" + bytes
                + " trigger=" + sNdTrigger.get() + " complete=" + sNdComplete.get()
                + " hit=" + hit + " miss=" + miss + " hit_rate=" + rate + "%");
    }
    // 2.05 大分片自适应拆分：默认不开，单连接速度持续低于码率 1.2 倍
    // （连续 2 片实测）才临时启用 5 分钟；403/429 立刻降单路冷却。
    private static volatile long sAdaptiveSplitUntilMs;
    private static final java.util.concurrent.atomic.AtomicInteger sSlowSegStreak =
            new java.util.concurrent.atomic.AtomicInteger(0);

    // HLS 分片预取缓存（借鉴 AiTV #348 已验证参数）：预取最多 2 路并发、
    // 前 6 个分片进共享缓存，播放列表本身不缓存供播放（只解析发现分片），
    // 缓存失败/未命中回单连接直通。仅普通站 HLS，网盘单连接不动、
    // 不触发设备计数。分片缓存上限 32MiB，单分片上限 8MiB，10 分钟过期。
    private static final int SEG_CACHE_MAX_BYTES = 32 * 1024 * 1024;
    private static final int SEG_MAX_BYTES = 8 * 1024 * 1024;
    private static final int SEG_PREFETCH_COUNT = 6;
    private static final LinkedHashMap<String, byte[]> sSegCache =
            new LinkedHashMap<String, byte[]>(32, 0.75f, true);
    private static int sSegCacheBytes;
    private static final java.util.Map<String, Long> sSegCacheTime =
            new HashMap<String, Long>();
    // 缓冲/慢速时不暂停预取，改为多链叠加：默认 2 路，分片拉取慢
    // （>2.5 秒）自动叠加到 4 路；CDN 403/429 限速自动降回 1 路冷却
    // 60 秒。首分片/当前播放分片优先入队。网盘不走此路径，单连接不动。
    private static volatile int sSegLimit = 2;
    private static final java.util.concurrent.atomic.AtomicInteger sSegActive =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private static volatile long sSegCooldownUntilMs;
    // 选集/新列表代次：旧集预取任务作废，不与新集首片抢带宽/连接。
    private static final java.util.concurrent.atomic.AtomicInteger sPrefetchGen =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private static final ExecutorService sSegPool =
            Executors.newFixedThreadPool(12, new ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "hls-seg-prefetch");
                    t.setDaemon(true);
                    return t;
                }
            });
    private static volatile String sLastPrefetchUrl;
    private static volatile long sLastPrefetchMs;
    // 播放列表解析缓存：附近集/附近位置靠分片缓存秒播，远处 seek/远集
    // 慢在重新解析列表+定位分片。解析结果（分片地址+时长）缓存复用，
    // seek 时按目标位置直接算出目标分片多链预取。最多 8 个列表。
    private static class PlaylistCache {
        final List<String> segUrls;
        final List<Double> durations;
        final long timeMs;
        final boolean hasKey;
        final double avgDuration;
        // 2.02 清单原文+基准地址：代理命中直接改写直喂，不再网络重拉清单。
        volatile String content;
        volatile String baseUrl;
        PlaylistCache(List<String> segUrls, List<Double> durations,
                      boolean hasKey) {
            this.segUrls = segUrls;
            this.durations = durations;
            this.timeMs = System.currentTimeMillis();
            this.hasKey = hasKey;
            double sum = 0;
            for (Double d : durations) sum += d == null ? 0 : d;
            this.avgDuration = durations.isEmpty() ? 0 : sum / durations.size();
        }
    }
    // 2.01 首片头部驻留：详情预取首片前 1.5MB 进内存（不等整片下完），
    // 点击命中先喂本地头部再 Range 续传，网络等待≈0。key=分片缓存键。
    private static final int SEG_HEAD_BYTES = 1536 * 1024;
    private static final LinkedHashMap<String, HeadCache> sSegHeadCache =
            new LinkedHashMap<String, HeadCache>(8, 0.75f, true);
    private static final LinkedHashMap<String, PlaylistCache> sPlaylistCache =
            new LinkedHashMap<String, PlaylistCache>(16, 0.75f, true);
    // 2.02 头部预取独占优先：头部在途时整片预取等待，不抢带宽。
    private static final java.util.concurrent.atomic.AtomicInteger sHeadInFlight =
            new java.util.concurrent.atomic.AtomicInteger(0);
    // 2.02 落点分片标记：首播/换集=清单首片，seek=prefetchAround 目标片。
    private static volatile String sLandingSegKey;
    private static volatile long sLandingSegMs;

    /** 2.02 命中键归一化：剥离签名类参数（每次解析都变），保留业务参数
     *  （如 xfyvideo data 是集数身份，剥了会串集）。 */
    static String normalizeUrl(String url) {
        if (url == null) return "";
        try {
            int hash = url.indexOf('#');
            if (hash >= 0) url = url.substring(0, hash);
            int q = url.indexOf('?');
            if (q < 0) return url;
            String base = url.substring(0, q);
            String[] pairs = url.substring(q + 1).split("&");
            StringBuilder keep = new StringBuilder();
            for (String pair : pairs) {
                if (pair.length() == 0) continue;
                int eq = pair.indexOf('=');
                String k = (eq >= 0 ? pair.substring(0, eq) : pair).toLowerCase();
                if (k.equals("auth_key") || k.equals("authkey") || k.equals("token")
                        || k.equals("sign") || k.equals("signature") || k.equals("sig")
                        || k.equals("expires") || k.equals("expire") || k.equals("e")
                        || k.equals("t") || k.equals("timestamp") || k.equals("ts")
                        || k.equals("key") || k.equals("wssecret") || k.equals("wstime")
                        || k.equals("txsecret") || k.equals("txtime")
                        || k.equals("hdnts") || k.equals("hdnea")) continue;
                if (keep.length() > 0) keep.append('&');
                keep.append(pair);
            }
            return keep.length() == 0 ? base : base + "?" + keep;
        } catch (Throwable th) {
            return url;
        }
    }

    static boolean isNetdiskUrl(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase();
        return lower.contains("quark.cn") || lower.contains("aliyundrive")
                || lower.contains("alipan") || lower.contains("115.com")
                || lower.contains("pan.baidu") || lower.contains("uc.cn")
                || lower.contains("xunlei") || lower.contains("123pan")
                || lower.contains("pikpak") || lower.contains("127.0.0.1")
                || lower.contains("localhost");
    }

    /** 2.03 下线落点多路拆分：真机 A/B 开启首帧 3-4s/选集 4s，
     * 慢于关闭 2.5s/2s（全量强制代理+同步首块+并发抢带宽）。
     * 代码保留不启用（不删文件），统一直连优先单一起播入口。 */
    public static boolean landingSplitEnabled() {
        // 2.06 恢复恒 false（legacy_split=0）：用户已下线拆分，
        // 2.05 自适应复活易误触发，撤销。代码保留不启用。
        return false;
    }

    // 2.08 行为定版（2.03 基础，提速暂停）：三开关 UI 已去掉。
    // 普通站秒播预取常开（真机 1 秒）；网盘首块预取下线不启用
    // （真机开 2.5-4s 慢于关 2s，单请求直通最优，代码保留）；
    // 网盘探测压缩定版常开。旧 Hawk 值不再读取。
    public static boolean fastPrefetchEnabled() { return true; }
    public static boolean netdiskHeadEnabled() { return false; }
    public static boolean netdiskProbeEnabled() { return true; }

    // 2.04 网盘首块预取：严格单连接、同时只 1 个在途。焦点停留时
    // 单连接 Range 拉首块（≤2MiB）进既有首段缓存，点击播放时
    // tryHeadCache 先喂内存头部再单连接续传（点击接管）；切走调用
    // cancelNetdiskHeadPrefetch 立即取消释放连接，绝不与前台起播
    // 抢网盘并发名额。不动 Go 多线程/单连接代理本体，无多路并发。
    private static final java.util.concurrent.atomic.AtomicInteger sNetdiskHeadGen =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private static volatile Call sNetdiskHeadCall;
    private static volatile String sNetdiskHeadKey;

    /** 2.05 开关关：取消在途预取并清除首段缓存，A/B 干净退回基线。 */
    public static void clearNetdiskHeadCache() {
        cancelNetdiskHeadPrefetch();
        sHeadCache = null;
        ndLog("cache_cleared", 0);
    }

    public static void cancelNetdiskHeadPrefetch() {
        sNetdiskHeadGen.incrementAndGet();
        Call c = sNetdiskHeadCall;
        sNetdiskHeadCall = null;
        sNetdiskHeadKey = null;
        if (c != null) { try { c.cancel(); } catch (Throwable ignored) {} }
    }

    public static void prefetchNetdiskHead(final String url,
                                           final Map<String, String> headers) {
        if (url == null || !netdiskHeadEnabled()) return;
        String lower = url.toLowerCase();
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return;
        if (lower.contains(".m3u8")) return; // 网盘大文件直链/spider代理
        final Map<String, String> params = headersToParams(headers);
        final String key = headCacheKey(url, params);
        HeadCache cur = sHeadCache;
        if (cur != null && key.equals(cur.key)
                && cur.data.length >= 512 * 1024
                && System.currentTimeMillis() - cur.timeMs < HEAD_CACHE_TTL_MS) return;
        if (key.equals(sNetdiskHeadKey) && sNetdiskHeadCall != null) return;
        cancelNetdiskHeadPrefetch(); // 只留 1 个在途
        sNdTrigger.incrementAndGet();
        ndLog("prefetch_trigger", 0);
        final int gen = sNetdiskHeadGen.get();
        sNetdiskHeadKey = key;
        preconnect(url, headers); // DNS/TCP/TLS 预热，不发文件请求
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                Response response = null;
                try {
                    Map<String, String> p = new HashMap<>(params);
                    p.put("Range", "bytes=0-" + (HEAD_CACHE_MAX - 1));
                    p.remove("range");
                    Call call = OkGoHelper.ItvClient.newCall(buildRequest(url, p));
                    sNetdiskHeadCall = call;
                    response = call.execute();
                    if (gen != sNetdiskHeadGen.get()) return;
                    int code = response.code();
                    if (code == 401 || code == 403 || code == 410) {
                        // 2.06 预取鉴权失败不清已有好缓存（签名可能
                        // 先过期），起播侧失败再失效重解析。
                        ndLog("prefetch_auth_fail_keep_cache", code);
                        return;
                    }
                    if ((code != 206 && code != 200) || response.body() == null) return;
                    long total = totalLength(response);
                    InputStream in = response.body().byteStream();
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    int published = 0;
                    while (out.size() < HEAD_CACHE_MAX
                            && (n = in.read(buf, 0,
                                    Math.min(buf.length, HEAD_CACHE_MAX - out.size()))) > 0) {
                        if (gen != sNetdiskHeadGen.get()) return; // 切走取消
                        out.write(buf, 0, n);
                        // 2.05 增量发布：每多 128KB 就更新首段缓存，
                        // 点击时已有多少用多少，不等读满 4MB。
                        if (out.size() >= 64 * 1024
                                && out.size() - published >= 128 * 1024
                                && gen == sNetdiskHeadGen.get()) {
                            published = out.size();
                            sHeadCache = new HeadCache(key, out.toByteArray(), total);
                        }
                    }
                    if (out.size() >= 64 * 1024 && gen == sNetdiskHeadGen.get()) {
                        sHeadCache = new HeadCache(key, out.toByteArray(), total);
                        sNdComplete.incrementAndGet();
                        ndLog("prefetch_complete", out.size());
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (response != null) {
                        try { response.close(); } catch (Throwable ignored) {}
                    }
                    if (gen == sNetdiskHeadGen.get()) {
                        sNetdiskHeadCall = null;
                        sNetdiskHeadKey = null;
                    }
                }
            }
        }, "netdisk-head-prefetch");
        t.setDaemon(true);
        t.start();
    }

    private static void markLanding(String segUrl) {
        if (segUrl == null) return;
        sLandingSegKey = normalizeUrl(segUrl);
        sLandingSegMs = System.currentTimeMillis();
    }

    private static class HeadCache {
        final String key;
        final byte[] data;
        final long total;
        final long timeMs;
        HeadCache(String key, byte[] data, long total) {
            this.key = key;
            this.data = data;
            this.total = total;
            this.timeMs = System.currentTimeMillis();
        }
    }

    private static String headCacheKey(String url, Map<String, String> params) {
        // 2.05 key 归一化：只按 host+path 匹配，剥全部 query（签名参数
        // 每次解析都变），UA/Cookie 不入 key。本地 spider 代理地址的
        // 身份在 query 的 url 参数里，先解出内层地址再取 path，
        // 否则不同集同 path 会串缓存。
        String target = url == null ? "" : url;
        try {
            String lower = target.toLowerCase();
            if (lower.contains("127.0.0.1") || lower.contains("localhost")) {
                int q = target.indexOf('?');
                if (q >= 0) {
                    for (String pair : target.substring(q + 1).split("&")) {
                        int eq = pair.indexOf('=');
                        if (eq > 0 && pair.substring(0, eq).equalsIgnoreCase("url")) {
                            String inner = URLDecoder.decode(
                                    pair.substring(eq + 1), "UTF-8");
                            // 内层可能双重编码，再解一层若仍是编码形态
                            if (!inner.toLowerCase().startsWith("http")) {
                                inner = URLDecoder.decode(inner, "UTF-8");
                            }
                            if (inner.toLowerCase().startsWith("http")) target = inner;
                            break;
                        }
                    }
                }
            }
            URI uri = new URI(target);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            if (host.length() > 0 && path.length() > 1) {
                // 2.06 文件身份：非签名 query 参数排序哈希入 key，
                // 防同 path 不同文件串缓存；签名类参数剥离。
                String q = uri.getRawQuery();
                if (q == null || q.length() == 0) return host + path;
                java.util.TreeSet<String> ids = new java.util.TreeSet<>();
                for (String pair : q.split("&")) {
                    int eq = pair.indexOf('=');
                    String k = (eq > 0 ? pair.substring(0, eq) : pair).toLowerCase();
                    if (k.contains("sign") || k.contains("token")
                            || k.contains("auth") || k.equals("expires")
                            || k.equals("expire") || k.equals("key")
                            || k.contains("timestamp") || k.equals("t")
                            || k.contains("policy") || k.contains("signature")) continue;
                    ids.add(pair);
                }
                if (ids.isEmpty()) return host + path;
                return host + path + "|" + ids.toString().hashCode();
            }
        } catch (Throwable ignored) {}
        String base = target;
        int hash = base.indexOf('#');
        if (hash >= 0) base = base.substring(0, hash);
        int q = base.indexOf('?');
        if (q >= 0) base = base.substring(0, q);
        return base;
    }

    private static boolean isOpenRangeFromStart(Map<String, String> params) {
        String r = params.get("Range");
        if (r == null) r = params.get("range");
        if (r == null || r.trim().length() == 0) return true;
        return "bytes=0-".equals(r.trim().toLowerCase());
    }

    /**
     * 预建连保活：后台做 DNS（走用户所选 DNS）+ TCP/TLS 握手暖连接，
     * 不发任何 HTTP/媒体请求，不增加网盘设备计数。正式拉流仍走
     * ItvClient 连接池（6 条保活 5 分钟）单连接直通。
     */
    private static final java.util.concurrent.ConcurrentHashMap<String, Long>
            sPreconnectHosts = new java.util.concurrent.ConcurrentHashMap<>();
    public static void preconnect(final String url, final Map<String, String> headers) {
        if (url == null) return;
        final String lower = url.toLowerCase();
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return;
        // 2.07 撤 HEAD 预热（可能 302 换 host/被计数/抢配额），
        // 只留裸 socket DNS/TCP/TLS 预热，不发 HTTP 请求。
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                java.net.Socket socket = null;
                try {
                    URI uri = new URI(url);
                    String host = uri.getHost();
                    if (host == null || host.length() == 0) return;
                    boolean https = "https".equalsIgnoreCase(uri.getScheme());
                    int port = uri.getPort() > 0 ? uri.getPort() : (https ? 443 : 80);
                    java.net.InetAddress addr = null;
                    try {
                        String dnsIp = OkGoHelper.selectedDnsIp();
                        if (dnsIp != null && dnsIp.length() > 0) {
                            java.util.List<java.net.InetAddress> list =
                                    OkGoHelper.plainDnsLookup(dnsIp, host);
                            if (list != null && !list.isEmpty()) addr = list.get(0);
                        }
                    } catch (Throwable ignored) {}
                    if (addr == null) addr = java.net.InetAddress.getByName(host);
                    socket = new java.net.Socket();
                    socket.connect(new java.net.InetSocketAddress(addr, port), 3000);
                    if (https) {
                        javax.net.ssl.SSLSocketFactory factory =
                                (javax.net.ssl.SSLSocketFactory)
                                        javax.net.ssl.SSLSocketFactory.getDefault();
                        javax.net.ssl.SSLSocket ssl = (javax.net.ssl.SSLSocket)
                                factory.createSocket(socket, host, port, true);
                        ssl.setSoTimeout(3000);
                        ssl.startHandshake();
                        ssl.close();
                        socket = null;
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (socket != null) {
                        try { socket.close(); } catch (Throwable ignored) {}
                    }
                }
            }
        }, "proxy-preconnect");
        t.setDaemon(true);
        t.start();
    }

    private static String segCacheKey(String url, Map<String, String> params) {
        String ua = params == null ? null : params.get("ua");
        if (ua == null && params != null) ua = params.get("user-agent");
        if (ua == null && params != null) ua = params.get("User-Agent");
        return normalizeUrl(url) + "|" + (ua == null ? "" : ua.hashCode());
    }

    private static synchronized byte[] segCacheGet(String key) {
        Long t = sSegCacheTime.get(key);
        if (t == null || System.currentTimeMillis() - t > HEAD_CACHE_TTL_MS) {
            byte[] old = sSegCache.remove(key);
            if (old != null) sSegCacheBytes -= old.length;
            sSegCacheTime.remove(key);
            return null;
        }
        return sSegCache.get(key);
    }

    private static synchronized void segCachePut(String key, byte[] data) {
        if (data == null || data.length == 0 || data.length > SEG_MAX_BYTES) return;
        byte[] old = sSegCache.put(key, data);
        sSegCacheBytes += data.length - (old == null ? 0 : old.length);
        sSegCacheTime.put(key, System.currentTimeMillis());
        while (sSegCacheBytes > SEG_CACHE_MAX_BYTES && !sSegCache.isEmpty()) {
            Map.Entry<String, byte[]> eldest =
                    sSegCache.entrySet().iterator().next();
            sSegCacheBytes -= eldest.getValue().length;
            sSegCache.remove(eldest.getKey());
            sSegCacheTime.remove(eldest.getKey());
        }
    }

    private static Map<String, String> headersToParams(Map<String, String> headers) {
        Map<String, String> params = new HashMap<>();
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey() == null || e.getValue() == null) continue;
                params.put(e.getKey(), e.getValue());
                String lk = e.getKey().toLowerCase();
                if (lk.equals("user-agent")) params.put("ua", e.getValue());
            }
        }
        return params;
    }

    /** 详情预取普通 HLS：解析列表/子列表/密钥，预取前 6 分片（2 路）。 */
    public static void prefetchHls(final String url, Map<String, String> headers) {
        if (url == null || !fastPrefetchEnabled()) return; // 2.04 秒播开关关走串行
        long now = System.currentTimeMillis();
        if (normalizeUrl(url).equals(sLastPrefetchUrl) && now - sLastPrefetchMs < 30_000) return;
        sLastPrefetchUrl = normalizeUrl(url);
        sLastPrefetchMs = now;
        preconnect(url, headers);
        fetchAndPrefetch(url, headersToParams(headers), 0);
    }

    /** 详情预取是否已把首片入缓存：命中才走代理喂缓存，未命中直连出画。 */
    public static boolean hasFirstSegmentCached(String url,
                                                Map<String, String> headers) {
        if (url == null || !fastPrefetchEnabled()) return false;
        // 详情预取无 headers、播放可能带 UA，缓存键 UA 部分不一致，
        // 按 URL 前缀扫描匹配，避免预取了却命不中。
        PlaylistCache cached = null;
        synchronized (sPlaylistCache) {
            for (Map.Entry<String, PlaylistCache> e : sPlaylistCache.entrySet()) {
                if (e.getKey().startsWith(normalizeUrl(url) + "|")) { cached = e.getValue(); break; }
            }
        }
        if (cached == null || cached.segUrls.isEmpty()
                || System.currentTimeMillis() - cached.timeMs >= HEAD_CACHE_TTL_MS) {
            return false;
        }
        String first = cached.segUrls.get(0);
        synchronized (Proxy.class) {
            for (String k : sSegCache.keySet()) {
                if (k.startsWith(normalizeUrl(first) + "|")) return true;
            }
            for (Map.Entry<String, HeadCache> e : sSegHeadCache.entrySet()) {
                if (e.getKey().startsWith(normalizeUrl(first) + "|")
                        && e.getValue().data.length >= 512 * 1024
                        && System.currentTimeMillis() - e.getValue().timeMs < HEAD_CACHE_TTL_MS) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * AES-128 加密 + 大分片（平均 >=10 秒）HLS 判定（详情预解析缓存）。
     * 这类源分片 4-9MB、源站连接易中途断流，mpv ffmpeg 直连拿到
     * 截断分片后 AES 解密出垃圾帧，硬解直连整屏绿紫花屏且流量
     * 近乎停滞（meilinvps 源真机+桌面探测实证：HEVC Main 8bit
     * 普通编码、分片首帧 IDR、桌面解密数据完好）。改走本地 OkHttp
     * 代理（EXO 同链路）：连接复用、分片缓存、截断以错误上抛而非
     * 静默喂垃圾帧。普通未加密/小分片源不命中，直连优先不变。
     * 预解析未完成时返回 false，保持原直连路径不挡首帧。
     */
    public static boolean isAesLargeSegmentHls(String url,
                                               Map<String, String> headers) {
        if (url == null) return false;
        PlaylistCache cached = null;
        synchronized (sPlaylistCache) {
            for (Map.Entry<String, PlaylistCache> e : sPlaylistCache.entrySet()) {
                if (e.getKey().startsWith(normalizeUrl(url) + "|")) { cached = e.getValue(); break; }
            }
        }
        return cached != null && cached.hasKey && cached.avgDuration >= 10d
                && System.currentTimeMillis() - cached.timeMs < HEAD_CACHE_TTL_MS;
    }

    /**
     * 目标位置多链预取：seek 到远处/远集时，按解析缓存算出目标分片，
     * 预取目标片+后续 5 片；解析缓存未命中先后台解析再预取。
     * 直连播放时预取进本地缓存，缓冲回落代理/seek 重载直接命中；
     * 播放后多链叠加加速，缓冲不暂停预取。
     */
    public static void prefetchAround(final String url,
                                      Map<String, String> headers,
                                      final double positionSec,
                                      boolean boost) {
        if (url == null) return;
        // 1.48 随 HLS 路由回滚 1.23：直连出画后多链预取叠加恢复
        // （默认 2 路，缓冲/慢速叠加 4 路），选集/seek 命中本地缓存。
        if (boost && System.currentTimeMillis() >= sSegCooldownUntilMs) {
            sSegLimit = Math.max(sSegLimit, 4); // 缓冲最多叠 4 路：实测 6/12 路聚合不稳定且触发限速
        }
        final Map<String, String> params = headersToParams(headers);
        PlaylistCache cached;
        synchronized (sPlaylistCache) {
            cached = sPlaylistCache.get(segCacheKey(url, params));
        }
        if (cached != null
                && System.currentTimeMillis() - cached.timeMs < HEAD_CACHE_TTL_MS) {
            // 2.02 seek/缓冲落点标记，供落点拆分判定。
            int idx = 0; double acc = 0;
            for (int i = 0; i < cached.durations.size(); i++) {
                double d = cached.durations.get(i);
                if (positionSec < acc + d) { idx = i; break; }
                acc += d; idx = i;
            }
            if (idx < cached.segUrls.size()) markLanding(cached.segUrls.get(idx));
            enqueueAround(cached, params, positionSec);
            return;
        }
        fetchAndPrefetch(url, params, positionSec);
    }

    private static void fetchAndPrefetch(final String url,
                                         final Map<String, String> params,
                                         final double positionSec) {
        fetchAndPrefetch(url, params, positionSec, true);
    }

    private static void fetchAndPrefetch(final String url,
                                         final Map<String, String> params,
                                         final double positionSec,
                                         final boolean fetchSegments) {
        sSegPool.execute(new Runnable() {
            @Override public void run() {
                try {
                    String content = fetchText(url, params);
                    if (content != null) {
                        prefetchFromPlaylist(content, url, params, 0,
                                segCacheKey(url, params), positionSec,
                                fetchSegments);
                    }
                } catch (Throwable ignored) {}
            }
        });
    }

    private static void enqueueAround(PlaylistCache cache,
                                      final Map<String, String> params,
                                      double positionSec) {
        enqueueAround(cache, params, positionSec, false);
    }

    private static void enqueueAround(PlaylistCache cache,
                                      final Map<String, String> params,
                                      double positionSec,
                                      boolean skipFirst) {
        int index = 0;
        double acc = 0;
        for (int i = 0; i < cache.durations.size(); i++) {
            double d = cache.durations.get(i);
            if (positionSec < acc + d) { index = i; break; }
            acc += d;
            index = i;
        }
        if (index < cache.segUrls.size()) markLanding(cache.segUrls.get(index));
        int end = Math.min(cache.segUrls.size(), index + SEG_PREFETCH_COUNT);
        // 首片由 MPV 流式请求边下边喂出画，预取绝不整段占住首片，
        // 否则播放等预取/重复下载同片，流量有了却不出画。
        // 2.05 大分片（平均>=10s）：下一片也只预取头部提前驻留，
        // 20 秒一片窗口充足，换片无缝且不整片抢带宽；普通小分片
        // 保持落点头部+后续整片不变，普通站 1 秒不退步。
        final boolean largeSeg = cache.avgDuration >= 10d;
        // 2.08 大分片：只预取落点/下一片/下下片头部驻留换片无缝，
        // 更远分片不再整片（4-9MB）预取抢带宽，播放流式拉取。
        if (largeSeg) end = Math.min(end, index + 3);
        for (int i = skipFirst ? index + 1 : index; i < end; i++) {
            final String segUrl = cache.segUrls.get(i);
            if (segCacheGet(segCacheKey(segUrl, params)) != null) continue;
            final int gen = sPrefetchGen.get();
            final boolean headOnly = (i == index) || largeSeg;
            final double segDur = i < cache.durations.size()
                    && cache.durations.get(i) != null ? cache.durations.get(i) : 0;
            sSegPool.execute(new Runnable() {
                @Override public void run() {
                    if (headOnly) fetchSegmentHead(segUrl, params, gen);
                    else fetchSegment(segUrl, params, gen, segDur);
                }
            });
        }
        if (index < cache.segUrls.size()) {
            preconnect(cache.segUrls.get(index), params);
        }
    }

    private static String fetchText(String url, Map<String, String> params) {
        try (Response response = OkGoHelper.ItvClient
                .newCall(buildRequest(url, params)).execute()) {
            if (!response.isSuccessful() || response.body() == null) return null;
            return response.body().string();
        } catch (Throwable th) {
            return null;
        }
    }

    private static String resolveUrl(String base, String uri) {
        try {
            uri = uri.trim();
            if (uri.startsWith("http://") || uri.startsWith("https://")) return uri;
            return new URI(base.trim()).resolve(uri).toString();
        } catch (Throwable th) {
            return null;
        }
    }

    private static void prefetchFromPlaylist(String content, String baseUrl,
                                             final Map<String, String> params,
                                             final int depth,
                                             final String playlistKey,
                                             final double positionSec) {
        prefetchFromPlaylist(content, baseUrl, params, depth, playlistKey,
                positionSec, true);
    }

    private static void prefetchFromPlaylist(String content, String baseUrl,
                                             final Map<String, String> params,
                                             final int depth,
                                             final String playlistKey,
                                             final double positionSec,
                                             final boolean fetchSegments) {
        prefetchFromPlaylist(content, baseUrl, params, depth, playlistKey,
                positionSec, fetchSegments, false);
    }

    private static void prefetchFromPlaylist(String content, String baseUrl,
                                             final Map<String, String> params,
                                             final int depth,
                                             final String playlistKey,
                                             final double positionSec,
                                             final boolean fetchSegments,
                                             final boolean skipFirst) {
        if (content == null || depth > 1) return;
        String[] lines = content.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        String variantUrl = null;
        long variantBandwidth = Long.MAX_VALUE;
        boolean nextIsVariant = false;
        long pendingBandwidth = Long.MAX_VALUE;
        double pendingDuration = 0;
        final List<String> segUrls = new ArrayList<>();
        final List<Double> durations = new ArrayList<>();
        final List<String> auxUrls = new ArrayList<>();
        boolean hasKey = false;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.length() == 0) continue;
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                nextIsVariant = true;
                pendingBandwidth = Long.MAX_VALUE;
                Matcher m = Pattern.compile("BANDWIDTH=(\\d+)").matcher(line);
                if (m.find()) {
                    try { pendingBandwidth = Long.parseLong(m.group(1)); }
                    catch (Throwable ignored) {}
                }
                continue;
            }
            if (line.startsWith("#EXTINF:")) {
                try {
                    String v = line.substring(8);
                    int comma = v.indexOf(',');
                    pendingDuration = Double.parseDouble(
                            (comma >= 0 ? v.substring(0, comma) : v).trim());
                } catch (Throwable ignored) { pendingDuration = 0; }
                continue;
            }
            if (line.startsWith("#")) {
                if (line.startsWith("#EXT-X-KEY")) hasKey = true;
                Matcher m = URI_ATTR.matcher(line);
                while (m.find()) {
                    String u = resolveUrl(baseUrl, m.group(1));
                    if (u != null && auxUrls.size() < 4) {
                        auxUrls.add(u); // 密钥/初始化段同样预取
                    }
                }
                continue;
            }
            String resolved = resolveUrl(baseUrl, line);
            if (resolved == null) { nextIsVariant = false; continue; }
            if (nextIsVariant || isM3u8Url(line)) {
                if (pendingBandwidth <= variantBandwidth) {
                    variantBandwidth = pendingBandwidth;
                    variantUrl = resolved;
                }
            } else {
                segUrls.add(resolved);
                durations.add(pendingDuration > 0 ? pendingDuration : 6d);
            }
            nextIsVariant = false;
            pendingBandwidth = Long.MAX_VALUE;
            pendingDuration = 0;
        }
        if (variantUrl != null && segUrls.isEmpty()) {
            final String child = variantUrl;
            sSegPool.execute(new Runnable() {
                @Override public void run() {
                    String c = fetchText(child, params);
                    if (c != null) {
                        prefetchFromPlaylist(c, child, params, depth + 1,
                                playlistKey, positionSec, fetchSegments, skipFirst);
                    }
                }
            });
            return;
        }
        if (segUrls.isEmpty()) return;
        PlaylistCache cache = new PlaylistCache(segUrls, durations, hasKey);
        cache.content = content;
        cache.baseUrl = baseUrl;
        synchronized (sPlaylistCache) {
            sPlaylistCache.put(playlistKey, cache);
            while (sPlaylistCache.size() > 8) {
                String eldest = sPlaylistCache.keySet().iterator().next();
                sPlaylistCache.remove(eldest);
            }
        }
        if (!fetchSegments) return; // 只建解析缓存，首分片由 itv 优先单路预取
        for (final String auxUrl : auxUrls) {
            if (segCacheGet(segCacheKey(auxUrl, params)) != null) continue;
            sSegPool.execute(new Runnable() {
                @Override public void run() { fetchSegment(auxUrl, params); }
            });
        }
        enqueueAround(cache, params, positionSec, skipFirst);
    }

    private static void fetchSegment(String url, Map<String, String> params) {
        fetchSegment(url, params, sPrefetchGen.get());
    }

    private static void fetchSegment(String url, Map<String, String> params, int gen) {
        fetchSegment(url, params, gen, 0);
    }

    private static void fetchSegment(String url, Map<String, String> params, int gen,
                                     double durationSec) {
        if (gen != sPrefetchGen.get()) return; // 旧集预取作废
        final String flightKey = segCacheKey(url, params);
        if (!sSegInFlight.add(flightKey)) return; // 同分片只下一次，防重复抢带宽
        try {
            fetchSegmentInternal(url, params, gen, durationSec);
        } finally {
            sSegInFlight.remove(flightKey);
        }
    }

    /** 首片头部预取：流式读满 1.5MB 即驻留内存，不等整片；整片更小则整片入缓存。 */
    private static void fetchSegmentHead(String url, Map<String, String> params, int gen) {
        if (gen != sPrefetchGen.get()) return;
        final String flightKey = segCacheKey(url, params);
        synchronized (Proxy.class) {
            HeadCache hc = sSegHeadCache.get(flightKey);
            if (hc != null && hc.data.length >= SEG_HEAD_BYTES) return;
        }
        if (!sSegInFlight.add(flightKey)) return;
        sHeadInFlight.incrementAndGet();
        try {
            Map<String, String> p = new HashMap<>(params);
            p.put("Range", "bytes=0-" + (SEG_HEAD_BYTES - 1));
            try (Response response = OkGoHelper.ItvClient
                    .newCall(buildRequest(url, p)).execute()) {
                int code = response.code();
                if (code == 403 || code == 429) {
                    sSegLimit = 1;
                    sSegCooldownUntilMs = System.currentTimeMillis() + 60_000;
                    return;
                }
                if (!response.isSuccessful() || response.body() == null) return;
                long total = totalLength(response);
                InputStream in = response.body().byteStream();
                ByteArrayOutputStream collect = new ByteArrayOutputStream();
                byte[] buf = new byte[64 * 1024];
                int n;
                int published = 0;
                while (collect.size() < SEG_HEAD_BYTES
                        && (n = in.read(buf, 0, Math.min(buf.length,
                                SEG_HEAD_BYTES - collect.size()))) >= 0) {
                    if (n == 0) continue;
                    collect.write(buf, 0, n);
                    if (gen != sPrefetchGen.get()) return;
                    // 2.05 头部增量发布：每 128KB 更新，下一片/落点
                    // 提前可命中，不等 1.5MB 读满。
                    if (collect.size() >= 256 * 1024
                            && collect.size() - published >= 128 * 1024) {
                        published = collect.size();
                        synchronized (Proxy.class) {
                            sSegHeadCache.put(flightKey, new HeadCache(
                                    flightKey, collect.toByteArray(), total));
                            while (sSegHeadCache.size() > 6) {
                                String eldest = sSegHeadCache.keySet().iterator().next();
                                sSegHeadCache.remove(eldest);
                            }
                        }
                    }
                }
                byte[] data = collect.toByteArray();
                if (data.length == 0) return;
                if (total > 0 && data.length >= total) {
                    segCachePut(flightKey, data);
                } else {
                    synchronized (Proxy.class) {
                        sSegHeadCache.put(flightKey,
                                new HeadCache(flightKey, data, total));
                        while (sSegHeadCache.size() > 6) {
                            String eldest = sSegHeadCache.keySet().iterator().next();
                            sSegHeadCache.remove(eldest);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            sHeadInFlight.decrementAndGet();
            sSegInFlight.remove(flightKey);
        }
    }

    private static void fetchSegmentInternal(String url, Map<String, String> params, int gen,
                                             double durationSec) {
        // 2.02 头部独占优先：首片头部在途时整片预取等它完成（最多 3 秒），
        // 不与头部抢带宽拖慢首帧命中。
        long headWaitStart = System.currentTimeMillis();
        while (sHeadInFlight.get() > 0
                && System.currentTimeMillis() - headWaitStart < 3000) {
            if (gen != sPrefetchGen.get()) return;
            try { Thread.sleep(50); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        // 自适应路数闸门：慢时叠加到 4 路，限速冷却时只留 1 路。
        while (true) {
            if (gen != sPrefetchGen.get()) return;
            int limit = System.currentTimeMillis() < sSegCooldownUntilMs
                    ? 1 : Math.min(sSegLimit, 4);
            int active = sSegActive.get();
            if (active < limit
                    && sSegActive.compareAndSet(active, active + 1)) break;
            try { Thread.sleep(100); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        long startMs = System.currentTimeMillis();
        try (Response response = OkGoHelper.ItvClient
                .newCall(buildRequest(url, params)).execute()) {
            int code = response.code();
            if (code == 403 || code == 429) {
                sSegLimit = 1;
                sSegCooldownUntilMs = System.currentTimeMillis() + 60_000;
                return;
            }
            if (!response.isSuccessful() || response.body() == null) return;
            long len = response.body().contentLength();
            if (len > SEG_MAX_BYTES) return;
            byte[] data = response.body().bytes();
            // 2.08 加密大分片完整性：声明长度与实际不符=截断，
            // 绝不入缓存喂垃圾帧（花屏根源），重试一次仍截断放弃，
            // 播放侧流式请求/错误上抛，不静默花屏。
            if (len > 0 && data.length != len) {
                data = null;
                try (Response retry = OkGoHelper.ItvClient
                        .newCall(buildRequest(url, params)).execute()) {
                    if (retry.isSuccessful() && retry.body() != null) {
                        byte[] d2 = retry.body().bytes();
                        if (d2.length == len) data = d2;
                    }
                } catch (Throwable ignored) {}
                if (data == null) return;
            }
            if (data.length == 0) return;
            segCachePut(segCacheKey(url, params), data);
            // 自适应智能叠加：实测单片吞吐，涨叠 2→4→6→12，跌退回。
            // 桌面实测单连接约 8Mbps 限速、并发聚合波动大，路数不写死。
            long costMs = Math.max(1, System.currentTimeMillis() - startMs);
            double mbps = data.length * 8d / costMs / 1000d;
            // 2.05 自适应拆分判定：单连接速度持续低于码率 1.2 倍
            // （连续 2 片）才临时启用拆分 5 分钟，默认不开。
            if (durationSec > 0 && data.length > 0) {
                double bitrateMbps = data.length * 8d / durationSec / 1000000d;
                if (mbps < bitrateMbps * 1.2) {
                    if (sSlowSegStreak.incrementAndGet() >= 2
                            && System.currentTimeMillis() >= sSegCooldownUntilMs) {
                        sAdaptiveSplitUntilMs = System.currentTimeMillis() + 5 * 60_000;
                        android.util.Log.i("fyt-ttff", "adaptive_split_on speed="
                                + mbps + "Mbps bitrate=" + bitrateMbps + "Mbps");
                    }
                } else {
                    sSlowSegStreak.set(0);
                }
            }
            if (System.currentTimeMillis() >= sSegCooldownUntilMs) {
                // 稳定优先：实测冲 6/12 路聚合暴涨后被限速跌到几百K，
                // 路数封顶 4，涨只到 3，跌退回 2，不再追峰值流量。
                if (mbps >= 6 && sSegLimit < 3) {
                    sSegLimit = 3;
                } else if (mbps < 2 && sSegLimit > 2) {
                    sSegLimit = 2;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            sSegActive.decrementAndGet();
        }
    }

    /** 只预取小体积密钥/初始化段；首分片由 MPV 流式请求边下边喂。 */
    private static void prefetchKeyOnly(String content, String baseUrl,
                                        Map<String, String> params) {
        try {
            if (content == null || content.contains("#EXT-X-STREAM-INF")) return;
            java.util.List<String> aux = new ArrayList<>();
            for (String raw : content.replace("\r\n", "\n").split("\n")) {
                String line = raw.trim();
                if (line.startsWith("#EXT-X-KEY") || line.startsWith("#EXT-X-MAP")) {
                    Matcher m = URI_ATTR.matcher(line);
                    if (m.find()) {
                        String u = resolveUrl(baseUrl, m.group(1));
                        if (u != null && aux.size() < 4) aux.add(u);
                    }
                }
            }
            final Map<String, String> p = new HashMap<>(params);
            for (final String auxUrl : aux) {
                if (segCacheGet(segCacheKey(auxUrl, p)) == null) {
                    sSegPool.execute(new Runnable() {
                        @Override public void run() { fetchSegment(auxUrl, p); }
                    });
                }
            }
        } catch (Throwable ignored) {}
    }

    private static Object[] trySegCache(String type, String url,
                                        Map<String, String> params) {
        String key = segCacheKey(url, params);
        byte[] data = segCacheGet(key);
        if (data == null) {
            // 详情预取无 headers 与播放 UA 键不一致时按 URL 前缀命中。
            synchronized (Proxy.class) {
                for (Map.Entry<String, byte[]> e : sSegCache.entrySet()) {
                    if (e.getKey().startsWith(normalizeUrl(url) + "|")) { data = e.getValue(); break; }
                }
            }
        }
        // 流式优先：分片还在预取整段下载时绝不等它下完（store-forward
        // 阻塞首字节，EXO 是边下边播）。缓存未命中立刻返回，MPV 自己
        // 流式请求边下边喂；预取只服务后续分片命中。
        if (data == null) return null;
        String range = params.get("Range");
        if (range == null) range = params.get("range");
        int start = 0;
        int end = data.length - 1;
        boolean partial = false;
        if (range != null && range.trim().length() > 0) {
            String r = range.trim().toLowerCase();
            if (!r.startsWith("bytes=") || r.contains(",")) return null;
            String spec = r.substring(6).trim();
            int dash = spec.indexOf('-');
            if (dash <= 0) return null;
            try {
                start = Integer.parseInt(spec.substring(0, dash).trim());
                String e = spec.substring(dash + 1).trim();
                if (e.length() > 0) end = Integer.parseInt(e);
            } catch (Throwable th) {
                return null;
            }
            if (start < 0 || start >= data.length) return null;
            end = Math.min(end, data.length - 1);
            if (end < start) return null;
            partial = true;
        }
        Object[] result = new Object[4];
        result[0] = partial ? 206 : 200;
        result[1] = "key".equals(type) ? "application/octet-stream" : "video/mp2t";
        result[2] = new ByteArrayInputStream(data, start, end - start + 1);
        LinkedHashMap<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Length", String.valueOf(end - start + 1));
        headers.put("Accept-Ranges", "bytes");
        if (partial) {
            headers.put("Content-Range",
                    "bytes " + start + "-" + end + "/" + data.length);
        }
        result[3] = headers;
        lastError = "";
        return result;
    }

    /** 2.02 首片头部命中非阻塞直喂：立刻返回内存头部流，续传请求在
     *  头部读完时才异步发起拼接，不等续传 TTFB 堵首帧。续传失败重试
     *  一次，仍失败抛错由 mpv 重载/回落（头部已喂无法回落普通请求）。 */
    private static Object[] trySegHeadCache(OkHttpClient client, String url,
                                            Map<String, String> params) {
        HeadCache cache = null;
        synchronized (Proxy.class) {
            for (Map.Entry<String, HeadCache> e : sSegHeadCache.entrySet()) {
                if (e.getKey().startsWith(normalizeUrl(url) + "|")) { cache = e.getValue(); break; }
            }
        }
        if (cache == null || cache.data.length < 256 * 1024) return null; // 2.05 增量头部 256KB 起命中
        if (System.currentTimeMillis() - cache.timeMs > HEAD_CACHE_TTL_MS) return null;
        final HeadCache hc = cache;
        final Map<String, String> p = new HashMap<>(params);
        // 2.06 续传真并行 + 计数恢复：命中瞬间后台线程立刻发续传
        // 请求，与头部喂食重叠；流从返回起计入 activeRequests，
        // 关闭/EOF 才减，idle 判定不误重载。
        activeRequests.incrementAndGet();
        InputStream lazy = new InputStream() {
            private volatile InputStream in;
            private volatile Response resp;
            private volatile boolean opened;
            private volatile IOException openError;
            private volatile boolean counted = true;
            private final java.util.concurrent.CountDownLatch openLatch =
                    new java.util.concurrent.CountDownLatch(1);
            {
                Thread ot = new Thread(new Runnable() {
                    @Override public void run() {
                        try { open(); }
                        catch (IOException e) { openError = e; }
                        finally { openLatch.countDown(); }
                    }
                }, "netdisk-continuation");
                ot.setDaemon(true);
                ot.start();
            }
            private void uncount() {
                if (counted) {
                    counted = false;
                    activeRequests.decrementAndGet();
                }
            }
            private InputStream awaitIn() throws IOException {
                try { openLatch.await(); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted");
                }
                if (openError != null) throw openError;
                return in;
            }
            private void open() throws IOException {
                if (opened) return;
                opened = true;
                IOException last = null;
                for (int attempt = 0; attempt < 2; attempt++) {
                    Map<String, String> pp = new HashMap<>(p);
                    pp.put("Range", "bytes=" + hc.data.length + "-");
                    pp.remove("range");
                    try {
                        resp = executeRequest(client, buildRequest(url, pp));
                        String cr = resp.header("Content-Range");
                        if (resp.code() == 206 && resp.body() != null && cr != null
                                && cr.trim().toLowerCase()
                                        .startsWith("bytes " + hc.data.length + "-")) {
                            in = new ResponseInputStream(resp);
                            return;
                        }
                        if (resp.code() == 403 || resp.code() == 429) {
                            sSegLimit = 1;
                            sSegCooldownUntilMs = System.currentTimeMillis() + 60_000;
                        }
                        last = new IOException("head continuation HTTP " + resp.code());
                        resp.close(); resp = null;
                    } catch (IOException e) {
                        last = e;
                        if (resp != null) { try { resp.close(); } catch (Throwable ignored) {} resp = null; }
                    }
                }
                throw last != null ? last : new IOException("head continuation failed");
            }
            @Override public int read() throws IOException {
                int r = awaitIn().read();
                if (r < 0) uncount();
                return r;
            }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                int r = awaitIn().read(b, off, len);
                if (r < 0) uncount();
                return r;
            }
            @Override public void close() throws IOException {
                try {
                    if (in != null) in.close();
                    else if (resp != null) resp.close();
                } finally { uncount(); }
            }
        };
        Object[] result = new Object[4];
        result[0] = 200;
        result[1] = "video/mp2t";
        result[2] = new java.io.SequenceInputStream(
                new ByteArrayInputStream(hc.data), lazy);
        LinkedHashMap<String, String> headers = new LinkedHashMap<>();
        if (hc.total > 0) headers.put("Content-Length", String.valueOf(hc.total));
        headers.put("Accept-Ranges", "bytes");
        result[3] = headers;
        lastError = "";
        // 预建连暖续传主机，头部播放期间握手先完成。
        preconnect(url, p);
        return result;
    }

    /** 2.02 落点首片多路 Range 拆分：首块 256KB 同步拿到即喂（首帧不
     *  额外等待），剩余拆 3 路并发（合计 4 路），首块优先顺序拼接。
     *  仅普通站落点分片、开关开启、非冷却期；403/429 降单路冷却，
     *  任一分块失败重试一次后单连接续传兜底，不中断播放。 */
    private static Object[] tryLandingSplit(OkHttpClient client, String url,
                                            Map<String, String> params) {
        if (!landingSplitEnabled()) return null;
        if (isNetdiskUrl(url)) return null;
        if (System.currentTimeMillis() < sSegCooldownUntilMs) return null;
        String landing = sLandingSegKey;
        if (landing == null || !landing.equals(normalizeUrl(url))) return null;
        if (System.currentTimeMillis() - sLandingSegMs > 60_000) return null;
        String range = params.get("Range");
        if (range == null) range = params.get("range");
        if (range != null && range.trim().length() > 0
                && !"bytes=0-".equals(range.trim().toLowerCase())) return null;
        final int FIRST = 256 * 1024;
        Response first = null;
        try {
            Map<String, String> p = new HashMap<>(params);
            p.put("Range", "bytes=0-" + (FIRST - 1));
            p.remove("range");
            first = executeRequest(client, buildRequest(url, p));
            int code = first.code();
            if (code == 403 || code == 429) {
                sSegLimit = 1;
                sSegCooldownUntilMs = System.currentTimeMillis() + 60_000;
                first.close();
                return null; // 回落普通单路
            }
            if (code != 206 || first.body() == null) {
                // 不支持 Range：整段响应直接用，不浪费已拉数据。
                if (code == 200 && first.body() != null) {
                    Object[] r = new Object[4];
                    r[0] = 200;
                    r[1] = "video/mp2t";
                    r[2] = new AsyncSegmentInputStream(first, segCacheKey(url, params));
                    r[3] = responseHeaders(first);
                    lastError = "";
                    return r;
                }
                first.close();
                return null;
            }
            long total = totalLength(first);
            byte[] head = readFullyBounded(first.body().byteStream(), FIRST);
            first.close(); first = null;
            if (head.length == 0) return null;
            if (total <= 0) total = head.length;
            Object[] result = new Object[4];
            result[0] = 200;
            result[1] = "video/mp2t";
            result[2] = new LandingSplitInputStream(client, url, params, head, total);
            LinkedHashMap<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Length", String.valueOf(total));
            headers.put("Accept-Ranges", "bytes");
            result[3] = headers;
            lastError = "";
            sLandingSegKey = null; // 只拆落点首片一次，后续分片单路/缓存
            return result;
        } catch (Throwable th) {
            if (first != null) { try { first.close(); } catch (Throwable ignored) {} }
            return null;
        }
    }

    private static byte[] readFullyBounded(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        int n;
        while (out.size() < max
                && (n = in.read(buf, 0, Math.min(buf.length, max - out.size()))) >= 0) {
            if (n == 0) continue;
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static class LandingSplitInputStream extends InputStream {
        private final OkHttpClient client;
        private final String url;
        private final Map<String, String> params;
        private final long total;
        private final ExecutorService pool;
        private final List<Future<byte[]>> futures = new ArrayList<>();
        private final List<Long> starts = new ArrayList<>();
        private byte[] current;
        private int pos;
        private InputStream fallback;
        private Response fallbackResp;
        private volatile boolean closed;
        private final ByteArrayOutputStream collect = new ByteArrayOutputStream();
        private boolean collectOk = true;

        LandingSplitInputStream(OkHttpClient client, String url,
                                Map<String, String> params, byte[] head, long total) {
            this.client = client;
            this.url = url;
            this.params = new HashMap<>(params);
            this.total = total;
            this.current = head;
            this.pos = 0;
            if (head.length <= SEG_MAX_BYTES) collect.write(head, 0, head.length);
            else collectOk = false;
            this.pool = Executors.newFixedThreadPool(3, new ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "landing-split");
                    t.setDaemon(true);
                    return t;
                }
            });
            long remainStart = head.length;
            if (total > remainStart) {
                long remain = total - remainStart;
                int parts = remain > 1024 * 1024 ? 3 : 1;
                long chunk = (remain + parts - 1) / parts;
                for (int i = 0; i < parts; i++) {
                    final long cs = remainStart + i * chunk;
                    if (cs >= total) break;
                    final long ce = Math.min(cs + chunk - 1, total - 1);
                    starts.add(cs);
                    futures.add(pool.submit(new Callable<byte[]>() {
                        @Override public byte[] call() throws Exception {
                            return fetchRange(cs, ce);
                        }
                    }));
                }
            }
            activeRequests.incrementAndGet();
        }

        private byte[] fetchRange(long cs, long ce) throws IOException {
            IOException last = null;
            for (int attempt = 0; attempt < 2 && !closed; attempt++) {
                Map<String, String> p = new HashMap<>(params);
                p.put("Range", "bytes=" + cs + "-" + ce);
                p.remove("range");
                Response resp = null;
                try {
                    resp = executeRequest(client, buildRequest(url, p));
                    if (resp.code() == 206 && resp.body() != null) {
                        return readFullyBounded(resp.body().byteStream(),
                                (int) (ce - cs + 1));
                    }
                    if (resp.code() == 403 || resp.code() == 429) {
                        sSegLimit = 1;
                        sSegCooldownUntilMs = System.currentTimeMillis() + 60_000;
                    }
                    last = new IOException("split HTTP " + resp.code());
                } catch (IOException e) {
                    last = e;
                } finally {
                    if (resp != null) resp.close();
                }
            }
            throw last != null ? last : new IOException("split failed");
        }

        private boolean advance() throws IOException {
            if (fallback != null) return true;
            if (futures.isEmpty()) {
                if (collectOk && collect.size() > 0 && collect.size() >= total) {
                    segCachePut(segCacheKey(url, params), collect.toByteArray());
                }
                return false;
            }
            Future<byte[]> f = futures.remove(0);
            long cs = starts.remove(0);
            try {
                current = f.get();
                pos = 0;
                if (collectOk) {
                    if (collect.size() + current.length <= SEG_MAX_BYTES) {
                        collect.write(current, 0, current.length);
                    } else collectOk = false;
                }
                return current.length > 0;
            } catch (Exception e) {
                // 分块失败：单连接从该块起点续传兜底，不中断播放。
                for (Future<byte[]> pending : futures) pending.cancel(true);
                futures.clear(); starts.clear();
                pool.shutdownNow();
                collectOk = false;
                Map<String, String> p = new HashMap<>(params);
                p.put("Range", "bytes=" + cs + "-");
                p.remove("range");
                fallbackResp = executeRequest(client, buildRequest(url, p));
                String cr = fallbackResp.header("Content-Range");
                if (fallbackResp.code() != 206 || fallbackResp.body() == null
                        || cr == null || !cr.trim().toLowerCase()
                                .startsWith("bytes " + cs + "-")) {
                    int code = fallbackResp.code();
                    fallbackResp.close();
                    throw new IOException("split fallback HTTP " + code);
                }
                fallback = new ResponseInputStream(fallbackResp);
                return true;
            }
        }

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xFF;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (closed) return -1;
            if (len == 0) return 0;
            if (fallback != null) return fallback.read(b, off, len);
            while (current == null || pos >= current.length) {
                if (!advance()) return -1;
                if (fallback != null) return fallback.read(b, off, len);
            }
            int n = Math.min(len, current.length - pos);
            System.arraycopy(current, pos, b, off, n);
            pos += n;
            return n;
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            for (Future<byte[]> f : futures) f.cancel(true);
            futures.clear(); starts.clear();
            pool.shutdownNow();
            try { if (fallback != null) fallback.close(); } catch (Throwable ignored) {}
            activeRequests.decrementAndGet();
        }
    }

    public static Object[] proxy(Map<String, String> params) {
        try {
            String what = params.get("go");
            assert what != null;
            if (what.equals("live")) {
                return itv(params);
            }
            else if (what.equals("bom")) {
                return removeBOMFromM3U8(params);
            }
            else if (what.equals("ad")) {
                //TODO
                return null;
            }
            else if (what.equals("SuperParse")) {
                return SuperParse.loadHtml(params.get("flag"), params.get("url"));
            }

        } catch (Throwable ignored) {

        }
        return null;
    }
    public static Object[] itv(Map<String, String> params) throws Exception {
        activeRequests.incrementAndGet();
        try {
            return itvInternal(params);
        } finally {
            activeRequests.decrementAndGet();
        }
    }

    private static Object[] itvInternal(Map<String, String> params) throws Exception {
        try {
            Object[] result = new Object[4];
            String url = params.get("url");
            String type = params.get("type");
            url = URLDecoder.decode(url,"UTF-8");

            OkHttpClient client = OkGoHelper.ItvClient;
            assert type != null;
            if (type.equals("m3u8")) {
                // EXO 拉清单不带 Range；mpv session 的 Range 转发给 CDN 清单
                // 请求会被部分源站 403。清单请求去掉 Range，与 EXO 对齐。
                params.remove("range");
                params.remove("Range");
                // 2.02 清单缓存直喂：预解析命中直接改写返回，不再网络
                // 重拉清单（实测省 0.65-1.13 秒串行等待）。5 分钟内有效，
                // 分片签名过期由 ts 403 清缓存+mpv 回落兜底。
                PlaylistCache pc = null;
                synchronized (sPlaylistCache) {
                    for (Map.Entry<String, PlaylistCache> e : sPlaylistCache.entrySet()) {
                        if (e.getKey().startsWith(normalizeUrl(url) + "|")) {
                            pc = e.getValue(); break;
                        }
                    }
                }
                if (fastPrefetchEnabled() && pc != null && pc.content != null && pc.baseUrl != null
                        && !pc.segUrls.isEmpty()
                        && System.currentTimeMillis() - pc.timeMs < 5 * 60 * 1000L) {
                    lastError = "";
                    prefetchKeyOnly(pc.content, pc.baseUrl, params);
                    String rewritten = processM3u8Content(pc.content, pc.baseUrl, params);
                    sPrefetchGen.incrementAndGet();
                    markLanding(pc.segUrls.get(0));
                    final PlaylistCache fpc = pc;
                    final Map<String, String> fp = new HashMap<>(params);
                    sSegPool.execute(new Runnable() {
                        @Override public void run() {
                            enqueueAround(fpc, fp, 0, true);
                        }
                    });
                    result[0] = 200;
                    result[1] = "application/vnd.apple.mpegurl";
                    result[2] = new ByteArrayInputStream(rewritten.getBytes("UTF-8"));
                    return result;
                }
                Request request = buildRequest(url, params);
                try (Response response = executeRequest(client, request)) {
                    if (response.isSuccessful()) {
                        lastError = ""; // 成功清旧错误，防 stale 误判回直连/诊断串扰
                        assert response.body() != null;
                        String respContent = response.body().string();
                        String finalUrl = response.request().url().toString();
                        // 首分片不预取整段下载：MPV 请求后流式边下边喂，
                        // 与 EXO 一致；只预取小体积密钥/初始化段。
                        prefetchKeyOnly(respContent, finalUrl, params);
                        String m3u8Content = processM3u8Content(respContent, finalUrl, params);
                        // 代理路径同样预取后续分片（2 路/前 6 片，AiTV 参数），
                        // ffmpeg 顺序拉分片时直接命中本地缓存。
                        sPrefetchGen.incrementAndGet(); // 新集/新列表：旧预取作废
                        final String rawContent = respContent;
                        final String rawBase = finalUrl;
                        final Map<String, String> rawParams = new HashMap<>(params);
                        sSegPool.execute(new Runnable() {
                            @Override public void run() {
                                // 异步缓存：前几片 2 路起步并发预取入缓存，
                                // 首片优先，MPV 请求命中共享不重复下载。
                                prefetchFromPlaylist(rawContent, rawBase, rawParams, 0,
                                        segCacheKey(rawBase, rawParams), 0, true, true);
                            }
                        });
                        result[0] = 200;
                        result[1] = "application/vnd.apple.mpegurl";
                        result[2] = new ByteArrayInputStream(m3u8Content.getBytes("UTF-8"));
                    } else {
                        throw new IOException("M3U8 Request failed with code: " + response.code());
                    }
                }
            } else if (type.equals("ts") || type.equals("media") || type.equals("key")) {
                // HLS 分片预取缓存命中：本地直接喂，不等分片主机首字节。
                Object[] segCached = trySegCache(type, url, params);
                if (segCached != null) return segCached;
                if (type.equals("ts")) {
                    Object[] headCached = trySegHeadCache(client, url, params);
                    if (headCached != null) return headCached;
                    // 2.02 落点首片多路拆分（开关默认关，普通站限定）。
                    Object[] split = tryLandingSplit(client, url, params);
                    if (split != null) return split;
                }
                // 首字节优先：同分片在途预取也不等它整段下完，立刻流式
                // 请求边下边喂出画（等待共享实测流量有了却不出画）。
                if (type.equals("ts") || type.equals("key")) {
                    // EXO 分片/密钥请求不带 Range；mpv ffmpeg 带 Range 转发
                    // 上游会被部分 CDN 按下载请求限速（几十~几百 Kbps），
                    // EXO 同链路满速。分片整段拉取，去掉 Range 与 EXO 对齐。
                    // media（网盘大文件 seek）保留 Range 不动。
                    params.remove("range");
                    params.remove("Range");
                }
                // 首段缓存命中：先喂本地头部，再单连接 Range 续传剩余部分。
                if (type.equals("media") && isOpenRangeFromStart(params)) {
                    Object[] cached = tryHeadCache(client, url, params);
                    if (cached != null) return cached;
                }
                Request request = buildRequest(url, params);
                Response response = executeRequest(client, request);
                if (response.isSuccessful()) {
                    lastError = "";
                    assert response.body() != null;
                    result[0] = response.code();
                    result[1] = getMime(type, url, response);
                    // 单连接直通，与 EXO 完全一致：多连接 Range 并行会被网盘
                    // 按多设备计数（设备数超限）并限速到几十 Kbps，停用并行。
                    InputStream stream = (type.equals("ts") || type.equals("key"))
                            ? new AsyncSegmentInputStream(response, segCacheKey(url, params))
                            : new ResponseInputStream(response);
                    if (type.equals("media") && isOpenRangeFromStart(params)
                            && netdiskHeadEnabled()) {
                        stream = new TeeHeadInputStream(stream,
                                headCacheKey(url, params), totalLength(response));
                    }
                    result[2] = stream;
                    result[3] = responseHeaders(response);
                } else {
                    int code = response.code();
                    if (code == 401 || code == 403 || code == 410) {
                        sHeadCache = null; // 2.04 鉴权过期清首段缓存重解析
                    }
                    if ((code == 403 || code == 404 || code == 429)
                            && (type.equals("ts") || type.equals("key"))) {
                        // 签名过期/限速：清解析缓存，MPV 重载时重解析列表
                        // 换新分片地址；403/429 降 1 路冷却 60 秒。
                        synchronized (sPlaylistCache) { sPlaylistCache.clear(); }
                        if (code != 404) {
                            sSegLimit = 1;
                            sSegCooldownUntilMs = System.currentTimeMillis() + 60_000;
                        }
                    }
                    lastError = "代理HTTP" + code;
                    response.close();
                    throw new IOException("Media Request failed with code: " + code);
                }
            } else {
                throw new IllegalArgumentException("Invalid type: " + type);
            }
            return result;
        } catch (Exception e) {
            if (lastError == null || lastError.length() == 0) lastError = "代理异常:" + e.getMessage();
            SpiderDebug.log(e);
            return null;
        }
    }

    public static Object[] removeBOMFromM3U8(Map<String, String> params) throws Exception {
        try {
            Object[] result = new Object[3];
            String url = params.get("url");
            url = URLDecoder.decode(url,"UTF-8");

            OkHttpClient client = OkGoHelper.ItvClient;
            String redirectUrl = getRedirectedUrl(url);
//                LOG.i("echo-url"+redirectUrl);

            Request request = new Request.Builder().url(redirectUrl).build();
            try (Response response = executeRequest(client, request)) {
                if (response.isSuccessful()) {
                    assert response.body() != null;
                    String m3u8Content = response.body().string();
                    // 检查并去除 UTF-8 BOM 头（BOM 为 \uFEFF）
                    if (m3u8Content.startsWith("\ufeff")) {
                        m3u8Content = m3u8Content.substring(1);
                    }
                    result[0] = 200;
                    result[1] = "application/vnd.apple.mpegurl";
                    result[2] = new ByteArrayInputStream(m3u8Content.getBytes());
                } else {
                    throw new IOException("M3U8 Request failed with code: " + response.code());
                }
            }
            return result;
        } catch (Exception e) {
            SpiderDebug.log(e);
            return null;
        }
    }

    private static long totalLength(Response response) {
        try {
            String cr = response.header("Content-Range");
            if (cr != null) {
                int slash = cr.lastIndexOf('/');
                if (slash >= 0) {
                    String t = cr.substring(slash + 1).trim();
                    if (!"*".equals(t)) return Long.parseLong(t);
                }
            }
            long len = response.body() != null ? response.body().contentLength() : -1;
            return len > 0 ? len : -1;
        } catch (Throwable th) {
            return -1;
        }
    }

    /**
     * 2.05 首段缓存非阻塞直喂：立刻返回内存头部流，续传在头部读完时
     * 才异步发起单连接 Range 拼接，不等续传 TTFB 堵首帧（与 2.02
     * 普通站头部直喂同法）。点击接管先取消同 key 在途预取，杜绝
     * 预取+起播双连接抢网盘名额。开关关旁路并清缓存。
     * 续传失败重试一次，401/403/410 清缓存，仍失败抛错由 mpv
     * 重载/回落（头部已喂无法回落普通请求）。
     */
    private static Object[] tryHeadCache(final OkHttpClient client, final String url,
                                         Map<String, String> params) {
        if (!netdiskHeadEnabled()) { sHeadCache = null; return null; }
        final String key = headCacheKey(url, params);
        HeadCache cache = sHeadCache;
        // 2.07 命中门槛头部 >=512KB：真并行续传后小头部不再串行等 TTFB。
        boolean match = cache != null && cache.key.equals(key)
                && cache.data.length >= 512 * 1024
                && System.currentTimeMillis() - cache.timeMs <= HEAD_CACHE_TTL_MS;
        if (!match) {
            // 2.06 未命中无论 key 是否相等必取消在途预取，
            // 杜绝预取与前台起播双连接抢网盘名额。
            boolean hadInflight = sNetdiskHeadCall != null;
            if (hadInflight) cancelNetdiskHeadPrefetch();
            sNdMiss.incrementAndGet();
            ndLog(hadInflight ? "miss_inflight_cancelled" : "miss",
                    cache == null ? 0 : cache.data.length);
            return null;
        }
        // 点击接管：取消在途预取，已发布头部直接喂。
        cancelNetdiskHeadPrefetch();
        final HeadCache hc = cache;
        final Map<String, String> p = new HashMap<>(params);
        // 2.07 真并行+计数移植到网盘路径（2.06 误修到 HLS 路径）：
        // 命中瞬间后台发续传与头部喂食重叠，流从返回起计入
        // activeRequests，idle 判定不误重载。
        activeRequests.incrementAndGet();
        InputStream lazy = new InputStream() {
            private volatile InputStream in;
            private volatile Response resp;
            private volatile boolean opened;
            private volatile IOException openError;
            private volatile boolean counted = true;
            private final java.util.concurrent.CountDownLatch openLatch =
                    new java.util.concurrent.CountDownLatch(1);
            {
                Thread ot = new Thread(new Runnable() {
                    @Override public void run() {
                        try { open(); }
                        catch (IOException e) { openError = e; }
                        finally { openLatch.countDown(); }
                    }
                }, "netdisk-continuation");
                ot.setDaemon(true);
                ot.start();
            }
            private void uncount() {
                if (counted) {
                    counted = false;
                    activeRequests.decrementAndGet();
                }
            }
            private InputStream awaitIn() throws IOException {
                try { openLatch.await(); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted");
                }
                if (openError != null) throw openError;
                return in;
            }
            private void open() throws IOException {
                if (opened) return;
                opened = true;
                if (hc.total > 0 && hc.data.length >= hc.total) {
                    in = new ByteArrayInputStream(new byte[0]);
                    return;
                }
                IOException last = null;
                for (int attempt = 0; attempt < 2; attempt++) {
                    Map<String, String> pp = new HashMap<>(p);
                    pp.put("Range", "bytes=" + hc.data.length + "-");
                    pp.remove("range");
                    try {
                        resp = executeRequest(client, buildRequest(url, pp));
                        String cr = resp.header("Content-Range");
                        if (resp.code() == 206 && resp.body() != null && cr != null
                                && cr.trim().toLowerCase()
                                        .startsWith("bytes " + hc.data.length + "-")) {
                            in = new ResponseInputStream(resp);
                            return;
                        }
                        if (resp.code() == 401 || resp.code() == 403
                                || resp.code() == 410) {
                            sHeadCache = null; // 鉴权过期清缓存重解析
                        }
                        if (resp.code() == 429) {
                            sSegLimit = 1;
                            sSegCooldownUntilMs = System.currentTimeMillis() + 60_000;
                        }
                        last = new IOException("netdisk head continuation HTTP " + resp.code());
                        resp.close(); resp = null;
                    } catch (IOException e) {
                        last = e;
                        if (resp != null) { try { resp.close(); } catch (Throwable ignored) {} resp = null; }
                    }
                }
                throw last != null ? last : new IOException("netdisk head continuation failed");
            }
            @Override public int read() throws IOException {
                int r = awaitIn().read();
                if (r < 0) uncount();
                return r;
            }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                int r = awaitIn().read(b, off, len);
                if (r < 0) uncount();
                return r;
            }
            @Override public void close() throws IOException {
                try {
                    if (in != null) in.close();
                    else if (resp != null) resp.close();
                } finally { uncount(); }
            }
        };
        Object[] result = new Object[4];
        String origRange = params.get("Range");
        if (origRange == null) origRange = params.get("range");
        result[0] = (origRange != null && origRange.trim().length() > 0) ? 206 : 200;
        result[1] = getMime("media", url, null);
        result[2] = new java.io.SequenceInputStream(
                new ByteArrayInputStream(hc.data), lazy);
        LinkedHashMap<String, String> headers = new LinkedHashMap<>();
        if (hc.total > 0) {
            headers.put("Content-Range", "bytes 0-" + (hc.total - 1) + "/" + hc.total);
            headers.put("Content-Length", String.valueOf(hc.total));
        }
        headers.put("Accept-Ranges", "bytes");
        result[3] = headers;
        lastError = "";
        sNdHit.incrementAndGet();
        ndLog("hit", hc.data.length);
        return result;
    }

    /**
     * 异步缓冲分片流：生产者线程上游全速读入 8MiB 环形缓冲，消费者
     * （MPV）从缓冲读。MPV 慢读不回压上游，流量先满速起来；缓冲满
     * 才暂停上游。整段读完入分片缓存供选集/seek 命中。仅 ts/key，
     * media 网盘单连接直通不动。
     */
    private static class AsyncSegmentInputStream extends InputStream {
        private static final int BUFFER_BYTES = 8 * 1024 * 1024;
        private final java.util.concurrent.ArrayBlockingQueue<byte[]> queue =
                new java.util.concurrent.ArrayBlockingQueue<byte[]>(128);
        private final byte[] eofMark = new byte[0];
        private final Response response;
        private final String cacheKey;
        private byte[] current;
        private int pos;
        private boolean eof;
        private volatile boolean closed;
        private volatile IOException error;

        AsyncSegmentInputStream(final Response response, final String cacheKey) {
            this.response = response;
            this.cacheKey = cacheKey;
            activeRequests.incrementAndGet();
            Thread t = new Thread(new Runnable() {
                @Override public void run() { produce(); }
            }, "hls-async-seg");
            t.setDaemon(true);
            t.start();
        }

        private void produce() {
            ByteArrayOutputStream collect = new ByteArrayOutputStream();
            boolean collectOk = true;
            try {
                InputStream in = response.body().byteStream();
                byte[] buf = new byte[64 * 1024];
                int buffered = 0;
                int n;
                while (!closed && (n = in.read(buf)) >= 0) {
                    if (n == 0) continue;
                    byte[] chunk = java.util.Arrays.copyOf(buf, n);
                    if (collectOk) {
                        if (collect.size() + n <= SEG_MAX_BYTES) collect.write(chunk, 0, n);
                        else collectOk = false;
                    }
                    // 缓冲满才等消费者，平时上游全速读不回压
                    while (!closed && buffered > BUFFER_BYTES) {
                        Thread.sleep(20);
                        buffered = 0;
                        for (byte[] q : queue) buffered += q.length;
                    }
                    queue.put(chunk);
                    buffered += n;
                }
                if (collectOk && collect.size() > 0) {
                    segCachePut(cacheKey, collect.toByteArray());
                }
            } catch (Throwable th) {
                if (!closed && th instanceof IOException) error = (IOException) th;
            } finally {
                try { response.close(); } catch (Throwable ignored) {}
                activeRequests.decrementAndGet();
                try { queue.put(eofMark); } catch (Throwable ignored) {}
            }
        }

        private boolean fill() throws IOException {
            if (eof) return false;
            try {
                current = queue.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
            pos = 0;
            if (current == eofMark) {
                eof = true;
                current = null;
                if (error != null) throw error;
                return false;
            }
            return true;
        }

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xFF;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            while (current == null || pos >= current.length) {
                if (!fill()) return -1;
            }
            int n = Math.min(len, current.length - pos);
            System.arraycopy(current, pos, b, off, n);
            pos += n;
            return n;
        }

        @Override public int available() {
            int n = current == null ? 0 : Math.max(0, current.length - pos);
            for (byte[] q : queue) n += q.length;
            return n;
        }

        @Override public void close() {
            closed = true;
            try { response.close(); } catch (Throwable ignored) {}
        }
    }

    /** 边直通边记录头部最多 1MiB，存入首段缓存供下次复用。 */
    private static class TeeHeadInputStream extends FilterInputStream {
        private final String key;
        private final long total;
        private final ByteArrayOutputStream head = new ByteArrayOutputStream();
        private boolean stored;

        TeeHeadInputStream(InputStream in, String key, long total) {
            super(in);
            this.key = key;
            this.total = total;
        }

        private void record(byte[] b, int off, int n) {
            if (stored || n <= 0) return;
            int room = HEAD_CACHE_MAX - head.size();
            if (room > 0) head.write(b, off, Math.min(room, n));
            if (head.size() >= HEAD_CACHE_MAX) store();
        }

        private void store() {
            if (stored) return;
            stored = true;
            if (head.size() >= 64 * 1024) {
                sHeadCache = new HeadCache(key, head.toByteArray(), total);
            }
        }

        @Override
        public int read() throws IOException {
            int v = super.read();
            if (v >= 0) record(new byte[]{(byte) v}, 0, 1);
            else store();
            return v;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) record(b, off, n);
            else if (n < 0) store();
            return n;
        }

        @Override
        public void close() throws IOException {
            store();
            super.close();
        }
    }

    private static Request buildRequest(String url, Map<String, String> params) {
        Request.Builder builder = new Request.Builder().url(url);
        copyHeader(builder, params, "user-agent", "User-Agent");
        copyHeader(builder, params, "User-Agent", "User-Agent");
        copyHeader(builder, params, "ua", "User-Agent"); // query 里蜘蛛 UA 最后写，赢过 mpv session UA
        copyHeader(builder, params, "referer", "Referer");
        copyHeader(builder, params, "Referer", "Referer");
        copyHeader(builder, params, "origin", "Origin");
        copyHeader(builder, params, "Origin", "Origin");
        copyHeader(builder, params, "cookie", "Cookie");
        copyHeader(builder, params, "Cookie", "Cookie");
        copyHeader(builder, params, "range", "Range");
        copyHeader(builder, params, "Range", "Range");
        copyHeader(builder, params, "accept-language", "Accept-Language");
        copyHeader(builder, params, "authorization", "Authorization");
        copyHeader(builder, params, "Authorization", "Authorization");
        copyHeader(builder, params, "x-token", "X-Token");
        copyHeader(builder, params, "Accept-Language", "Accept-Language");
        // 网盘自定义头全部透传，跳过代理参数与 hop-by-hop/session 头
        java.util.Set<String> skip = new java.util.HashSet<>(java.util.Arrays.asList(
                "go","type","url","do","ua","host","connection","accept-encoding",
                "content-length","transfer-encoding","keep-alive","proxy-connection",
                "te","trailer","upgrade","icy-metadata","tvbox-format","accept",
                "user-agent","referer","origin","cookie","range","accept-language","authorization"));
        for (Map.Entry<String, String> e : params.entrySet()) {
            String k = e.getKey();
            if (k == null || e.getValue() == null || e.getValue().length() == 0) continue;
            String lk = k.toLowerCase();
            if (skip.contains(lk)) continue;
            try { builder.header(k, e.getValue().trim()); } catch (Throwable ignored) {}
        }
        return builder.build();
    }

    private static void copyHeader(Request.Builder builder, Map<String, String> params, String paramKey, String headerKey) {
        if (params == null) return;
        String value = params.get(paramKey);
        if (value == null || value.length() == 0) return;
        builder.header(headerKey, value);
    }

    private static Response executeRequest(OkHttpClient client, Request request) throws IOException {
        pendingHeaders.incrementAndGet();
        try {
            return client.newCall(request).execute();
        } catch (IOException e) {
            System.err.println("网络请求异常：" + e.getMessage());
            throw e; // 重新抛出异常，让外层处理
        } finally {
            pendingHeaders.decrementAndGet();
        }
    }

    private static String processM3u8Content(String m3u8Content, String m3u8Url, Map<String, String> params) {
        if (m3u8Content == null) return "";
        // 千级分片列表改写：headerQuery 只算一次，避免逐分片遍历 headers。
        String cachedHeaderQuery;
        try { cachedHeaderQuery = headerQuery(params); }
        catch (Exception e) { cachedHeaderQuery = ""; }
        final String hq = cachedHeaderQuery;
        if (m3u8Content.startsWith("\ufeff")) m3u8Content = m3u8Content.substring(1);
        String[] m3u8Lines = m3u8Content.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder processedM3u8 = new StringBuilder();
        boolean nextIsVariant = false;

        for (String line : m3u8Lines) {
            String item = line.trim();
            if (item.length() == 0) {
                processedM3u8.append(line).append("\n");
            } else if (item.startsWith("#")) {
                processedM3u8.append(rewriteUriAttributes(m3u8Url, line, params, hq)).append("\n");
                nextIsVariant = item.startsWith("#EXT-X-STREAM-INF");
            } else {
                String type = nextIsVariant || isM3u8Url(item) ? "m3u8" : "ts";
                processedM3u8.append(joinUrl(m3u8Url, line, type, params, hq)).append("\n");
                nextIsVariant = false;
            }
        }
        return processedM3u8.toString().replace("\\n\\n", "\n");
    }

    private static String rewriteUriAttributes(String base, String line, Map<String, String> params, String hq) {
        Matcher matcher = URI_ATTR.matcher(line);
        StringBuffer buffer = new StringBuffer();
        while (matcher.find()) {
            String uri = matcher.group(1);
            String type = proxyTypeForUriAttr(line, uri);
            String replacement = "URI=\"" + joinUrl(base, uri, type, params, hq) + "\"";
            matcher.appendReplacement(buffer, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(buffer);
        return buffer.toString();
    }

    private static String proxyTypeForUriAttr(String line, String uri) {
        String upper = line == null ? "" : line.toUpperCase();
        if (upper.startsWith("#EXT-X-KEY") || upper.startsWith("#EXT-X-SESSION-KEY")) return "key";
        if (isM3u8Url(uri) || upper.startsWith("#EXT-X-I-FRAME-STREAM-INF")) return "m3u8";
        return "ts";
    }

    private static boolean isM3u8Url(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase();
        int query = lower.indexOf('?');
        if (query >= 0) lower = lower.substring(0, query);
        return lower.endsWith(".m3u8") || lower.endsWith(".m3u");
    }

    private static String joinUrl(String base, String url, String type, Map<String, String> params, String hq) {
        if (base == null) base = "";
        if (url == null) url = "";
        try {
            url = url.trim();
            if (url.startsWith("data:") || url.startsWith("blob:")) return url;
            if (url.startsWith("http://") || url.startsWith("https://")) {
                String proxyUrl = ControlManager.get().getAddress(true)
                        + "proxy?go=live&type=" + type + hq + "&url=";
                return proxyUrl + URLEncoder.encode(
                        URLEncoder.encode(url, "UTF-8"), "UTF-8");
            }
            URI baseUri = new URI(base.trim());
            URI urlUri = new URI(url);
            String proxyUrl = ControlManager.get().getAddress(true) + "proxy?go=live&type=" + type + hq + "&url=";
            // url 必须双重编码：Nano 解码一次、itv() 再 URLDecoder 解码一次。
            // 此前这里只编码一次，子清单/分片签名 URL 里的 %XX 被二次解码
            // 损坏（%2F 变 / 等），源站验签失败返回 403，EXO 直连无此问题。
            if (url.startsWith("http://") || url.startsWith("https://")) {
                return proxyUrl + URLEncoder.encode(URLEncoder.encode(urlUri.toString(),"UTF-8"),"UTF-8");
            } else if (url.startsWith("://")) {
                return proxyUrl + URLEncoder.encode(URLEncoder.encode(new URI(baseUri.getScheme() + url).toString(),"UTF-8"),"UTF-8");
            } else if (url.startsWith("//")) {
                return proxyUrl + URLEncoder.encode(URLEncoder.encode(new URI(baseUri.getScheme() + ":" + url).toString(),"UTF-8"),"UTF-8");
            } else {
                URI resolvedUri = baseUri.resolve(url);
                return proxyUrl + URLEncoder.encode(URLEncoder.encode(resolvedUri.toString(),"UTF-8"),"UTF-8");
            }
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    private static String headerQuery(Map<String, String> params) throws Exception {
        StringBuilder sb = new StringBuilder();
        appendQueryHeader(sb, params, "User-Agent", "ua");
        appendQueryHeader(sb, params, "user-agent", "ua");
        appendQueryHeader(sb, params, "Referer", "referer");
        appendQueryHeader(sb, params, "referer", "referer");
        appendQueryHeader(sb, params, "Origin", "origin");
        appendQueryHeader(sb, params, "origin", "origin");
        appendQueryHeader(sb, params, "Cookie", "cookie");
        appendQueryHeader(sb, params, "cookie", "cookie");
        // EXO 每个分片/子清单请求都带全部蜘蛛 headers；此前只透传上面四项，
        // Authorization / x-* 自定义头在子清单和分片请求上丢失，源站 403。
        appendQueryHeader(sb, params, "Authorization", "authorization");
        appendQueryHeader(sb, params, "authorization", "authorization");
        appendQueryHeader(sb, params, "Accept-Language", "accept-language");
        appendQueryHeader(sb, params, "accept-language", "accept-language");
        // 蜘蛛全部自定义头透传到子列表/分片/密钥，不只 x-*：非 x- 开头的
        // token/sign 头此前被丢，源站校验不过返回 403（EXO 每请求带全部头）。
        // 只透传蜘蛛给的头，不编造；跳过代理参数与 hop-by-hop/session 头。
        java.util.Set<String> skip = new java.util.HashSet<>(java.util.Arrays.asList(
                "go","type","url","do","ua","host","connection","accept-encoding",
                "content-length","transfer-encoding","keep-alive","proxy-connection",
                "te","trailer","upgrade","icy-metadata","tvbox-format","accept",
                "user-agent","referer","origin","cookie","range","accept-language",
                "authorization"));
        for (Map.Entry<String, String> e : params.entrySet()) {
            String k = e.getKey();
            if (k == null || e.getValue() == null || e.getValue().length() == 0) continue;
            String lk = k.toLowerCase();
            if (skip.contains(lk)) continue;
            if (sb.indexOf("&" + lk + "=") >= 0) continue;
            sb.append("&").append(URLEncoder.encode(lk, "UTF-8"))
              .append("=").append(URLEncoder.encode(e.getValue(), "UTF-8"));
        }
        return sb.toString();
    }

    private static void appendQueryHeader(StringBuilder sb, Map<String, String> params, String from, String to) throws Exception {
        if (params == null) return;
        if (sb.indexOf("&" + to + "=") >= 0) return;
        String value = params.get(from);
        if (value == null || value.length() == 0) return;
        sb.append("&").append(to).append("=").append(URLEncoder.encode(value, "UTF-8"));
    }

    private static String getMime(String type, String url, Response response) {
        if ("key".equals(type)) return "application/octet-stream";
        String lower = url == null ? "" : url.toLowerCase();
        int query = lower.indexOf('?');
        if (query >= 0) lower = lower.substring(0, query);
        // 音频扩展名优先于通用 Content-Type，避免 mp3 被误标 video/mp2t。
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".flac")) return "audio/flac";
        if (lower.endsWith(".m4a")) return "audio/mp4";
        if (lower.endsWith(".aac")) return "audio/aac";
        if (lower.endsWith(".ogg") || lower.endsWith(".oga")) return "audio/ogg";
        if (lower.endsWith(".opus")) return "audio/opus";
        if (lower.endsWith(".wav")) return "audio/wav";
        if (lower.endsWith(".amr")) return "audio/amr";
        if (lower.endsWith(".mka")) return "audio/x-matroska";
        if (lower.endsWith(".weba")) return "audio/webm";
        if (lower.endsWith(".ape")) return "audio/ape";
        if (lower.endsWith(".wma")) return "audio/x-ms-wma";
        String contentType = response == null ? null : response.header("Content-Type");
        if (contentType != null && contentType.length() > 0
                && !contentType.startsWith("application/octet-stream")) return contentType;
        if (lower.endsWith(".m4s") || lower.endsWith(".mp4") || lower.endsWith(".m4v")) return "video/mp4";
        if (lower.endsWith(".mkv")) return "video/x-matroska";
        if (lower.endsWith(".webm")) return "video/webm";
        if (lower.endsWith(".mov")) return "video/quicktime";
        if (lower.endsWith(".avi")) return "video/x-msvideo";
        if (lower.endsWith(".flv")) return "video/x-flv";
        if (lower.endsWith(".ts") || lower.endsWith(".m2ts") || lower.endsWith(".mts")) return "video/mp2t";
        if (lower.endsWith(".vtt")) return "text/vtt";
        return contentType != null && contentType.length() > 0 ? contentType : "video/mp2t";
    }

    private static Map<String, String> responseHeaders(Response response) {
        LinkedHashMap<String, String> headers = new LinkedHashMap<>();
        copyResponseHeader(response, headers, "Content-Range");
        copyResponseHeader(response, headers, "Accept-Ranges");
        copyResponseHeader(response, headers, "Content-Length");
        copyResponseHeader(response, headers, "Cache-Control");
        return headers;
    }

    private static void copyResponseHeader(Response response, Map<String, String> headers, String key) {
        String value = response.header(key);
        if (value != null && value.length() > 0) headers.put(key, value);
    }

    /**
     * 多连接 Range 并行拉流：单连接被 CDN 限速时，4 连接分片叠加带宽拉满。
     * 仅 media 大文件（>=8MB）且服务器支持 Range 时启用；任一分片失败重试一次，
     * 仍失败则从该偏移切单连接续传（稳定回退），不中断播放。
     */
    static class ParallelRangeInputStream extends InputStream {
        private static final int CHUNK = 2 * 1024 * 1024;
        private static final int WORKERS = 4;
        private static final int WINDOW = 6; // 预取窗口 6x2MB=12MB
        private static final long MIN_SIZE = 8L * 1024 * 1024;
        private static final long HEAD_BYTES = 1024 * 1024; // 首段单连接直通出首帧，之后多连接拉满

        private final OkHttpClient client;
        private final String url;
        private final Map<String, String> params;
        private final long start;
        private final long end; // inclusive
        private final ExecutorService pool;
        private final List<Future<byte[]>> futures = new ArrayList<>();
        private final List<Long> futureStarts = new ArrayList<>();
        private Response firstResponse;
        private long nextChunkStart;
        private byte[] current;
        private int currentPos;
        private InputStream fallback; // 单连接续传
        private Response fallbackResponse;
        private volatile boolean closed;
        private InputStream headStream;
        private long headRemaining;
        private boolean windowStarted;

        static InputStream wrap(OkHttpClient client, String url, Map<String, String> params, Response response) {
            try {
                long[] range = parseRequestRange(params);
                if (range == null) return new ResponseInputStream(response);
                long reqStart = range[0];
                long reqEnd = range[1]; // -1 open
                int code = response.code();
                if (code == 200 && reqStart > 0) return new ResponseInputStream(response); // 服务器忽略 Range
                if (code != 200 && code != 206) return new ResponseInputStream(response);
                String accept = response.header("Accept-Ranges");
                boolean rangeOk = code == 206 || (accept != null && accept.toLowerCase().contains("bytes"));
                if (!rangeOk) return new ResponseInputStream(response);
                long total = -1;
                String cr = response.header("Content-Range");
                if (cr != null) {
                    int slash = cr.lastIndexOf('/');
                    if (slash >= 0) {
                        String t = cr.substring(slash + 1).trim();
                        if (!"*".equals(t)) total = Long.parseLong(t);
                    }
                }
                long contentLength = response.body() != null ? response.body().contentLength() : -1;
                if (total < 0 && contentLength > 0) total = reqStart + contentLength;
                if (total <= 0) return new ResponseInputStream(response);
                long end = reqEnd >= 0 ? Math.min(reqEnd, total - 1) : total - 1;
                if (end - reqStart + 1 < MIN_SIZE) return new ResponseInputStream(response);
                return new ParallelRangeInputStream(client, url, params, response, reqStart, end);
            } catch (Throwable th) {
                return new ResponseInputStream(response);
            }
        }

        private static long[] parseRequestRange(Map<String, String> params) {
            String r = params.get("Range");
            if (r == null) r = params.get("range");
            if (r == null || r.trim().length() == 0) return new long[]{0, -1};
            r = r.trim().toLowerCase();
            if (!r.startsWith("bytes=") || r.contains(",")) return null;
            String spec = r.substring(6).trim();
            int dash = spec.indexOf('-');
            if (dash <= 0) return null; // 后缀范围不并行
            try {
                long s = Long.parseLong(spec.substring(0, dash).trim());
                String e = spec.substring(dash + 1).trim();
                long end = e.length() == 0 ? -1 : Long.parseLong(e);
                if (s < 0 || (end >= 0 && end < s)) return null;
                return new long[]{s, end};
            } catch (Throwable th) {
                return null;
            }
        }

        private ParallelRangeInputStream(OkHttpClient client, String url, Map<String, String> params,
                                         Response firstResponse, long start, long end) {
            this.client = client;
            this.url = url;
            this.params = new HashMap<>(params);
            this.firstResponse = firstResponse;
            this.start = start;
            this.end = end;
            long head = Math.min(HEAD_BYTES, end - start + 1);
            this.headRemaining = head;
            this.headStream = firstResponse.body() != null ? firstResponse.body().byteStream() : null;
            this.nextChunkStart = start + head;
            this.pool = Executors.newFixedThreadPool(WORKERS, new ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "mpv-range");
                    t.setDaemon(true);
                    return t;
                }
            });
            // 不立即并行：首段单连接直通，首帧秒出后再启动多连接
        }

        private void fillWindow() {
            while (!closed && fallback == null && futures.size() < WINDOW && nextChunkStart <= end) {
                final long cs = nextChunkStart;
                final long ce = Math.min(cs + CHUNK - 1, end);
                nextChunkStart = ce + 1;
                final boolean isFirst = false; // 首响应已作 head 直通
                futureStarts.add(cs);
                futures.add(pool.submit(new Callable<byte[]>() {
                    @Override public byte[] call() throws Exception {
                        if (isFirst) {
                            Response resp = firstResponse;
                            firstResponse = null;
                            try {
                                return readFully(resp.body().byteStream(), (int) (ce - cs + 1));
                            } finally {
                                resp.close();
                            }
                        }
                        return fetchChunk(cs, ce);
                    }
                }));
            }
        }

        private byte[] fetchChunk(long cs, long ce) throws IOException {
            IOException last = null;
            for (int attempt = 0; attempt < 2 && !closed; attempt++) {
                Map<String, String> p = new HashMap<>(params);
                p.put("Range", "bytes=" + cs + "-" + ce);
                p.remove("range");
                Response resp = null;
                try {
                    resp = executeRequest(client, buildRequest(url, p));
                    if ((resp.code() == 206 || resp.code() == 200) && resp.body() != null) {
                        if (resp.code() == 200 && cs > 0) throw new IOException("range ignored");
                        return readFully(resp.body().byteStream(), (int) (ce - cs + 1));
                    }
                    throw new IOException("chunk HTTP " + resp.code());
                } catch (IOException e) {
                    last = e;
                } finally {
                    if (resp != null) resp.close();
                }
            }
            throw last != null ? last : new IOException("chunk failed");
        }

        private static byte[] readFully(InputStream in, int expected) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream(expected);
            byte[] buf = new byte[64 * 1024];
            int n;
            while (out.size() < expected && (n = in.read(buf, 0, Math.min(buf.length, expected - out.size()))) >= 0) {
                out.write(buf, 0, n);
            }
            if (out.size() < expected) throw new IOException("short chunk " + out.size() + "/" + expected);
            return out.toByteArray();
        }

        private boolean advance() throws IOException {
            if (fallback != null) return true;
            if (futures.isEmpty()) return false;
            Future<byte[]> f = futures.remove(0);
            final long chunkStart = futureStarts.remove(0);
            try {
                current = f.get();
                currentPos = 0;
                fillWindow();
                return current != null && current.length > 0;
            } catch (Exception e) {
                // 分片失败：切单连接从该分片起点续传
                long cs = chunkStart;
                for (Future<byte[]> pending : futures) pending.cancel(true);
                futures.clear();
                futureStarts.clear();
                pool.shutdownNow();
                Map<String, String> p = new HashMap<>(params);
                p.put("Range", "bytes=" + cs + "-" + end);
                p.remove("range");
                fallbackResponse = executeRequest(client, buildRequest(url, p));
                if ((fallbackResponse.code() != 206 && fallbackResponse.code() != 200)
                        || fallbackResponse.body() == null
                        || (fallbackResponse.code() == 200 && cs > 0)) {
                    int code = fallbackResponse.code();
                    fallbackResponse.close();
                    throw new IOException("fallback HTTP " + code);
                }
                fallback = fallbackResponse.body().byteStream();
                return true;
            }
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (closed) return -1;
            if (len == 0) return 0;
            if (fallback != null) return fallback.read(b, off, len);
            if (headRemaining > 0 && headStream != null) {
                int n = headStream.read(b, off, (int) Math.min(len, headRemaining));
                if (n > 0) {
                    headRemaining -= n;
                    if (headRemaining <= 256 * 1024 && !windowStarted) { windowStarted = true; fillWindow(); }
                    if (headRemaining == 0) closeHead();
                    return n;
                }
                // head 提前 EOF：从已读位置切并行/单连接续传
                nextChunkStart = start + (Math.min(HEAD_BYTES, end - start + 1) - headRemaining);
                headRemaining = 0;
                closeHead();
                if (!windowStarted) { windowStarted = true; fillWindow(); }
            }
            while (current == null || currentPos >= current.length) {
                if (!advance()) return -1;
                if (fallback != null) return fallback.read(b, off, len);
            }
            int n = Math.min(len, current.length - currentPos);
            System.arraycopy(current, currentPos, b, off, n);
            currentPos += n;
            return n;
        }

        private void closeHead() {
            try { if (headStream != null) headStream.close(); } catch (Throwable ignored) {}
            headStream = null;
            if (firstResponse != null) { firstResponse.close(); firstResponse = null; }
        }

        @Override
        public void close() throws IOException {
            closed = true;
            closeHead();
            for (Future<byte[]> f : futures) f.cancel(true);
            futures.clear();
            futureStarts.clear();
            pool.shutdownNow();
            if (firstResponse != null) { firstResponse.close(); firstResponse = null; }
            if (fallbackResponse != null) { fallbackResponse.close(); fallbackResponse = null; }
        }
    }

    private static class ResponseInputStream extends FilterInputStream {
        private final Response response;
        private boolean counted = true;

        ResponseInputStream(Response response) {
            super(response.body().byteStream());
            this.response = response;
            // 分片体流式传输全程算活跃请求：itv 返回流后计数不能清零，
            // 否则 MPV idle 判定在边下边喂期间误判无数据重载。
            activeRequests.incrementAndGet();
        }

        private void uncount() {
            if (counted) {
                counted = false;
                activeRequests.decrementAndGet();
            }
        }

        @Override
        public int read() throws IOException {
            int r = super.read();
            if (r < 0) uncount();
            return r;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int r = super.read(b, off, len);
            if (r < 0) uncount();
            return r;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                uncount();
                response.close();
            }
        }
    }

    public static String getRedirectedUrl(String url) throws IOException {
        OkHttpClient base = OkGoHelper.getDefaultClient();
        OkHttpClient client = (base != null ? base.newBuilder() : new OkHttpClient.Builder().proxySelector(OkGoHelper.proxySelector()).proxyAuthenticator(OkGoHelper.proxyAuthenticator()))
                .followRedirects(false) // 不自动跟随重定向
                .build();

        Request request = new Request.Builder()
                .url(url)
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (response.isRedirect()) { // 判断是否为重定向
                return response.header("Location"); // 获取重定向后的地址
            }
            return url; // 如果没有重定向，返回原 URL
        }
    }

    public static String getM3U8Content(String url) throws IOException {
        Request request = new Request.Builder()
                .url(url)
                .build();

        OkHttpClient client = OkGoHelper.ItvClient;
        try (Response response = client.newCall(request).execute()) {
            if (response.isSuccessful()) {
                return response.body().string(); // 获取 m3u8 文件内容
            } else {
                throw new IOException("请求失败，HTTP 状态码: " + response.code());
            }
        }
    }

}
