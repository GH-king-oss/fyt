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
    private static final Pattern URI_ATTR = Pattern.compile("URI=\"([^\"]+)\"");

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
                Request request = buildRequest(url, params);
                try (Response response = executeRequest(client, request)) {
                    if (response.isSuccessful()) {
                        lastError = ""; // 成功清旧错误，防 stale 误判回直连/诊断串扰
                        assert response.body() != null;
                        String respContent = response.body().string();
                        String finalUrl = response.request().url().toString();
                        String m3u8Content = processM3u8Content(respContent, finalUrl, params);
                        result[0] = 200;
                        result[1] = "application/vnd.apple.mpegurl";
                        result[2] = new ByteArrayInputStream(m3u8Content.getBytes("UTF-8"));
                    } else {
                        throw new IOException("M3U8 Request failed with code: " + response.code());
                    }
                }
            } else if (type.equals("ts") || type.equals("media") || type.equals("key")) {
                Request request = buildRequest(url, params);
                Response response = executeRequest(client, request);
                if (response.isSuccessful()) {
                    lastError = "";
                    assert response.body() != null;
                    result[0] = response.code();
                    result[1] = getMime(type, url, response);
                    // 单连接直通，与 EXO 完全一致：多连接 Range 并行会被网盘
                    // 按多设备计数（设备数超限）并限速到几十 Kbps，停用并行。
                    result[2] = new ResponseInputStream(response);
                    result[3] = responseHeaders(response);
                } else {
                    int code = response.code();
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
        if (m3u8Content.startsWith("\ufeff")) m3u8Content = m3u8Content.substring(1);
        String[] m3u8Lines = m3u8Content.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder processedM3u8 = new StringBuilder();
        boolean nextIsVariant = false;

        for (String line : m3u8Lines) {
            String item = line.trim();
            if (item.length() == 0) {
                processedM3u8.append(line).append("\n");
            } else if (item.startsWith("#")) {
                processedM3u8.append(rewriteUriAttributes(m3u8Url, line, params)).append("\n");
                nextIsVariant = item.startsWith("#EXT-X-STREAM-INF");
            } else {
                String type = nextIsVariant || isM3u8Url(item) ? "m3u8" : "media";
                processedM3u8.append(joinUrl(m3u8Url, line, type, params)).append("\n");
                nextIsVariant = false;
            }
        }
        return processedM3u8.toString().replace("\\n\\n", "\n");
    }

    private static String rewriteUriAttributes(String base, String line, Map<String, String> params) {
        Matcher matcher = URI_ATTR.matcher(line);
        StringBuffer buffer = new StringBuffer();
        while (matcher.find()) {
            String uri = matcher.group(1);
            String type = proxyTypeForUriAttr(line, uri);
            String replacement = "URI=\"" + joinUrl(base, uri, type, params) + "\"";
            matcher.appendReplacement(buffer, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(buffer);
        return buffer.toString();
    }

    private static String proxyTypeForUriAttr(String line, String uri) {
        String upper = line == null ? "" : line.toUpperCase();
        if (upper.startsWith("#EXT-X-KEY") || upper.startsWith("#EXT-X-SESSION-KEY")) return "key";
        if (isM3u8Url(uri) || upper.startsWith("#EXT-X-I-FRAME-STREAM-INF")) return "m3u8";
        return "media";
    }

    private static boolean isM3u8Url(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase();
        int query = lower.indexOf('?');
        if (query >= 0) lower = lower.substring(0, query);
        return lower.endsWith(".m3u8") || lower.endsWith(".m3u");
    }

    private static String joinUrl(String base, String url, String type, Map<String, String> params) {
        if (base == null) base = "";
        if (url == null) url = "";
        try {
            url = url.trim();
            if (url.startsWith("data:") || url.startsWith("blob:")) return url;
            URI baseUri = new URI(base.trim());
            URI urlUri = new URI(url);
            String proxyUrl = ControlManager.get().getAddress(true) + "proxy?go=live&type=" + type + headerQuery(params) + "&url=";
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
        for (Map.Entry<String, String> e : params.entrySet()) {
            String k = e.getKey();
            if (k == null || e.getValue() == null || e.getValue().length() == 0) continue;
            String lk = k.toLowerCase();
            if (!lk.startsWith("x-")) continue;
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
        String contentType = response.header("Content-Type");
        if (contentType != null && contentType.length() > 0) return contentType;
        if ("key".equals(type)) return "application/octet-stream";
        String lower = url == null ? "" : url.toLowerCase();
        int query = lower.indexOf('?');
        if (query >= 0) lower = lower.substring(0, query);
        if (lower.endsWith(".m4s") || lower.endsWith(".mp4") || lower.endsWith(".m4v")) return "video/mp4";
        if (lower.endsWith(".aac")) return "audio/aac";
        if (lower.endsWith(".vtt")) return "text/vtt";
        return "video/mp2t";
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

        ResponseInputStream(Response response) {
            super(response.body().byteStream());
            this.response = response;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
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
