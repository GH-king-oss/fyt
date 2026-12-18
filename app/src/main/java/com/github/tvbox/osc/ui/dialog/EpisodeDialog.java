package com.github.tvbox.osc.ui.dialog;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.View;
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

        TvRecyclerView episodeList = findViewById(R.id.episode_list);
        EpisodeAdapter adapter = new EpisodeAdapter(selectedPosition);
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
                FastClickCheckUtil.check(view);
                dismiss();
                if (listener != null) listener.selectEpisode(position);
            }
        });
        episodeList.post(new Runnable() {
            @Override
            public void run() {
                if (episodeList.getWidth() <= 0) {
                    episodeList.postDelayed(this, 50);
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

        EpisodeAdapter(int selectedPosition) {
            super(R.layout.item_episode, new ArrayList<VodInfo.VodSeries>());
            this.selectedPosition = selectedPosition;
        }

        private int focusedPosition = -1;

        @Override
        protected void convert(BaseViewHolder helper, VodInfo.VodSeries item) {
            final int position = helper.getLayoutPosition();
            final View root = helper.itemView;
            TextView series = helper.getView(R.id.tvSeries);
            series.setText(item == null ? "" : item.name);
            boolean isCurrent = position == selectedPosition;
            // 当前集粉色字，其余白字；焦点行另有亮底+描边（selector 的
            // state_focused/state_selected），两者可同时分辨。
            series.setTextColor(isCurrent ? Color.parseColor("#FF7EB6") : Color.WHITE);
            series.setTypeface(null, isCurrent ? Typeface.BOLD : Typeface.NORMAL);
            root.setFocusable(true);
            root.setFocusableInTouchMode(true);
            root.setSelected(position == focusedPosition);
            root.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) {
                        int old = focusedPosition;
                        focusedPosition = position;
                        v.setSelected(true);
                        if (old >= 0 && old != position) notifyItemChanged(old);
                    } else {
                        v.setSelected(false);
                    }
                }
            });
        }
    }
}
