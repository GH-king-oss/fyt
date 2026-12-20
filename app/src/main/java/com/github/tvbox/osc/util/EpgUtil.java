package com.github.tvbox.osc.util;

import android.content.res.AssetManager;

import com.github.tvbox.osc.base.App;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.HashMap;

public class EpgUtil {

    // 只保留 logo/epgid 两个字符串，不再静态持有整个 JsonObject 文档树。
    private static final HashMap<String, String[]> epgHashMap = new HashMap<>();
    private static volatile boolean initialized = false;

    public static synchronized void init() {
        if (initialized)
            return;
        initialized = true;
        try {
            AssetManager assetManager = App.getInstance().getAssets();
            StringBuilder builder = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(assetManager.open("epg_data.json"), "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) {
                    builder.append(line);
                }
            }
            if (builder.length() == 0) return;
            JsonObject epgDoc = new Gson().fromJson(builder.toString(), JsonObject.class);
            if (epgDoc == null) return;
            JsonArray epgs = epgDoc.getAsJsonArray("epgs");
            if (epgs == null) return;
            for (JsonElement opt : epgs) {
                if (opt == null || !opt.isJsonObject()) continue;
                JsonObject obj = opt.getAsJsonObject();
                String name = optString(obj, "name");
                if (name == null) continue;
                String[] info = new String[]{optString(obj, "logo"), optString(obj, "epgid")};
                for (String string : name.trim().split(",")) {
                    epgHashMap.put(string, info);
                }
            }
            // epgDoc/builder 在此后无引用，可被回收。
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static String optString(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        return el == null || el.isJsonNull() ? null : el.getAsString();
    }

    public static String[] getEpgInfo(String channelName) {
        if (channelName == null) return null;
        // 启动延后初始化的兜底：直播页真用到时同步补初始化（只跑一次）。
        if (!initialized) init();
        String[] info = epgHashMap.get(channelName);
        if (info == null || info[1] == null) return null;
        return new String[]{info[0] == null ? "" : info[0], info[1]};
    }
}
