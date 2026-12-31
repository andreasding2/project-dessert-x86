package org.dessert86.pccast;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;
import java.util.Random;

/**
 * PC Cast pairing screen: shows the laptop's LAN address and a per-session 6-digit code, and starts/stops screen
 * capture. The Dessert Cast phone app types (a later version scans) that address + code to connect.
 */
public class MainActivity extends Activity {
    private static final int REQ_PROJECTION = 1;

    private TextView status;
    private TextView details;
    private Button startBtn;
    private int code;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        code = 100000 + new Random().nextInt(900000);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(24);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("PC Cast");
        title.setTextSize(28);
        title.setPadding(0, 0, 0, dp(16));
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(16);
        status.setText("Not casting");
        status.setPadding(0, 0, 0, dp(16));
        root.addView(status);

        TextView codeView = new TextView(this);
        codeView.setText(String.format("%06d", code));
        codeView.setTextSize(44);
        codeView.setTextColor(Color.parseColor("#E91E8C"));
        root.addView(codeView);

        TextView codeLabel = new TextView(this);
        codeLabel.setText("connect code");
        codeLabel.setPadding(0, 0, 0, dp(16));
        root.addView(codeLabel);

        details = new TextView(this);
        details.setTextSize(16);
        details.setText("This device: " + lanAddress() + ":" + CastService.PORT);
        details.setPadding(0, 0, 0, dp(24));
        root.addView(details);

        startBtn = new Button(this);
        startBtn.setText("Start casting");
        startBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onStartClicked(); }
        });
        root.addView(startBtn);

        setContentView(root);
    }

    private void onStartClicked() {
        if (CastService.isRunning()) {
            stopService(new Intent(this, CastService.class));
            status.setText("Not casting");
            startBtn.setText("Start casting");
            return;
        }
        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PROJECTION) return;
        if (res != RESULT_OK || data == null) {
            status.setText("Capture permission denied");
            return;
        }
        Intent svc = new Intent(this, CastService.class);
        svc.putExtra(CastService.EXTRA_RESULT_CODE, res);
        svc.putExtra(CastService.EXTRA_RESULT_DATA, data);
        svc.putExtra(CastService.EXTRA_CODE, code);
        startForegroundService(svc);
        status.setText("Casting — connect from your phone");
        startBtn.setText("Stop casting");
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    /** First site-local IPv4 of an up, non-loopback interface, or a hint if none found. */
    static String lanAddress() {
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {}
        return "this device's Wi-Fi IP";
    }
}
