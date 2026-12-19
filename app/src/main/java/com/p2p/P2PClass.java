package com.p2p;
// 迅雷/磁力已删除（保护硬盘）：保留原 API 空桩，无 native 加载、无下载。
public class P2PClass {
    public static int port = 0;
    public String path = null;
    public P2PClass(String str) { path = str; }
    public int P2Pdoxstart(byte[] bArr) { return -1; }
    public int P2Pdoxdownload(byte[] bArr) { return -1; }
    public int P2Pdoxterminate() { return -1; }
    public int P2Pdosetupload(int i) { return -1; }
    public int P2Pdoxcheck(byte[] bArr) { return -1; }
    public int P2Pdoxadd(byte[] bArr) { return -1; }
    public int P2Pdoxpause(byte[] bArr) { return -1; }
    public int P2Pdoxdel(byte[] bArr) { return -1; }
    public int P2PdoxdelAll() { return -1; }
    public long P2Pgetspeed(int i) { return 0; }
    public long P2Pgetdownsize(int i) { return 0; }
    public long P2Pgetfilesize(int i) { return 0; }
    public int P2Pgetpercent() { return 0; }
    public long P2Pgetlocalfilesize(byte[] bArr) { return 0; }
    public long P2Pdosetduration(int i) { return 0; }
    public String getServiceAddress() { return ""; }
    public int P2Pdoxstarthttpd(byte[] bArr, byte[] bArr2) { return -1; }
    public int P2Pdoxsave() { return -1; }
    public int P2Pdoxendhttpd() { return -1; }
    public String getVersion() { return ""; }
    public long xGFilmOpenFile(byte[] bArr) { return -1; }
    public void xGFilmCloseFile(long j) {}
    public int xGFilmReadFile(long j, long j2, int i, byte[] bArr) { return -1; }
    public void setP2PPauseUpdate(int i) {}
    public String getTouPingUrl() { return ""; }
    public String P2Pdoxgettaskstat(int i) { return ""; }
}
