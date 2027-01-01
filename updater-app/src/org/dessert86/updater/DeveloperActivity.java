package org.dessert86.updater;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.dessert86.updater.ui.Columns;
import org.dessert86.updater.ui.M3;
import org.dessert86.updater.ui.M3Theme;

/** Developer settings, opened from the end of the Settings page: where updates come from, and the options of dessert.cfg that are for development. */
public class DeveloperActivity extends Activity {
    private static final String CHANGES = "changes";
    private BootOptions options;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        M3Theme.applyWindowTheme(this);
        LinearLayout contentCol = new LinearLayout(this);
        contentCol.setOrientation(LinearLayout.VERTICAL);
        contentCol.setPadding(0, M3.dp(this, 16), 0, M3.dp(this, 24));
        ApplyBar apply = new ApplyBar(this);
        View appBar = M3.topAppBar(this, "Developer settings", apply.status, R.drawable.ic_arrow_back, "Back", v -> finish(), apply.undo, apply.apply, apply.restart);

        // What this page is
        LinearLayout warnCard = M3.card(this, 24);
        warnCard.setBackground(M3.roundRectBorder(M3Theme.warningContainer(this), M3Theme.warning(this), M3.dp(this, 1), M3.dp(this, 20)));

        TextView warnEyebrow = M3.eyebrow(this, "For development");
        warnEyebrow.setTextColor(M3Theme.onWarningContainer(this));
        warnCard.addView(warnEyebrow);

        TextView warnTitle = M3.titleLarge(this, "Proceed with caution");
        warnTitle.setTextColor(M3Theme.onWarningContainer(this));
        warnTitle.setPadding(0, M3.dp(this, 4), 0, M3.dp(this, 8));
        warnCard.addView(warnTitle);

        TextView warn = M3.body(this, "These options are for development and testing. Some are unfinished and can keep a laptop from working well. "
                + "Leave them as they are unless you know what they do.");
        warn.setTextColor(M3Theme.onWarningContainer(this));
        warnCard.addView(warn);
        contentCol.addView(warnCard);
        addMarginBottom(warnCard, 16);

        // Where updates come from
        LinearLayout sourceCard = card("Update source", "Release repository");
        TextView srcDesc = M3.body(this, "The GitHub repository whose releases hold Project Dessert x86's updates (OWNER/NAME). Whatever the source, this laptop "
                + "installs only updates signed with the key in its dessert/sysupdate.pub.");
        srcDesc.setPadding(0, 0, 0, M3.dp(this, 16));
        sourceCard.addView(srcDesc);

        final EditText src = new EditText(this);
        src.setSingleLine(true);
        src.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        src.setText(Prefs.source(this));
        src.setHint("OWNER/NAME");
        sourceCard.addView(M3.textField(this, "Repository", src));

        final TextView srcMsg = M3.bodySmall(this, "");
        srcMsg.setPadding(0, M3.dp(this, 8), 0, 0);
        srcMsg.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        ViewGroup btnRow = M3.buttonRow(this);
        btnRow.setPadding(0, M3.dp(this, 12), 0, 0);

        Button saveBtn = M3.filledButton(this, "Save source", v -> {
            String s = src.getText().toString().trim();
            if (!Prefs.validSource(s)) {
                srcMsg.setText("Enter as OWNER/NAME, for example the project's own repository.");
                srcMsg.setTextColor(M3Theme.error(this));
                return;
            }
            Prefs.get(this).edit().putString(Prefs.SOURCE, s.equals(BuildInfo.DEFAULT_REPO) ? "" : s).apply();
            M3.symbols(srcMsg, "✓ Saved.");
            srcMsg.setTextColor(M3Theme.success(this));
        });

        Button defBtn = M3.outlinedButton(this, "Restore default", v -> {
            Prefs.get(this).edit().remove(Prefs.SOURCE).apply();
            src.setText(Prefs.source(this));
            srcMsg.setText(BuildInfo.DEFAULT_REPO.isEmpty() ? "This app was built without a default source." : "Restored to default source.");
            srcMsg.setTextColor(M3Theme.onSurfaceVariant(this));
        });

        btnRow.addView(saveBtn);
        btnRow.addView(defBtn);
        sourceCard.addView(btnRow);
        sourceCard.addView(srcMsg);
        contentCol.addView(sourceCard);
        addMarginBottom(sourceCard, 16);

        Columns cards = new Columns(this, 1);
        contentCol.addView(cards);
        options = new BootOptions(this, true, cards, 0, apply, saved == null ? null : saved.getBundle(CHANGES));
        setContentView(M3.screen(this, appBar, contentCol, 720));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBundle(CHANGES, options.changes());
    }

    private void addMarginBottom(View v, int dp) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
        if (lp == null) lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = M3.dp(this, dp);
        v.setLayoutParams(lp);
    }

    private LinearLayout card(String label, String title) {
        LinearLayout card = M3.card(this, 24);
        card.addView(M3.eyebrow(this, label));
        TextView t = M3.titleLarge(this, title);
        t.setPadding(0, M3.dp(this, 4), 0, M3.dp(this, 8));
        card.addView(t);
        return card;
    }
}
