package com.github.tvbox.osc.ui.dialog;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

public class EpisodeDialog extends BaseDialog {
    public interface EpisodeSelectListener {
        void selectEpisode(int position);
    }

    private final List<VodInfo.VodSeries> episodes;
    private final int selectedPosition;
    private final EpisodeSelectListener listener;
    private boolean dismissed = false;
    private boolean episodeSelected = false;

    public EpisodeDialog(@NonNull @NotNull Context context, String title, List<VodInfo.VodSeries> episodes, int selectedPosition, EpisodeSelectListener listener) {
        super(context);
        if (context instanceof Activity) setOwnerActivity((Activity) context);
        this.episodes = episodes == null ? new ArrayList<>() : new ArrayList<>(episodes);
        this.selectedPosition = Math.max(0, Math.min(selectedPosition, Math.max(0, this.episodes.size() - 1)));
        this.listener = listener;
        setContentView(R.layout.dialog_episode);
        init(title);
    }

    private void init(String title) {
        TextView episodeTitle = findViewById(R.id.episode_title);
        episodeTitle.setText(title);
        findViewById(R.id.episode_dismiss).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dismiss();
            }
        });

        final TvRecyclerView episodeList = findViewById(R.id.episode_list);
        final EpisodeAdapter adapter = new EpisodeAdapter(selectedPosition);
        // 恰好 6 行可见：行高 = 列表高/6（向上取整，第 7 行不露头；
        // 行间空隙由条目 drawable 内缩实现，列表间距与条目上下边距均为 0，
        // 6 行正好铺满列表高度）。列表尺寸变化（如旋转）时重算。
        episodeList.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            private int appliedRowHeightPx = 0;

            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                int listHeight = bottom - top;
                if (listHeight <= 0) return;
                final int rowHeightPx = (listHeight + 5) / 6;
                if (rowHeightPx == appliedRowHeightPx) return;
                appliedRowHeightPx = rowHeightPx;
                // post 到布局结束后再 notify，避免在布局过程中改数据。
                episodeList.post(new Runnable() {
                    @Override
                    public void run() {
                        if (dismissed || !episodeList.isAttachedToWindow()) return;
                        // 滚动/布局计算中 notify 会抛 IllegalStateException，延后重试。
                        if (episodeList.isComputingLayout()
                                || episodeList.getScrollState() != TvRecyclerView.SCROLL_STATE_IDLE) {
                            episodeList.postDelayed(this, 50);
                            return;
                        }
                        adapter.setRowHeightPx(rowHeightPx);
                    }
                });
            }
        });
        episodeList.setHasFixedSize(true);
        // 单列竖排：第 1 集在最上面，往下排；遥控上下移动、OK 切换。
        V7GridLayoutManager layoutManager = new V7GridLayoutManager(getContext(), 1);
        episodeList.setLayoutManager(layoutManager);
        episodeList.setAdapter(adapter);
        adapter.setNewData(episodes);
        scrollToSelectedPosition(layoutManager);
        episodeList.setSelectedPosition(selectedPosition);
        adapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                if (episodeSelected || position < 0 || position >= episodes.size()) return;
                episodeSelected = true;
                FastClickCheckUtil.check(view);
                dismiss();
                if (listener != null) listener.selectEpisode(position);
            }
        });
        episodeList.post(new Runnable() {
            private int widthRetryCount = 0;

            @Override
            public void run() {
                if (dismissed || !isShowing()) return;
                if (episodeList.getWidth() <= 0) {
                    if (++widthRetryCount <= 20) episodeList.postDelayed(this, 50);
                    return;
                }
                scrollToSelectedPosition(layoutManager);
                episodeList.setSelectedPosition(selectedPosition);
                requestSelectedEpisodeFocus(episodeList, layoutManager, 0);
            }
        });
    }

    private void scrollToSelectedPosition(V7GridLayoutManager layoutManager) {
        // 当前集上方预留两行，避免贴在顶部时遥控上键找不到可移动的焦点项。
        int startPosition = Math.max(0, selectedPosition - 2);
        layoutManager.scrollToPositionWithOffset(startPosition, 0);
    }

    private void requestSelectedEpisodeFocus(final TvRecyclerView episodeList,
                                             final V7GridLayoutManager layoutManager,
                                             final int retryCount) {
        episodeList.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (dismissed || !isShowing() || !episodeList.isAttachedToWindow()) return;
                View selectedView = layoutManager.findViewByPosition(selectedPosition);
                if (selectedView != null) {
                    selectedView.requestFocus();
                } else if (retryCount < 3) {
                    scrollToSelectedPosition(layoutManager);
                    requestSelectedEpisodeFocus(episodeList, layoutManager, retryCount + 1);
                }
            }
        }, 50);
    }

    @Override
    public void dismiss() {
        dismissed = true;
        super.dismiss();
    }

    @Override
    public void show() {
        super.show();
        if (!isShowing()) return;
        Window window = getWindow();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        }
    }

    private static class EpisodeAdapter extends BaseQuickAdapter<VodInfo.VodSeries, BaseViewHolder> {
        private final int selectedPosition;
        private int rowHeightPx = 0;

        void setRowHeightPx(int rowHeightPx) {
            if (rowHeightPx <= 0 || rowHeightPx == this.rowHeightPx) return;
            this.rowHeightPx = rowHeightPx;
            notifyDataSetChanged();
        }

        EpisodeAdapter(int selectedPosition) {
            super(R.layout.item_episode, new ArrayList<VodInfo.VodSeries>());
            this.selectedPosition = selectedPosition;
        }

        private int focusedPosition = -1;
        private View focusedView = null;

        @Override
        protected void convert(BaseViewHolder helper, VodInfo.VodSeries item) {
            final int position = helper.getLayoutPosition();
            final View root = helper.itemView;
            if (rowHeightPx > 0) {
                ViewGroup.LayoutParams lp = root.getLayoutParams();
                if (lp != null && lp.height != rowHeightPx) {
                    lp.height = rowHeightPx;
                    root.setLayoutParams(lp);
                }
            }
            TextView series = helper.getView(R.id.tvSeries);
            series.setText(item == null ? "" : item.name);
            boolean isCurrent = position == selectedPosition;
            // 当前集粉色字（无下划线），其余白字；焦点行另有暗金铜渐变+发光
            // （selector 的 state_focused/state_selected），两者可同时分辨。
            series.setTextColor(isCurrent ? Color.parseColor("#FF7EB6") : Color.WHITE);
            series.setPaintFlags(series.getPaintFlags() & ~Paint.UNDERLINE_TEXT_FLAG);
            series.setTypeface(null, isCurrent ? Typeface.BOLD : Typeface.NORMAL);
            root.setFocusable(true);
            root.setFocusableInTouchMode(true);
            root.setSelected(position == focusedPosition);
            root.setBackground(position == focusedPosition ? new EpisodeGoldDrawable() : root.getContext().getDrawable(R.drawable.shape_episode_item));
            root.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) {
                        // 不在这里 notifyItemChanged：快速上下翻时焦点变化发生在
                        // 滚动/布局计算中，notify 会抛 IllegalStateException 闪退。
                        // 旧行直接取消 selected 即可，selector 的 state_focused
                        // 本身就会画暗金发光。
                        if (focusedView != null && focusedView != v) {
                            focusedView.setSelected(false);
                            focusedView.setBackground(v.getContext().getDrawable(R.drawable.shape_episode_item));
                        }
                        focusedView = v;
                        int current = helper.getLayoutPosition();
                        focusedPosition = current >= 0 ? current : position;
                        v.setSelected(true);
                        v.setBackground(new EpisodeGoldDrawable());
                    } else {
                        v.setSelected(false);
                        v.setBackground(v.getContext().getDrawable(R.drawable.shape_episode_item));
                        if (focusedView == v) focusedView = null;
                    }
                }
            });
        }
    }
}
