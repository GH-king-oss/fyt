package com.github.tvbox.osc.util;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.bean.ProxyRule;
import com.github.tvbox.osc.player.danmu.Parser;
import com.github.tvbox.osc.util.net.OkProxySelector;
import com.github.tvbox.osc.util.net.ProxyAuthenticator;
import com.github.tvbox.osc.util.SSL.SSLSocketFactoryCompat;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.lzy.okgo.OkGo;
import com.lzy.okgo.https.HttpsUtils;
import com.lzy.okgo.interceptor.HttpLoggingInterceptor;
import com.lzy.okgo.model.HttpHeaders;
import com.orhanobut.hawk.Hawk;

import java.io.File;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509TrustManager;

import okhttp3.Cache;
import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.dnsoverhttps.DnsOverHttps;
import okhttp3.internal.Version;
import xyz.doikki.videoplayer.exo.ExoMediaSourceHelper;


public class OkGoHelper {
    public static final long DEFAULT_MILLISECONDS = 20000;      //默认的超时时间

    // 内置doh json
    private static final String dnsConfigJson = "["
            + "{\"name\": \"腾讯\", \"url\": \"https://doh.pub/dns-query\"},"
            + "{\"name\": \"阿里\", \"url\": \"https://dns.alidns.com/dns-query\"},"
            + "{\"name\": \"360\", \"url\": \"https://doh.360.cn/dns-query\"}"
            + "]";
    static OkHttpClient ItvClient = null;
    private static OkProxySelector proxySelector = null;
    private static ProxyAuthenticator proxyAuthenticator = null;

    public static synchronized OkProxySelector proxySelector() {
        if (proxySelector == null) proxySelector = new OkProxySelector();
        return proxySelector;
    }

    public static synchronized ProxyAuthenticator proxyAuthenticator() {
        if (proxyAuthenticator == null) proxyAuthenticator = new ProxyAuthenticator(proxySelector());
        return proxyAuthenticator;
    }

    public static synchronized void setProxyList(List<ProxyRule> proxyRules) {
        proxySelector().clear();
        if (proxyRules != null && !proxyRules.isEmpty()) proxySelector().addAll(proxyRules);
        com.github.catvod.net.OkHttp.reset();
    }

    static void initExoOkHttpClient() {
        OkHttpClient base = getDefaultClient();
        OkHttpClient.Builder builder = base != null ? base.newBuilder() : new OkHttpClient.Builder();
        HttpLoggingInterceptor loggingInterceptor = new HttpLoggingInterceptor("OkExoPlayer");

        if (Hawk.get(HawkConfig.DEBUG_OPEN, false)) {
            loggingInterceptor.setPrintLevel(HttpLoggingInterceptor.Level.BODY);
            loggingInterceptor.setColorLevel(Level.INFO);
        } else {
            loggingInterceptor.setPrintLevel(HttpLoggingInterceptor.Level.NONE);
            loggingInterceptor.setColorLevel(Level.OFF);
        }
        builder.addInterceptor(loggingInterceptor);

        // Exo 播放长连接：明确无 callTimeout（即使以后 defaultClient 加了也不继承）
        builder.callTimeout(0, TimeUnit.MILLISECONDS);
        builder.retryOnConnectionFailure(true);
        builder.followRedirects(true);
        builder.followSslRedirects(true);
        builder.proxySelector(proxySelector());
        builder.proxyAuthenticator(proxyAuthenticator());


        try {
            setOkHttpSsl(builder);
        } catch (Throwable th) {
            th.printStackTrace();
        }

//        builder.dns(dnsOverHttps);
        builder.dns(new CustomDns());
        ItvClient=builder.build();

        ExoMediaSourceHelper.getInstance(App.getInstance()).setOkClient(ItvClient);
    }

    public static DnsOverHttps dnsOverHttps = null;

    public static ArrayList<String> dnsHttpsList = new ArrayList<>();

    public static boolean is_doh = false;
    public static Map<String, String> myHosts = null;

    /** 坏 DoH 配置（空/非 JSON/非数组）回退内置列表，绝不抛。 */
    private static JsonArray parseDohConfig() {
        String json = Hawk.get(HawkConfig.DOH_JSON, "");
        if (json == null || json.trim().isEmpty()) json = dnsConfigJson;
        try {
            com.google.gson.JsonElement element = JsonParser.parseString(json);
            if (element != null && element.isJsonArray()) return element.getAsJsonArray();
        } catch (Exception ignored) {
        }
        return JsonParser.parseString(dnsConfigJson).getAsJsonArray();
    }

