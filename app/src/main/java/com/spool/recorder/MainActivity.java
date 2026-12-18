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
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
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
    private KeyView mixKey, recKey, playKey, revKey, fxKey, aKey, bKey;
    private final KeyView[] cueKeys = new KeyView[3];
    private View fxPanel;
    private final Handler h = new Handler(Looper.getMainLooper());
    private int speedIdx = 2;
    /** Vrai tant que l'écran de Spool est au premier plan (lu par le service de lecture). */
    static volatile boolean visible;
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

        if (AudioEngine.shared != null) {
            // l'activité revient alors que le service jouait encore : on reprend le même moteur
            engine = AudioEngine.shared;
            engine.setListener(this);
            for (int i = 0; i < SPEEDS.length; i++) if (SPEEDS[i] == engine.speed) speedIdx = i;
        } else {
            engine = new AudioEngine(this);
            engine.load(getFilesDir());
            loadState();
            AudioEngine.shared = engine;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BODY);
        root.setPadding(dp(18), dp(14), dp(18), dp(18));
        root.setClipToPadding(false);

        // en-tête : nom (toucher = mises à jour), import, export
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = new TextView(this);
        brand.setText("spool");
        brand.setTextColor(GRAPHITE);
        brand.setTextSize(20);
        brand.setLetterSpacing(0.15f);
        brand.setTypeface(android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL));
        brand.setOnClickListener(v -> checkUpdates(true));
        brand.setContentDescription("Spool v" + appVersion() + ", vérifier les mises à jour");
        head.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        KeyView imp = new KeyView(this, "IMPORT", GRAPHITE, CREAM, 0);
        imp.setOnClickListener(v -> pickFile());
        KeyView exp = new KeyView(this, "EXPORT", GRAPHITE, CREAM, 0);
        exp.setOnClickListener(v -> export());
        for (KeyView k : new KeyView[]{imp, exp}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(84), dp(34));
            lp.leftMargin = dp(8);
            head.addView(k, lp);
        }
        root.addView(head, new LinearLayout.LayoutParams(-1, -2));

        display = new DisplayView(this, engine);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, dp(124));
        dl.topMargin = dp(10);
        root.addView(display, dl);

        // zone centrale : la bobine, ou le panneau d'effets par-dessus
        FrameLayout stage = new FrameLayout(this);
        reel = new ReelView(this, engine);
        stage.addView(reel, new FrameLayout.LayoutParams(-1, -1));
        fxPanel = buildFxPanel();
        fxPanel.setVisibility(View.GONE);
        // la bobine déborde dans les marges latérales ; le panneau FX garde l'alignement
        FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(-1, -1);
        fl.leftMargin = fl.rightMargin = dp(14);
        stage.addView(fxPanel, fl);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, 0, 1);
        rl.leftMargin = rl.rightMargin = -dp(14);
        rl.topMargin = dp(4);
        rl.bottomMargin = dp(4);
        root.addView(stage, rl);

        // rangée pistes
        LinearLayout r1 = row();
        for (int i = 0; i < 3; i++) {
            final int t = i;
            trackKeys[i] = key(r1, String.valueOf(i + 1), STONE, GRAPHITE, MINT, 1);
            trackKeys[i].setOnClickListener(v -> selectTrack(t));
            trackKeys[i].setOnLongClickListener(v -> { confirmClear(t); return true; });
        }
        mixKey = key(r1, "MIX", STONE, GRAPHITE, MINT, 1);
        mixKey.setOnClickListener(v -> { engine.mix = !engine.mix; saveState(); });
        root.addView(r1, rowLp(52));

        // transport
        LinearLayout r2 = row();
        recKey = key(r2, "●", RED, CREAM, CREAM, 1);
        recKey.setOnClickListener(v -> rec());
        playKey = key(r2, "▶", GRAPHITE, CREAM, MINT, 1.4f);
        playKey.setOnClickListener(v -> play());
        KeyView stopKey = key(r2, "■", GRAPHITE, CREAM, 0, 1);
        stopKey.setOnClickListener(v -> stop());
        root.addView(r2, rowLp(64));

        // vitesse / effets
        LinearLayout r3 = row();
        key(r3, "−", STONE, GRAPHITE, 0, 1).setOnClickListener(v -> changeSpeed(-1));
        key(r3, "+", STONE, GRAPHITE, 0, 1).setOnClickListener(v -> changeSpeed(1));
        revKey = key(r3, "REV", STONE, GRAPHITE, MINT, 1);
        revKey.setOnClickListener(v -> engine.reverse = !engine.reverse);
        fxKey = key(r3, "FX", GRAPHITE, CREAM, MINT, 1);
        fxKey.setOnClickListener(v -> fxPanel.setVisibility(fxPanel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        root.addView(r3, rowLp(48));

        // repères et boucle
        LinearLayout r4 = row();
        for (int i = 0; i < 3; i++) {
            final int c = i;
            cueKeys[i] = key(r4, "◆" + (i + 1), STONE, GRAPHITE, RED, 1);
            cueKeys[i].setOnClickListener(v -> cue(c));
            cueKeys[i].setOnLongClickListener(v -> { setCue(c); return true; });
        }
        aKey = key(r4, "A", STONE, GRAPHITE, RED, 1);
        aKey.setOnClickListener(v -> loopPoint(true));
        aKey.setOnLongClickListener(v -> { clearLoop(); return true; });
        bKey = key(r4, "B", STONE, GRAPHITE, RED, 1);
        bKey.setOnClickListener(v -> loopPoint(false));
        bKey.setOnLongClickListener(v -> { clearLoop(); return true; });
        root.addView(r4, rowLp(48));

        setContentView(root);
        handleIncoming(getIntent());
        autoCheckUpdates();
    }

    // ---------- panneau d'effets et table de mixage ----------
    private View buildFxPanel() {
        LinearLayout pnl = new LinearLayout(this);
        pnl.setOrientation(LinearLayout.VERTICAL);
        pnl.setPadding(dp(12), dp(10), dp(12), dp(10));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xFFDCD6C8);
        bg.setCornerRadius(dp(18));
        pnl.setBackground(bg);
        pnl.setClickable(true); // ne laisse pas passer les touchers vers la bobine

        pnl.addView(section("PROFILS  ·  appui long sur un profil perso pour le supprimer"));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        chipRow = new LinearLayout(this);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        hs.addView(chipRow, new FrameLayout.LayoutParams(-2, -1));
        pnl.addView(hs, new LinearLayout.LayoutParams(-1, dp(36)));

        pnl.addView(section("BANDE"));
        LinearLayout k1 = new LinearLayout(this);
        fxKnobs[0] = new KnobView(this, "PLEURAGE", 0, 1, 0, engine.fxWow).format(this::pct).onChange(v -> { engine.fxWow = v; fxChanged(); });
        fxKnobs[1] = new KnobView(this, "SCINTIL.", 0, 1, 0, engine.fxFlutter).format(this::pct).onChange(v -> { engine.fxFlutter = v; fxChanged(); });
        fxKnobs[2] = new KnobView(this, "SATUR.", 0, 1, 0, engine.fxSat).format(this::pct).onChange(v -> { engine.fxSat = v; fxChanged(); });
        fxKnobs[3] = new KnobView(this, "SOUFFLE", 0, 1, 0, engine.fxHiss).format(this::pct).onChange(v -> { engine.fxHiss = v; fxChanged(); });
        fxKnobs[4] = new KnobView(this, "LO-FI", 0, 1, 0, engine.fxLofi).format(this::pct).onChange(v -> { engine.fxLofi = v; fxChanged(); });
        fxKnobs[5] = new KnobView(this, "MOTEUR", 0, 1, 0.35f, engine.fxMotor)
                .format(v -> String.format(Locale.ROOT, "%.2f s", 0.006 + v * 0.9)).onChange(v -> { engine.fxMotor = v; fxChanged(); });
        for (int i = 0; i < 3; i++) addKnob(k1, fxKnobs[i]);
        pnl.addView(k1, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout k2 = new LinearLayout(this);
        for (int i = 3; i < 6; i++) addKnob(k2, fxKnobs[i]);
        pnl.addView(k2, new LinearLayout.LayoutParams(-1, 0, 1));
        loadProfiles();
        rebuildChips();

        pnl.addView(section("MIXAGE  ·  volume / balance"));
        LinearLayout k3 = new LinearLayout(this);
        for (int i = 0; i < 3; i++) {
            final int t = i;
            addKnob(k3, new KnobView(this, "VOL " + (i + 1), 0, 1.5f, 1f, engine.vol[i]).format(this::pct)
                    .onChange(v -> { engine.vol[t] = v; saveState(); }));
            addKnob(k3, new KnobView(this, "BAL " + (i + 1), -1, 1, 0, engine.pan[i])
                    .format(v -> Math.abs(v) < 0.02f ? "centre" : (v < 0 ? "G " : "D ") + Math.round(Math.abs(v) * 100))
                    .onChange(v -> { engine.pan[t] = v; saveState(); }));
        }
        pnl.addView(k3, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView foot = new TextView(this);
        foot.setText("Glissez une molette vers le haut ou le bas · double-touchez pour la remettre à zéro · Spool v" + appVersion());
        foot.setTextSize(10);
        foot.setTextColor(0x992A2A2A);
        foot.setGravity(Gravity.CENTER);
        pnl.addView(foot, new LinearLayout.LayoutParams(-1, -2));
        return pnl;
    }

    private String pct(float v) { return Math.round(v * 100) + " %"; }

    // ---------- profils d'effets ----------
    /** Valeurs dans l'ordre : pleurage, scintillement, saturation, souffle, lo-fi, moteur. */
    static final class Profile {
        final String name; final float[] v; final boolean builtin;
        Profile(String n, boolean b, float... v) { name = n; builtin = b; this.v = v; }
    }

    private static final Profile[] BUILTIN = {
            new Profile("Neuf", true, 0f, 0f, 0f, 0f, 0f, 0.2f),
            new Profile("Studio", true, 0.04f, 0.05f, 0.45f, 0.08f, 0.04f, 0.55f),
            new Profile("Cassette", true, 0.35f, 0.25f, 0.3f, 0.3f, 0.3f, 0.4f),
            new Profile("Baladeur", true, 0.55f, 0.35f, 0.2f, 0.35f, 0.4f, 0.3f),
            new Profile("Dictaphone", true, 0.25f, 0.55f, 0.55f, 0.55f, 0.82f, 0.25f),
            new Profile("Lo-fi", true, 0.45f, 0.15f, 0.25f, 0.35f, 0.6f, 0.35f),
            new Profile("Grenier", true, 0.85f, 0.45f, 0.35f, 0.5f, 0.55f, 0.8f),
            new Profile("Ralenti", true, 0.1f, 0.05f, 0.2f, 0.15f, 0.15f, 1f),
    };

    private final KnobView[] fxKnobs = new KnobView[6];
    private final java.util.List<Profile> userProfiles = new java.util.ArrayList<>();
    private LinearLayout chipRow;
    private final java.util.List<TextView> chips = new java.util.ArrayList<>();
    private final java.util.List<Profile> chipProfiles = new java.util.ArrayList<>();

    private float[] currentFx() {
        return new float[]{engine.fxWow, engine.fxFlutter, engine.fxSat, engine.fxHiss, engine.fxLofi, engine.fxMotor};
    }

    private void fxChanged() {
        saveState();
        refreshChips();
    }

    private void applyProfile(Profile pr) {
        float[] v = pr.v;
        engine.fxWow = v[0]; engine.fxFlutter = v[1]; engine.fxSat = v[2];
        engine.fxHiss = v[3]; engine.fxLofi = v[4]; engine.fxMotor = v[5];
        for (int i = 0; i < 6; i++) fxKnobs[i].setValue(v[i]);
        fxChanged();
    }

    private boolean matches(Profile pr) {
        float[] c = currentFx();
        for (int i = 0; i < 6; i++) if (Math.abs(c[i] - pr.v[i]) > 0.006f) return false;
        return true;
    }

    private TextView chip(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), 0, dp(12), 0);
        t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(30));
        lp.rightMargin = dp(6);
        chipRow.addView(t, lp);
        return t;
    }

    private void styleChip(TextView t, boolean on, boolean add) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(dp(15));
        if (add) { g.setColor(0x00000000); g.setStroke(dp(1), GRAPHITE); t.setTextColor(GRAPHITE); }
        else if (on) { g.setColor(GRAPHITE); t.setTextColor(MINT); }
        else { g.setColor(STONE); t.setTextColor(GRAPHITE); }
        t.setBackground(g);
    }

    private void rebuildChips() {
        chipRow.removeAllViews();
        chips.clear();
        chipProfiles.clear();
        java.util.List<Profile> all = new java.util.ArrayList<>(java.util.Arrays.asList(BUILTIN));
        all.addAll(userProfiles);
        for (Profile pr : all) {
            TextView t = chip(pr.builtin ? pr.name : "★ " + pr.name);
            t.setOnClickListener(v -> applyProfile(pr));
            if (!pr.builtin) t.setOnLongClickListener(v -> { confirmDeleteProfile(pr); return true; });
            chips.add(t);
            chipProfiles.add(pr);
        }
        TextView add = chip("+ Enregistrer");
        styleChip(add, false, true);
        add.setOnClickListener(v -> askSaveProfile());
        refreshChips();
    }

    private void refreshChips() {
        for (int i = 0; i < chips.size(); i++) styleChip(chips.get(i), matches(chipProfiles.get(i)), false);
    }

    private void askSaveProfile() {
        final android.widget.EditText in = new android.widget.EditText(this);
        in.setSingleLine(true);
        in.setHint("Nom du profil");
        in.setText("Mon profil " + (userProfiles.size() + 1));
        in.selectAll();
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(in);
        new AlertDialog.Builder(this)
                .setTitle("Enregistrer les réglages actuels")
                .setView(wrap)
                .setPositiveButton("Enregistrer", (d, w) -> {
                    String n = in.getText().toString().trim();
                    if (n.isEmpty()) return;
                    for (Profile b : BUILTIN) if (b.name.equalsIgnoreCase(n)) { toast("Ce nom est déjà pris par un profil fourni"); return; }
                    for (int i = 0; i < userProfiles.size(); i++)
                        if (userProfiles.get(i).name.equalsIgnoreCase(n)) { userProfiles.remove(i); break; }
                    userProfiles.add(new Profile(n, false, currentFx()));
                    saveProfiles();
                    rebuildChips();
                    toast("Profil « " + n + " » enregistré");
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void confirmDeleteProfile(Profile pr) {
        new AlertDialog.Builder(this)
                .setTitle("Supprimer « " + pr.name + " » ?")
                .setMessage("Les réglages en cours ne changent pas.")
                .setPositiveButton("Supprimer", (d, w) -> {
                    userProfiles.remove(pr);
                    saveProfiles();
                    rebuildChips();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void loadProfiles() {
        userProfiles.clear();
        String js = getSharedPreferences("spool", MODE_PRIVATE).getString("profiles", "[]");
        try {
            org.json.JSONArray a = new org.json.JSONArray(js);
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.getJSONObject(i);
                org.json.JSONArray v = o.getJSONArray("v");
                float[] f = new float[6];
                for (int k = 0; k < 6 && k < v.length(); k++) f[k] = (float) v.getDouble(k);
                userProfiles.add(new Profile(o.getString("name"), false, f));
            }
        } catch (org.json.JSONException ignored) {}
    }

    private void saveProfiles() {
        org.json.JSONArray a = new org.json.JSONArray();
        try {
            for (Profile pr : userProfiles) {
                org.json.JSONArray v = new org.json.JSONArray();
                for (float f : pr.v) v.put((double) f);
                a.put(new org.json.JSONObject().put("name", pr.name).put("v", v));
            }
        } catch (org.json.JSONException ignored) {}
        getSharedPreferences("spool", MODE_PRIVATE).edit().putString("profiles", a.toString()).apply();
    }

    private TextView section(String t) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(11);
        tv.setLetterSpacing(0.12f);
        tv.setTextColor(GRAPHITE);
        tv.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        tv.setPadding(dp(4), dp(4), 0, dp(2));
        return tv;
    }

    private void addKnob(LinearLayout row, KnobView k) {
        row.addView(k, new LinearLayout.LayoutParams(0, -1, 1));
    }

    // ---------- repères et boucle A-B ----------
    private void cue(int c) {
        if (engine.mode == AudioEngine.REC) return;
        int t = engine.current;
        int at = engine.cues[t][c];
        if (at < 0) { setCue(c); return; }
        engine.seek(at);
    }

    private void setCue(int c) {
        if (engine.mode == AudioEngine.REC) return;
        int t = engine.current;
        if (engine.tracks[t].frames() == 0) { toast("Piste vide"); return; }
        engine.cues[t][c] = (int) engine.pos;
        toast("Repère " + (c + 1) + " posé à " + clock(engine.pos));
        saveState();
    }

    private void loopPoint(boolean isA) {
        if (engine.mode == AudioEngine.REC) return;
        int at = (int) engine.pos;
        if (isA) {
            engine.loopA = at;
            if (engine.loopB <= at) { engine.loopB = -1; engine.loopOn = false; }
            else engine.loopOn = true;
            toast("Début de boucle : " + clock(at));
        } else {
            if (engine.loopA < 0) { toast("Posez d'abord le début avec A"); return; }
            if (at <= engine.loopA + AudioEngine.SR / 20) { toast("La fin doit être après le début"); return; }
            engine.loopB = at;
            engine.loopOn = true;
            toast("Boucle " + clock(engine.loopA) + " → " + clock(at));
        }
    }

    private void clearLoop() {
        engine.loopOn = false;
        engine.loopA = engine.loopB = -1;
        toast("Boucle effacée");
    }

    private static String clock(double frames) {
        double sec = frames / AudioEngine.SR;
        return String.format(Locale.ROOT, "%d:%04.1f", (int) (sec / 60), sec % 60);
    }

    // ---------- réglages sauvegardés ----------
    private void loadState() {
        android.content.SharedPreferences sp = getSharedPreferences("spool", MODE_PRIVATE);
        engine.fxWow = sp.getFloat("fxWow", 0);
        engine.fxFlutter = sp.getFloat("fxFlutter", 0);
        engine.fxSat = sp.getFloat("fxSat", 0);
        engine.fxHiss = sp.getFloat("fxHiss", 0);
        engine.fxLofi = sp.getFloat("fxLofi", 0);
        engine.fxMotor = sp.getFloat("fxMotor", 0.35f);
        engine.mix = sp.getBoolean("mix", false);
        for (int i = 0; i < 3; i++) {
            engine.vol[i] = sp.getFloat("vol" + i, 1f);
            engine.pan[i] = sp.getFloat("pan" + i, 0f);
            for (int c = 0; c < 3; c++) {
                int v = sp.getInt("cue" + i + "_" + c, -1);
                engine.cues[i][c] = v < engine.tracks[i].frames() ? v : -1;
            }
        }
    }

    private void saveState() {
        android.content.SharedPreferences.Editor e = getSharedPreferences("spool", MODE_PRIVATE).edit();
        e.putFloat("fxWow", engine.fxWow).putFloat("fxFlutter", engine.fxFlutter).putFloat("fxSat", engine.fxSat)
                .putFloat("fxHiss", engine.fxHiss).putFloat("fxLofi", engine.fxLofi).putFloat("fxMotor", engine.fxMotor)
                .putBoolean("mix", engine.mix);
        for (int i = 0; i < 3; i++) {
            e.putFloat("vol" + i, engine.vol[i]).putFloat("pan" + i, engine.pan[i]);
            for (int c = 0; c < 3; c++) e.putInt("cue" + i + "_" + c, engine.cues[i][c]);
        }
        e.apply();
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
                    saveState();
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
        fxKey.setActive(fxPanel.getVisibility() == View.VISIBLE);
        for (int c = 0; c < 3; c++) cueKeys[c].setActive(engine.cues[engine.current][c] >= 0);
        aKey.setActive(engine.loopA >= 0);
        bKey.setActive(engine.loopOn);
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
                    saveState();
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
        if (!engine.startPlay()) { toast("Piste vide — enregistrez avec ●"); return; }
        askNotificationsOnce();
    }

    /** Android 13+ : la notification de lecture en arrière-plan demande une autorisation. */
    private void askNotificationsOnce() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
        android.content.SharedPreferences sp = getSharedPreferences("spool", MODE_PRIVATE);
        if (sp.getBoolean("askedNotif", false)) return;
        sp.edit().putBoolean("askedNotif", true).apply();
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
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
        visible = true;
        if (PlaybackService.running) // l'app reprend la main sur la lecture
            startService(new Intent(this, PlaybackService.class).setAction(PlaybackService.ACTION_DETACH));
        engine.setListener(this);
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
        visible = false;
        h.removeCallbacks(tick);
        if (engine.mode == AudioEngine.REC) finishRec();
        if (engine.mode == AudioEngine.PLAY && !isChangingConfigurations()) {
            // la lecture continue en arrière-plan, portée par le service
            engine.setListener(null);
            try {
                startForegroundService(new Intent(this, PlaybackService.class));
                return;
            } catch (RuntimeException e) {
                // démarrage refusé par le système : on coupe comme avant
            }
        }
        engine.shutdown();
    }
}
