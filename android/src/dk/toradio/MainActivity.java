package dk.toradio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int BG = 0xFF14213D, CARD = 0xFF24365E, ACCENT = 0xFFFCA311, SOFT = 0xFFB8C4E0;
    private TextView status, title, bluetooth;
    private ImageButton toggle;
    private LinearLayout list;
    private Button stop;
    private String shown; // what the list currently displays, to avoid rebuilding it needlessly
    private Stations stations;
    private AudioManager audio;

    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { refresh(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { refresh(); }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        String report = App.takeReport(this);
        if (report != null) { showReport(report); return; }
        App.lastStep = "opening screen";
        stations = new Stations(this);

        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);

        // Now playing: channel name on the left, play/pause on the right. Does not scroll away.
        LinearLayout now = new LinearLayout(this);
        now.setGravity(Gravity.CENTER_VERTICAL);
        now.setBackground(card(CARD));
        now.setPadding(dp(20), dp(16), dp(16), dp(16));
        LinearLayout words = column();
        status = text(15, SOFT);
        title = text(26, 0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(status);
        words.addView(title);
        now.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        toggle = new ImageButton(this);
        GradientDrawable round = new GradientDrawable();
        round.setShape(GradientDrawable.OVAL);
        round.setColor(ACCENT);
        toggle.setBackground(round);
        toggle.setScaleType(ImageView.ScaleType.CENTER);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (sounding()) send(RadioService.PAUSE, null);
                else send(RadioService.PLAY, current().url);
            }
        });
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(72), dp(72));
        tp.leftMargin = dp(12);
        now.addView(toggle, tp);
        LinearLayout.LayoutParams np = size(-2, 8);
        np.leftMargin = np.rightMargin = dp(20);
        np.topMargin = dp(16);
        root.addView(now, np);

        list = column();
        list.setPadding(dp(20), 0, dp(20), dp(16));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Always visible at the bottom, however long the list gets.
        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(dp(20), dp(12), dp(20), dp(16));
        bluetooth = text(15, 0xFFFFFFFF);
        bluetooth.setGravity(Gravity.CENTER_VERTICAL);
        bluetooth.setMinHeight(dp(64));
        bluetooth.setBackground(card(CARD));
        bluetooth.setPadding(dp(16), dp(8), dp(16), dp(8));
        bluetooth.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            }
        });
        bar.addView(bluetooth, new LinearLayout.LayoutParams(0, -1, 1f));
        stop = button(18, 0xFFFFFFFF);
        stop.setText("Stop");
        stop.setBackground(card(0xFF7A2331));
        stop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { send(RadioService.CLOSE, null); }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(104), -1);
        sp.leftMargin = dp(12);
        bar.addView(stop, sp);
        root.addView(bar, size(-2, 0));
        setContentView(root);
    }

    @Override protected void onStart() {
        super.onStart();
        if (stations == null) return; // showing a crash report
        RadioService.onChange = new Runnable() { @Override public void run() { refresh(); } };
        audio.registerAudioDeviceCallback(devices, null);
        refresh();
    }

    @Override protected void onStop() {
        if (stations != null) {
            RadioService.onChange = null;
            audio.unregisterAudioDeviceCallback(devices);
        }
        super.onStop();
    }

    private void showReport(String report) {
        LinearLayout col = column();
        col.setBackgroundColor(BG);
        col.setFitsSystemWindows(true);
        col.setPadding(dp(16), dp(16), dp(16), dp(16));
        Button go = button(18, BG);
        go.setText("Fortsæt til radioen");
        go.setBackground(card(ACCENT));
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { recreate(); }
        });
        col.addView(go, size(dp(56), 12));
        TextView t = text(13, 0xFFFFFFFF);
        t.setText("Appen gik ned sidste gang. Tag et skærmbillede af dette:\n\n" + report);
        t.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(t);
        col.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(col);
    }

    private static boolean sounding() {
        return RadioService.state == RadioService.PLAYING || RadioService.state == RadioService.CONNECTING;
    }

    /** The channel shown at the top. */
    private Stations.Station current() {
        Stations.Station s = RadioService.state == RadioService.STOPPED ? null : stations.find(RadioService.url);
        return s != null ? s : stations.last();
    }

    private void refresh() {
        boolean active = RadioService.state != RadioService.STOPPED;
        status.setText(RadioService.statusText());
        title.setText(active ? RadioService.name : current().name);
        toggle.setImageResource(sounding() ? R.drawable.ic_pause : R.drawable.ic_play);
        toggle.setContentDescription(sounding() ? "Pause" : "Afspil");
        StringBuilder key = new StringBuilder(active + "|" + RadioService.url);
        for (Stations.Station x : stations.all())
            key.append('|').append(x.url).append(stations.isFavourite(x.url));
        for (Stations.Station x : stations.favourites()) key.append('|').append(x.url);
        if (!key.toString().equals(shown)) {
            shown = key.toString();
            fill(active ? RadioService.url : null);
        }
        stop.setVisibility(active ? View.VISIBLE : View.GONE);
        String name = bluetoothName();
        bluetooth.setText(name == null ? "Bluetooth ikke forbundet\nTryk for at forbinde"
                : "Bluetooth\n" + name);
    }

    private String bluetoothName() {
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType(); // 26 and 27 are Bluetooth LE headset and speaker (Android 12+)
            if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == 26 || t == 27)
                return String.valueOf(d.getProductName());
        }
        return null;
    }

    private void fill(String current) {
        list.removeAllViews();
        heading("Favoritter");
        for (final Stations.Station x : stations.favourites()) {
            boolean on = x.url.equals(current);
            Button b = button(26, on ? BG : 0xFFFFFFFF);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setText(x.name);
            b.setBackground(card(on ? ACCENT : CARD));
            b.setOnClickListener(player(x.url));
            list.addView(b, size(dp(76), 12));
        }
        if (stations.favourites().isEmpty()) {
            TextView none = text(16, SOFT);
            none.setText("Ingen favoritter endnu. Tryk på stjernen ud for en kanal.");
            none.setPadding(0, dp(8), 0, dp(16));
            list.addView(none);
        }
        heading("Alle kanaler");
        for (Stations.Station x : stations.all()) row(x, x.url.equals(current));
        Button add = button(17, ACCENT);
        add.setText("+ Tilføj kanal");
        add.setBackground(card(0));
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { custom(); }
        });
        list.addView(add, size(dp(56), 0));
    }

    private void heading(String s) {
        TextView t = text(15, SOFT);
        t.setText(s);
        t.setPadding(0, dp(8), 0, dp(8));
        list.addView(t);
    }

    private void row(final Stations.Station x, boolean on) {
        LinearLayout row = new LinearLayout(this);
        TextView name = text(19, on ? ACCENT : 0xFFFFFFFF);
        name.setText(x.custom ? x.name + "  (hold nede for at fjerne)" : x.name);
        name.setGravity(Gravity.CENTER_VERTICAL);
        name.setOnClickListener(player(x.url));
        if (x.custom) name.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { confirmRemove(x); return true; }
        });
        row.addView(name, new LinearLayout.LayoutParams(0, -1, 1f));

        boolean fav = stations.isFavourite(x.url);
        TextView star = text(30, fav ? ACCENT : SOFT);
        star.setText(fav ? "\u2605" : "\u2606");
        star.setGravity(Gravity.CENTER);
        star.setContentDescription((fav ? "Fjern fra favoritter: " : "Tilføj til favoritter: ") + x.name);
        star.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                stations.toggleFavourite(x.url);
                changed();
            }
        });
        row.addView(star, new LinearLayout.LayoutParams(dp(56), -1));
        list.addView(row, size(dp(56), 0));
    }

    /** Redraw, and let a running notification pick up the new "next" channel. */
    private void changed() {
        refresh();
        if (RadioService.state != RadioService.STOPPED) send(RadioService.UPDATE, null);
    }

    private View.OnClickListener player(final String url) {
        return new View.OnClickListener() {
            @Override public void onClick(View v) { send(RadioService.PLAY, url); }
        };
    }

    private void send(String action, String url) {
        Intent i = new Intent(this, RadioService.class).setAction(action);
        if (url != null) i.putExtra("url", url);
        startService(i);
    }

    private void confirmRemove(final Stations.Station x) {
        new AlertDialog.Builder(this).setTitle("Fjern " + x.name + "?")
                .setNegativeButton("Annuller", null)
                .setPositiveButton("Fjern", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        stations.remove(x.url);
                        changed();
                    }
                }).show();
    }

    private void custom() {
        LinearLayout box = column();
        box.setPadding(dp(24), dp(8), dp(24), 0);
        final EditText name = new EditText(this), url = new EditText(this);
        name.setHint("Navn");
        name.setSingleLine(true);
        url.setHint("Streamadresse (https://\u2026)");
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        box.addView(name);
        box.addView(url);
        new AlertDialog.Builder(this).setTitle("Tilføj kanal").setView(box)
                .setNegativeButton("Annuller", null)
                .setPositiveButton("Tilføj", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String u = url.getText().toString().trim(), n = name.getText().toString().trim();
                        if (!u.startsWith("https://")) toast("Adressen skal starte med https://");
                        else if (!stations.add(n.isEmpty() ? "Min kanal" : n, u))
                            toast("Kanalen er allerede på listen");
                        else changed();
                    }
                }).show();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private LinearLayout.LayoutParams size(int height, int below) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, height);
        p.bottomMargin = dp(below);
        return p;
    }
    private TextView text(int sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }
    private Button button(int sp, int color) {
        Button b = new Button(this);
        b.setTextSize(sp);
        b.setTextColor(color);
        b.setAllCaps(false);
        return b;
    }
    private GradientDrawable card(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(18));
        return g;
    }
}
