package xyz.doikki.videoplayer.render;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import xyz.doikki.videoplayer.player.AbstractPlayer;

@SuppressLint("ViewConstructor")
public class TextureRenderView extends TextureView implements IRenderView, TextureView.SurfaceTextureListener {
    private MeasureHelper mMeasureHelper;
    private SurfaceTexture mSurfaceTexture;

    @Nullable
    private AbstractPlayer mMediaPlayer;
    private Surface mSurface;

    public TextureRenderView(Context context) {
        super(context);
    }

    {
        mMeasureHelper = new MeasureHelper();
        setSurfaceTextureListener(this);
    }

    @Override
    public void attachToPlayer(@NonNull AbstractPlayer player) {
        this.mMediaPlayer = player;
        // 只有 texture 当前可用才绑：后台回来 resume 时 texture 可能还没
        // available，此时 mSurface 是已销毁的旧 Surface，绑上去只会黑屏；
        // 等 onSurfaceTextureAvailable 再绑。
        if (mSurface != null && isAvailable()) {
            player.setSurface(mSurface);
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
        return getBitmap();
    }

    @Override
    public void release() {
        mMediaPlayer = null;
        setSurfaceTextureListener(null);
        if (mSurface != null)
            mSurface.release();
        mSurface = null;
        if (mSurfaceTexture != null)
            mSurfaceTexture.release();
        // 清空引用：否则下次 onSurfaceTextureAvailable 会复用已 release 的 texture。
        mSurfaceTexture = null;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int[] measuredSize = mMeasureHelper.doMeasure(widthMeasureSpec, heightMeasureSpec);
        setMeasuredDimension(measuredSize[0], measuredSize[1]);
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture surfaceTexture, int width, int height) {
        if (mSurfaceTexture != null) {
            setSurfaceTexture(mSurfaceTexture);
            // 复用旧 texture 时也要把 Surface 重新交给播放器（后台回来黑屏有声的恢复路径）。
            if (mSurface == null) mSurface = new Surface(mSurfaceTexture);
            if (mMediaPlayer != null) {
                // 先摘后绑：同 Surface 对象时引擎可能去重跳过重绑（黑屏有声）。
                mMediaPlayer.setSurface(null);
                mMediaPlayer.setSurface(mSurface);
            }
        } else {
            mSurfaceTexture = surfaceTexture;
            mSurface = new Surface(surfaceTexture);
            if (mMediaPlayer != null) {
                mMediaPlayer.setSurface(mSurface);
            }
        }
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {

    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        // 摘掉播放器的 Surface：否则它继续往已销毁的 texture 渲染（黑屏有声），
        // 且 resume 时同对象去重会跳过重绑。返回 false 保留 texture 供复用，
        // onSurfaceTextureAvailable 时会把 Surface 重新交给播放器。
        if (mMediaPlayer != null) {
            mMediaPlayer.setSurface(null);
        }
        return false;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture surface) {

    }
}