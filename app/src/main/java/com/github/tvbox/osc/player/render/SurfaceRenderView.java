package com.github.tvbox.osc.player.render;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.util.AttributeSet;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;

import androidx.annotation.NonNull;

import xyz.doikki.videoplayer.player.AbstractPlayer;
import xyz.doikki.videoplayer.render.IRenderView;
import xyz.doikki.videoplayer.render.MeasureHelper;

public class SurfaceRenderView extends SurfaceView implements IRenderView, SurfaceHolder.Callback {
    private MeasureHelper mMeasureHelper;

    private AbstractPlayer mMediaPlayer;
    private boolean mCallbackAdded;
    private int mSurfaceWidth;
    private int mSurfaceHeight;

    public SurfaceRenderView(Context context) {
        super(context);
    }

    public SurfaceRenderView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SurfaceRenderView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    {
        mMeasureHelper = new MeasureHelper();
        SurfaceHolder surfaceHolder = getHolder();
        surfaceHolder.addCallback(this);
        mCallbackAdded = true;
        surfaceHolder.setFormat(PixelFormat.RGBA_8888);
    }

    @Override
    public void attachToPlayer(@NonNull AbstractPlayer player) {
        this.mMediaPlayer = player;
        SurfaceHolder holder = getHolder();
        // release() 摘过回调后若 View 被复用，必须重新挂回调，否则 surface
        // 销毁/重建都通知不到播放器，后台回来必黑屏。
        if (!mCallbackAdded) {
            holder.addCallback(this);
            mCallbackAdded = true;
        }
        if (holder.getSurface() != null && holder.getSurface().isValid()) {
            player.setDisplay(holder);
        }
    }

    @Override
    public void setVideoSize(int videoWidth, int videoHeight) {
        if (videoWidth > 0 && videoHeight > 0) {
            mMeasureHelper.setVideoSize(videoWidth, videoHeight);
            requestLayout();
        }
    }

    @Override
    public void setVideoRotation(int degree) {
        mMeasureHelper.setVideoRotation(degree);
        setRotation(degree);
    }

    @Override
    public void setScaleType(int scaleType) {
        mMeasureHelper.setScreenScale(scaleType);
        requestLayout();
    }

    @Override
    public View getView() {
        return this;
    }

    @Override
    public Bitmap doScreenShot() {
        return null;
    }

    @Override
    public void release() {
        // 必须清掉播放器引用并摘回调：否则旧 View 迟到的 surfaceDestroyed 会对
        // 已释放/已被新 View 接管的播放器 setDisplay(null)，把新画面摘成黑屏。
        mMediaPlayer = null;
        getHolder().removeCallback(this);
        mCallbackAdded = false;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int[] measuredSize = mMeasureHelper.doMeasure(widthMeasureSpec, heightMeasureSpec);
        setMeasuredDimension(measuredSize[0], measuredSize[1]);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (mMediaPlayer != null) {
            // 先摘后绑强制重绑（同 Surface 对象去重问题，见 VideoView.resume）。
            mMediaPlayer.setDisplay(null);
            mMediaPlayer.setDisplay(holder);
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (mMediaPlayer != null) {
            // 尺寸变化只重新 setDisplay 同一 holder（MPV 侧写 android-surface-size
            // 更新输出尺寸）。绝不能先 setDisplay(null) 摘绑：首播 preparing 期间
            // surfaceChanged 会多次触发，摘绑会把 MPV vo/硬解 Surface 摘掉，
            // 造成黑屏有声（1.39 回归，EXO/IJK 能容忍、MPV 不能）。
            mSurfaceWidth = width;
            mSurfaceHeight = height;
            mMediaPlayer.setDisplay(holder);
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        if (mMediaPlayer != null) {
            mMediaPlayer.setDisplay(null);
        }
    }
}
