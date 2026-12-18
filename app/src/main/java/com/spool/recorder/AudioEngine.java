package com.spool.recorder;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/** Moteur "bande" : 3 pistes stéréo 16 bits, lecture à vitesse variable et scrub à la bobine. */
public class AudioEngine {
    public static final int SR = 44100;
    public static final int IDLE = 0, PLAY = 1, REC = 2;

    public interface Listener { void onTapeEnd(); }

    /** Piste stéréo entrelacée (G, D, G, D…) ; len est en trames. */
    public static class Track {
        volatile short[] data = new short[SR * 2 * 10];
        volatile int len = 0;

        synchronized void ensure(int frames) {
            if (frames * 2 > data.length)
                data = Arrays.copyOf(data, Math.max(frames * 2, data.length * 2));
        }

        int frames() { return Math.min(len, data.length / 2); }

        /** Lit la trame à la position p (interpolée) et l'ajoute à out[0..1] avec un gain G/D. */
        void mixInto(double p, float gl, float gr, float[] out) {
            short[] d = data;
            int l = Math.min(len, d.length / 2);
            int i = (int) Math.floor(p);
            if (i < 0 || i >= l) return;
            int j = i + 1 < l ? i + 1 : i;
            float f = (float) (p - i);
            float L = d[2 * i] * (1 - f) + d[2 * j] * f;
            float R = d[2 * i + 1] * (1 - f) + d[2 * j + 1] * f;
            out[0] += L / 32768f * gl;
            out[1] += R / 32768f * gr;
        }
    }

    public final Track[] tracks = {new Track(), new Track(), new Track()};
    public final String[] names = new String[3];
    public volatile int mode = IDLE;
    public volatile int current = 0;
    public volatile boolean mix = false;
    public volatile double pos = 0;
    public volatile float speed = 1f;
    public volatile boolean reverse = false;
    public volatile boolean scrubbing = false;
    public volatile double scrubTarget = 0;
    public volatile float level = 0;
    // ---- effets de bande (0..1) ----
    public volatile float fxWow = 0, fxFlutter = 0, fxSat = 0, fxHiss = 0, fxLofi = 0, fxMotor = 0.35f;
    // ---- table de mixage : volume 0..1.5, balance -1..1 ----
    public final float[] vol = {1f, 1f, 1f};
    public final float[] pan = {0f, 0f, 0f};
    // ---- repères (3 par piste, -1 = vide) et boucle A-B (en trames) ----
    public final int[][] cues = {{-1, -1, -1}, {-1, -1, -1}, {-1, -1, -1}};
    public volatile int loopA = -1, loopB = -1;
    public volatile boolean loopOn = false;

    // ---- bruits de mécanique (0..1) : entendus seulement, jamais enregistrés ni exportés ----
    public volatile float meca = 0.4f;
    private volatile int clackReq = 0;
    /** Petit « clac » de touche. */
    public void clack() { clackReq++; }

    // ---- métronome : décompte avant l'enregistrement, clic pendant ----
    public volatile int bpm = 100;
    public volatile boolean metroCountIn = false, metroDuringRec = false;
    /** Trames restantes du décompte (0 = pas de décompte en cours). */
    public volatile int countIn = 0;
    /** Le décompte vient de finir : l'UI doit lancer l'enregistrement. */
    public volatile boolean countInDone = false;

    public int beatFrames() { return Math.max(1, Math.round(SR * 60f / Math.max(30, bpm))); }

    public void beginCountIn(int beats) {
        countInDone = false;
        startOutput();
        countIn = beats * beatFrames();
    }

    public void cancelCountIn() { countIn = 0; countInDone = false; }

    /** Temps restant du décompte, en battements (pour l'écran). */
    public int countInBeatsLeft() {
        int c = countIn;
        return c <= 0 ? 0 : (c + beatFrames() - 1) / beatFrames();
    }

