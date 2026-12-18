package com.spool.recorder;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Mises à jour depuis les releases GitHub du projet. */
public class Updater {
    public static final String REPO = "ZarteHM/spool";
    public static final String ACTION_INSTALL_STATUS = "com.spool.recorder.INSTALL_STATUS";

    public static class Release {
        public String version;   // "1.4"
        public String notes;
        public String apkUrl;
        public long apkSize;
    }

    public interface Progress { void on(float fraction); }

    /** Renvoie la dernière release publiée, ou lève une IOException. */
    public static Release fetchLatest() throws IOException {
        HttpURLConnection c = open("https://api.github.com/repos/" + REPO + "/releases/latest");
        c.setRequestProperty("Accept", "application/vnd.github+json");
        int code = c.getResponseCode();
        if (code == 404) throw new IOException("Aucune release publique trouvée");
        if (code != 200) throw new IOException("GitHub a répondu " + code);
        String body;
        try (InputStream in = c.getInputStream()) { body = readAll(in); }
        finally { c.disconnect(); }
        try {
            JSONObject j = new JSONObject(body);
            Release r = new Release();
            r.version = strip(j.optString("tag_name", ""));
            r.notes = j.optString("body", "");
            JSONArray assets = j.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    if (a.optString("name", "").toLowerCase().endsWith(".apk")) {
                        r.apkUrl = a.getString("browser_download_url");
                        r.apkSize = a.optLong("size", 0);
                        break;
                    }
                }
            }
            if (r.apkUrl == null) throw new IOException("La release ne contient pas d'APK");
            return r;
        } catch (org.json.JSONException e) {
            throw new IOException("Réponse GitHub illisible", e);
        }
    }

    /** true si remote est strictement plus récent que local ("1.10" > "1.9"). */
    public static boolean isNewer(String remote, String local) {
        String[] a = strip(remote).split("\\."), b = strip(local).split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? num(a[i]) : 0, y = i < b.length ? num(b[i]) : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    /**
     * Télécharge l'APK directement dans une session PackageInstaller puis la valide :
     * Android affiche ensuite sa propre fenêtre de confirmation (renvoyée à MainActivity).
     */
    public static void downloadAndInstall(Context ctx, Release r, Progress progress) throws IOException {
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(ctx.getPackageName());
        if (r.apkSize > 0) params.setSize(r.apkSize);
        int id = pi.createSession(params);
        PackageInstaller.Session s = pi.openSession(id);
        boolean ok = false;
        try {
            HttpURLConnection c = open(r.apkUrl);
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("Téléchargement refusé (" + code + ")");
            long total = r.apkSize > 0 ? r.apkSize : c.getContentLengthLong();
            try (InputStream in = c.getInputStream();
                 OutputStream out = s.openWrite("spool.apk", 0, total > 0 ? total : -1)) {
                byte[] buf = new byte[64 * 1024];
                long done = 0;
                int n;
                float last = -1;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    if (total > 0 && progress != null) {
                        float f = done / (float) total;
                        if (f - last > 0.01f) { last = f; progress.on(f); }
                    }
                }
                s.fsync(out);
            } finally { c.disconnect(); }

            Intent cb = new Intent(ctx, MainActivity.class).setAction(ACTION_INSTALL_STATUS);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pend = PendingIntent.getActivity(ctx, id, cb, flags);
            s.commit(pend.getIntentSender());
            ok = true;
        } finally {
            if (!ok) s.abandon();
            s.close();
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(20_000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "Spool-updater");
        return c;
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString(StandardCharsets.UTF_8.name());
    }

    private static String strip(String v) {
        v = v.trim();
        return v.startsWith("v") || v.startsWith("V") ? v.substring(1) : v;
    }

    private static int num(String s) {
        int i = 0;
        while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
        try { return i == 0 ? 0 : Integer.parseInt(s.substring(0, i)); } catch (NumberFormatException e) { return 0; }
    }
}
