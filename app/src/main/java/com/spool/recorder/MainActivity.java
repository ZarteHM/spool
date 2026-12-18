package com.spool.recorder;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity implements AudioEngine.Listener {
    static final int BODY = 0xFFE9E4D8, GRAPHITE = 0xFF2A2A2A, CREAM = 0xFFE9E4D8,
            RED = 0xFFE4572E, MINT = 0xFF7CF2C2, STONE = 0xFFCFC8B8;
    static final float[] SPEEDS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};

    private AudioEngine engine;
    private DisplayView display;
    private ReelView reel;
    private final KeyView[] trackKeys = new KeyView[3];
    private KeyView mixKey, recKey, playKey, revKey;
    private final Handler h = new Handler(Looper.getMainLooper());
    private int speedIdx = 2;
    private boolean pendingRec;
    private float dp;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            display.invalidate();
            reel.invalidate();
            refreshKeys();
            h.postDelayed(this, 33);
        }
    };

    private int dp(float v) { return Math.round(v * dp); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        getWindow().setStatusBarColor(BODY);
        getWindow().setNavigationBarColor(BODY);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        engine = new AudioEngine(this);
        engine.load(getFilesDir());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BODY);
        root.setPadding(dp(18), dp(14), dp(18), dp(18));

        // en-tête
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = new TextView(this);
        brand.setText("spool");
        brand.setTextColor(GRAPHITE);
        brand.setTextSize(20);
        brand.setLetterSpacing(0.15f);
        brand.setTypeface(android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL));
        TextView sub = new TextView(this);
        sub.setText("v" + appVersion() + " · enregistreur à bobine");
        sub.setTextColor(0x992A2A2A);
        sub.setTextSize(11);
        sub.setGravity(Gravity.END);
        head.setOnClickListener(v -> checkUpdates(true));
        head.setContentDescription("Vérifier les mises à jour");
        head.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(sub, new LinearLayout.LayoutParams(0, -2, 1.6f));
        root.addView(head, new LinearLayout.LayoutParams(-1, -2));

        display = new DisplayView(this, engine);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, dp(150));
        dl.topMargin = dp(10);
        root.addView(display, dl);

        reel = new ReelView(this, engine);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, 0, 1);
        rl.topMargin = dp(8);
        rl.bottomMargin = dp(8);
        root.addView(reel, rl);

        // rangée pistes
        LinearLayout r1 = row();
        for (int i = 0; i < 3; i++) {
            final int t = i;
            trackKeys[i] = key(r1, String.valueOf(i + 1), STONE, GRAPHITE, MINT, 1);
            trackKeys[i].setOnClickListener(v -> selectTrack(t));
            trackKeys[i].setOnLongClickListener(v -> { confirmClear(t); return true; });
        }
        mixKey = key(r1, "MIX", STONE, GRAPHITE, MINT, 1);
        mixKey.setOnClickListener(v -> engine.mix = !engine.mix);
        root.addView(r1, rowLp(58));

        // transport
        LinearLayout r2 = row();
        recKey = key(r2, "●", RED, CREAM, CREAM, 1);
        recKey.setOnClickListener(v -> rec());
        playKey = key(r2, "▶", GRAPHITE, CREAM, MINT, 1.4f);
        playKey.setOnClickListener(v -> play());
        KeyView stopKey = key(r2, "■", GRAPHITE, CREAM, 0, 1);
        stopKey.setOnClickListener(v -> stop());
        root.addView(r2, rowLp(70));

        // vitesse / export
        LinearLayout r3 = row();
        key(r3, "−", STONE, GRAPHITE, 0, 0.8f).setOnClickListener(v -> changeSpeed(-1));
        key(r3, "+", STONE, GRAPHITE, 0, 0.8f).setOnClickListener(v -> changeSpeed(1));
        revKey = key(r3, "REV", STONE, GRAPHITE, MINT, 1);
        revKey.setOnClickListener(v -> engine.reverse = !engine.reverse);
        key(r3, "IMPORT", GRAPHITE, CREAM, 0, 1.3f).setOnClickListener(v -> pickFile());
        key(r3, "EXPORT", GRAPHITE, CREAM, 0, 1.3f).setOnClickListener(v -> export());
        root.addView(r3, rowLp(52));

        setContentView(root);
        handleIncoming(getIntent());
        autoCheckUpdates();
    }

    // ---------- mises à jour ----------
    private Updater.Release pendingUpdate;

    private String appVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return "0"; }
    }

    /** Vérifie au plus une fois par jour, en silence si rien de neuf. */
    private void autoCheckUpdates() {
        android.content.SharedPreferences sp = getSharedPreferences("spool", MODE_PRIVATE);
        long last = sp.getLong("lastUpdateCheck", 0);
        if (System.currentTimeMillis() - last < 24L * 3600 * 1000) return;
        sp.edit().putLong("lastUpdateCheck", System.currentTimeMillis()).apply();
        checkUpdates(false);
    }

    private void checkUpdates(boolean manual) {
        if (engine.busy != null) return;
        if (manual) toast("Recherche de mises à jour…");
        new Thread(() -> {
            try {
                Updater.Release r = Updater.fetchLatest();
                h.post(() -> {
                    if (isFinishing()) return;
                    if (Updater.isNewer(r.version, appVersion())) offerUpdate(r);
                    else if (manual) toast("Spool est à jour (v" + appVersion() + ")");
                });
            } catch (Exception e) {
                if (manual) {
                    final String m = e.getMessage();
                    h.post(() -> toast("Vérification impossible" + (m != null ? " : " + m : "")));
                }
            }
        }, "spool-update-check").start();
    }

    private void offerUpdate(Updater.Release r) {
        String notes = r.notes == null ? "" : r.notes.trim();
        if (notes.length() > 600) notes = notes.substring(0, 600) + "…";
        new AlertDialog.Builder(this)
                .setTitle("Spool v" + r.version + " est disponible")
                .setMessage((notes.isEmpty() ? "" : notes + "\n\n") + "Vous avez la v" + appVersion()
                        + ". Vos pistes sont conservées pendant la mise à jour.")
                .setPositiveButton("Mettre à jour", (d, w) -> startUpdate(r))
                .setNegativeButton("Plus tard", null)
                .show();
    }

    private void startUpdate(Updater.Release r) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            pendingUpdate = r;
            toast("Autorisez Spool à installer des applications, puis revenez");
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        if (engine.mode == AudioEngine.REC) finishRec();
        engine.mode = AudioEngine.IDLE;
        engine.busy = "MAJ 0%";
        new Thread(() -> {
            try {
                Updater.downloadAndInstall(this, r, f -> engine.busy = "MAJ " + Math.round(f * 100) + "%");
                engine.busy = "INSTALLATION";
            } catch (Exception e) {
                engine.busy = null;
                final String m = e.getMessage();
                h.post(() -> toast("Mise à jour impossible" + (m != null ? " : " + m : "")));
            }
        }, "spool-update").start();
    }

    @SuppressWarnings("deprecation")
    private boolean handleInstallStatus(Intent in) {
        if (in == null || !Updater.ACTION_INSTALL_STATUS.equals(in.getAction())) return false;
        int st = in.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = in.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) startActivity(confirm);
        } else if (st != PackageInstaller.STATUS_SUCCESS) {
            engine.busy = null;
            String m = in.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            toast(st == PackageInstaller.STATUS_FAILURE_ABORTED ? "Mise à jour annulée"
                    : "Échec de l'installation" + (m != null ? " : " + m : ""));
        }
        return true;
    }

    // ---------- import de fichiers audio ----------
    private static final int REQ_PICK = 7;
    private int importTarget = 0;

    private void pickFile() {
        if (engine.mode == AudioEngine.REC || engine.busy != null) return;
        final int t = engine.current;
        Runnable go = () -> {
            importTarget = t;
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("audio/*");
            try { startActivityForResult(i, REQ_PICK); }
            catch (Exception e) { toast("Aucun sélecteur de fichiers disponible"); }
        };
        if (engine.tracks[t].frames() > 0) {
            new AlertDialog.Builder(this)
                    .setTitle("Remplacer la piste " + (t + 1) + " ?")
                    .setMessage("« " + trackName(t) + " » sera remplacé par le fichier choisi.")
                    .setPositiveButton("Remplacer", (d, w) -> go.run())
                    .setNegativeButton("Annuler", null)
                    .show();
        } else go.run();
    }

    private String trackName(int i) {
        String n = engine.names[i];
        return n == null ? "piste " + (i + 1) : n;
    }

    @Override
    protected void onActivityResult(int rc, int res, Intent data) {
        super.onActivityResult(rc, res, data);
        if (rc == REQ_PICK && res == RESULT_OK && data != null && data.getData() != null)
            importInto(importTarget, data.getData());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (handleInstallStatus(intent)) return;
        handleIncoming(intent);
    }

    /** Fichier ouvert ou partagé depuis une autre app : on demande sur quelle piste le poser. */
    @SuppressWarnings("deprecation")
    private void handleIncoming(Intent in) {
        if (in == null) return;
        Uri u = null;
        if (Intent.ACTION_VIEW.equals(in.getAction())) u = in.getData();
        else if (Intent.ACTION_SEND.equals(in.getAction())) u = in.getParcelableExtra(Intent.EXTRA_STREAM);
        if (u == null) return;
        setIntent(new Intent());
        final Uri uri = u;
        String[] items = new String[3];
        for (int i = 0; i < 3; i++)
            items[i] = "Piste " + (i + 1) + (engine.tracks[i].frames() > 0 ? " — remplacer « " + trackName(i) + " »" : " — vide");
        new AlertDialog.Builder(this)
                .setTitle("Importer « " + AudioImporter.displayName(this, uri) + " »")
                .setItems(items, (d, which) -> importInto(which, uri))
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void importInto(final int t, final Uri uri) {
        if (engine.mode == AudioEngine.REC) finishRec();
        if (engine.busy != null) { toast("Un import est déjà en cours"); return; }
        engine.busy = "IMPORT 0%";
        new Thread(() -> {
            try {
                AudioImporter.Result r = AudioImporter.decode(this, uri,
                        f -> engine.busy = "IMPORT " + Math.round(f * 100) + "%");
                if (r.frames == 0) throw new java.io.IOException("Fichier vide");
                engine.setTrack(t, r.data, r.frames, r.name);
                final boolean trunc = r.truncated;
                h.post(() -> {
                    engine.current = t;
                    toast(trunc ? "Importé (coupé à " + AudioImporter.MAX_SECONDS / 60 + " min) : " + r.name
                                : "Importé sur la piste " + (t + 1) + " : " + r.name);
                });
                engine.busy = "SAUVEGARDE";
                engine.saveTrack(getFilesDir(), t);
            } catch (OutOfMemoryError e) {
                h.post(() -> toast("Fichier trop long pour la mémoire disponible"));
            } catch (Exception e) {
                final String m = e.getMessage();
                h.post(() -> toast("Import impossible" + (m != null ? " : " + m : "")));
            } finally {
                engine.busy = null;
            }
        }, "spool-import").start();
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    private LinearLayout.LayoutParams rowLp(int hDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(hDp));
        lp.topMargin = dp(8);
        return lp;
    }

    private KeyView key(LinearLayout row, String label, int color, int text, int led, float weight) {
        KeyView k = new KeyView(this, label, color, text, led);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, weight);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        row.addView(k, lp);
        return k;
    }

    private void refreshKeys() {
        int m = engine.mode;
        for (int i = 0; i < 3; i++) trackKeys[i].setActive(engine.current == i);
        mixKey.setActive(engine.mix);
        recKey.setActive(m == AudioEngine.REC && (System.currentTimeMillis() / 400) % 2 == 0);
        playKey.setActive(m == AudioEngine.PLAY);
        revKey.setActive(engine.reverse);
    }

    // ---------- actions ----------
    private void selectTrack(int i) {
        if (engine.mode == AudioEngine.REC) { toast("Arrêtez l'enregistrement d'abord"); return; }
        engine.current = i;
        if (!engine.mix && engine.pos > engine.maxLen()) engine.seek(engine.maxLen());
    }

    private void confirmClear(int i) {
        if (engine.mode == AudioEngine.REC) return;
        if (engine.tracks[i].frames() == 0) { toast("La piste " + (i + 1) + " est déjà vide"); return; }
        new AlertDialog.Builder(this)
                .setTitle("Effacer la piste " + (i + 1) + " ?")
                .setMessage("L'enregistrement de cette piste sera supprimé définitivement.")
                .setPositiveButton("Effacer", (dlg, w) -> {
                    engine.clear(i);
                    new File(getFilesDir(), "track" + (i + 1) + ".wav").delete();
                    engine.saveNames(getFilesDir());
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void rec() {
        if (engine.mode == AudioEngine.REC) { finishRec(); return; }
        if (engine.busy != null) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingRec = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        engine.mode = AudioEngine.IDLE;
        if (!engine.startRec()) toast("Micro indisponible");
    }

    private void finishRec() {
        engine.stopRec();
        final int t = engine.current;
        new Thread(() -> engine.saveTrack(getFilesDir(), t)).start();
    }

    private void play() {
        if (engine.mode == AudioEngine.REC) return;
        if (engine.mode == AudioEngine.PLAY) { engine.mode = AudioEngine.IDLE; return; }
        int ml = engine.maxLen();
        if (ml == 0) { toast("Piste vide — enregistrez avec ●"); return; }
        if (!engine.reverse && engine.pos >= ml - 10) engine.seek(0);
        if (engine.reverse && engine.pos <= 10) engine.seek(ml);
        engine.mode = AudioEngine.PLAY;
    }

    private void stop() {
        reel.stopSpin();
        if (engine.mode == AudioEngine.REC) finishRec();
        else if (engine.mode == AudioEngine.PLAY) engine.mode = AudioEngine.IDLE;
        else engine.seek(0); // deuxième appui : retour au début
    }

    private void changeSpeed(int dir) {
        speedIdx = Math.max(0, Math.min(SPEEDS.length - 1, speedIdx + dir));
        engine.speed = SPEEDS[speedIdx];
    }

    private void export() {
        if (engine.mode == AudioEngine.REC) return;
        final boolean mix = engine.mix;
        final int t = engine.current;
        if (engine.maxLen() == 0) { toast("Rien à exporter"); return; }
        new Thread(() -> {
            short[] data = engine.render(mix, t);
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
            String name = "spool-" + (mix ? "mix" : "piste" + (t + 1)) + "-" + stamp + ".wav";
            String where;
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Audio.Media.DISPLAY_NAME, name);
                    v.put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav");
                    v.put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Spool");
                    Uri u = getContentResolver().insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v);
                    try (OutputStream os = getContentResolver().openOutputStream(u)) {
                        AudioEngine.writeWav(os, data, data.length / 2);
                    }
                    where = "Musique/Spool/" + name;
                } else {
                    File dir = getExternalFilesDir(Environment.DIRECTORY_MUSIC);
                    File f = new File(dir, name);
                    try (FileOutputStream fo = new FileOutputStream(f)) {
                        AudioEngine.writeWav(fo, data, data.length / 2);
                    }
                    where = f.getAbsolutePath();
                }
                final String msg = "Exporté : " + where;
                h.post(() -> toast(msg));
            } catch (Exception e) {
                h.post(() -> toast("Échec de l'export"));
            }
        }).start();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override
    public void onTapeEnd() { /* la bande s'arrête d'elle-même en fin de piste */ }

    @Override
    public void onRequestPermissionsResult(int rc, String[] perms, int[] res) {
        if (rc == 1 && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED && pendingRec) {
            pendingRec = false;
            rec();
        } else if (rc == 1) {
            pendingRec = false;
            toast("Le micro est nécessaire pour enregistrer");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        engine.startOutput();
        if (pendingUpdate != null && getPackageManager().canRequestPackageInstalls()) {
            Updater.Release r = pendingUpdate;
            pendingUpdate = null;
            startUpdate(r);
        }
        h.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(tick);
        if (engine.mode == AudioEngine.REC) finishRec();
        engine.shutdown();
    }
}