    // ---- punch-in / punch-out entre A et B ----
    /** Punch armé (pré-roll) ou en cours. */
    public volatile boolean punch = false;
    /** Le micro remplace la piste en ce moment. */
    public volatile boolean punchWriting = false;
    /** Un punch s'est terminé : la piste punchTrack est à sauvegarder. */
    public volatile boolean punchDone = false;
    public volatile int punchTrack = 0;
    private Thread punchThread;
    private boolean punchLoopWas;
    /** Après B, la bande continue sans boucler ; la boucle revient à l'arrêt. */
    private volatile boolean punchTail;
    private float punchSpeedWas = 1f;

    /** Message affiché à l'écran pendant une opération longue (import…), sinon null. */
    public volatile String busy = null;

    private volatile double seekReq = Double.NaN;
    private volatile boolean running = false;
    private Thread outThread, recThread;
    private volatile Listener listener;

    /** Moteur partagé entre l'activité et le service de lecture en arrière-plan. */
    public static AudioEngine shared;

    public AudioEngine(Listener l) { listener = l; }

    public void setListener(Listener l) { listener = l; }

    /** Lance la lecture (retour au début si la tête est en bout de bande). Faux s'il n'y a rien à lire. */
    public boolean startPlay() {
        if (mode == REC) return false;
        int ml = maxLen();
        if (ml == 0) return false;
        if (!reverse && pos >= ml - 10) seek(0);
        if (reverse && pos <= 10) seek(ml);
        startOutput();
        mode = PLAY;
        return true;
    }

    public int maxLen() {
        if (!mix) return tracks[current].frames();
        int m = 0;
        for (Track t : tracks) m = Math.max(m, t.frames());
        return m;
    }

    public void seek(double p) {
        p = Math.max(0, p);
        seekReq = p;
        pos = p;
    }

    public void beginScrub() { scrubTarget = pos; scrubbing = true; }
    public void scrubBy(double samples) {
        double t = scrubTarget + samples;
        scrubTarget = Math.max(0, Math.min(t, Math.max(maxLen(), 0)));
    }
    public void endScrub() { scrubbing = false; }

    // ---------- sortie ----------
    public synchronized void startOutput() {
        if (running) return;
        running = true;
        outThread = new Thread(this::outLoop, "spool-out");
        outThread.setPriority(Thread.MAX_PRIORITY);
        outThread.start();
    }

    public synchronized void shutdown() {
        if (mode == REC) stopRec();
        stopPunch();
        cancelCountIn();
        mode = IDLE;
        running = false;
        if (outThread != null) {
            try { outThread.join(500); } catch (InterruptedException ignored) {}
            outThread = null;
        }
    }

    private FxChain.Params fxParams() {
        FxChain.Params fp = new FxChain.Params();
        fp.wow = fxWow; fp.flutter = fxFlutter; fp.sat = fxSat; fp.hiss = fxHiss; fp.lofi = fxLofi;
        fp.prepare();
        return fp;
    }

    /** Gains G/D d'une piste : volume × balance. */
    private void trackGains(int i, float g, float[] out2) {
        float pn = pan[i], v = vol[i] * g;
        out2[0] = v * (pn > 0 ? 1 - pn : 1);
        out2[1] = v * (pn < 0 ? 1 + pn : 1);
    }

