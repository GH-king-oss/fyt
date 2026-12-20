package com.github.tvbox.osc.base;

import android.content.Context;
import android.content.Intent;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.PermissionChecker;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.callback.EmptyCallback;
import com.github.tvbox.osc.callback.LoadingCallback;
import com.github.tvbox.osc.util.AppManager;
import com.kingja.loadsir.callback.Callback;
import com.kingja.loadsir.core.LoadService;
import com.kingja.loadsir.core.LoadSir;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;

import me.jessyan.autosize.AutoSizeConfig;
import me.jessyan.autosize.AutoSizeCompat;
import me.jessyan.autosize.internal.CustomAdapt;
import xyz.doikki.videoplayer.util.CutoutUtil;

/**
 * @author pj567
 * @date :2020/12/17
 * @description:
 */
public abstract class BaseActivity extends AppCompatActivity implements CustomAdapt {
    protected Context mContext;
    private LoadService mLoadService;

    private static float screenRatio = -100.0f;
    private final Runnable refreshAutoSizeRunnable = new Runnable() {
        @Override
        public void run() {
            if (shouldRefreshAutoSize()) {
                refreshAutoSize();
            }
        }
    };
    private final Runnable hideSysBarRunnable = new Runnable() {
        @Override
        public void run() {
            hideSysBar();
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        try {
            if (screenRatio < 0) {
                DisplayMetrics dm = new DisplayMetrics();
                getWindowManager().getDefaultDisplay().getMetrics(dm);
                updateScreenRatio(dm);
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
        super.onCreate(savedInstanceState);
        setContentView(getLayoutResID());
        mContext = this;
        initSystemUiListener();
        CutoutUtil.adaptCutoutAboveAndroidP(mContext, true);//设置刘海
        AppManager.getInstance().addActivity(this);
        init();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSysBar();
        changeWallpaper(false);
        if (shouldRefreshAutoSize()) {
            refreshAutoSize();
            scheduleRefreshAutoSize();
        }
    }

    public void hideSysBar() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            int uiOptions = getWindow().getDecorView().getSystemUiVisibility();
            uiOptions |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
            uiOptions |= View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            uiOptions |= View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            uiOptions |= View.SYSTEM_UI_FLAG_HIDE_NAVIGATION;
            uiOptions |= View.SYSTEM_UI_FLAG_FULLSCREEN;
            uiOptions |= View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            getWindow().getDecorView().setSystemUiVisibility(uiOptions);
        }
    }

    private void initSystemUiListener() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            final View decorView = getWindow().getDecorView();
            decorView.setOnSystemUiVisibilityChangeListener(new View.OnSystemUiVisibilityChangeListener() {
                @Override
                public void onSystemUiVisibilityChange(int visibility) {
                    int hiddenBars = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN;
                    if ((visibility & hiddenBars) != hiddenBars) {
                        decorView.removeCallbacks(hideSysBarRunnable);
                        decorView.postDelayed(hideSysBarRunnable, 300);
                    }
                }
            });
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        getWindow().getDecorView().removeCallbacks(refreshAutoSizeRunnable);
        getWindow().getDecorView().removeCallbacks(hideSysBarRunnable);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSysBar();
            if (shouldRefreshAutoSize()) {
                scheduleRefreshAutoSize();
            }
        }
    }

    protected boolean shouldRefreshAutoSize() {
        return false;
    }

    private void scheduleRefreshAutoSize() {
        View decorView = getWindow().getDecorView();
        decorView.removeCallbacks(refreshAutoSizeRunnable);
        decorView.postDelayed(refreshAutoSizeRunnable, 300);
    }

    private void refreshAutoSize() {
        try {
            DisplayMetrics dm = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getMetrics(dm);
            if (dm.widthPixels <= 0 || dm.heightPixels <= 0) {
                return;
            }
            updateScreenRatio(dm);
            AutoSizeConfig.getInstance()
                    .setScreenWidth(dm.widthPixels)
                    .setScreenHeight(dm.heightPixels);
            AutoSizeCompat.autoConvertDensityOfCustomAdapt(super.getResources(), this);
            getWindow().getDecorView().requestLayout();
        } catch (Throwable th) {
            th.printStackTrace();
        }
    }

    private void updateScreenRatio(DisplayMetrics dm) {
        int screenWidth = dm.widthPixels;
        int screenHeight = dm.heightPixels;
        int min = Math.min(screenWidth, screenHeight);
        if (min > 0) {
            screenRatio = (float) Math.max(screenWidth, screenHeight) / (float) min;
        }
    }

    @Override
    public Resources getResources() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AutoSizeCompat.autoConvertDensityOfCustomAdapt(super.getResources(), this);
        }
        return super.getResources();
    }

    public boolean hasPermission(String permission) {
        boolean has = true;
        try {
            has = PermissionChecker.checkSelfPermission(this, permission) == PermissionChecker.PERMISSION_GRANTED;
        } catch (Exception e) {
            e.printStackTrace();
        }
        return has;
    }

    protected abstract int getLayoutResID();

    protected abstract void init();

    protected void setLoadSir(View view) {
        if (mLoadService == null) {
            mLoadService = LoadSir.getDefault().register(view, new Callback.OnReloadListener() {
                @Override
                public void onReload(View v) {
                }
            });
        }
    }

    protected void showLoading() {
        if (mLoadService != null) {
            mLoadService.showCallback(LoadingCallback.class);
        }
    }

    protected boolean isLoading() {
        if (mLoadService != null && mLoadService.getCurrentCallback() != null) {
            return mLoadService.getCurrentCallback().equals(LoadingCallback.class);
        }
        return false;
    }

    protected void showEmpty() {
        if (null != mLoadService) {
            mLoadService.showCallback(EmptyCallback.class);
        }
    }

    protected void showSuccess() {
        if (null != mLoadService) {
            mLoadService.showSuccess();
        }
    }

    @Override
    protected void onDestroy() {
        AppManager.getInstance().removeActivity(this);
        super.onDestroy();
        AppManager.getInstance().finishActivity(this);
    }

    public void jumpActivity(Class<? extends BaseActivity> clazz) {
        Intent intent = new Intent(mContext, clazz);
        startActivity(intent);
    }

    public void jumpActivity(Class<? extends BaseActivity> clazz, Bundle bundle) {
        Intent intent = new Intent(mContext, clazz);
        intent.putExtras(bundle);
        startActivity(intent);
    }

    protected String getAssetText(String fileName) {
        StringBuilder stringBuilder = new StringBuilder();
        try {
            AssetManager assets = getAssets();
            BufferedReader bf = new BufferedReader(new InputStreamReader(assets.open(fileName)));
            String line;
            while ((line = bf.readLine()) != null) {
                stringBuilder.append(line);
            }
            return stringBuilder.toString();
        } catch (IOException e) {
            e.printStackTrace();
        }
        return "";
    }

    @Override
    public float getSizeInDp() {
        return isBaseOnWidth() ? 1280 : 720;
    }

    @Override
    public boolean isBaseOnWidth() {
        return !(screenRatio >= 4.0f);
    }

    protected static BitmapDrawable globalWp = null;
    // 壁纸缓存键：文件长度+修改时间。旧实现每次 onResume 都在主线程重新
    // decodeFile（缓存命中也不 return），默认图 app_bg 在 drawable(mdpi) 里
    // 还会被密度放大解码，是冷启动/回主页卡顿的直接来源。
    private static long wpCacheKey = -1L;
    private static boolean wpDecoding = false;
    private static BitmapDrawable defaultBg = null;

    public void changeWallpaper(boolean force) {
        final File wp = new File(getFilesDir().getAbsolutePath() + "/wp");
        if (!wp.exists()) {
            globalWp = null;
            wpCacheKey = -1L;
            if (defaultBg != null) {
                applyBackground(defaultBg);
            } else {
                // 默认图也后台解码，首帧先是深色骨架背景，好了再换上。
                decodeDefaultBackgroundAsync();
            }
            return;
        }
        final long key = wp.length() * 31L + wp.lastModified();
        if (!force && globalWp != null && key == wpCacheKey) {
            applyBackground(globalWp);
            return;
        }
        // 首帧先用已有缓存/默认图占位，解码放后台，好了再换上，不堵主线程。
        if (globalWp != null) applyBackground(globalWp);
        else if (defaultBg != null) applyBackground(defaultBg);
        synchronized (BaseActivity.class) {
            if (wpDecoding && !force) return;
            wpDecoding = true;
        }
        final android.content.Context appCtx = getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                BitmapDrawable decoded = null;
                try {
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(wp.getAbsolutePath(), opts);
                    // 降采样：结果不小于 1280x720 的前提下取最大 2 的幂采样率；
                    // inScaled=false 避免按密度再放大一遍。
                    int sample = 1;
                    while (opts.outWidth / (sample * 2) >= 1280 || opts.outHeight / (sample * 2) >= 720) {
                        sample *= 2;
                    }
                    opts.inJustDecodeBounds = false;
                    opts.inSampleSize = sample;
                    opts.inScaled = false;
                    android.graphics.Bitmap bmp = BitmapFactory.decodeFile(wp.getAbsolutePath(), opts);
                    if (bmp != null) decoded = new BitmapDrawable(appCtx.getResources(), bmp);
                } catch (Throwable ignored) {
                }
                final BitmapDrawable result = decoded;
                synchronized (BaseActivity.class) { wpDecoding = false; }
                if (result == null) return;
                // 解码期间壁纸被删/被换：丢弃旧结果，下次 onResume/force 重解。
                if (!wp.exists() || wp.length() * 31L + wp.lastModified() != key) return;
                globalWp = result;
                wpCacheKey = key;
                final View decor = getWindow() != null ? getWindow().getDecorView() : null;
                if (decor != null) {
                    decor.post(new Runnable() {
                        @Override public void run() {
                            if (!isFinishing()) applyBackground(result);
                        }
                    });
                }
            }
        }, "wallpaper-decode");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private void applyBackground(BitmapDrawable drawable) {
        if (drawable != null && getWindow() != null) {
            getWindow().setBackgroundDrawable(drawable);
        }
    }

    // 默认背景只解码一次、后台解码且不按密度放大（原图 1280x720，mdpi 桶
    // 在高密度电视上会被放大到 2560x1440，内存和首帧绘制都翻倍）。
    private static boolean defaultBgDecoding = false;

    private void decodeDefaultBackgroundAsync() {
        synchronized (BaseActivity.class) {
            if (defaultBgDecoding || defaultBg != null) return;
            defaultBgDecoding = true;
        }
        final android.content.Context appCtx = getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                BitmapDrawable decoded = null;
                try {
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inScaled = false;
                    android.graphics.Bitmap bmp = BitmapFactory.decodeResource(
                            appCtx.getResources(), R.drawable.app_bg, opts);
                    if (bmp != null) decoded = new BitmapDrawable(appCtx.getResources(), bmp);
                } catch (Throwable ignored) {
                }
                synchronized (BaseActivity.class) { defaultBgDecoding = false; }
                if (decoded == null) return;
                defaultBg = decoded;
                final BitmapDrawable result = decoded;
                final View decor = getWindow() != null ? getWindow().getDecorView() : null;
                if (decor != null) {
                    decor.post(new Runnable() {
                        @Override public void run() {
                            // 期间若已换上自定义壁纸，不要覆盖。
                            if (!isFinishing() && globalWp == null) applyBackground(result);
                        }
                    });
                }
            }
        }, "wallpaper-default");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }
}