    private static String dohString(JsonObject config, String key, String fallback) {
        try {
            if (config != null && config.has(key) && config.get(key).isJsonPrimitive()) {
                String value = config.get(key).getAsString();
                if (value != null) return value;
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    public static String getDohUrl(int type) {
        JsonArray jsonArray = parseDohConfig();
        if (type >= 1 && type <= jsonArray.size()
                && jsonArray.get(type - 1).isJsonObject()) {
            return dohString(jsonArray.get(type - 1).getAsJsonObject(), "url", "");
        }
        return "";
    }

    public static void setDnsList() {
        dnsHttpsList.clear();
        JsonArray jsonArray = parseDohConfig();
        dnsHttpsList.add("关闭");
        for (int i = 0; i < jsonArray.size(); i++) {
            String name = jsonArray.get(i).isJsonObject()
                    ? dohString(jsonArray.get(i).getAsJsonObject(), "name", "Unknown Name")
                    : "Unknown Name";
            dnsHttpsList.add(name);
        }
        Integer selector = Hawk.get(HawkConfig.DOH_URL, 0);
        if (selector == null || selector < 0 || selector + 1 > dnsHttpsList.size()) {
            Hawk.put(HawkConfig.DOH_URL, 0);
        }
        myHosts = ApiConfig.get().getMyHost();
    }

    private static List<InetAddress> DohIps(JsonArray ips) {
        List<InetAddress> inetAddresses = new ArrayList<>();
        if (ips != null) {
            for (int j = 0; j < ips.size(); j++) {
                try {
                    InetAddress inetAddress = InetAddress.getByName(ips.get(j).getAsString());
                    inetAddresses.add(inetAddress);  // 添加到 List 中
                } catch (Exception e) {
                    e.printStackTrace();  // 处理无效的 IP 字符串
                }
            }
        }
        return inetAddresses;
    }

    static void initDnsOverHttps() {
        Integer dohSelector = Hawk.get(HawkConfig.DOH_URL, 0);
        if (dohSelector == null || dohSelector < 0) dohSelector = 0;
        JsonArray ips = null;
        try {
            dnsHttpsList.clear();
            dnsHttpsList.add("关闭");
            JsonArray jsonArray = parseDohConfig();
            if (dohSelector > jsonArray.size()) {
                Hawk.put(HawkConfig.DOH_URL, 0);
                dohSelector = 0;
            }
            for (int i = 0; i < jsonArray.size(); i++) {
                if (!jsonArray.get(i).isJsonObject()) {
                    dnsHttpsList.add("Unknown Name");
                    continue;
                }
                JsonObject dnsConfig = jsonArray.get(i).getAsJsonObject();
                dnsHttpsList.add(dohString(dnsConfig, "name", "Unknown Name"));
                if (dohSelector == (i + 1) && dnsConfig.has("ips")
                        && dnsConfig.get("ips").isJsonArray()) {
                    ips = dnsConfig.getAsJsonArray("ips");
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            dohSelector = 0;
            ips = null;
        }

        OkHttpClient.Builder builder = new OkHttpClient.Builder();
        builder.proxySelector(proxySelector());
        builder.proxyAuthenticator(proxyAuthenticator());
        HttpLoggingInterceptor loggingInterceptor = new HttpLoggingInterceptor("OkExoPlayer");
        if (Hawk.get(HawkConfig.DEBUG_OPEN, false)) {
            loggingInterceptor.setPrintLevel(HttpLoggingInterceptor.Level.BODY);
            loggingInterceptor.setColorLevel(Level.INFO);
        } else {
            loggingInterceptor.setPrintLevel(HttpLoggingInterceptor.Level.NONE);
            loggingInterceptor.setColorLevel(Level.OFF);
        }
        builder.addInterceptor(loggingInterceptor);
        try {
            setOkHttpSsl(builder);
        } catch (Throwable th) {
            th.printStackTrace();
        }
        // DoH 是小查询：总时长有界，防 DNS 挂起拖住所有请求
        builder.connectTimeout(10, TimeUnit.SECONDS);
        builder.readTimeout(10, TimeUnit.SECONDS);
        builder.writeTimeout(10, TimeUnit.SECONDS);
        builder.callTimeout(10, TimeUnit.SECONDS);
        builder.cache(new Cache(new File(App.getInstance().getCacheDir().getAbsolutePath(), "dohcache"), 100 * 1024 * 1024));
        OkHttpClient dohClient = builder.build();
        String dohUrl = getDohUrl(dohSelector);
        HttpUrl parsedDohUrl = null;
        if (dohUrl != null && !dohUrl.trim().isEmpty()) {
            try {
                parsedDohUrl = HttpUrl.get(dohUrl.trim());
            } catch (Exception ignored) {
                parsedDohUrl = null; // 坏 URL 回退关闭 DoH（url=null 走系统 DNS）
            }
        }
        // bootstrap 仅在有合法 URL 时给：url=null 时 DnsOverHttps 构造会解引用 url.host()
        List<InetAddress> bootstrapHosts = null;
        if (parsedDohUrl != null && ips != null
                && !"https://doh.pub/dns-query".equals(dohUrl)) {
            bootstrapHosts = DohIps(ips);
            if (bootstrapHosts.isEmpty()) bootstrapHosts = null;
        }
        dnsOverHttps = new DnsOverHttps.Builder().client(dohClient)
                .url(parsedDohUrl).bootstrapDnsHosts(bootstrapHosts).build();
    }

    // 自定义 DNS 解析器
    static class CustomDns implements Dns {
        private  ConcurrentHashMap<String, List<InetAddress>> map;
        private final String excludeIps = "2409:8087:6c02:14:100::14,2409:8087:6c02:14:100::18,39.134.108.253,39.134.108.245";

        // 接收外部注入的 DoH 实例
        public CustomDns() {
        }
        @NonNull
        @Override
        public List<InetAddress> lookup(@NonNull String hostname) throws UnknownHostException {
            String originalHost = hostname;
            Map<String, String> hosts = myHosts;
            if (hosts == null) hosts = ApiConfig.get().getMyHost();
            if(hosts != null && !hosts.isEmpty() && hosts.containsKey(hostname)) {
                hostname=hosts.get(hostname);
            }
            assert hostname != null;
            if (isValidIpAddress(hostname)) {
                return Collections.singletonList(InetAddress.getByName(hostname));
            }
            else {
                Dns dns = dnsOverHttps != null ? dnsOverHttps : Dns.SYSTEM;
                return  dns.lookup(hostname);
            }
        }

        public synchronized void mapHosts(Map<String,String> hosts) throws UnknownHostException {
            map=new ConcurrentHashMap<>();
            for (Map.Entry<String, String> entry : hosts.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();
                if(isValidIpAddress(value)){
                    map.put(key,Collections.singletonList(InetAddress.getByName(value)));
                }else {
                    map.put(key,getAllByName(value));
                }
            }
        }

        private List<InetAddress> getAllByName(String host) {
            try {
                // 获取所有与主机名关联的 IP 地址
                InetAddress[] allAddresses = InetAddress.getAllByName(host);
                if(excludeIps.isEmpty())return Arrays.asList(allAddresses);
                // 创建一个列表用于存储有效的 IP 地址
                List<InetAddress> validAddresses = new ArrayList<>();
                Set<String> excludeIpsSet = new HashSet<>();
                for (String ip : excludeIps.split(",")) {
                    excludeIpsSet.add(ip.trim());  // 添加到集合，去除多余的空格
                }
                for (InetAddress address : allAddresses) {
                    if (!excludeIpsSet.contains(address.getHostAddress())) {
                        validAddresses.add(address);
                    }
                }
                return validAddresses;
            } catch (Exception e) {
                return new ArrayList<>();
            }
        }

        //简单判断减少开销
        private boolean isValidIpAddress(String str) {
            if (str.indexOf('.') > 0) return isValidIPv4(str);
            return str.indexOf(':') > 0;
        }

        private boolean isValidIPv4(String str) {
            String[] parts = str.split("\\.");
            if (parts.length != 4) return false;
            for (String part : parts) {
                try {
                    Integer.parseInt(part);
                } catch (NumberFormatException e) {
                    return false;
                }
            }
            return true;
        }
    }

    static OkHttpClient defaultClient = null;
    static OkHttpClient noRedirectClient = null;

    public static OkHttpClient getDefaultClient() {
        return defaultClient;
    }

    public static OkHttpClient getNoRedirectClient() {
        return noRedirectClient;
    }

    public static OkHttpClient getItvClient() {
        return ItvClient;
    }

    /** 在共享 client 基础上派生一个总时长有界的 client（共享连接池/dispatcher）。 */
    public static OkHttpClient withCallTimeout(OkHttpClient base, long seconds) {
        if (base == null) return null;
        return base.newBuilder().callTimeout(seconds, TimeUnit.SECONDS).build();
    }

    public static void init() {
        initDnsOverHttps();

        OkHttpClient.Builder builder = new OkHttpClient.Builder();
        HttpLoggingInterceptor loggingInterceptor = new HttpLoggingInterceptor("OkGo");

        if (Hawk.get(HawkConfig.DEBUG_OPEN, false)) {
            loggingInterceptor.setPrintLevel(HttpLoggingInterceptor.Level.BODY);
            loggingInterceptor.setColorLevel(Level.INFO);
        } else {
            loggingInterceptor.setPrintLevel(HttpLoggingInterceptor.Level.NONE);
            loggingInterceptor.setColorLevel(Level.OFF);
        }

        //builder.retryOnConnectionFailure(false);

        builder.addInterceptor(loggingInterceptor);

        builder.readTimeout(DEFAULT_MILLISECONDS, TimeUnit.MILLISECONDS);
        builder.writeTimeout(DEFAULT_MILLISECONDS, TimeUnit.MILLISECONDS);
        builder.connectTimeout(DEFAULT_MILLISECONDS, TimeUnit.MILLISECONDS);

        builder.dns(new CustomDns());
        builder.proxySelector(proxySelector());
        builder.proxyAuthenticator(proxyAuthenticator());
        try {
            setOkHttpSsl(builder);
        } catch (Throwable th) {
            th.printStackTrace();
        }

        HttpHeaders.setUserAgent(Version.userAgent());

        OkHttpClient okHttpClient = builder.build();
        OkGo.getInstance().setOkHttpClient(okHttpClient);

        defaultClient = okHttpClient;

        builder.followRedirects(false);
        builder.followSslRedirects(false);
        // 嗅探/重定向探测是短请求，总时长有界（defaultClient 本身不加
        // callTimeout：它同时是 Exo/jar 下载的基底，长连接不能被砍）
        builder.callTimeout(30, TimeUnit.SECONDS);
        noRedirectClient = builder.build();

        initExoOkHttpClient();
        // 原 initPicasso 的副作用保留：共享 client 每 host 并发上限 10
        okHttpClient.dispatcher().setMaxRequestsPerHost(10);
    }

    public static synchronized void reloadDns() {
        initDnsOverHttps();

        OkHttpClient.Builder builder = new OkHttpClient.Builder();
        HttpLoggingInterceptor loggingInterceptor = new HttpLoggingInterceptor("OkGo");

        if (Hawk.get(HawkConfig.DEBUG_OPEN, false)) {
            loggingInterceptor.setPrintLevel(HttpLoggingInterceptor.Level.BODY);
            loggingInterceptor.setColorLevel(Level.INFO);
        } else {
            loggingInterceptor.setPrintLevel(HttpLoggingInterceptor.Level.NONE);
            loggingInterceptor.setColorLevel(Level.OFF);
        }

        builder.addInterceptor(loggingInterceptor);

        builder.readTimeout(DEFAULT_MILLISECONDS, TimeUnit.MILLISECONDS);
        builder.writeTimeout(DEFAULT_MILLISECONDS, TimeUnit.MILLISECONDS);
        builder.connectTimeout(DEFAULT_MILLISECONDS, TimeUnit.MILLISECONDS);

        builder.dns(new CustomDns());
        builder.proxySelector(proxySelector());
        builder.proxyAuthenticator(proxyAuthenticator());
        try {
            setOkHttpSsl(builder);
        } catch (Throwable th) {
            th.printStackTrace();
        }

        HttpHeaders.setUserAgent(Version.userAgent());

        OkHttpClient okHttpClient = builder.build();
        OkGo.getInstance().setOkHttpClient(okHttpClient);

        defaultClient = okHttpClient;

        builder.followRedirects(false);
        builder.followSslRedirects(false);
        // 嗅探/重定向探测是短请求，总时长有界（defaultClient 本身不加
        // callTimeout：它同时是 Exo/jar 下载的基底，长连接不能被砍）
        builder.callTimeout(30, TimeUnit.SECONDS);
        noRedirectClient = builder.build();

        initExoOkHttpClient();
        Parser.resetHttpClient();
        com.github.catvod.net.OkHttp.resetClient();
    }


    private static synchronized void setOkHttpSsl(OkHttpClient.Builder builder) {
        try {
            // 自定义一个信任所有证书的TrustManager，添加SSLSocketFactory的时候要用到
            final X509TrustManager trustAllCert =
                    new X509TrustManager() {
                        @Override
                        public void checkClientTrusted(java.security.cert.X509Certificate[] chain, String authType) throws CertificateException {
                        }

                        @Override
                        public void checkServerTrusted(java.security.cert.X509Certificate[] chain, String authType) throws CertificateException {
                        }

                        @Override
                        public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                            return new java.security.cert.X509Certificate[]{};
                        }
                    };
            final SSLSocketFactory sslSocketFactory = new SSLSocketFactoryCompat(trustAllCert);
            builder.sslSocketFactory(sslSocketFactory, trustAllCert);
            builder.hostnameVerifier(HttpsUtils.UnSafeHostnameVerifier);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
