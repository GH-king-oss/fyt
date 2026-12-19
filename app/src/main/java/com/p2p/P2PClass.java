package com.p2p;

import java.io.File;
import java.util.concurrent.Executors;


public class P2PClass {
    private static final String TAG = "P2PClass";

    public static int port = 8087;

    public String path = null;

    class init extends Thread {

        final String CardPath;

        init(String str) {
            this.CardPath = str;
        }

        public void run() {  }
            P2PClass.port = 8087;
        }
    }

    // 迅雷/P2P 已禁用（保护硬盘）：不加载 native 库，文件保留不删除。
    static { }

    public P2PClass(String str) {
        path = str + "/jpali";
        File file = new File(path);
        if (!file.exists()) {
            file.mkdirs();
        }
        port = 8087; // disabled, no P2P download
        //Executors.newCachedThreadPool().execute(new init(str));
    }


    private final native void XGFilmCloseFile(long j);

    private final native long XGFilmOpenFile(byte[] bArr);

    private final native int XGFilmReadFile(long j, long j2, int i, byte[] bArr);

    private final native int dosetupload(int i);

    private final native void doxSetP2PPauseUpdate(int i);

    private final native int doxadd(byte[] bArr);

    private final native int doxcheck(byte[] bArr);

    private final native int doxdel(byte[] bArr);

    private final native int doxdelall();

    private final native int doxdownload(byte[] bArr);

    private final native int doxendhttpd();

    private final native String doxgetVersion();

    private final native String doxgethostbynamehook(String str);

    private final native String doxgetlocalAddress();

    private final native String doxgettaskstat(int i);

    private final native int doxpause(byte[] bArr);

    private final native int doxsave();

    private final native int doxsetduration(int i);

    private final native int doxstart(byte[] bArr);

    private final native int doxstarthttpd(byte[] bArr, byte[] bArr2);

    private final native int doxterminate();

    private final native long getdownsize(int i);

    private final native long getfilesize(int i);

    private final native long getlocalfilesize(byte[] bArr);

    private final native int getpercent();

    private final native long getspeed(int i);


    public int P2Pdoxstart(byte[] bArr) { return 0; }

    public int P2Pdoxdownload(byte[] bArr) { return 0; }

    public int P2Pdoxterminate() { return 0; }

    public int P2Pdosetupload(int i) { return 0; }

    public int P2Pdoxcheck(byte[] bArr) { return 0; }

    public int P2Pdoxadd(byte[] bArr) { return 0; }

    public int P2Pdoxpause(byte[] bArr) { return 0; }

    public int P2Pdoxdel(byte[] bArr) { return 0; }

    public int P2PdoxdelAll() { return 0; }

    public long P2Pgetspeed(int i) { return 0L; }

    public long P2Pgetdownsize(int i) { return 0L; }

    public long P2Pgetfilesize(int i) { return 0L; }

    public int P2Pgetpercent() { return 0; }

    public long P2Pgetlocalfilesize(byte[] bArr) { return 0L; }

    public long P2Pdosetduration(int i) { return 0L; }

    public String getServiceAddress() { return ""; }

    public int P2Pdoxstarthttpd(byte[] bArr, byte[] bArr2) { return 0; }

    public int P2Pdoxsave() { return 0; }

    public int P2Pdoxendhttpd() { return 0; }

    public String getVersion() { return ""; }

    public long xGFilmOpenFile(byte[] bArr) { return 0L; }

    public void xGFilmCloseFile(long j) {  }

    public int xGFilmReadFile(long j, long j2, int i, byte[] bArr) { return 0; }

    public void setP2PPauseUpdate(int i) {  }

    public String getTouPingUrl() { return ""; }

    public String P2Pdoxgettaskstat(int i) { return ""; }
}