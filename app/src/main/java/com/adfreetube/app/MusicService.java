package com.adfreetube.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

// 음악 앱: 알림창/잠금화면/블루투스(차) 재생 조절 + 화면 꺼져도 재생 유지
public class MusicService extends Service {

    interface Controls {
        void ctlPlay();

        void ctlPause();

        void ctlNext();

        void ctlPrev();

        void ctlSeek(long ms);

        void ctlAutoPlay();
    }

    static Controls controls;

    private static final String CHANNEL_ID = "music";
    private static final int NOTI_ID = 2;
    private static final String ACT_PLAY = "play";
    private static final String ACT_PAUSE = "pause";
    private static final String ACT_NEXT = "next";
    private static final String ACT_PREV = "prev";

    private static MusicService inst;

    static String title = "AdFreeMusic";
    static String artist = "";
    static Bitmap art;
    static boolean playing;
    static long posMs;
    static long durMs;

    private MediaSession session;

    // 블루투스/이어폰 같은 출력 장치가 빠지면 멈춤.
    // 단, 내비 안내 때처럼 잠깐 출력이 바뀌는 경우는 무시하려고
    // 1.2초 뒤에 차/이어폰 연결이 정말 없어졌는지 다시 확인하고 멈춤.
    private final Handler h = new Handler(Looper.getMainLooper());

    private static boolean isExternal(int t) {
        return t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                || t == AudioDeviceInfo.TYPE_WIRED_HEADSET
                || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                || t == AudioDeviceInfo.TYPE_USB_HEADSET
                || (Build.VERSION.SDK_INT >= 31
                && (t == AudioDeviceInfo.TYPE_BLE_HEADSET || t == AudioDeviceInfo.TYPE_BLE_SPEAKER));
    }

    private boolean hasExternalOutput() {
        return externalConnected(this);
    }

    // 차/이어폰 같은 외부 출력이 연결돼 있는지
    static boolean externalConnected(Context c) {
        AudioManager am = c.getSystemService(AudioManager.class);
        if (am == null) return true;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (isExternal(d.getType())) return true;
        }
        return false;
    }

    private final Runnable pauseCheck = () -> {
        if (!hasExternalOutput() && controls != null) controls.ctlPause();
    };

    private void pauseIfReallyDisconnected() {
        h.removeCallbacks(pauseCheck);
        h.postDelayed(pauseCheck, 1200);
    }

    private final AudioDeviceCallback devCb = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            for (AudioDeviceInfo d : removed) {
                if (d.isSink() && (isExternal(d.getType())
                        || d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO)) {
                    pauseIfReallyDisconnected();
                    return;
                }
            }
        }
    };

    // 블루투스/이어폰 연결이 끊겨서 폰 스피커로 바뀌려 하면 멈춤
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) {
                pauseIfReallyDisconnected();
            }
        }
    };
    private PowerManager.WakeLock wakeLock;

    static void update() {
        if (inst != null) inst.refresh();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;

        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL_ID, "음악 재생", NotificationManager.IMPORTANCE_LOW));

        session = new MediaSession(this, "AdFreeMusic");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                if (controls != null) controls.ctlPlay();
            }

            @Override
            public void onPause() {
                if (controls != null) controls.ctlPause();
            }

            @Override
            public void onSkipToNext() {
                if (controls != null) controls.ctlNext();
            }

            @Override
            public void onSkipToPrevious() {
                if (controls != null) controls.ctlPrev();
            }

            @Override
            public void onSeekTo(long pos) {
                if (controls != null) controls.ctlSeek(pos);
            }
        });
        Intent open = new Intent(this, MusicActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        session.setSessionActivity(PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        session.setActive(true);

        getSystemService(AudioManager.class).registerAudioDeviceCallback(
                devCb, new Handler(Looper.getMainLooper()));

        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(noisy, f, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(noisy, f);
        }

        PowerManager pm = getSystemService(PowerManager.class);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AdFreeMusic:play");
        wakeLock.setReferenceCounted(false);

        Notification n = build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTI_ID, n);
        }
        refresh();
    }

    private PendingIntent action(String act, int code) {
        Intent i = new Intent(this, MusicService.class).setAction(act);
        return PendingIntent.getService(this, code, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification build() {
        Intent open = new Intent(this, MusicActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Action prev = new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_media_previous),
                "이전", action(ACT_PREV, 10)).build();
        Notification.Action playPause = playing
                ? new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_media_pause),
                "일시정지", action(ACT_PAUSE, 11)).build()
                : new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_media_play),
                "재생", action(ACT_PLAY, 12)).build();
        Notification.Action next = new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_media_next),
                "다음", action(ACT_NEXT, 13)).build();

        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(artist)
                .setContentIntent(openPi)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .addAction(prev)
                .addAction(playPause)
                .addAction(next)
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        if (art != null) b.setLargeIcon(art);
        return b.build();
    }

    private void refresh() {
        MediaMetadata.Builder md = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, durMs);
        if (art != null) md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        session.setMetadata(md.build());

        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_SEEK_TO)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        posMs, playing ? 1f : 0f)
                .build());

        getSystemService(NotificationManager.class).notify(NOTI_ID, build());

        if (playing) {
            wakeLock.acquire(6L * 60 * 60 * 1000);
        } else if (wakeLock.isHeld()) {
            wakeLock.release();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent != null ? intent.getAction() : null;
        if (a != null && controls != null) {
            switch (a) {
                case ACT_PLAY:
                    controls.ctlPlay();
                    break;
                case ACT_PAUSE:
                    controls.ctlPause();
                    break;
                case ACT_NEXT:
                    controls.ctlNext();
                    break;
                case ACT_PREV:
                    controls.ctlPrev();
                    break;
                default:
                    break;
            }
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        h.removeCallbacks(pauseCheck);
        try {
            unregisterReceiver(noisy);
        } catch (Exception ignored) {
        }
        try {
            getSystemService(AudioManager.class).unregisterAudioDeviceCallback(devCb);
        } catch (Exception ignored) {
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (session != null) {
            session.setActive(false);
            session.release();
        }
        if (inst == this) inst = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
