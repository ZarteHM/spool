package com.spool.recorder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * Garde la lecture en vie quand Spool passe en arrière-plan : notification avec
 * lecture/pause et arrêt, contrôles de l'écran verrouillé et des écouteurs.
 * L'activité le démarre en quittant l'écran pendant une lecture et l'arrête en revenant.
 */
public class PlaybackService extends Service {
    static final String ACTION_TOGGLE = "com.spool.recorder.TOGGLE";
    static final String ACTION_STOP = "com.spool.recorder.STOP";
    /** L'activité reprend la main : on retire la notification sans couper le son. */
    static final String ACTION_DETACH = "com.spool.recorder.DETACH";
    static volatile boolean running;
    private static final String CHANNEL = "playback";
    private static final int NOTIF_ID = 1;

    private final Handler h = new Handler(Looper.getMainLooper());
    private AudioEngine engine;
    private MediaSession session;
    private AudioManager am;
    private AudioFocusRequest focus;
    private int lastMode = -1;
    private boolean noisyRegistered;

    /** Suit le mode du moteur (fin de bande, pause…) pour tenir la notification à jour. */
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            if (engine != null && engine.mode != lastMode) refresh();
            h.postDelayed(this, 400);
        }
    };

    /** Écouteurs débranchés : on met en pause, comme un lecteur de musique. */
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pause(); }
    };

    private final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause();
    };

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        engine = AudioEngine.shared;
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Lecture", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);

        session = new MediaSession(this, "Spool");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(); }
            @Override public void onPause() { pause(); }
            @Override public void onStop() { stopAll(); }
        });
        session.setActive(true);

        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener(focusListener)
                .build();
        am.requestAudioFocus(focus);
        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(noisy, f);
        noisyRegistered = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // toujours passer au premier plan d'abord : le système l'exige après startForegroundService
        goForeground();
        if (engine == null) { stopAll(); return START_NOT_STICKY; }
        String a = intent != null ? intent.getAction() : null;
        if (ACTION_DETACH.equals(a) || (a == null && MainActivity.visible)) {
            // retour dans l'app (même très rapide) : elle pilote à nouveau la lecture
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE.equals(a)) {
            if (engine.mode == AudioEngine.PLAY) pause(); else play();
        } else if (ACTION_STOP.equals(a)) {
            stopAll();
            return START_NOT_STICKY;
        }
        h.removeCallbacks(watch);
        h.post(watch);
        return START_NOT_STICKY;
    }

    private void play() {
        if (engine == null) return;
        am.requestAudioFocus(focus);
        engine.startPlay();
        refresh();
    }

    private void pause() {
        if (engine != null && engine.mode == AudioEngine.PLAY) engine.mode = AudioEngine.IDLE;
        refresh();
    }

    /** Arrêt depuis la notification : on coupe le son et on retire la notification. */
    private void stopAll() {
        if (engine != null) engine.shutdown();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void goForeground() {
        Notification n = build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(NOTIF_ID, n);
    }

    private void refresh() {
        if (engine == null) return;
        lastMode = engine.mode;
        boolean playing = engine.mode == AudioEngine.PLAY;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        (long) (engine.pos * 1000 / AudioEngine.SR), playing ? engine.speed : 0f)
                .build());
        getSystemService(NotificationManager.class).notify(NOTIF_ID, build());
    }

    private String title() {
        if (engine == null) return "Spool";
        if (engine.mix) return "Mixage des 3 pistes";
        String n = engine.names[engine.current];
        return "Piste " + (engine.current + 1) + (n != null && !n.isEmpty() ? " · " + n : "");
    }

    private Notification build() {
        boolean playing = engine != null && engine.mode == AudioEngine.PLAY;
        int fl = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), fl);
        PendingIntent toggle = PendingIntent.getService(this, 1,
                new Intent(this, PlaybackService.class).setAction(ACTION_TOGGLE), fl);
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, PlaybackService.class).setAction(ACTION_STOP), fl);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(playing ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause)
                .setContentTitle(title())
                .setContentText(playing ? "Lecture" : "En pause")
                .setContentIntent(open)
                .setDeleteIntent(stop)
                .setOngoing(playing)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this,
                        playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play),
                        playing ? "Pause" : "Lecture", toggle).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this,
                        android.R.drawable.ic_menu_close_clear_cancel), "Arrêter", stop).build())
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1))
                .build();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // app balayée des récentes : on continue si ça joue, sinon on libère tout
        if (engine == null || engine.mode != AudioEngine.PLAY) stopAll();
    }

    @Override
    public void onDestroy() {
        // le moteur n'est pas coupé ici : l'activité qui revient le reprend tel quel
        running = false;
        h.removeCallbacks(watch);
        if (noisyRegistered) unregisterReceiver(noisy);
        am.abandonAudioFocusRequest(focus);
        session.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
