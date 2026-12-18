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
import java.util.Arrays;

/** Moteur "bande" : 3 pistes mono 16 bits, lecture à vitesse variable et scrub à la bobine. */
public class AudioEngine {
    public static final int SR = 44100;
    public static final int IDLE = 0, PLAY = 1, REC = 2;

    public interface Listener { void onTapeEnd(); }

    public static class Track {
        volatile short[] data = new short[SR * 20];
        volatile int len = 0;

        synchronized void ensure(int n) {
            if (n > data.length) data = Arrays.copyOf(data, Math.max(n, data.length * 2));
        }

        float get(double p) {
            short[] d = data;
            int l = len;
            int i = (int) Math.floor(p);
            if (i < 0 || i >= l) return 0f;
            if (i + 1 >= l) return d[i] / 32768f;
            double f = p - i;
            return (float) ((d[i] * (1 - f) + d[i + 1] * f) / 32768.0);
        }
    }

    public final Track[] tracks = {new Track(), new Track(), new Track()};
    public volatile int mode = IDLE;
    public volatile int current = 0;
    public volatile boolean mix = false;
    public volatile double pos = 0;
    public volatile float speed = 1f;
    public volatile boolean reverse = false;
    public volatile boolean scrubbing = false;
    public volatile double scrubTarget = 0;
    public volatile float level = 0;

    private volatile double seekReq = Double.NaN;
    private volatile boolean running = false;
    private Thread outThread, recThread;
    private final Listener listener;

    public AudioEngine(Listener l) { listener = l; }

    public int maxLen() {
        if (!mix) return tracks[current].len;
        int m = 0;
        for (Track t : tracks) m = Math.max(m, t.len);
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
        mode = IDLE;
        running = false;
        if (outThread != null) {
            try { outThread.join(500); } catch (InterruptedException ignored) {}
            outThread = null;
        }
    }

    private void outLoop() {
        int minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack at = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(SR)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(Math.max(minBuf, 2048))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build();
        at.play();
        final int N = 256;
        short[] buf = new short[N];
        double rate = 0;
        while (running) {
            int m = mode;
            double p = pos;
            double sr = seekReq;
            if (!Double.isNaN(sr)) { p = sr; seekReq = Double.NaN; rate = 0; }
            boolean scrub = scrubbing && m != REC;
            int cur = current;
            boolean mx = mix;
            int ml = maxLen();
            float peak = 0;
            for (int k = 0; k < N; k++) {
                float s = 0;
                if (m == REC) {
                    rate = 0;
                    if (mx) {
                        for (int i = 0; i < 3; i++) if (i != cur) s += tracks[i].get(p) * 0.7f;
                    }
                } else {
                    double target;
                    double smooth;
                    if (scrub) {
                        double gap = scrubTarget - p;
                        target = Math.max(-8, Math.min(8, gap / (SR * 0.035)));
                        smooth = 0.01;
                    } else if (m == PLAY) {
                        target = reverse ? -speed : speed;
                        smooth = 0.003;
                    } else {
                        target = 0;
                        smooth = 0.004;
                    }
                    rate += (target - rate) * smooth;
                    if (Math.abs(rate) > 1e-5) {
                        if (mx) {
                            for (int i = 0; i < 3; i++) s += tracks[i].get(p) * 0.7f;
                        } else {
                            s = tracks[cur].get(p);
                        }
                        s *= (float) Math.min(1.0, Math.abs(rate) * 3.0); // la bande qui ralentit s'éteint
                        p += rate;
                        if (p < 0) { p = 0; rate = 0; }
                    }
                }
                if (s > 1f) s = 1f; else if (s < -1f) s = -1f;
                float a = Math.abs(s);
                if (a > peak) peak = a;
                buf[k] = (short) (s * 32767);
            }
            if (m != REC) {
                if (Double.isNaN(seekReq)) pos = p;
                if (m == PLAY && !scrub) {
                    boolean end = reverse ? p <= 0 : p >= ml;
                    if (end) {
                        mode = IDLE;
                        if (listener != null) listener.onTapeEnd();
                    }
                }
            }
            if (m != REC || mx) level = Math.max(peak, level * 0.85f);
            at.write(buf, 0, N);
        }
        at.stop();
        at.release();
    }

    // ---------- enregistrement ----------
    public synchronized boolean startRec() {
        if (mode == REC) return true;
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
        mode = REC;
        recThread = new Thread(() -> {
            Track t = tracks[cur];
            short[] b = new short[1024];
            int p = startAt;
            while (mode == REC) {
                int n = ar.read(b, 0, b.length);
                if (n <= 0) continue;
                t.ensure(p + n);
                System.arraycopy(b, 0, t.data, p, n);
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

    public void clear(int i) {
        Track t = tracks[i];
        synchronized (t) { t.len = 0; t.data = new short[SR * 20]; }
        if (i == current || mix) seek(0);
    }

    // ---------- fichiers WAV ----------
    public static void writeWav(OutputStream os, short[] d, int len) throws IOException {
        OutputStream o = new BufferedOutputStream(os, 1 << 16);
        ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        int dataBytes = len * 2;
        h.put("RIFF".getBytes()).putInt(36 + dataBytes).put("WAVE".getBytes())
                .put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(SR).putInt(SR * 2).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes()).putInt(dataBytes);
        o.write(h.array());
        ByteBuffer bb = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < len; i++) {
            bb.putShort(d[i]);
            if (!bb.hasRemaining()) { o.write(bb.array(), 0, bb.position()); bb.clear(); }
        }
        o.write(bb.array(), 0, bb.position());
        o.flush();
    }

    /** Copie la piste (ou le mixage des 3 pistes) dans un tableau. */
    public short[] render(boolean mixdown, int track) {
        if (!mixdown) {
            Track t = tracks[track];
            return Arrays.copyOf(t.data, t.len);
        }
        int ml = 0;
        for (Track t : tracks) ml = Math.max(ml, t.len);
        short[] out = new short[ml];
        for (int i = 0; i < ml; i++) {
            int s = 0;
            for (Track t : tracks) if (i < t.len) s += t.data[i];
            s = (int) (s * 0.7f);
            out[i] = (short) Math.max(-32768, Math.min(32767, s));
        }
        return out;
    }

    public void saveTrack(File dir, int i) {
        Track t = tracks[i];
        File f = new File(dir, "track" + (i + 1) + ".wav");
        if (t.len == 0) { f.delete(); return; }
        short[] copy = Arrays.copyOf(t.data, t.len);
        try (FileOutputStream fo = new FileOutputStream(f)) {
            writeWav(fo, copy, copy.length);
        } catch (IOException ignored) {}
    }

    public void load(File dir) {
        for (int i = 0; i < 3; i++) {
            File f = new File(dir, "track" + (i + 1) + ".wav");
            if (!f.exists() || f.length() <= 44) continue;
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f), 1 << 16))) {
                in.skipBytes(44);
                int n = (int) ((f.length() - 44) / 2);
                byte[] raw = new byte[n * 2];
                in.readFully(raw);
                short[] d = new short[Math.max(n, SR * 20)];
                ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(d, 0, n);
                tracks[i].data = d;
                tracks[i].len = n;
            } catch (IOException ignored) {}
        }
    }
}
