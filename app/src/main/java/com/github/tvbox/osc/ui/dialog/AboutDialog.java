package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.R;

import org.jetbrains.annotations.NotNull;

public class AboutDialog extends BaseDialog {

    // 显示中文域名，实际打开 punycode 地址：放映厅 = xn--imr552bnta
    public static final String OFFICIAL_WEBSITE_DISPLAY = "https://放映厅.top";
    public static final String OFFICIAL_WEBSITE_URL = "https://xn--imr552bnta.top";

    public AboutDialog(@NonNull @NotNull Context context) {
        super(context);
        setContentView(R.layout.dialog_about);
        View website = findViewById(R.id.about_website);
        website.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(OFFICIAL_WEBSITE_URL));
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    getContext().startActivity(intent);
                } catch (Throwable th) {
                    Toast.makeText(getContext(), "【官网】 " + OFFICIAL_WEBSITE_DISPLAY, Toast.LENGTH_LONG).show();
                }
            }
        });
        website.requestFocus();
    }
}
