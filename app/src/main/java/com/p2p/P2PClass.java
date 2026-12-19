package com.p2p;

// 迅雷/磁力已删除（保护硬盘）。保留空桩类：蜘蛛 jar 若引用 com.p2p.P2PClass
// 不会因类缺失 NoClassDefFoundError 闪退。无 native 加载，无下载行为。
public class P2PClass {
    public static int port = 0;
    public String path = null;

    public P2PClass(String str) {
        path = str;
    }
}
