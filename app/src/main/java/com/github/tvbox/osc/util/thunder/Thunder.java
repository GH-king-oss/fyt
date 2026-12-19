package com.github.tvbox.osc.util.thunder;
import android.content.Context;
import com.github.tvbox.osc.bean.Movie;
import com.xunlei.downloadlib.parameter.XLTaskInfo;
import java.util.Map;
// 迅雷/磁力已删除（保护硬盘）：保留原 API 空桩，蜘蛛 jar 引用不缺类，无下载。
public class Thunder {
    public interface ThunderCallback {
        void status(int code, String info);
        void list(Map<Integer, String> urlMap);
        void play(String url);
    }
    public static void stop(Boolean bool) {}
    public static void parse(Context context, Movie.Video.UrlBean urlBean, ThunderCallback callback) {
        if (callback != null) callback.status(-1, "磁力/迅雷链接不支持播放");
    }
    public static boolean play(String url, ThunderCallback callback) {
        if (callback != null) callback.status(-1, "磁力/迅雷链接不支持播放");
        return false;
    }
    public static boolean isSupportUrl(String url) { return false; }
    public static boolean isFtp(String url) { return url != null && url.startsWith("ftp://"); }
    public static boolean isNetworkDownloadTask(String url) { return false; }
    public static void stopTask() {}
    public static XLTaskInfo getTaskInfo() { return null; }
    public static String getPlayUrl() { return ""; }
}
