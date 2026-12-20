package com.github.tvbox.osc.base;

import android.app.Activity;
import androidx.multidex.MultiDexApplication;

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
public class App extends MultiDexApplication {
    private static App instance;

    private static P2PClass p;
    public static String burl;
    private static String dashData;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        installCrashLogger();
        long t0 = android.os.SystemClock.elapsedRealtime();
        initParams();
        LoadSir.beginBuilder()
                .addCallback(new EmptyCallback())
                .addCallback(new LoadingCallback())
                .commit();
        AutoSizeConfig.getInstance().setCustomFragment(true).getUnitsManager()
                .setSupportDP(false)
                .setSupportSP(false)
                .setSupportSubunits(Subunits.MM);
        // 第一性原理：首帧只需 Hawk+尺寸适配；网络/EPG/服务器/数据库/播放器/JS 全部延后后台，不堵白屏
        new Thread(new Runnable() { @Override public void run() {
            try { OkGoHelper.init(); } catch (Throwable th) { th.printStackTrace(); }
            try { EpgUtil.init(); } catch (Throwable th) { th.printStackTrace(); }
            try { ControlManager.init(App.this); } catch (Throwable th) { th.printStackTrace(); }
            try { AppDataManager.init(); } catch (Throwable th) { th.printStackTrace(); }
            try { PlayerHelper.init(); } catch (Throwable th) { th.printStackTrace(); }
            try { QuickJSLoader.init(); } catch (Throwable th) { th.printStackTrace(); }
            try { FileUtils.cleanPlayerCache(); } catch (Throwable th) { th.printStackTrace(); }
        } }, "app-init").start();
        LOG.i("startup main-thread init ms=" + (android.os.SystemClock.elapsedRealtime() - t0));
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
        Hawk.put(HawkConfig.DEBUG_OPEN, false);
        Hawk.put(HawkConfig.PLAYER_IS_LIVE, false);
        // 只保留 MPV(3，默认)/EXO(2)/IJK(1)：系统/外部播放器等旧存量值迁移为 MPV。
        Hawk.put(HawkConfig.PLAY_TYPE,
                PlayerHelper.normalizePlayerType(Hawk.get(HawkConfig.PLAY_TYPE, 3)));
        if (Hawk.contains(HawkConfig.LIVE_PLAY_TYPE)) {
            try {
                Hawk.put(HawkConfig.LIVE_PLAY_TYPE,
                        PlayerHelper.normalizePlayerType(
                                Integer.parseInt(String.valueOf(Hawk.get(HawkConfig.LIVE_PLAY_TYPE, 3)))));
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