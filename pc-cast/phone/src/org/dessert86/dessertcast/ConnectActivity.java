package org.dessert86.dessertcast;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Entry screen: enter the laptop's IP and the 6-digit code shown by PC Cast, then Connect. A dessertcast://host:port?c=code
 * intent (a future QR scan) prefills the fields. On connect the content switches to a full-screen CastView.
 */
public class ConnectActivity extends Activity implements Client.Listener {
    private EditText ipField;
    private EditText codeField;
    private Client client;
    private CastView castView;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        showForm();

        Uri data = getIntent() != null ? getIntent().getData() : null;
        if (data != null && "dessertcast".equals(data.getScheme())) {
            if (data.getHost() != null) {
                ipField.setText(data.getPort() > 0 ? data.getHost() + ":" + data.getPort() : data.getHost());
            }
            String c = data.getQueryParameter("c");
            if (c != null) codeField.setText(c);
        }
    }

    private void showForm() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(24);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Dessert Cast");
        title.setTextSize(28);
        title.setPadding(0, 0, 0, dp(24));
        root.addView(title);

        ipField = new EditText(this);
        ipField.setHint("laptop IP (e.g. 192.168.1.42)");
        ipField.setInputType(InputType.TYPE_CLASS_TEXT);
        root.addView(ipField);

        codeField = new EditText(this);
        codeField.setHint("6-digit code");
        codeField.setInputType(InputType.TYPE_CLASS_NUMBER);
        root.addView(codeField);

        Button connect = new Button(this);
        connect.setText("Connect");
        connect.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onConnectClicked(); }
        });
        root.addView(connect);

        setContentView(root);
    }

    private void onConnectClicked() {
        String ipText = ipField.getText().toString().trim();
        String codeText = codeField.getText().toString().trim();
        if (ipText.isEmpty() || codeText.length() != 6) {
            toast("Enter the laptop IP and the 6-digit code");
            return;
        }
        String host = ipText;
        int port = org.dessert86.pccast.Proto.DEFAULT_PORT;
        int colon = ipText.indexOf(':');
        if (colon > 0) {
            host = ipText.substring(0, colon);
            try { port = Integer.parseInt(ipText.substring(colon + 1)); } catch (NumberFormatException ignored) {}
        }
        int code;
        try { code = Integer.parseInt(codeText); } catch (NumberFormatException e) { toast("Bad code"); return; }

        castView = new CastView(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(castView);
        client = new Client(host, port, code, castView, this);
        castView.setClient(client);
        client.start();
    }

    @Override public void onConnected() { toast("Connected"); }

    @Override public void onRejected() {
        toast("Rejected — check the code");
        runOnUiThread(this::showForm);
    }

    @Override public void onClosed(String reason) {
        toast("Disconnected: " + reason);
        runOnUiThread(this::showForm);
    }

    @Override protected void onDestroy() {
        if (client != null) client.close();
        super.onDestroy();
    }

    private void toast(String m) { runOnUiThread(() -> Toast.makeText(this, m, Toast.LENGTH_SHORT).show()); }
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
