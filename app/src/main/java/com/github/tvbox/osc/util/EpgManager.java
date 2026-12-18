package com.github.tvbox.osc.util;

import com.orhanobut.hawk.Hawk;
import java.util.ArrayList;
import java.util.List;

/** 多EPG地址管理：添加/删除/选择启用，主力失败按顺序切备用。 */
public class EpgManager {
    // 主力：51zmt diyp 按频道/日期单查；备用：kuke31 all.xml.gz 整包
    public static final String DEFAULT_MAIN = "http://epg.51zmt.top:8000/api/diyp/?ch={name}&date={date}";
    public static final String DEFAULT_BACKUP = "https://gh-proxy.com/https://raw.githubusercontent.com/kuke31/xmlgz/main/all.xml.gz";

    // Run19 旧默认主力就是现在的备用（kuke31 整包），一次性迁移时据此识别。
    private static final String OLD_DEFAULT_MAIN = DEFAULT_BACKUP;
    private static final String MIGRATION_KEY = "epg_swap_51_main_migrated_v1";

    /**
     * 一次性迁移（Run19：kuke 主力 / 51 备用 -> 现在：51 主力 / kuke 备用）：
     * - 已保存列表里两个默认地址都在时，交换位置使 51 排在 kuke 前面，
     *   自定义地址的相对位置不动；
     * - 当前启用的是旧默认主力（kuke）且列表里有 51 时，启用切到 51；
     *   启用的是自定义地址则不碰，用户删掉 51 只留 kuke 也不强加；
     * - 迁移只跑一次并落标记，之后用户再手动选 kuke 不会被弹回。
     */
    private static synchronized void ensureMigrated() {
        if ("1".equals(Hawk.get(MIGRATION_KEY, ""))) return;
        List<String> list = rawList();
        // 无保存列表时实际生效的是默认列表，按默认列表判断启用迁移
        List<String> effective = list.isEmpty() ? defaultList() : list;
        int mainIndex = effective.indexOf(DEFAULT_MAIN);
        int backupIndex = effective.indexOf(DEFAULT_BACKUP);
        if (!list.isEmpty() && mainIndex >= 0 && backupIndex >= 0 && backupIndex < mainIndex) {
            list.set(backupIndex, DEFAULT_MAIN);
            list.set(mainIndex, DEFAULT_BACKUP);
            rawSaveList(list);
        }
        String selected = Hawk.get(HawkConfig.EPG_SELECTED, "");
        if (selected != null && OLD_DEFAULT_MAIN.equals(selected.trim()) && mainIndex >= 0) {
            Hawk.put(HawkConfig.EPG_SELECTED, DEFAULT_MAIN);
        }
        Hawk.put(MIGRATION_KEY, "1");
    }

    private static List<String> defaultList() {
        List<String> list = new ArrayList<>();
        list.add(DEFAULT_MAIN);
        list.add(DEFAULT_BACKUP);
        return list;
    }

    private static List<String> rawList() {
        List<String> list = new ArrayList<>();
        String saved = Hawk.get(HawkConfig.EPG_LIST, "");
        if (saved != null) for (String s : saved.split("\n")) {
            s = s.trim(); if (!s.isEmpty() && !list.contains(s)) list.add(s);
        }
        return list;
    }

    private static void rawSaveList(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) { if (sb.length() > 0) sb.append("\n"); sb.append(s); }
        Hawk.put(HawkConfig.EPG_LIST, sb.toString());
    }

    public static List<String> getList() {
        ensureMigrated();
        List<String> list = rawList();
        if (list.isEmpty()) list = defaultList();
        return list;
    }
    public static void saveList(List<String> list) {
        ensureMigrated();
        rawSaveList(list);
    }
    public static String getSelected() {
        ensureMigrated();
        List<String> list = getList();
        String sel = Hawk.get(HawkConfig.EPG_SELECTED, "");
        if (sel != null && list.contains(sel.trim())) return sel.trim();
        return list.get(0);
    }
    public static void setSelected(String addr) {
        ensureMigrated();
        Hawk.put(HawkConfig.EPG_SELECTED, addr);
    }
    /** 启用地址排第一，其余按列表顺序作备用。 */
    public static List<String> orderedAddresses() {
        List<String> list = getList(); List<String> out = new ArrayList<>();
        out.add(getSelected());
        for (String s : list) if (!out.contains(s)) out.add(s);
        return out;
    }
}
