package com.adfreetube.app;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

// 등록한 차 블루투스에 연결되면 음악 앱을 켜고 이어서 재생
public class CarConnectReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (i == null) return;
        boolean connected = BluetoothDevice.ACTION_ACL_CONNECTED.equals(i.getAction());
        boolean disconnected = BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(i.getAction());
        if (!connected && !disconnected) return;
        BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        if (d == null) return;
        String saved = c.getSharedPreferences("music", Context.MODE_PRIVATE).getString("car_addr", "");
        if (saved.isEmpty()) return;
        String addr;
        try {
            addr = d.getAddress();
        } catch (SecurityException e) {
            return;
        }
        if (!saved.equalsIgnoreCase(addr)) return;

        if (disconnected) {
            // 차에서 내림 → 멈춤
            if (MusicService.controls != null) MusicService.controls.ctlPause();
            return;
        }

        if (MusicService.controls != null) {
            // 앱이 이미 켜져 있음 → 바로 이어서 재생
            MusicService.controls.ctlAutoPlay();
            return;
        }
        // 앱이 꺼져 있음 → 켜서 재생 ("다른 앱 위에 표시" 권한이 있어야 열림)
        Intent a = new Intent(c, MusicActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("autoplay", true);
        try {
            c.startActivity(a);
        } catch (Exception ignored) {
        }
    }
}
