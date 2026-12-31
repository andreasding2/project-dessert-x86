package org.dessert86.pccast;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Surface;

import java.io.DataInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;

/**
 * Foreground service that captures the screen (MediaProjection -> VirtualDisplay -> MediaCodec AVC), serves the H.264
 * stream to one phone over a TCP socket, and feeds the phone's touches to the root uinput helper via InjectClient.
 *
 * One client at a time. The phone must present the session code shown by MainActivity or the connection is dropped.
 * Wire framing is org.dessert86.pccast.Proto. Live capture/latency are verified on hardware, not in unit tests.
 */
public class CastService extends Service {
    private static final String TAG = "PCCast";
    public static final int PORT = Proto.DEFAULT_PORT;
    public static final String EXTRA_RESULT_CODE = "resultCode";
    public static final String EXTRA_RESULT_DATA = "resultData";
    public static final String EXTRA_CODE = "code";
    private static final String CHANNEL = "pccast";
    private static final int NOTIF_ID = 1;

    private static volatile boolean running = false;
    public static boolean isRunning() { return running; }

    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private MediaCodec encoder;
    private Surface inputSurface;
    private ServerSocket server;
    private final InjectClient inject = new InjectClient();

    private volatile boolean stopped = false;
    private int sessionCode;
    private int width, height;

    // The current client's output and the codec config (SPS/PPS); guarded by `lock`.
    private final Object lock = new Object();
    private OutputStream clientOut;
    private byte[] configBytes;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (running) return START_NOT_STICKY;
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        sessionCode = intent.getIntExtra(EXTRA_CODE, -1);
        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
        Intent resultData = intent.getParcelableExtra(EXTRA_RESULT_DATA);

        startForegroundNotice();

        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        projection = mpm.getMediaProjection(resultCode, resultData);
        if (projection == null) { stopSelf(); return START_NOT_STICKY; }
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { shutdown(); }
        }, null);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        width = even(dm.widthPixels);
        height = even(dm.heightPixels);

        try {
            startEncoder(dm.densityDpi);
        } catch (Exception e) {
            Log.e(TAG, "encoder start failed", e);
            shutdown();
            return START_NOT_STICKY;
        }
        running = true;
        new Thread(this::serverLoop, "pccast-server").start();
        new Thread(this::drainLoop, "pccast-drain").start();
        return START_NOT_STICKY;
    }

    private static int even(int v) { return v - (v & 1); }

    private void startEncoder(int dpi) throws Exception {
        MediaFormat fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, Math.max(2_000_000, width * height * 4));
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        fmt.setInteger(MediaFormat.KEY_LATENCY, 1);
        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        encoder.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        inputSurface = encoder.createInputSurface();
        encoder.start();
        virtualDisplay = projection.createVirtualDisplay(
                "pccast", width, height, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC,
                inputSurface, null, null);
    }

    private void startForegroundNotice() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "PC Cast", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, CHANNEL)
                .setContentTitle("PC Cast")
                .setContentText("Casting this screen to your phone")
                .setSmallIcon(android.R.drawable.ic_menu_share)
                .setOngoing(true)
                .build();
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
    }

    /** Accept one phone at a time; verify the code; then stream until it disconnects. */
    private void serverLoop() {
        try {
            server = new ServerSocket(PORT);
            while (!stopped) {
                Socket s;
                try { s = server.accept(); } catch (Exception e) { break; }
                handleClient(s);
            }
        } catch (Exception e) {
            Log.w(TAG, "server loop ended: " + e);
        }
    }

    private void handleClient(Socket s) {
        try {
            s.setTcpNoDelay(true);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();

            byte[] hello = new byte[Proto.MAGIC.length + 1 + 4];
            new DataInputStream(in).readFully(hello);
            Hello h;
            try { h = Proto.decodeHello(hello); }
            catch (Exception bad) { out.write(Proto.encodeHelloReply(false, 0, 0)); s.close(); return; }
            if (h.code != sessionCode) { out.write(Proto.encodeHelloReply(false, 0, 0)); s.close(); return; }

            out.write(Proto.encodeHelloReply(true, width, height));
            synchronized (lock) {
                clientOut = out;
                if (configBytes != null) writeFrame(out, Proto.TYPE_CONFIG, configBytes);
            }
            android.os.Bundle sync = new android.os.Bundle();
            sync.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            encoder.setParameters(sync);  // ask for an IDR so the new client can start decoding

            byte[] touch = new byte[7];
            DataInputStream din = new DataInputStream(in);
            while (!stopped) {
                din.readFully(touch);
                try { inject.send(Proto.decodeTouch(touch)); } catch (Exception ignored) {}
            }
        } catch (Exception e) {
            Log.w(TAG, "client ended: " + e);
        } finally {
            synchronized (lock) { clientOut = null; }
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    /** Pull encoded frames and push them to the connected client. */
    private void drainLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (!stopped) {
            int idx;
            try { idx = encoder.dequeueOutputBuffer(info, 50_000); }
            catch (Exception e) { break; }
            if (idx < 0) continue;
            ByteBuffer buf = encoder.getOutputBuffer(idx);
            if (buf != null && info.size > 0) {
                buf.position(info.offset);
                buf.limit(info.offset + info.size);
                byte[] data = new byte[info.size];
                buf.get(data);
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                    synchronized (lock) {
                        configBytes = data;
                        if (clientOut != null) trySend(clientOut, Proto.TYPE_CONFIG, configBytes);
                    }
                } else {
                    boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                    byte[] payload = Proto.encodeFramePayload(info.presentationTimeUs, key, data);
                    synchronized (lock) {
                        if (clientOut != null) trySend(clientOut, Proto.TYPE_FRAME, payload);
                    }
                }
            }
            try { encoder.releaseOutputBuffer(idx, false); } catch (Exception ignored) {}
        }
    }

    private void trySend(OutputStream out, int type, byte[] payload) {
        try { writeFrame(out, type, payload); }
        catch (Exception e) { clientOut = null; }  // drop the client; the reader thread will clean up the socket
    }

    private static void writeFrame(OutputStream out, int type, byte[] payload) throws Exception {
        out.write(Proto.encodeFrameHeader(type, payload.length));
        out.write(payload);
        out.flush();
    }

    private void shutdown() {
        stopped = true;
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        try { if (virtualDisplay != null) virtualDisplay.release(); } catch (Exception ignored) {}
        try { if (encoder != null) { encoder.stop(); encoder.release(); } } catch (Exception ignored) {}
        try { if (inputSurface != null) inputSurface.release(); } catch (Exception ignored) {}
        try { if (projection != null) projection.stop(); } catch (Exception ignored) {}
        inject.close();
        running = false;
        stopForeground(true);
    }

    @Override public void onDestroy() {
        shutdown();
        super.onDestroy();
    }
}
