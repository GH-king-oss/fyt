package com.github.tvbox.osc.enhance;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.github.tvbox.osc.player.MpvPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * 音效/画质增强面板（纯 View，无 Compose）：右侧半屏深色毛玻璃风
 * （半透明深底 + 青色 #56d6ff 强调），遥控上下移焦点、左右切值、
 * OK 向前切、返回关闭；手机点行向前切。改动即存 Hawk 并立即应用到
 * 当前 mpv（无 mpv 在播时只存设置，下次 mpv 播放 prepared 时生效）。
 *
 * 音效 11 行顺序与 AiTV 一致：渲染模式/环绕/音乐厅/空间感/混响延迟/
 * 声音延迟/人声增强/音量均衡/声音增益/内置预设/耳机预设。
 * 画质 10 行：AI超分/超分类别/去色带/S形/S形强度/Anime4K/锐度/色彩/
 * 运动补偿/恢复默认。
 * 互斥：环绕开→音乐厅关，音乐厅开→环绕关；Anime4K 开→AI超分关
 * （关 Anime4K 不自动恢复超分）。
 */
public class EnhancePanel extends Dialog {

    private static final int CYAN = 0xFF56D6FF;
    private static final int BG = 0xE60E1620;        // 深色半透明（毛玻璃近似）
    private static final int ROW_FOCUSED_BG = 0x3356D6FF;
    private static final int TEXT_MAIN = 0xFFFFFFFF;
    private static final int TEXT_MUTED = 0xFF9FB4C4;

    private interface Row {
        String label();

        String value();

        /** dir=+1/-1 切值；返回 true 表示设置已变（需存盘+应用）。 */
        boolean cycle(int dir);
    }

    private final boolean mAudio;
    private final EnhanceSettings mSettings;
    private final List<Row> mRows = new ArrayList<>();
    private final List<TextView> mValueViews = new ArrayList<>();
    private ScrollView mScrollView;
    private int mFocusedIndex = 0;
    private final List<View> mRowViews = new ArrayList<>();

    private EnhancePanel(Context context, boolean audio) {
        super(context);
        mAudio = audio;
        mSettings = EnhanceSettings.load();
        if (audio) buildAudioRows();
        else buildPictureRows();
    }

    /**
     * 打开面板。isMpv=false（当前播放器不是 mpv）时只弹「请切mpv」不打开；
     * 设置页无播放上下文时传 true 允许预配置。
     */
    public static void show(Context context, boolean audio, boolean isMpv) {
        if (!isMpv) {
            Toast.makeText(context, "请切mpv", Toast.LENGTH_SHORT).show();
            return;
        }
        new EnhancePanel(context, audio).show();
    }

    public static void showAudio(Context context, boolean isMpv) {
        show(context, true, isMpv);
    }

    public static void showPicture(Context context, boolean isMpv) {
        show(context, false, isMpv);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        Context context = getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int pad = (int) (16 * density);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(context);
        title.setText(mAudio ? "音效增强" : "画质增强");
        title.setTextColor(CYAN);
        title.setTextSize(20);
        title.setPadding(0, 0, 0, pad);
        root.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout rowsLayout = new LinearLayout(context);
        rowsLayout.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < mRows.size(); i++) {
            rowsLayout.addView(buildRowView(context, i, density));
        }

