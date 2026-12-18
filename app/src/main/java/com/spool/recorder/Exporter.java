package com.spool.recorder;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Encodage AAC-LC stéréo 44,1 kHz dans un conteneur M4A (MediaCodec + MediaMuxer, sans dépendance). */
final class Exporter {
    private Exporter() {}

    interface Progress { void on(float f); }

    static void writeAac(FileDescriptor fd, short[] pcm, int frames, Progress prog) throws IOException {
        final int sr = AudioEngine.SR;
        MediaFormat fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sr, 2);
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 192000);
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        MediaMuxer mux = null;
        try {
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            mux = new MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int track = -1;
            boolean inputDone = false, muxing = false;
            int frame = 0;
            // un peu de silence en fin de flux : l'encodeur garde une trame en réserve
            final int total = frames + 4096;
            long lastReport = 0;
            while (true) {
                if (!inputDone) {
                    int in = codec.dequeueInputBuffer(10000);
                    if (in >= 0) {
                        ByteBuffer b = codec.getInputBuffer(in);
                        b.clear();
                        b.order(ByteOrder.LITTLE_ENDIAN);
                        int n = Math.min(total - frame, b.capacity() / 4);
                        long pts = frame * 1_000_000L / sr;
                        if (n <= 0) {
                            codec.queueInputBuffer(in, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            int real = Math.max(0, Math.min(n, frames - frame));
                            java.nio.ShortBuffer sb = b.asShortBuffer();
                            if (real > 0) sb.put(pcm, frame * 2, real * 2);
                            for (int i = real * 2; i < n * 2; i++) sb.put((short) 0);
                            codec.queueInputBuffer(in, 0, n * 4, pts, 0);
                            frame += n;
                            if (prog != null && frame - lastReport > sr) { lastReport = frame; prog.on(frame / (float) frames); }
                        }
                    }
                }
                int out = codec.dequeueOutputBuffer(info, 10000);
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = mux.addTrack(codec.getOutputFormat());
                    mux.start();
                    muxing = true;
                } else if (out >= 0) {
                    ByteBuffer ob = codec.getOutputBuffer(out);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
                    if (info.size > 0 && muxing) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        mux.writeSampleData(track, ob, info);
                    }
                    codec.releaseOutputBuffer(out, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
            if (muxing) mux.stop();
        } finally {
            try { codec.stop(); } catch (IllegalStateException ignored) {}
            codec.release();
            if (mux != null) try { mux.release(); } catch (IllegalStateException ignored) {}
        }
    }
}