    private void outLoop() {
        int minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack at = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(SR)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(Math.max(minBuf, 4096))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build();
        at.play();
        final int N = 256;
        short[] buf = new short[N * 2];
        float[] fr = new float[2];
        float[] tg = new float[2];
        FxChain fx = new FxChain();
        Mechanics mech = new Mechanics();
        double rate = 0;
        int lastClack = clackReq;
        int metroPhase = 0, metroBeat = 0, lastMode = IDLE;
        while (running) {
            int m = mode;
            double p = pos;
            double sr = seekReq;
            if (!Double.isNaN(sr)) { p = sr; seekReq = Double.NaN; rate = 0; }
            boolean scrub = scrubbing && m != REC;
            int cur = current;
            boolean pun = punch, punW = punchWriting;
            // pendant un punch on entend toutes les pistes, sauf celle qu'on remplace
            boolean mx = mix || pun;
            int ml = maxLen();
            if (m == REC && lastMode != REC) { metroPhase = 0; metroBeat = 0; }
            lastMode = m;
            int cq = clackReq;
            if (cq != lastClack) { lastClack = cq; if (m != REC) mech.clack(); }
            float mc = meca;
            int beat = beatFrames();
            boolean clicks = m == REC && metroDuringRec;
            float peak = 0;
            FxChain.Params fp = fxParams();
            float motor = fxMotor;
            // moteur : temps de démarrage et de freinage de la bande
            double aStart = 1 - Math.exp(-1 / ((0.004 + motor * 0.25) * SR));
            double aStop = 1 - Math.exp(-1 / ((0.006 + motor * 0.9) * SR));
            int la = loopA, lb = loopB;
            boolean loop = loopOn && la >= 0 && lb > la + 64;
            for (int k = 0; k < N; k++) {
                fr[0] = 0; fr[1] = 0;
                float moving;
                if (m == REC) {
                    rate = 0;
                    moving = mx ? 1f : 0f;
                    if (mx) for (int i = 0; i < 3; i++) if (i != cur) {
                        trackGains(i, 0.7f, tg);
                        tracks[i].mixInto(p, tg[0], tg[1], fr);
                    }
                    fx.rateMod(fp);
                } else {
                    double target, smooth;
                    if (scrub) {
                        double gap = scrubTarget - p;
                        target = Math.max(-8, Math.min(8, gap / (SR * 0.035)));
                        smooth = 0.01;
                    } else if (m == PLAY) {
                        target = reverse ? -speed : speed;
                        smooth = Math.abs(rate) < Math.abs(target) ? aStart : 0.003;
                    } else {
                        target = 0;
                        smooth = aStop;
                    }
                    rate += (target - rate) * smooth;
                    double mod = fx.rateMod(fp);
                    moving = (float) Math.min(1.0, Math.abs(rate) * 3.0);
                    if (Math.abs(rate) > 1e-5) {
                        // la bande qui ralentit s'éteint
                        float g = moving;
                        if (mx) for (int i = 0; i < 3; i++) {
                            if (punW && i == cur) continue;
                            trackGains(i, 0.7f * g, tg);
                            tracks[i].mixInto(p, tg[0], tg[1], fr);
                        } else {
                            trackGains(cur, g, tg);
                            tracks[cur].mixInto(p, tg[0], tg[1], fr);
                        }
                        p += scrub ? rate : rate * mod;
                        if (loop && m == PLAY && !scrub) {
                            if (rate > 0 && p >= lb) p -= (lb - la);
                            else if (rate < 0 && p <= la) p += (lb - la);
                        }
                        if (p < 0) { p = 0; rate = 0; }
                        if (p > ml && !scrub && m != PLAY) { p = ml; rate = 0; }
                    }
                }
                fx.process(fr, moving, fp);
                for (int c = 0; c < 2; c++) {
                    float a = Math.abs(fr[c]);
                    if (a > peak) peak = a;
                }
                // ce qui suit ne passe ni par le vu-mètre ni par l'export
                float extra = 0;
                if (m != REC) extra += mech.next(mc, m == PLAY && !scrub ? Math.min(1f, (float) Math.abs(rate)) : 0f,
                        scrub ? (float) Math.min(1.0, Math.abs(rate) / 2) : 0f);
                int ci = countIn;
                if (ci > 0) {
                    if (ci % beat == 0) mech.click(ci == 4 * beat);
                    if (--countIn == 0) countInDone = true;
                } else if (clicks) {
                    if (metroPhase % beat == 0) mech.click(metroBeat++ % 4 == 0);
                    metroPhase++;
                }
                extra += mech.nextClick();
                for (int c = 0; c < 2; c++) {
                    float s = fr[c] + extra;
                    if (s > 1f) s = 1f; else if (s < -1f) s = -1f;
                    buf[2 * k + c] = (short) (s * 32767);
                }
            }
            if (m != REC) {
                if (Double.isNaN(seekReq)) pos = p;
                if (m == PLAY && !scrub && !loop) {
                    boolean end = reverse ? p <= 0 : p >= ml;
                    if (end) {
                        mode = IDLE;
                        if (listener != null) listener.onTapeEnd();
                    }
                }
            }
            if (m != REC || mx) level = Math.max(peak, level * 0.85f);
            at.write(buf, 0, buf.length);
        }
        at.stop();
        at.release();
    }

