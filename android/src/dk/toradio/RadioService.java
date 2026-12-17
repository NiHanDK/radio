package dk.toradio;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/** Plays one channel in the background. Android routes the sound to Bluetooth when it is connected. */
public class RadioService extends Service implements AudioManager.OnAudioFocusChangeListener {
    static final String PLAY = "dk.toradio.PLAY", PAUSE = "dk.toradio.PAUSE",
            SWAP = "dk.toradio.SWAP", UPDATE = "dk.toradio.UPDATE", CLOSE = "dk.toradio.CLOSE";
    static final int STOPPED = 0, CONNECTING = 1, PLAYING = 2, PAUSED = 3;
    private static final String CHANNEL = "playback";
    private static final long STALL_MS = 15000, RETRY_MS = 4000;

    // Read by MainActivity; everything here runs on the main thread.
    static int state = STOPPED;
    static String url, name; // the current channel
    static boolean retrying;
    static String error = ""; // last failure, shown on screen
    static Runnable onChange;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Stations stations;
    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audio;
    private WifiManager.WifiLock wifi;
    private boolean resumeOnFocus;
    private int source; // which of the channel's addresses is in use

    private final Runnable reconnect = new Runnable() {
        @Override public void run() {
            if (player != null) failed("intet svar"); // nothing arrived in time
            else connect();
        }
    };
    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            // Bluetooth dropped: go quiet instead of blasting from the phone speaker.
            resumeOnFocus = false;
            if (state == PLAYING || state == CONNECTING) pause();
        }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        stations = new Stations(this);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        wifi = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE))
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "tworadio");
        wifi.setReferenceCounted(false);
        registerReceiver(unplugged, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        session = new MediaSession(this, "TwoRadio");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(url); }
            @Override public void onPause() { pause(); }
            @Override public void onStop() { pause(); }
            @Override public void onSkipToNext() { step(1); }
            @Override public void onSkipToPrevious() { step(-1); }
        }, handler);
        makeChannel();
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? CLOSE : i.getAction();
        App.lastStep = "service " + a;
        if (PLAY.equals(a)) play(i.hasExtra("url") ? i.getStringExtra("url") : url);
        else if (SWAP.equals(a)) step(1);
        else if (PAUSE.equals(a)) { resumeOnFocus = false; pause(); }
        else if (UPDATE.equals(a) && state != STOPPED) setState(state); // favourites changed
        else close();
        return START_NOT_STICKY;
    }

    private void step(int by) {
        Stations.Station s = stations.step(url, by);
        if (s != null) play(s.url);
    }

    private void play(String which) {
        Stations.Station s = stations.find(which);
        if (s != null) { url = s.url; name = s.name; stations.setLast(url); }
        source = 0;
        error = "";
        if (url == null) { close(); return; }
        retrying = false;
        resumeOnFocus = false;
        int r = audio.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        if (r != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { // for example during a phone call
            pause();
            return;
        }
        session.setActive(true);
        connect();
    }

    private void connect() {
        releasePlayer();
        setState(CONNECTING);
        wifi.acquire();
        final MediaPlayer p = new MediaPlayer();
        player = p;
        p.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        p.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        p.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(MediaPlayer m) {
                if (m != player) return;
                handler.removeCallbacks(reconnect);
                retrying = false;
                m.start();
                setState(PLAYING);
            }
        });
        p.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override public boolean onError(MediaPlayer m, int what, int extra) {
                if (m == player) failed(what + "/" + extra);
                return true;
            }
        });
        p.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override public void onCompletion(MediaPlayer m) { // live radio never "ends"
                if (m == player) failed("afbrudt");
            }
        });
        p.setOnInfoListener(new MediaPlayer.OnInfoListener() {
            @Override public boolean onInfo(MediaPlayer m, int what, int extra) {
                if (m != player) return false;
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                    setState(CONNECTING);
                    schedule(STALL_MS);
                } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                    handler.removeCallbacks(reconnect);
                    setState(PLAYING);
                }
                return false;
            }
        });
        schedule(STALL_MS); // covers a connection that never answers
        try {
            p.setDataSource(this, Uri.parse(Stations.sources(url)[source]));
            p.prepareAsync();
        } catch (Exception e) {
            failed(e.getClass().getSimpleName());
        }
    }

    private void schedule(long ms) {
        handler.removeCallbacks(reconnect);
        handler.postDelayed(reconnect, ms);
    }

    /** Move on to the channel's next address; wait a little once all of them have failed. */
    private void failed(String why) {
        releasePlayer();
        int count = Stations.sources(url).length;
        error = why + ", stream " + (source + 1);
        source = (source + 1) % count;
        retrying = true;
        setState(CONNECTING);
        schedule(source == 0 ? RETRY_MS : 300);
    }

    private void pause() {
        releasePlayer();
        retrying = false;
        if (wifi.isHeld()) wifi.release();
        setState(PAUSED);
    }

    private void close() {
        releasePlayer();
        retrying = false;
        resumeOnFocus = false;
        audio.abandonAudioFocus(this);
        session.setActive(false);
        state = STOPPED;
        stopForeground(true);
        stopSelf();
        if (onChange != null) onChange.run();
    }

    private void releasePlayer() {
        handler.removeCallbacks(reconnect);
        final MediaPlayer p = player;
        player = null;
        if (p == null) return;
        p.setOnPreparedListener(null);
        p.setOnErrorListener(null);
        p.setOnCompletionListener(null);
        p.setOnInfoListener(null);
        try { p.setVolume(0f, 0f); } catch (IllegalStateException ignored) { }
        new Thread(new Runnable() { // can block for seconds on a dead connection, so not on the main thread
            @Override public void run() { p.release(); }
        }).start();
    }

    @Override public void onAudioFocusChange(int f) {
        if (f == AudioManager.AUDIOFOCUS_GAIN) {
            if (player != null) player.setVolume(1f, 1f);
            if (resumeOnFocus) { resumeOnFocus = false; connect(); }
        } else if (f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (player != null) player.setVolume(0.25f, 0.25f);
        } else if (state == PLAYING || state == CONNECTING) {
            resumeOnFocus = f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT;
            pause();
        } else if (f == AudioManager.AUDIOFOCUS_LOSS) {
            resumeOnFocus = false;
        }
    }

    static String statusText() {
        switch (state) {
            case CONNECTING: return retrying ? "Kan ikke afspille, prøver igen… (" + error + ")" : "Forbinder…";
            case PLAYING: return "Spiller nu";
            case PAUSED: return "På pause";
            default: return "Tryk for at afspille";
        }
    }

    private void setState(int s) {
        state = s;
        App.lastStep = "state " + s + ", " + name + ", stream " + (source + 1);
        int ps = s == PLAYING ? PlaybackState.STATE_PLAYING
                : s == CONNECTING ? PlaybackState.STATE_BUFFERING : PlaybackState.STATE_PAUSED;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .setState(ps, PlaybackState.PLAYBACK_POSITION_UNKNOWN, s == PLAYING ? 1f : 0f).build());
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, name)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, getString(R.string.app_name))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, -1).build());
        startForeground(1, notification());
        if (onChange != null) onChange.run();
    }

    private PendingIntent action(String a, int code) {
        return PendingIntent.getService(this, code, new Intent(this, RadioService.class).setAction(a),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @SuppressWarnings("deprecation")
    private Notification notification() {
        boolean on = state != PAUSED;
        Notification.Builder b = new Notification.Builder(this)
                .setSmallIcon(R.drawable.ic_radio).setContentTitle(name).setContentText(statusText())
                .setVisibility(Notification.VISIBILITY_PUBLIC).setShowWhen(false).setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .addAction(on ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        on ? "Pause" : "Afspil", on ? action(PAUSE, 1) : action(PLAY, 2))
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1));
        Stations.Station next = stations.step(url, 1);
        if (next != null) b.addAction(android.R.drawable.ic_media_next, next.name, action(SWAP, 3));
        b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Luk", action(CLOSE, 4));
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, CHANNEL);
            } catch (Exception e) { throw new RuntimeException(e); }
        }
        return b.build();
    }

    /** Channels arrived in Android 8; reached by reflection because the app is compiled against 6. */
    private void makeChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            Class<?> c = Class.forName("android.app.NotificationChannel");
            Object ch = c.getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(CHANNEL, "Afspilning", 2 /* IMPORTANCE_LOW: silent */);
            NotificationManager.class.getMethod("createNotificationChannel", c)
                    .invoke(getSystemService(NOTIFICATION_SERVICE), ch);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    @Override public void onDestroy() {
        releasePlayer();
        if (wifi.isHeld()) wifi.release();
        unregisterReceiver(unplugged);
        audio.abandonAudioFocus(this);
        session.release();
        state = STOPPED;
        if (onChange != null) onChange.run();
        super.onDestroy();
    }
}
