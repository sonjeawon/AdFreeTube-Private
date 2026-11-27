package com.adfreetube.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

public class PlaybackService extends Service {

    private static final String CHANNEL_ID = "playback";
    private static final int NOTI_ID = 1;
    private static final long WAKE_TIMEOUT_MS = 6L * 60 * 60 * 1000;

    private static PlaybackService instance;

    private PowerManager.WakeLock wakeLock;

    static void setPlaying(boolean playing) {
        PlaybackService s = instance;
        if (s != null) s.updatePlaying(playing);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;

        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "백그라운드 재생", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(ch);

        Notification n = buildNotification("실행 중");
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTI_ID, n);
        }

        PowerManager pm = getSystemService(PowerManager.class);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AdFreeTube:playback");
        wakeLock.setReferenceCounted(false);
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    // 재생 중일 때만 CPU를 깨워 둬서 배터리 낭비를 줄임
    private void updatePlaying(boolean playing) {
        if (wakeLock == null) return;
        if (playing) {
            wakeLock.acquire(WAKE_TIMEOUT_MS);
        } else if (wakeLock.isHeld()) {
            wakeLock.release();
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(NOTI_ID, buildNotification(playing ? "재생 중" : "일시정지"));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // 최근 앱에서 밀어서 닫으면 같이 종료
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