    // ---------- enregistrement (micro mono, copié sur G et D) ----------
    public synchronized boolean startRec() {
        if (mode == REC) return true;
        if (punch) return false;
        double sr = seekReq;
        if (!Double.isNaN(sr)) { pos = sr; seekReq = Double.NaN; }
        final int startAt = (int) pos;
        final int cur = current;
        int minBuf = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        final AudioRecord ar;
        try {
            ar = new AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf, 8192));
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) { ar.release(); return false; }
            ar.startRecording();
        } catch (SecurityException | IllegalStateException e) {
            return false;
        }
        if (names[cur] == null) names[cur] = "Enregistrement";
        mode = REC;
        recThread = new Thread(() -> {
            Track t = tracks[cur];
            short[] b = new short[1024];
            int p = startAt;
            while (mode == REC) {
                int n = ar.read(b, 0, b.length);
                if (n <= 0) continue;
                t.ensure(p + n);
                short[] d = t.data;
                for (int i = 0; i < n; i++) { d[2 * (p + i)] = b[i]; d[2 * (p + i) + 1] = b[i]; }
                p += n;
                if (p > t.len) t.len = p;
                pos = p;
                float pk = 0;
                for (int i = 0; i < n; i++) { float a = Math.abs(b[i] / 32768f); if (a > pk) pk = a; }
                level = Math.max(pk, level * 0.7f);
            }
            try { ar.stop(); } catch (IllegalStateException ignored) {}
            ar.release();
        }, "spool-rec");
        recThread.start();
        return true;
    }

    public synchronized void stopRec() {
        if (mode != REC) return;
        mode = IDLE;
        if (recThread != null) {
            try { recThread.join(1000); } catch (InterruptedException ignored) {}
            recThread = null;
        }
        seekReq = pos;
    }

    /**
     * Punch-in : lecture 2 s avant A (pistes des autres audibles), le micro remplace la piste
     * courante de A à B avec un fondu de 10 ms aux raccords, puis la lecture continue.
     */
    public synchronized boolean startPunch() {
        if (mode == REC || punch) return false;
        final int a = loopA, b = loopB;
        if (a < 0 || b <= a) return false;
        stopPunch(); // fin d'écoute d'un punch précédent
        final int cur = current;
        int minBuf = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        final AudioRecord ar;
        try {
            ar = new AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf, 8192));
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) { ar.release(); return false; }
            ar.startRecording();
        } catch (SecurityException | IllegalStateException e) {
            return false;
        }
        punchLoopWas = loopOn;
        punchSpeedWas = speed;
        loopOn = false;
        reverse = false;
        speed = 1f;
        punchTrack = cur;
        punchDone = false;
        punchWriting = false;
        punch = true;
        seek(Math.max(0, a - 2 * SR));
        startOutput();
        mode = PLAY;
        punchThread = new Thread(() -> {
            Track t = tracks[cur];
            short[] b2 = new short[512];
            int wp = -1;
            final int fade = SR / 100;
            while (punch && mode == PLAY) {
                int n = ar.read(b2, 0, b2.length);
                if (n <= 0) continue;
                if (wp < 0) {
                    if ((int) pos < a) continue;
                    wp = a;
                    punchWriting = true;
                }
                int cnt = Math.min(n, b - wp);
                t.ensure(wp + cnt);
                short[] d = t.data;
                int oldLen = t.len;
                float pk = 0;
                for (int i = 0; i < cnt; i++) {
                    int k = wp + i;
                    float g = Math.min(1f, Math.min((k - a) / (float) fade, (b - k) / (float) fade));
                    float oL = k < oldLen ? d[2 * k] : 0, oR = k < oldLen ? d[2 * k + 1] : 0;
                    d[2 * k] = (short) (oL * (1 - g) + b2[i] * g);
                    d[2 * k + 1] = (short) (oR * (1 - g) + b2[i] * g);
                    float av = Math.abs(b2[i] / 32768f);
                    if (av > pk) pk = av;
                }
                wp += cnt;
                if (wp > t.len) t.len = wp;
                level = Math.max(pk, level * 0.7f);
                if (wp >= b) break;
            }
            punchWriting = false;
            try { ar.stop(); } catch (IllegalStateException ignored) {}
            ar.release();
            if (wp > a) punchDone = true;
            punch = false;
            // on écoute la suite normalement ; vitesse et boucle reviennent quand la bande s'arrête
            punchTail = true;
            while (punchTail && mode == PLAY) {
                try { Thread.sleep(50); } catch (InterruptedException e) { break; }
            }
            punchTail = false;
            speed = punchSpeedWas;
            loopOn = punchLoopWas;
        }, "spool-punch");
        punchThread.start();
        return true;
    }

    public synchronized void stopPunch() {
        if (!punch && punchThread == null) return;
        punch = false;
        punchTail = false;
        if (punchThread != null) {
            try { punchThread.join(1000); } catch (InterruptedException ignored) {}
            punchThread = null;
        }
    }

    /** Vide les 3 pistes (changement de bande). */
    public void resetTracks() {
        mode = IDLE;
        for (int i = 0; i < 3; i++) {
            Track t = tracks[i];
            synchronized (t) { t.len = 0; t.data = new short[SR * 2 * 10]; }
            names[i] = null;
            cues[i][0] = cues[i][1] = cues[i][2] = -1;
            vol[i] = 1f;
            pan[i] = 0f;
        }
        loopOn = false;
        loopA = loopB = -1;
        seek(0);
    }

    public void clear(int i) {
        setTrack(i, new short[SR * 2 * 10], 0, null);
    }

    /** Remplace le contenu d'une piste (import de fichier, effacement). */
    public void setTrack(int i, short[] stereo, int frames, String name) {
        if (i == current || mix) mode = IDLE;
        Track t = tracks[i];
        synchronized (t) {
            t.len = 0;          // d'abord vider, pour que la lecture ne dépasse jamais le tableau
            t.data = stereo;
            t.len = frames;
        }
        names[i] = name;
        cues[i][0] = cues[i][1] = cues[i][2] = -1;
        if (i == current || mix) { loopOn = false; loopA = loopB = -1; seek(0); }
    }

    // ---------- fichiers WAV ----------
    public static void writeWav(OutputStream os, short[] d, int frames) throws IOException {
        OutputStream o = new BufferedOutputStream(os, 1 << 16);
        ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        int dataBytes = frames * 4;
        h.put("RIFF".getBytes()).putInt(36 + dataBytes).put("WAVE".getBytes())
                .put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 2)
                .putInt(SR).putInt(SR * 4).putShort((short) 4).putShort((short) 16)
                .put("data".getBytes()).putInt(dataBytes);
        o.write(h.array());
        ByteBuffer bb = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN);
        int n = frames * 2;
        for (int i = 0; i < n; i++) {
            bb.putShort(d[i]);
            if (!bb.hasRemaining()) { o.write(bb.array(), 0, bb.position()); bb.clear(); }
        }
        o.write(bb.array(), 0, bb.position());
        o.flush();
    }

    /**
     * Rendu pour l'export : piste seule ou mixage, avec volumes, balances et effets de bande,
     * à vitesse ×1, comme on l'entend en lecture.
     */
    public short[] render(boolean mixdown, int track) { return render(mixdown, track, true); }

    /** withFx = faux : rebond de pistes (volumes et balances seulement, les effets restent en lecture). */
    public short[] render(boolean mixdown, int track, boolean withFx) {
        int ml = 0;
        if (mixdown) for (Track t : tracks) ml = Math.max(ml, t.frames());
        else ml = tracks[track].frames();
        short[] out = new short[ml * 2];
        FxChain fx = new FxChain();
        FxChain.Params fp = fxParams();
        float[] fr = new float[2], tg = new float[2];
        double p = 0;
        int o = 0;
        while (o < ml && p < ml) {
            fr[0] = 0; fr[1] = 0;
            if (mixdown) for (int i = 0; i < 3; i++) {
                trackGains(i, 0.7f, tg);
                tracks[i].mixInto(p, tg[0], tg[1], fr);
            } else {
                trackGains(track, 1f, tg);
                tracks[track].mixInto(p, tg[0], tg[1], fr);
            }
            if (withFx) fx.process(fr, 1f, fp);
            for (int c = 0; c < 2; c++) {
                float v = Math.max(-1f, Math.min(1f, fr[c]));
                out[o * 2 + c] = (short) (v * 32767);
            }
            o++;
            p += withFx ? fx.rateMod(fp) : 1;
        }
        return o == ml ? out : Arrays.copyOf(out, o * 2);
    }

    public void saveTrack(File dir, int i) {
        Track t = tracks[i];
        File f = new File(dir, "track" + (i + 1) + ".wav");
        short[] d = t.data;
        int frames = Math.min(t.len, d.length / 2);
        if (frames == 0) f.delete();
        else {
            try (FileOutputStream fo = new FileOutputStream(f)) {
                writeWav(fo, d, frames);
            } catch (IOException ignored) {}
        }
        saveNames(dir);
    }

    public synchronized void saveNames(File dir) {
        StringBuilder sb = new StringBuilder();
        for (String n : names) sb.append(n == null ? "" : n.replace('\n', ' ')).append('\n');
        try { Files.write(new File(dir, "names.txt").toPath(), sb.toString().getBytes(StandardCharsets.UTF_8)); }
        catch (IOException ignored) {}
    }

    public void load(File dir) {
        try {
            String[] ln = new String(Files.readAllBytes(new File(dir, "names.txt").toPath()),
                    StandardCharsets.UTF_8).split("\n", -1);
            for (int i = 0; i < 3 && i < ln.length; i++) names[i] = ln[i].isEmpty() ? null : ln[i];
        } catch (IOException ignored) {}
        for (int i = 0; i < 3; i++) {
            File f = new File(dir, "track" + (i + 1) + ".wav");
            if (!f.exists() || f.length() <= 44) continue;
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f), 1 << 16))) {
                byte[] hdr = new byte[44];
                in.readFully(hdr);
                int ch = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN).getShort(22);
                int samples = (int) ((f.length() - 44) / 2);
                byte[] raw = new byte[samples * 2];
                in.readFully(raw);
                short[] s = new short[samples];
                ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(s);
                short[] st;
                int frames;
                if (ch == 1) { // anciens fichiers mono (v1.0)
                    frames = samples;
                    st = new short[frames * 2];
                    for (int k = 0; k < frames; k++) { st[2 * k] = s[k]; st[2 * k + 1] = s[k]; }
                } else {
                    frames = samples / 2;
                    st = s;
                }
                tracks[i].data = st;
                tracks[i].len = frames;
                if (names[i] == null) names[i] = "Enregistrement";
            } catch (IOException | OutOfMemoryError ignored) {}
        }
    }
}
