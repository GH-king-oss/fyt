package com.github.tvbox.osc.base;

import android.app.Activity;
import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.callback.EmptyCallback;
import com.github.tvbox.osc.callback.LoadingCallback;
import com.github.tvbox.osc.data.AppDataManager;
import com.github.tvbox.osc.server.ControlManager;
import com.github.tvbox.osc.util.AppManager;
import com.github.tvbox.osc.util.EpgUtil;
import com.github.tvbox.osc.util.FileUtils;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.LOG;
import com.github.tvbox.osc.util.OkGoHelper;
import com.github.tvbox.osc.util.PlayerHelper;
import com.kingja.loadsir.core.LoadSir;
import com.orhanobut.hawk.Hawk;
import com.p2p.P2PClass;
import com.whl.quickjs.android.QuickJSLoader;
import com.github.catvod.crawler.JsLoader;

import me.jessyan.autosize.AutoSizeConfig;
import me.jessyan.autosize.unit.Subunits;

/**
 * @author pj567
 * @date :2020/12/17
 * @description:
 */
// minSdk 已是 21，系统原生 multidex；不再继承 MultiDexApplication，
// 省掉 attachBaseContext 里 multidex 库的类加载/校验（依赖保留，不删文件）。
public class App extends Application {
    private static App instance;

    private static P2PClass p;
    public static String burl;
    private static String dashData;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        installCrashLogger();
        initParams();
        ControlManager.init(this); // 仅赋值，必须同步：点配置地址时 ApiDialog 立即用 mContext，后台延后会 NPE 崩溃重进主页
        LoadSir.beginBuilder()
                .addCallback(new EmptyCallback())
                .addCallback(new LoadingCallback())
                .commit();
        AutoSizeConfig.getInstance().setCustomFragment(true).getUnitsManager()
                .setSupportDP(false)
                .setSupportSP(false)
                .setSupportSubunits(Subunits.MM);
        // 首帧只画主页骨架：只有 OkGo 立即后台初始化（配置抓取要用它的
        // DoH/代理/SSL 客户端，延后会让首个配置请求走兜底客户端）。
        new Thread(new Runnable() { @Override public void run() {
            try { OkGoHelper.init(); } catch (Throwable th) { th.printStackTrace(); }
        } }, "app-init-net").start();
        // EPG(245K assets 解析)/Room/IJK 三个 .so/QuickJS native/清缓存与首帧无关，
        // 延后到首帧画完再低优先级跑，不与 inflate/首帧抢 CPU 和 IO。
        // 各自都有懒加载兜底：EPG 只在直播页用、Room 在 get() 时建、
        // IJK 在建播放器时 loadLibrariesOnce、JS 蜘蛛用时再初始化。
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                Thread t = new Thread(new Runnable() { @Override public void run() {
                    try { QuickJSLoader.init(); } catch (Throwable th) { th.printStackTrace(); }
                    try { EpgUtil.init(); } catch (Throwable th) { th.printStackTrace(); }
                    try { AppDataManager.init(); } catch (Throwable th) { th.printStackTrace(); }
                    try { PlayerHelper.init(); } catch (Throwable th) { th.printStackTrace(); }
                    try { FileUtils.cleanPlayerCache(); } catch (Throwable th) { th.printStackTrace(); }
                } }, "app-init-deferred");
                t.setPriority(Thread.MIN_PRIORITY);
                t.start();
            }
        }, 1200);
    }

    // 崩溃日志落盘：下次打开若仍闪退，可从文件管理器取 crash.log 定案。
    private void installCrashLogger() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                try {
                    java.io.File dir = getExternalFilesDir(null);
                    if (dir == null) dir = getFilesDir();
                    java.io.FileWriter w = new java.io.FileWriter(new java.io.File(dir, "crash.log"), false);
                    w.write(new java.util.Date() + " thread=" + t.getName() + "\n");
                    java.io.PrintWriter pw = new java.io.PrintWriter(w);
                    e.printStackTrace(pw); pw.flush(); w.close();
                } catch (Throwable ignored) {}
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }

    private void initParams() {
        // Hawk
        Hawk.init(this).build();
        // 值没变就不写：Hawk.put 每次都加密+落盘，冷启动白写四次。
        if (Hawk.get(HawkConfig.DEBUG_OPEN, false)) Hawk.put(HawkConfig.DEBUG_OPEN, false);
        if (Hawk.get(HawkConfig.PLAYER_IS_LIVE, false)) Hawk.put(HawkConfig.PLAYER_IS_LIVE, false);
        // 只保留 MPV(3，默认)/EXO(2)/IJK(1)：系统/外部播放器等旧存量值迁移为 MPV。
        int playType = Hawk.get(HawkConfig.PLAY_TYPE, 3);
        int normalized = PlayerHelper.normalizePlayerType(playType);
        if (normalized != playType || !Hawk.contains(HawkConfig.PLAY_TYPE)) {
            Hawk.put(HawkConfig.PLAY_TYPE, normalized);
        }
        if (Hawk.contains(HawkConfig.LIVE_PLAY_TYPE)) {
            try {
                int liveType = Integer.parseInt(String.valueOf(Hawk.get(HawkConfig.LIVE_PLAY_TYPE, 3)));
                int liveNormalized = PlayerHelper.normalizePlayerType(liveType);
                if (liveNormalized != liveType) Hawk.put(HawkConfig.LIVE_PLAY_TYPE, liveNormalized);
            } catch (Throwable th) {
                Hawk.put(HawkConfig.LIVE_PLAY_TYPE, 3);
            }
        }
    }

    public static App getInstance() {
        return instance;
    }

    @Override
    public void onTerminate() {
        super.onTerminate();
        JsLoader.destroy();
    }


    private VodInfo vodInfo;
    public void setVodInfo(VodInfo vodinfo){
        this.vodInfo = vodinfo;
    }
    public VodInfo getVodInfo(){
        return this.vodInfo;
    }

    public static P2PClass getp2p() {
        try {
            if (p == null) {
                p = new P2PClass(FileUtils.getExternalCachePath());
            }
            return p;
        } catch (Exception e) {
            LOG.e(e.toString());
            return null;
        }
    }

    public Activity getCurrentActivity() {
        return AppManager.getInstance().currentActivity();
    }

    public void setDashData(String data) {
        dashData = data;
    }
    public String getDashData() {
        return dashData;
    }
}