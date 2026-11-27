package com.adfreetube.app;

import android.content.Context;
import android.view.View;
import android.webkit.WebView;

// 창이 안 보이게 돼도(PIP 전환, 화면 꺼짐) WebView가 "보이는 중"이라고 생각하게 해서
// 브라우저 엔진이 영상을 멈추거나 화면 그리기를 멈추지 않게 함
public class BgWebView extends WebView {

    public BgWebView(Context context) {
        super(context);
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(View.VISIBLE);
    }
}
