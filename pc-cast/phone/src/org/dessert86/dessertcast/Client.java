package org.dessert86.dessertcast;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.DataInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

import org.dessert86.pccast.FrameHeader;
import org.dessert86.pccast.Proto;

/**
 * The phone's LAN connection to a PC Cast laptop. Opens a socket, performs the code handshake, then reads downstream
 * CONFIG/FRAME messages (into the CastView) and sends upstream touch packets. One connection, both directions.
 */
public class Client {
    private static final String TAG = "DessertCast";

    public interface Listener {
        void onConnected();
        void onRejected();
        void onClosed(String reason);
    }

    private final String host;
    private final int port;
    private final int code;
    private final CastView view;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private Socket socket;
    private OutputStream out;
    private volatile boolean closed = false;

    public Client(String host, int port, int code, CastView view, Listener listener) {
        this.host = host; this.port = port; this.code = code; this.view = view; this.listener = listener;
    }

    public void start() { new Thread(this::run, "dessertcast-client").start(); }

    private void run() {
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), 5000);
            socket.setTcpNoDelay(true);
            InputStream in = socket.getInputStream();
            out = socket.getOutputStream();

            out.write(Proto.encodeHello(code));
            out.flush();

            byte[] replyBytes = new byte[5];
            DataInputStream din = new DataInputStream(in);
            din.readFully(replyBytes);
            Proto.HelloReply reply = Proto.decodeHelloReply(replyBytes);
            if (!reply.ok) { post(listener::onRejected); close(); return; }
            view.setSourceSize(reply.width, reply.height);
            post(listener::onConnected);

            byte[] header = new byte[5];
            while (!closed) {
                din.readFully(header);
                FrameHeader fh = Proto.decodeFrameHeader(header);
                byte[] payload = new byte[fh.len];
                din.readFully(payload);
                if (fh.type == Proto.TYPE_CONFIG) {
                    view.onConfig(payload);
                } else if (fh.type == Proto.TYPE_FRAME) {
                    Proto.Frame f = Proto.decodeFramePayload(payload);
                    view.onFrame(f.avc, f.ptsUs);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "client ended: " + e);
            final String reason = String.valueOf(e.getMessage());
            post(() -> listener.onClosed(reason));
        } finally {
            close();
        }
    }

    /** Send one touch upstream. Safe to call from the UI thread; drops the event on error. */
    public synchronized void sendTouch(int action, int pointerId, int xPerMille, int yPerMille) {
        if (closed || out == null) return;
        try {
            out.write(Proto.encodeTouch(action, pointerId, xPerMille, yPerMille));
            out.flush();
        } catch (Exception e) {
            Log.w(TAG, "touch send failed: " + e);
        }
    }

    public synchronized void close() {
        closed = true;
        try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        socket = null; out = null;
    }

    private void post(Runnable r) { main.post(r); }
}
