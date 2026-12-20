package com.github.tvbox.osc.util;

// 日志全关（用户要求）：空实现，不输出 logcat；crash.log 文件保留在 App 崩溃处理器
public class LOG {
    public static void e(String msg) {}
    public static void i(String msg) {}
    public static void longI(String prefix, String msg) {}
    public static void longE(String prefix, String msg) {}
}
