package com.spool.recorder;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Sauvegarde : les bandes (chacune 3 pistes, avec ses repères et sa table de mixage)
 * et les réglages communs (effets, bruits, métronome).
 * La bande 0 garde les fichiers d'avant la v2.0, à la racine des fichiers de l'app.
 */
final class Store {
    private Store() {}

    static final class Tape {
        final int id; String name;
        Tape(int id, String name) { this.id = id; this.name = name; }
    }

    static SharedPreferences sp(Context c) { return c.getSharedPreferences("spool", Context.MODE_PRIVATE); }

    // ---------- bandes ----------
    static List<Tape> tapes(Context c) {
        List<Tape> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("tapes", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                l.add(new Tape(o.getInt("id"), o.getString("name")));
            }
        } catch (JSONException ignored) {}
        if (l.isEmpty()) l.add(new Tape(0, "Bande 1"));
        return l;
    }

    static void saveTapes(Context c, List<Tape> l) {
        JSONArray a = new JSONArray();
        try { for (Tape t : l) a.put(new JSONObject().put("id", t.id).put("name", t.name)); }
        catch (JSONException ignored) {}
        sp(c).edit().putString("tapes", a.toString()).apply();
    }

    static int currentTape(Context c) {
        int id = sp(c).getInt("tape", 0);
        for (Tape t : tapes(c)) if (t.id == id) return id;
        return tapes(c).get(0).id;
    }

    static void setCurrentTape(Context c, int id) { sp(c).edit().putInt("tape", id).apply(); }

    static String tapeName(Context c, int id) {
        for (Tape t : tapes(c)) if (t.id == id) return t.name;
        return "Bande";
    }

    static File tapeDir(Context c, int id) {
        if (id == 0) return c.getFilesDir();
        File d = new File(new File(c.getFilesDir(), "tapes"), String.valueOf(id));
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static File currentDir(Context c) { return tapeDir(c, currentTape(c)); }

    static Tape addTape(Context c, String name) {
        List<Tape> l = tapes(c);
        int id = 1;
        for (Tape t : l) id = Math.max(id, t.id + 1);
        Tape t = new Tape(id, name);
        l.add(t);
        saveTapes(c, l);
        return t;
    }

    static void deleteTape(Context c, int id) {
        List<Tape> l = tapes(c);
        for (int i = 0; i < l.size(); i++) if (l.get(i).id == id) { l.remove(i); break; }
        saveTapes(c, l);
        File d = tapeDir(c, id);
        for (int i = 1; i <= 3; i++) //noinspection ResultOfMethodCallIgnored
            new File(d, "track" + i + ".wav").delete();
        //noinspection ResultOfMethodCallIgnored
        new File(d, "names.txt").delete();
        if (id != 0) //noinspection ResultOfMethodCallIgnored
            d.delete();
        SharedPreferences.Editor e = sp(c).edit();
        String px = prefix(id);
        for (int i = 0; i < 3; i++) {
            e.remove(px + "vol" + i).remove(px + "pan" + i);
            for (int k = 0; k < 3; k++) e.remove(px + "cue" + i + "_" + k);
        }
        e.remove(px + "mix").apply();
    }

    /** Préfixe des réglages propres à une bande (vide pour la bande 0, compatible v1.x). */
    private static String prefix(int id) { return id == 0 ? "" : "t" + id + "_"; }

    // ---------- réglages ----------
    static void loadState(Context c, AudioEngine e) {
        SharedPreferences p = sp(c);
        e.fxWow = p.getFloat("fxWow", 0);
        e.fxFlutter = p.getFloat("fxFlutter", 0);
        e.fxSat = p.getFloat("fxSat", 0);
        e.fxHiss = p.getFloat("fxHiss", 0);
        e.fxLofi = p.getFloat("fxLofi", 0);
        e.fxMotor = p.getFloat("fxMotor", 0.35f);
        e.meca = p.getFloat("meca", 0.4f);
        e.bpm = p.getInt("bpm", 100);
        e.metroCountIn = p.getBoolean("metroCountIn", false);
        e.metroDuringRec = p.getBoolean("metroDuringRec", false);
        loadTapeState(c, e);
    }

    static void loadTapeState(Context c, AudioEngine e) {
        SharedPreferences p = sp(c);
        String px = prefix(currentTape(c));
        e.mix = p.getBoolean(px + "mix", false);
        for (int i = 0; i < 3; i++) {
            e.vol[i] = p.getFloat(px + "vol" + i, 1f);
            e.pan[i] = p.getFloat(px + "pan" + i, 0f);
            for (int k = 0; k < 3; k++) {
                int v = p.getInt(px + "cue" + i + "_" + k, -1);
                e.cues[i][k] = v < e.tracks[i].frames() ? v : -1;
            }
        }
    }

    static void saveState(Context c, AudioEngine e) {
        SharedPreferences.Editor ed = sp(c).edit();
        ed.putFloat("fxWow", e.fxWow).putFloat("fxFlutter", e.fxFlutter).putFloat("fxSat", e.fxSat)
                .putFloat("fxHiss", e.fxHiss).putFloat("fxLofi", e.fxLofi).putFloat("fxMotor", e.fxMotor)
                .putFloat("meca", e.meca).putInt("bpm", e.bpm)
                .putBoolean("metroCountIn", e.metroCountIn).putBoolean("metroDuringRec", e.metroDuringRec);
        String px = prefix(currentTape(c));
        ed.putBoolean(px + "mix", e.mix);
        for (int i = 0; i < 3; i++) {
            ed.putFloat(px + "vol" + i, e.vol[i]).putFloat(px + "pan" + i, e.pan[i]);
            for (int k = 0; k < 3; k++) ed.putInt(px + "cue" + i + "_" + k, e.cues[i][k]);
        }
        ed.apply();
    }

    /** Moteur partagé, créé et chargé s'il n'existe pas encore (lancement depuis le widget). */
    static synchronized AudioEngine engine(Context c) {
        if (AudioEngine.shared == null) {
            AudioEngine e = new AudioEngine(null);
            e.load(currentDir(c));
            loadState(c, e);
            AudioEngine.shared = e;
        }
        return AudioEngine.shared;
    }
}
