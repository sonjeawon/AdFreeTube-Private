package com.adfreetube.app;

import android.net.Uri;

final class AdFilter {

    private static final String[] AD_HOSTS = {
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "googletagservices.com",
            "imasdk.googleapis.com",
    };

    private static final String[] AD_PATHS = {
            "/pagead/",
            "/api/stats/ads",
            "/ptracking",
            "/get_midroll_",
    };

    private AdFilter() {
    }

    static boolean isAd(Uri uri) {
        if (uri == null) return false;
        String host = uri.getHost();
        if (host != null) {
            for (String h : AD_HOSTS) {
                if (host.equals(h) || host.endsWith("." + h)) return true;
            }
        }
        String path = uri.getEncodedPath();
        String query = uri.getEncodedQuery();
        String full = (path == null ? "" : path) + (query == null ? "" : "?" + query);
        for (String p : AD_PATHS) {
            if (full.contains(p)) return true;
        }
        return false;
    }
}
