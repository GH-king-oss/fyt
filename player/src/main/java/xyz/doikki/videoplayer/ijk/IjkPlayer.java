package xyz.doikki.videoplayer.ijk;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Surface;
import android.view.SurfaceHolder;

import java.util.Map;

import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import tv.danmaku.ijk.media.player.misc.ITrackInfo;
import tv.danmaku.ijk.media.player.misc.IjkTrackInfo;
import xyz.doikki.videoplayer.exo.ExoMediaSourceHelper;
import xyz.doikki.videoplayer.player.AbstractPlayer;
import xyz.doikki.videoplayer.player.VideoViewManager;
import xyz.doikki.videoplayer.util.PlayerUtils;

public class IjkPlayer extends AbstractPlayer implements IMediaPlayer.OnErrorListener,
        IMediaPlayer.OnCompletionListener, IMediaPlayer.OnInfoListener,
        IMediaPlayer.OnBufferingUpdateListener, IMediaPlayer.OnPreparedListener,
        IMediaPlayer.OnVideoSizeChangedListener, IjkMediaPlayer.OnNativeInvokeListener {

    protected volatile IjkMediaPlayer mMediaPlayer;
    private int mBufferedPercent;
    private final Context mAppContext;

    public IjkPlayer(Context context) {
        mAppContext = context;
    }

    @Override
    public void initPlayer() {
        // 重入先释放旧实例（release 内部先摘字段再异步释放），避免旧实例
        // 迟到的异步 release 误杀新实例、或旧实例泄漏。
        if (mMediaPlayer != null) release();
        mMediaPlayer = new IjkMediaPlayer();
        //native日志
        IjkMediaPlayer.native_setLogLevel(VideoViewManager.getConfig().mIsEnableLog ? IjkMediaPlayer.IJK_LOG_INFO : IjkMediaPlayer.IJK_LOG_SILENT);
        setOptions();
        mMediaPlayer.setOnErrorListener(this);
        mMediaPlayer.setOnCompletionListener(this);
        mMediaPlayer.setOnInfoListener(this);
        mMediaPlayer.setOnBufferingUpdateListener(this);
        mMediaPlayer.setOnPreparedListener(this);
        mMediaPlayer.setOnVideoSizeChangedListener(this);
        mMediaPlayer.setOnNativeInvokeListener(this);
    }


    @Override
    public void setOptions() {
    }

    @Override
    public void setDataSource(String path, Map<String, String> headers) {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player == null) return; // 已释放：静默落空，不能再报 onError 拉起兜底
        try {
            Uri uri = Uri.parse(path);
            if (ContentResolver.SCHEME_ANDROID_RESOURCE.equals(uri.getScheme())) {
                RawDataSourceProvider rawDataSourceProvider = RawDataSourceProvider.create(mAppContext, uri);
                player.setDataSource(rawDataSourceProvider);
            } else {
                //处理UA问题
                if (headers != null) {
                    headers.remove(ExoMediaSourceHelper.HEADER_FORMAT);
                    String userAgent = headers.get("User-Agent");
                    if (!TextUtils.isEmpty(userAgent)) {
                        player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "user_agent", userAgent);
                        // 移除header中的User-Agent，防止重复
                        headers.remove("User-Agent");
                    }
                }
                player.setDataSource(mAppContext, uri, headers);
            }
        } catch (Exception e) {
            if (mPlayerEventListener != null && mMediaPlayer == player) mPlayerEventListener.onError();
        }
    }

    @Override
    public void setDataSource(AssetFileDescriptor fd) {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player == null) return;
        try {
            player.setDataSource(new RawDataSourceProvider(fd));
        } catch (Exception e) {
            if (mPlayerEventListener != null && mMediaPlayer == player) mPlayerEventListener.onError();
        }
    }

    @Override
    public void pause() {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player == null) return; // 已释放（含延迟回调迟到）：不能 use-after-release
        try {
            player.pause();
        } catch (IllegalStateException e) {
            if (mPlayerEventListener != null && mMediaPlayer == player) mPlayerEventListener.onError();
        }
    }

    @Override
    public void start() {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player == null) return; // 已释放（含延迟回调迟到）：不能 use-after-release
        try {
            player.start();
        } catch (IllegalStateException e) {
            if (mPlayerEventListener != null && mMediaPlayer == player) mPlayerEventListener.onError();
        }
    }

    @Override
    public void stop() {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player == null) return; // 已释放（含延迟回调迟到）：不能 use-after-release
        try {
            player.stop();
        } catch (IllegalStateException e) {
            if (mPlayerEventListener != null && mMediaPlayer == player) mPlayerEventListener.onError();
        }
    }

    @Override
    public void prepareAsync() {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player == null) return; // 已释放（含延迟回调迟到）：不能 use-after-release
        try {
            player.prepareAsync();
        } catch (IllegalStateException e) {
            if (mPlayerEventListener != null && mMediaPlayer == player) mPlayerEventListener.onError();
        }
    }

    @Override
    public void reset() {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player == null) return;
        player.reset();
        if (mMediaPlayer != player) return;
        player.setOnVideoSizeChangedListener(this);
        setOptions();
    }

    @Override
    public boolean isPlaying() {
        final IjkMediaPlayer player = mMediaPlayer;
        return player != null && player.isPlaying();
    }

    @Override
    public void seekTo(long time) {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player == null) return; // 切轨延迟 seek 迟到时播放器可能已释放
        try {
            player.seekTo(PlayerUtils.safeTimeMs(time));
        } catch (IllegalStateException e) {
            if (mPlayerEventListener != null && mMediaPlayer == player) mPlayerEventListener.onError();
        }
    }

    @Override
    public void release() {
        // 先捕获并摘字段，再异步释放捕获的实例：旧写法线程里读 mMediaPlayer 字段，
        // 若期间 initPlayer 换了新实例，异步线程会把新实例 release 掉；
        // 重复 release 也会 double-release 同一 native 实例。
        final IjkMediaPlayer player = mMediaPlayer;
        if (player == null) return;
        mMediaPlayer = null;
        player.setOnErrorListener(null);
        player.setOnCompletionListener(null);
        player.setOnInfoListener(null);
        player.setOnBufferingUpdateListener(null);
        player.setOnPreparedListener(null);
        player.setOnVideoSizeChangedListener(null);
        player.setOnNativeInvokeListener(null);
        new Thread() {
            @Override
            public void run() {
                try {
                    player.release();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }.start();
    }

    @Override
    public long getCurrentPosition() {
        final IjkMediaPlayer player = mMediaPlayer;
        return player == null ? 0 : player.getCurrentPosition();
    }

    @Override
    public long getDuration() {
        final IjkMediaPlayer player = mMediaPlayer;
        return player == null ? 0 : player.getDuration();
    }

    @Override
    public int getBufferedPercentage() {
        return mBufferedPercent;
    }

    @Override
    public void setSurface(Surface surface) {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player != null) player.setSurface(surface);
    }

    @Override
    public void setDisplay(SurfaceHolder holder) {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player != null) player.setDisplay(holder);
    }

    @Override
    public void setVolume(float v1, float v2) {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player != null) player.setVolume(v1, v2);
    }

    @Override
    public void setLooping(boolean isLooping) {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player != null) player.setLooping(isLooping);
    }

    @Override
    public void setSpeed(float speed) {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player != null) player.setSpeed(speed);
    }

    @Override
    public float getSpeed() {
        final IjkMediaPlayer player = mMediaPlayer;
        return player == null ? 1f : player.getSpeed(0);
    }

    @Override
    public long getTcpSpeed() {
        final IjkMediaPlayer player = mMediaPlayer;
        return player == null ? 0 : player.getTcpSpeed();
    }

    @Override
    public boolean onError(IMediaPlayer mp, int what, int extra) {
        if (mp == mMediaPlayer && mPlayerEventListener != null) mPlayerEventListener.onError();
        return true;
    }

    @Override
    public void onCompletion(IMediaPlayer mp) {
        if (mp == mMediaPlayer && mPlayerEventListener != null) mPlayerEventListener.onCompletion();
    }

    @Override
    public boolean onInfo(IMediaPlayer mp, int what, int extra) {
        if (mp == mMediaPlayer && mPlayerEventListener != null) mPlayerEventListener.onInfo(what, extra);
        return true;
    }

    @Override
    public void onBufferingUpdate(IMediaPlayer mp, int percent) {
        if (mp == mMediaPlayer) mBufferedPercent = percent;
    }

    @Override
    public void onPrepared(IMediaPlayer mp) {
        final IjkMediaPlayer player = mMediaPlayer;
        if (player == null || mp != player || mPlayerEventListener == null) return;
        long startPosition = getStartPosition();
        if (startPosition > 0) {
            try {
                player.seekTo(PlayerUtils.safeTimeMs(startPosition));
            } catch (IllegalStateException e) {
                if (mMediaPlayer == player) mPlayerEventListener.onError();
                return;
            }
        }
        markStartPositionApplied();
        mPlayerEventListener.onPrepared();
        // 修复播放纯音频时状态出错问题
        if (!isVideo(player)) {
            mPlayerEventListener.onInfo(AbstractPlayer.MEDIA_INFO_RENDERING_START, 0);
        }
    }

    private boolean isVideo(IjkMediaPlayer player) {
        IjkTrackInfo[] trackInfo = player.getTrackInfo();
        if (trackInfo == null) return false;
        for (IjkTrackInfo info : trackInfo) {
            if (info.getTrackType() == ITrackInfo.MEDIA_TRACK_TYPE_VIDEO) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void onVideoSizeChanged(IMediaPlayer mp, int width, int height, int sar_num, int sar_den) {
        if (mp != mMediaPlayer || mPlayerEventListener == null) return;
        int videoWidth = mp.getVideoWidth();
        int videoHeight = mp.getVideoHeight();
        if (videoWidth != 0 && videoHeight != 0) {
            mPlayerEventListener.onVideoSizeChanged(videoWidth, videoHeight);
        }
    }

    @Override
    public boolean onNativeInvoke(int what, Bundle args) {
        return true;
    }
}
