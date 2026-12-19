package com.xunlei.downloadlib;
import android.content.Context;
import com.xunlei.downloadlib.parameter.TorrentFileInfo;
import com.xunlei.downloadlib.parameter.TorrentInfo;
import com.xunlei.downloadlib.parameter.XLTaskInfo;
public class XLTaskHelper {
    private static final XLTaskHelper I = new XLTaskHelper();
    public static void init(Context c, String k, String v) {}
    public static XLTaskHelper instance() { return I; }
    public long addMagentTask(String u, String p, String n) { return 0; }
    public long addThunderTask(String u, String p, String n) { return 0; }
    public long addTorrentTask(String p, String c, int i) { return 0; }
    public void stopTask(long t) {}
    public void deleteTask(long t, String p) {}
    public XLTaskInfo getTaskInfo(long t) { return new XLTaskInfo(); }
    public TorrentFileInfo getBtSubTaskInfo(long t, int i) { TorrentFileInfo f = new TorrentFileInfo(); f.mTaskInfo = new XLTaskInfo(); return f; }
    public String getFileName(String u) { return ""; }
    public String getLoclUrl(String p) { return null; }
    public TorrentInfo getTorrentInfo(String p) { return new TorrentInfo(); }
}
