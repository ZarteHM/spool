package com.spool.recorder;

import android.content.Context;
import android.database.Cursor;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.Arrays;

/**
 * Décode n'importe quel fichier audio lisible par Android (MP3, AAC/M4A, FLAC, OGG, Opus, WAV…)
 * en PCM stéréo 16 bits à 44,1 kHz, prêt à être posé sur une piste.
 */
public class AudioImporter {
    public static final int MAX_SECONDS = 12 * 60;

    public interface Progress { void on(float fraction); }

    public static class Result {
        public short[] data;   // stéréo entrelacée
        public int frames;
        public boolean truncated;
        public String name;
    }

    public static String displayName(Context ctx, Uri uri) {
        String n = null;
        try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) n = c.getString(0);
        } catch (Exception ignored) {}
        if (n == null) n = uri.getLastPathSegment();
        if (n == null) n = "Morceau";
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        return n;
    }

    public static Result decode(Context ctx, Uri uri, Progress progress) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        try {
            ex.setDataSource(ctx, uri, null);
            int ti = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { ti = i; fmt = f; break; }
            }
            if (ti < 0) throw new IOException("Aucune piste audio dans ce fichier");
            ex.selectTrack(ti);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            dec = MediaCodec.createDecoderByType(mime);
            dec.configure(fmt, null, null, 0);
            dec.start();

            int inRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            int enc = AudioFormat.ENCODING_PCM_16BIT;
            long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : 0;
            int maxFrames = MAX_SECONDS * AudioEngine.SR;

            int est = durUs > 0 ? (int) Math.min(maxFrames, durUs * AudioEngine.SR / 1_000_000L + AudioEngine.SR) : AudioEngine.SR * 60;
            short[] out = new short[est * 2];
            int frames = 0;
            boolean truncated = false;

            // rééchantillonnage linéaire vers 44,1 kHz
            double step = inRate / (double) AudioEngine.SR;
            double nextPos = 0;
            long g = 0;
            float prevL = 0, prevR = 0;

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inEos = false, outEos = false;
            float lastProg = -1;
            while (!outEos) {
                if (!inEos) {
                    int ii = dec.dequeueInputBuffer(10_000);
                    if (ii >= 0) {
                        ByteBuffer b = dec.getInputBuffer(ii);
                        int n = ex.readSampleData(b, 0);
                        if (n < 0) {
                            dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inEos = true;
                        } else {
                            long t = ex.getSampleTime();
                            dec.queueInputBuffer(ii, 0, n, t, 0);
                            ex.advance();
                            if (durUs > 0 && progress != null) {
                                float pr = Math.min(1f, t / (float) durUs);
                                if (pr - lastProg > 0.01f) { lastProg = pr; progress.on(pr); }
                            }
                        }
                    }
                }
                int oi = dec.dequeueOutputBuffer(info, 10_000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) inRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) enc = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                    step = inRate / (double) AudioEngine.SR;
                } else if (oi >= 0) {
                    ByteBuffer ob = dec.getOutputBuffer(oi);
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        ByteBuffer bb = ob.slice().order(ByteOrder.nativeOrder());
                        boolean isFloat = enc == AudioFormat.ENCODING_PCM_FLOAT;
                        FloatBuffer fb = isFloat ? bb.asFloatBuffer() : null;
                        ShortBuffer sb = isFloat ? null : bb.asShortBuffer();
                        int total = isFloat ? fb.remaining() : sb.remaining();
                        int cc = Math.max(1, ch);
                        int inFrames = total / cc;
                        for (int k = 0; k < inFrames && !truncated; k++) {
                            float L, R;
                            if (isFloat) {
                                L = fb.get(k * cc);
                                R = cc > 1 ? fb.get(k * cc + 1) : L;
                            } else {
                                L = sb.get(k * cc) / 32768f;
                                R = cc > 1 ? sb.get(k * cc + 1) / 32768f : L;
                            }
                            if (g == 0) { prevL = L; prevR = R; }
                            while (nextPos <= g) {
                                float f = (float) (nextPos - (g - 1));
                                if (g == 0) f = 1f;
                                float oL = prevL + (L - prevL) * f;
                                float oR = prevR + (R - prevR) * f;
                                if (frames >= maxFrames) { truncated = true; break; }
                                if (frames * 2 + 2 > out.length)
                                    out = Arrays.copyOf(out, Math.min(maxFrames * 2, out.length + out.length / 2 + 4096));
                                out[frames * 2] = clamp(oL);
                                out[frames * 2 + 1] = clamp(oR);
                                frames++;
                                nextPos += step;
                            }
                            prevL = L; prevR = R;
                            g++;
                        }
                    }
                    dec.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || truncated) outEos = true;
                }
            }
            Result r = new Result();
            r.data = out;
            r.frames = frames;
            r.truncated = truncated;
            r.name = displayName(ctx, uri);
            if (progress != null) progress.on(1f);
            return r;
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new IOException("Format non pris en charge", e);
        } finally {
            if (dec != null) {
                try { dec.stop(); } catch (Exception ignored) {}
                dec.release();
            }
            ex.release();
        }
    }

    private static short clamp(float v) {
        int s = Math.round(v * 32767f);
        return (short) Math.max(-32768, Math.min(32767, s));
    }
}
