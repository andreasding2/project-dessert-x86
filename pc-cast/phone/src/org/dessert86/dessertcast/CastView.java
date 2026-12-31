package org.dessert86.dessertcast;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.util.Log;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import java.nio.ByteBuffer;

import org.dessert86.pccast.Proto;

/**
 * Shows the laptop's H.264 stream on a Surface and reports touches back. The decoder is created once both the Surface
 * and the codec config (SPS/PPS) are available (either can arrive first). Touches are normalized to per-mille of this
 * view and handed to the Client. Decode/latency are verified on hardware, not in unit tests.
 */
public class CastView extends SurfaceView implements SurfaceHolder.Callback {
    private static final String TAG = "DessertCast";

    private Client client;
    private int srcWidth = 1280, srcHeight = 720;

    private Surface surface;
    private byte[] pendingConfig;
    private MediaCodec decoder;
    private volatile boolean decoding = false;

    public CastView(Context ctx) {
        super(ctx);
        getHolder().addCallback(this);
    }

    public void setClient(Client c) { this.client = c; }

    public void setSourceSize(int w, int h) {
        if (w > 0 && h > 0) { srcWidth = w; srcHeight = h; }
    }

    /** Codec config (SPS/PPS) from the laptop; starts the decoder if the surface is ready. */
    public void onConfig(byte[] config) {
        pendingConfig = config;
        maybeStart();
    }

    /** One encoded frame. Ignored until the decoder is running. */
    public void onFrame(byte[] avc, long ptsUs) {
        if (!decoding) return;
        try {
            int in = decoder.dequeueInputBuffer(10_000);
            if (in < 0) return;  // no free input buffer; drop this frame to stay low-latency
            ByteBuffer buf = decoder.getInputBuffer(in);
            buf.clear();
            buf.put(avc);
            decoder.queueInputBuffer(in, 0, avc.length, ptsUs, 0);
        } catch (Exception e) {
            Log.w(TAG, "decode input failed: " + e);
        }
    }

    private synchronized void maybeStart() {
        if (decoding || surface == null || pendingConfig == null) return;
        try {
            MediaFormat fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, srcWidth, srcHeight);
            fmt.setByteBuffer("csd-0", ByteBuffer.wrap(pendingConfig));
            fmt.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
            decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            decoder.configure(fmt, surface, null, 0);
            decoder.start();
            decoding = true;
            new Thread(this::outputLoop, "dessertcast-output").start();
        } catch (Exception e) {
            Log.e(TAG, "decoder start failed", e);
        }
    }

    private void outputLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (decoding) {
            int idx;
            try { idx = decoder.dequeueOutputBuffer(info, 50_000); }
            catch (Exception e) { break; }
            if (idx >= 0) {
                try { decoder.releaseOutputBuffer(idx, true); } catch (Exception ignored) {}  // render to the surface
            }
        }
    }

    private void stopDecoder() {
        decoding = false;
        try { if (decoder != null) { decoder.stop(); decoder.release(); } } catch (Exception ignored) {}
        decoder = null;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (client == null) return true;
        int action;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: case MotionEvent.ACTION_POINTER_DOWN: action = Proto.ACTION_DOWN; break;
            case MotionEvent.ACTION_MOVE: action = Proto.ACTION_MOVE; break;
            case MotionEvent.ACTION_UP: case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_CANCEL: action = Proto.ACTION_UP; break;
            default: return true;
        }
        int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
        int xpm = clampPerMille((int) Math.round(e.getX() * 1000.0 / w));
        int ypm = clampPerMille((int) Math.round(e.getY() * 1000.0 / h));
        client.sendTouch(action, 0, xpm, ypm);
        return true;
    }

    private static int clampPerMille(int v) { return v < 0 ? 0 : (v > 1000 ? 1000 : v); }

    @Override public void surfaceCreated(SurfaceHolder holder) { surface = holder.getSurface(); maybeStart(); }
    @Override public void surfaceChanged(SurfaceHolder holder, int f, int w, int h) {}
    @Override public void surfaceDestroyed(SurfaceHolder holder) { surface = null; stopDecoder(); }
}
