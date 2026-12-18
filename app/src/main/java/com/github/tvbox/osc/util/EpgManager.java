package com.github.tvbox.osc.util;

import com.orhanobut.hawk.Hawk;
import java.util.ArrayList;
import java.util.List;

/** 多EPG地址管理：添加/删除/选择启用，主力失败按顺序切备用。 */
public class EpgManager {
    public static final String DEFAULT_MAIN = "https://gh-proxy.com/https://raw.githubusercontent.com/kuke31/xmlgz/main/all.xml.gz";
    public static final String DEFAULT_BACKUP = "http://epg.51zmt.top:8000/api/diyp/?ch={name}&date={date}";

    public static List<String> getList() {
        List<String> list = new ArrayList<>();
        String saved = Hawk.get(HawkConfig.EPG_LIST, "");
        if (saved != null) for (String s : saved.split("\n")) {
            s = s.trim(); if (!s.isEmpty() && !list.contains(s)) list.add(s);
        }
        if (list.isEmpty()) { list.add(DEFAULT_MAIN); list.add(DEFAULT_BACKUP); }
        return list;
    }
    public static void saveList(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) { if (sb.length() > 0) sb.append("\n"); sb.append(s); }
        Hawk.put(HawkConfig.EPG_LIST, sb.toString());
    }
    public static String getSelected() {
        List<String> list = getList();
        String sel = Hawk.get(HawkConfig.EPG_SELECTED, "");
        if (sel != null && list.contains(sel.trim())) return sel.trim();
        return list.get(0);
    }
    public static void setSelected(String addr) { Hawk.put(HawkConfig.EPG_SELECTED, addr); }
    /** 启用地址排第一，其余按列表顺序作备用。 */
    public static List<String> orderedAddresses() {
        List<String> list = getList(); List<String> out = new ArrayList<>();
        out.add(getSelected());
        for (String s : list) if (!out.contains(s)) out.add(s);
        return out;
    }
}
