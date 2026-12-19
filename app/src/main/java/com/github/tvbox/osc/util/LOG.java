package com.github.tvbox.osc.util;

import android.util.Log;

import java.util.regex.Pattern;

/**
 * @author pj567
 * @date :2020/12/18
 * @description:
 */
public class LOG {
    private static String TAG = "TVBox-runtime";
    private static final int MAX_LOG_LENGTH = 3000;

    // 请求头 map / Cookie / 鉴权信息不进 logcat（用户常把日志贴出来排障）。
    // 在 LOG 入口统一脱敏，调用方不用改；OkGo 的 HttpLoggingInterceptor
    // 另有 DEBUG_OPEN 开关（默认关）控制 BODY 级别。
    // Cookie/Authorization 的值可含 ';'/'='（如 "a=b; c=d"），一直脱敏到
    // 下一个 ", Key=" / '}' / 行尾，避免只遮第一段、后面的 cookie 对漏出。
    private static final Pattern SENSITIVE_HEADER = Pattern.compile(
            "(?i)\\b(cookie|set-cookie|authorization|proxy-authorization)(\\s*[:=]\\s*)[^\\n}]*?(?=(?:,\\s*[A-Za-z][\\w-]*\\s*=)|}|$)");
    private static final Pattern SENSITIVE_PAIR = Pattern.compile(
            "(?i)\\b(access[-_]?token|refresh[-_]?token|api[-_]?key|x-api-key|token|password|passwd|secret|signature|auth)(\\s*[:=]\\s*)[^\\s,;}\\]]+");
    private static final Pattern BEARER = Pattern.compile(
            "(?i)\\bBearer\\s+[^\\s,;}\\]]+");

    static String redact(String msg) {
        if (msg == null) return null;
        String out = SENSITIVE_HEADER.matcher(msg).replaceAll("$1$2***");
        out = SENSITIVE_PAIR.matcher(out).replaceAll("$1$2***");
        out = BEARER.matcher(out).replaceAll("Bearer ***");
        return out;
    }

    public static void e(String msg) {
        Log.e(TAG, "" + redact(msg));
    }

    public static void i(String msg) {
        Log.i(TAG, "" + redact(msg));
    }

    public static void longI(String prefix, String msg) {
        longLog(Log.INFO, prefix, msg);
    }

    public static void longE(String prefix, String msg) {
        longLog(Log.ERROR, prefix, msg);
    }

    private static void longLog(int priority, String prefix, String msg) {
        String text = msg == null ? "null" : redact(msg);
        String title = prefix == null ? "" : redact(prefix);
        int length = text.length();
        if (length <= MAX_LOG_LENGTH) {
            Log.println(priority, TAG, title + text);
            return;
        }
        int count = (length + MAX_LOG_LENGTH - 1) / MAX_LOG_LENGTH;
        for (int i = 0; i < count; i++) {
            int start = i * MAX_LOG_LENGTH;
            int end = Math.min(start + MAX_LOG_LENGTH, length);
            Log.println(priority, TAG, title + "[" + (i + 1) + "/" + count + "] " + text.substring(start, end));
        }
    }
}