        mScrollView = new ScrollView(context);
        mScrollView.setFillViewport(true);
        mScrollView.addView(rowsLayout, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(mScrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView hint = new TextView(context);
        hint.setText("左右键切换 · 返回关闭");
        hint.setTextColor(TEXT_MUTED);
        hint.setTextSize(12);
        hint.setPadding(0, pad, 0, 0);
        root.addView(hint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);

        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.width = (int) (dm.widthPixels * 0.45f);
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            lp.gravity = Gravity.END;
            lp.dimAmount = 0.25f;
            window.setAttributes(lp);
        }
        refreshValues();
        // 首行拿焦点，遥控上下直接走行间焦点
        if (rowsLayout.getChildCount() > 0) rowsLayout.getChildAt(0).requestFocus();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    cycleRow(mFocusedIndex, -1); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    cycleRow(mFocusedIndex, 1); return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                    focusRow(mFocusedIndex - 1); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    focusRow(mFocusedIndex + 1); return true;
                default: break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void focusRow(int index) {
        if (mRowViews.isEmpty()) return;
        mFocusedIndex = Math.max(0, Math.min(mRowViews.size() - 1, index));
        mRowViews.get(mFocusedIndex).requestFocus();
    }

    private View buildRowView(Context context, final int index, float density) {
        final Row row = mRows.get(index);
        LinearLayout rowView = new LinearLayout(context);
        rowView.setOrientation(LinearLayout.HORIZONTAL);
        rowView.setGravity(Gravity.CENTER_VERTICAL);
        rowView.setFocusable(true);
        rowView.setFocusableInTouchMode(true);
        rowView.setBackground(rowBackground(density));
        int padH = (int) (12 * density);
        int padV = (int) (10 * density);
        rowView.setPadding(padH, padV, padH, padV);

        TextView label = new TextView(context);
        label.setText(row.label());
        label.setTextColor(TEXT_MAIN);
        label.setTextSize(16);
        rowView.addView(label, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView value = new TextView(context);
        value.setTextColor(CYAN);
        value.setTextSize(16);
        value.setGravity(Gravity.END);
        rowView.addView(value, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mValueViews.add(value);

        mRowViews.add(rowView);
        rowView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mFocusedIndex = index;
                cycleRow(index, 1);
            }
        });
        rowView.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                switch (keyCode) {
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                        cycleRow(index, -1);
                        return true;
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                    case KeyEvent.KEYCODE_DPAD_CENTER:
                    case KeyEvent.KEYCODE_ENTER:
                        cycleRow(index, 1);
                        return true;
                    default:
                        return false; // 上下/返回走默认焦点与 Dialog 关闭
                }
            }
        });
        rowView.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) mFocusedIndex = index;
                if (hasFocus && mScrollView != null) {
                    // 焦点行滚到可见（ScrollView 跟随）
                    mScrollView.requestChildRectangleOnScreen(v,
                            new android.graphics.Rect(0, 0, v.getWidth(), v.getHeight()), false);
                }
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (6 * density);
        rowView.setLayoutParams(lp);
        return rowView;
    }

    private StateListDrawable rowBackground(float density) {
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(ROW_FOCUSED_BG);
        focused.setCornerRadius(8 * density);
        focused.setStroke(Math.max(1, (int) density), CYAN);
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(0x1AFFFFFF);
        normal.setCornerRadius(8 * density);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, normal);
        return states;
    }

    private void cycleRow(int index, int dir) {
        if (mRows.get(index).cycle(dir)) {
            mSettings.save();
            MpvPlayer.applyEnhanceToCurrent();
        }
        refreshValues();
    }

    private void refreshValues() {
        for (int i = 0; i < mRows.size() && i < mValueViews.size(); i++) {
            mValueViews.get(i).setText("‹ " + mRows.get(i).value() + " ›");
        }
    }

    // ------------------------------------------------------------------ 音效行

    private void buildAudioRows() {
        mRows.add(new Row() {
            public String label() { return "渲染模式"; }
            public String value() {
                return EnhanceSettings.labelOf(EnhanceSettings.RENDER_MODES, mSettings.renderMode);
            }
            public boolean cycle(int dir) {
                mSettings.renderMode = EnhanceSettings.cycle(
                        EnhanceSettings.RENDER_MODES, mSettings.renderMode, dir);
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "环绕"; }
            public String value() {
                return EnhanceSettings.labelOf(EnhanceSettings.SURROUND_LEVELS, mSettings.surroundLevel);
            }
            public boolean cycle(int dir) {
                mSettings.surroundLevel = EnhanceSettings.cycle(
                        EnhanceSettings.SURROUND_LEVELS, mSettings.surroundLevel, dir);
                if (!"OFF".equals(mSettings.surroundLevel)) mSettings.concertHallLevel = "OFF";
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "音乐厅"; }
            public String value() {
                return EnhanceSettings.labelOf(EnhanceSettings.CONCERT_HALL_LEVELS, mSettings.concertHallLevel);
            }
            public boolean cycle(int dir) {
                mSettings.concertHallLevel = EnhanceSettings.cycle(
                        EnhanceSettings.CONCERT_HALL_LEVELS, mSettings.concertHallLevel, dir);
                if (!"OFF".equals(mSettings.concertHallLevel)) mSettings.surroundLevel = "OFF";
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "空间感"; }
            public String value() {
                return EnhanceSettings.labelOf(EnhanceSettings.SPACE_LEVELS, mSettings.spaceLevel);
            }
            public boolean cycle(int dir) {
                mSettings.spaceLevel = EnhanceSettings.cycle(
                        EnhanceSettings.SPACE_LEVELS, mSettings.spaceLevel, dir);
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "混响延迟"; }
            public String value() {
                return EnhanceSettings.labelOf(EnhanceSettings.REVERB_DELAY_LEVELS, mSettings.reverbDelay);
            }
            public boolean cycle(int dir) {
                mSettings.reverbDelay = EnhanceSettings.cycle(
                        EnhanceSettings.REVERB_DELAY_LEVELS, mSettings.reverbDelay, dir);
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "声音延迟"; }
            public String value() {
                return EnhanceSettings.labelOf(EnhanceSettings.ECHO_DELAY_LEVELS, mSettings.echoDelay);
            }
            public boolean cycle(int dir) {
                mSettings.echoDelay = EnhanceSettings.cycle(
                        EnhanceSettings.ECHO_DELAY_LEVELS, mSettings.echoDelay, dir);
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "人声增强"; }
            public String value() {
                return EnhanceSettings.labelOf(EnhanceSettings.VOCAL_BOOST_LEVELS, mSettings.vocalBoost);
            }
            public boolean cycle(int dir) {
                mSettings.vocalBoost = EnhanceSettings.cycle(
                        EnhanceSettings.VOCAL_BOOST_LEVELS, mSettings.vocalBoost, dir);
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "音量均衡"; }
            public String value() { return mSettings.volumeLeveling ? "开" : "关"; }
            public boolean cycle(int dir) {
                mSettings.volumeLeveling = !mSettings.volumeLeveling;
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "声音增益"; }
            public String value() { return "+" + mSettings.volumeGainDb + "dB"; }
            public boolean cycle(int dir) {
                // 0..+12 循环：点到 +12 再点回 0，左键到 0 再左回 +12
                mSettings.volumeGainDb = ((mSettings.volumeGainDb + dir) % 13 + 13) % 13;
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "内置预设"; }
            public String value() {
                if (EnhanceSettings.HEADPHONE_PRESETS.containsKey(mSettings.preset)) return "—";
                return EnhanceSettings.labelOf(EnhanceSettings.GENERIC_PRESET_LABELS, mSettings.preset);
            }
            public boolean cycle(int dir) {
                String current = EnhanceSettings.HEADPHONE_PRESETS.containsKey(mSettings.preset)
                        ? "ORIGINAL" : mSettings.preset;
                mSettings.preset = EnhanceSettings.cycle(
                        EnhanceSettings.GENERIC_PRESET_LABELS, current, dir);
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "耳机预设"; }
            public String value() {
                if (!EnhanceSettings.HEADPHONE_PRESETS.containsKey(mSettings.preset)) return "关";
                return EnhanceSettings.labelOf(EnhanceSettings.HEADPHONE_PRESET_LABELS, mSettings.preset);
            }
            public boolean cycle(int dir) {
                // 关 → AKG → Sony → AirPods → 关
                String[] keys = {"OFF", "AKG_K240", "SONY_XM5", "AIRPODS_PRO"};
                String current = EnhanceSettings.HEADPHONE_PRESETS.containsKey(mSettings.preset)
                        ? mSettings.preset : "OFF";
                int idx = 0;
                for (int i = 0; i < keys.length; i++) if (keys[i].equals(current)) idx = i;
                int next = ((idx + dir) % keys.length + keys.length) % keys.length;
                mSettings.preset = "OFF".equals(keys[next]) ? "ORIGINAL" : keys[next];
                return true;
            }
        });
    }

    // ------------------------------------------------------------------ 画质行

    private void buildPictureRows() {
        mRows.add(new Row() {
            public String label() { return "AI超分"; }
            public String value() { return mSettings.aiUpscale ? "开" : "关"; }
            public boolean cycle(int dir) {
                mSettings.aiUpscale = !mSettings.aiUpscale;
                if (mSettings.aiUpscale) mSettings.anime4k = "OFF";
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "超分类别"; }
            public String value() {
                return EnhanceSettings.labelOf(EnhanceSettings.UPSCALE_LEVELS, mSettings.upscaleLevel);
            }
            public boolean cycle(int dir) {
                mSettings.upscaleLevel = EnhanceSettings.cycle(
                        EnhanceSettings.UPSCALE_LEVELS, mSettings.upscaleLevel, dir);
                // 类别自带去色带参数 + 锐度（AiTV 规则），去色带档位显示随之匹配
                String debandParams = EnhanceSettings.UPSCALE_GROUP_DEBAND.get(mSettings.upscaleLevel);
                if (debandParams != null) mSettings.debandParams = debandParams;
                String sharpness = EnhanceSettings.UPSCALE_GROUP_SHARPNESS.get(mSettings.upscaleLevel);
                if (sharpness != null) {
                    mSettings.sharpness = EnhanceSettings.closestSharpnessOption(sharpness);
                }
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "去色带"; }
            public String value() {
                return EnhanceSettings.labelOf(EnhanceSettings.DEBAND_LEVELS, mSettings.deband);
            }
            public boolean cycle(int dir) {
                mSettings.deband = EnhanceSettings.cycle(
                        EnhanceSettings.DEBAND_LEVELS, mSettings.deband, dir);
                int[] params = EnhanceSettings.DEBAND_PARAMS.get(mSettings.deband);
                if (params != null) {
                    mSettings.debandParams = params[0] + "/" + params[1] + "/"
                            + params[2] + "/" + params[3];
                }
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "S形放大"; }
            public String value() { return mSettings.sigmoid ? "开" : "关"; }
            public boolean cycle(int dir) {
                mSettings.sigmoid = !mSettings.sigmoid;
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "S形强度"; }
            public String value() {
                return EnhanceSettings.labelOf(EnhanceSettings.SIGMOID_LEVELS, mSettings.sigmoidLevel);
            }
            public boolean cycle(int dir) {
                mSettings.sigmoidLevel = EnhanceSettings.cycle(
                        EnhanceSettings.SIGMOID_LEVELS, mSettings.sigmoidLevel, dir);
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "Anime4K"; }
            public String value() {
                return EnhanceSettings.labelOf(EnhanceSettings.ANIME4K_MODES, mSettings.anime4k);
            }
            public boolean cycle(int dir) {
                mSettings.anime4k = EnhanceSettings.cycle(
                        EnhanceSettings.ANIME4K_MODES, mSettings.anime4k, dir);
                if (!"OFF".equals(mSettings.anime4k)) mSettings.aiUpscale = false;
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "锐度"; }
            public String value() {
                return "0".equals(mSettings.sharpness) ? "关" : mSettings.sharpness;
            }
            public boolean cycle(int dir) {
                String[] options = EnhanceSettings.SHARPNESS_OPTIONS;
                int idx = 0;
                for (int i = 0; i < options.length; i++) {
                    if (options[i].equals(mSettings.sharpness)) idx = i;
                }
                int next = ((idx + dir) % options.length + options.length) % options.length;
                mSettings.sharpness = options[next];
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "色彩"; }
            public String value() {
                return EnhanceSettings.labelOf(EnhanceSettings.COLOR_PRESET_LABELS, mSettings.colorPreset);
            }
            public boolean cycle(int dir) {
                mSettings.colorPreset = EnhanceSettings.cycle(
                        EnhanceSettings.COLOR_PRESET_LABELS, mSettings.colorPreset, dir);
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "运动补偿"; }
            public String value() { return mSettings.memc ? "开" : "关"; }
            public boolean cycle(int dir) {
                mSettings.memc = !mSettings.memc;
                return true;
            }
        });
        mRows.add(new Row() {
            public String label() { return "恢复默认"; }
            public String value() { return "全部关"; }
            public boolean cycle(int dir) {
                mSettings.resetPicture();
                return true;
            }
        });
    }
}
