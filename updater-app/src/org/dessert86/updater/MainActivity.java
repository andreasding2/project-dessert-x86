package org.dessert86.updater;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.dessert86.updater.core.Feed;
import org.dessert86.updater.core.Util;
import org.dessert86.updater.ui.M3;
import org.dessert86.updater.ui.M3Theme;
import org.dessert86.updater.ui.FloatingBar;
import org.dessert86.updater.ui.Pager;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Dessert Toolbox (Material 3 Edition).
 * Not a trust anchor: it never installs anything itself. It finds updates (the signed feed on the project's GitHub
 * releases), downloads them, and asks the root service (sysupdate.sh request) to copy them into DESSERTSYS's update.inbox.
 * The next boot's stage0 checks the signature and every file again before anything changes, and rolls back an update
 * that does not start. It also shows whether the installed system matches the published sources (the modification check).
 */
public class MainActivity extends Activity {
    private static final int PICK_FOLDER = 1;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView updateStatusTitle, updateStatusSubtitle, updateBadge, notesView, progressView;
    private TextView laptopView, integrityView, integrityBadge, folderView, folderSummaryView;
    private TextView googleTitle, googleDetail, googleStatus, googleWatch, reportStatus, actionDesc;
    private android.widget.EditText reportText;
    private Button reportSendButton, reportSaveButton, reportCopyButton, reportIssueButton, reportShareButton;
    private int reportShown = -1;   // the ReportJob.version the card shows
    private android.app.AlertDialog reportDialog;   // "Report sent"
    private Button googleCheckButton, googleInstallButton;
    private long finishingSince;
    /** Whether this screen was drawn with the system colors (M3Theme.systemColors), to redraw it when the setting changes. */
    private boolean systemColorsShown;
    private int columnsShown;
    private Button checkButton, installButton, stopButton, rebootButton;
    private Button auditButton, deepButton, pickButton, stageFolderButton, cancelButton;
    private ProgressBar bar, reportBar;
    private LinearLayout notesContainer, folderContainer, actionCard;

    private String relPath;
    private volatile boolean busy;
    private static volatile Updater.Info info;
    private static volatile Updater.Audit audit;
    private static volatile Updater.Decision decision;
    /** Lab: a newer Google build that can be installed straight from Google (Updater.directOffer), or null. */
    private static volatile Updater.Direct direct;
    private TextView googleDirectView;
    private Button googleDirectButton;
    private boolean visible, resumed;
    private boolean wasRunning;

    // The home's two pages
    private static final int DASHBOARD = 0, UPDATES = 1;
    private static final String PAGE = "page";
    private Dashboard dash;
    private Pager pager;
    private FloatingBar pageBar;
    private long statsAt;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        systemColorsShown = M3Theme.systemColors(this);
        M3Theme.applyWindowTheme(this);

        // Two pages (docs/superpowers/specs/2026-12-30-toolbox-dashboard-design.md): home = the laptop at a glance, root = everything about updates
        LinearLayout home = page(), root = page();
        int first = saved != null ? saved.getInt(PAGE, DASHBOARD) : pageFor(getIntent());

        // ---------------------------------------------------------------- Top app bar (fixed, M3.screen), then the banner
        View appBar = M3.topAppBar(this, "Dessert Toolbox", 0, null, null,
                M3.iconButton(this, R.drawable.ic_settings, "Settings", v -> startActivity(new Intent(this, SettingsActivity.class))));

        boolean wide = M3.wide(this);
        columnsShown = M3.columns(this);
        // Pictures by tools/ToolboxBanner.java, never cropped: a strip on a wide window, else dessert_header (16:9). The dark theme has its
        // own (drawable-night-nodpi). The fill is the pictures' background, for the sides of a column wider than the picture.
        ImageView banner = M3.bannerWhole(this, wide ? R.drawable.dessert_strip : R.drawable.dessert_header, M3Theme.isDark(this) ? 0xFF141412 : 0xFFFAF9F4, 20, wide ? 140 : 240);
        LinearLayout.LayoutParams banLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        banLp.bottomMargin = M3.dp(this, 16);
        home.addView(banner, banLp);

        // ---------------------------------------------------------------- Card: may we send error reports? (once, until answered)
        if (Prefs.autoReports(this) == null && !BuildInfo.DEFAULT_REPORT_URL.isEmpty()) {
            final LinearLayout askCard = M3.card(this, 24);
            askCard.addView(M3.eyebrow(this, "Error reports"));
            TextView askTitle = M3.titleLarge(this, "Send error reports automatically?");
            askTitle.setPadding(0, M3.dp(this, 4), 0, M3.dp(this, 4));
            askCard.addView(askTitle);
            askCard.addView(M3.body(this, "When something in Project Dessert x86 crashes, Dessert Toolbox can send a report to the maintainer "
                    + "by itself. The report holds this laptop's recent logs, with serial numbers, Wi-Fi names, accounts and e-mail addresses "
                    + "removed, and is encrypted so only the maintainer can read it. Sent with it, not encrypted: what crashed, the update "
                    + "number, the Googlebook OS build and the laptop model. Crashes of apps you installed never cause a report. You can change "
                    + "this in Settings."));
            final TextView askStatus = M3.bodySmall(this, "");
            askCard.addView(askStatus);
            ViewGroup askActions = M3.buttonRow(this);
            askActions.setPadding(0, M3.dp(this, 12), 0, 0);
            askActions.addView(M3.filledButton(this, "Send reports", v -> new Thread(() -> {
                try {
                    AutoReport.enable(this);
                    runOnUiThread(() -> askCard.setVisibility(View.GONE));
                } catch (Exception e) {
                    runOnUiThread(() -> askStatus.setText("Could not turn it on: " + e.getMessage()));
                }
            }).start()));
            askActions.addView(M3.textButton(this, "Don't send", v -> {
                AutoReport.disable(this);
                askCard.setVisibility(View.GONE);
            }));
            askCard.addView(askActions);
            LinearLayout.LayoutParams aslp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            aslp.bottomMargin = M3.dp(this, 16);
            home.addView(askCard, aslp);
        }

        // ---------------------------------------------------------------- Hero Card: Updates
        LinearLayout updateCard = M3.card(this, 24);
        LinearLayout updateHeader = new LinearLayout(this);
        updateHeader.setOrientation(LinearLayout.HORIZONTAL);
        updateHeader.setGravity(Gravity.CENTER_VERTICAL);
        updateHeader.addView(M3.eyebrow(this, "Project Dessert x86 updates"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        updateBadge = M3.badge(this, "Checking", M3.BADGE_NEUTRAL);
        updateHeader.addView(updateBadge);
        updateCard.addView(updateHeader);

        updateStatusTitle = M3.titleLarge(this, "Checking for updates ...");
        updateStatusTitle.setPadding(0, M3.dp(this, 8), 0, M3.dp(this, 4));
        updateStatusTitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        updateCard.addView(updateStatusTitle);

        updateStatusSubtitle = M3.body(this, "");
        updateStatusSubtitle.setTextIsSelectable(true);
        updateCard.addView(updateStatusSubtitle);

        // Notes container
        notesContainer = new LinearLayout(this);
        notesContainer.setOrientation(LinearLayout.VERTICAL);
        notesContainer.setPadding(M3.dp(this, 16), M3.dp(this, 12), M3.dp(this, 16), M3.dp(this, 12));
        notesContainer.setBackground(M3.roundRect(M3Theme.surfaceContainerHigh(this), M3.dp(this, 12)));
        LinearLayout.LayoutParams nclp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nclp.setMargins(0, M3.dp(this, 12), 0, M3.dp(this, 4));
        notesContainer.setLayoutParams(nclp);

        TextView notesHeader = M3.titleSmall(this, "What's new");
        notesHeader.setPadding(0, 0, 0, M3.dp(this, 4));
        notesContainer.addView(notesHeader);

        notesView = M3.body(this, "");
        notesContainer.addView(notesView);
        notesContainer.setVisibility(View.GONE);
        updateCard.addView(notesContainer);

        // Progress bar and details
        bar = M3.progressBar(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(this, 4));
        blp.setMargins(0, M3.dp(this, 16), 0, M3.dp(this, 8));
        bar.setLayoutParams(blp);
        bar.setVisibility(View.GONE);
        updateCard.addView(bar);

        progressView = M3.bodySmall(this, "");
        progressView.setTypeface(Typeface.MONOSPACE);
        progressView.setTextIsSelectable(true);
        progressView.setPadding(0, M3.dp(this, 4), 0, 0);
        updateCard.addView(progressView);

        // Action Buttons Row inside Hero Card
        ViewGroup updateActions = M3.buttonRow(this);
        updateActions.setPadding(0, M3.dp(this, 12), 0, 0);

        checkButton = M3.tonalButton(this, "Check for updates", v -> refresh(true));
        installButton = M3.filledButton(this, "Download and install", v -> confirmInstall());
        stopButton = M3.outlinedButton(this, "Stop download", v -> UpdateService.stop());
        rebootButton = M3.filledButton(this, "Restart now", v -> confirmReboot());

        installButton.setVisibility(View.GONE);
        stopButton.setVisibility(View.GONE);
        rebootButton.setVisibility(View.GONE);

        updateActions.addView(checkButton);
        updateActions.addView(installButton);
        updateActions.addView(rebootButton);
        updateActions.addView(stopButton);

        updateCard.addView(updateActions);

        // ---------------------------------------------------------------- Card 2: This Laptop & Integrity
        LinearLayout deviceCard = M3.card(this, 24);
        deviceCard.addView(M3.eyebrow(this, "This laptop"));

        TextView deviceTitle = M3.titleLarge(this, "Installed system");
        deviceTitle.setPadding(0, M3.dp(this, 4), 0, M3.dp(this, 4));
        deviceCard.addView(deviceTitle);

        laptopView = M3.body(this, "Asking the system ...");
        laptopView.setTextIsSelectable(true);
        deviceCard.addView(laptopView);

        deviceCard.addView(M3.divider(this));

        // Integrity status header & badge
        LinearLayout intHeader = new LinearLayout(this);
        intHeader.setOrientation(LinearLayout.HORIZONTAL);
        intHeader.setGravity(Gravity.CENTER_VERTICAL);
        intHeader.addView(M3.titleMedium(this, "System integrity"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        integrityBadge = M3.badge(this, "Not checked", M3.BADGE_NEUTRAL);
        intHeader.addView(integrityBadge);
        deviceCard.addView(intHeader);

        integrityView = M3.bodySmall(this, "");
        integrityView.setTextIsSelectable(true);
        integrityView.setPadding(0, M3.dp(this, 8), 0, M3.dp(this, 8));
        deviceCard.addView(integrityView);

        ViewGroup auditRow = M3.buttonRow(this);
        auditButton = M3.outlinedButton(this, "Check for changes", v -> runAudit(false));
        deepButton = M3.outlinedButton(this, "Full check (slower)", v -> runAudit(true));
        auditRow.addView(auditButton);
        auditRow.addView(deepButton);
        deviceCard.addView(auditRow);

        // ---------------------------------------------------------------- Card: Googlebook OS (Google's system image)
        LinearLayout googleCard = M3.card(this, 24);
        googleCard.addView(M3.eyebrow(this, "Googlebook OS update"));
        googleTitle = M3.titleLarge(this, "Googlebook OS");
        googleTitle.setPadding(0, M3.dp(this, 4), 0, M3.dp(this, 4));
        googleCard.addView(googleTitle);
        googleDetail = M3.bodySmall(this, "Asking the system ...");
        googleCard.addView(googleDetail);
        googleStatus = M3.body(this, "");
        googleStatus.setTextIsSelectable(true);
        googleStatus.setPadding(0, M3.dp(this, 8), 0, 0);
        googleStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        googleCard.addView(googleStatus);
        // lab: GoogleCheck's last answer (did Google release a newer build than this one?)
        googleWatch = M3.bodySmall(this, "");
        googleWatch.setTextIsSelectable(true);
        googleWatch.setPadding(0, M3.dp(this, 8), 0, 0);
        googleCard.addView(googleWatch);
        showGoogleWatch();
        // lab: the direct install from Google (a build Project Dessert x86 has not published yet)
        googleDirectView = M3.bodySmall(this, "");
        googleDirectView.setTextIsSelectable(true);
        googleDirectView.setPadding(0, M3.dp(this, 8), 0, 0);
        googleDirectView.setVisibility(View.GONE);
        googleCard.addView(googleDirectView);
        ViewGroup googleActions = M3.buttonRow(this);
        googleActions.setPadding(0, M3.dp(this, 12), 0, 0);
        googleCheckButton = M3.tonalButton(this, "Check for updates", v -> refresh(true));
        googleInstallButton = M3.filledButton(this, "Download and install", v -> confirmInstall());
        googleInstallButton.setVisibility(View.GONE);
        googleActions.addView(googleCheckButton);
        googleActions.addView(googleInstallButton);
        googleCard.addView(googleActions);
        googleDirectButton = M3.tonalButton(this, "Install from Google", v -> confirmDirect());
        googleDirectButton.setVisibility(View.GONE);
        LinearLayout directActions = new LinearLayout(this);
        directActions.setPadding(0, M3.dp(this, 10), 0, 0);
        directActions.addView(googleDirectButton);
        googleCard.addView(directActions);

        // ---------------------------------------------------------------- Card: Bug report (docs/bug-report-plan.md)
        LinearLayout reportCard = M3.card(this, 24);
        reportCard.addView(M3.eyebrow(this, "Bug report"));
        TextView reportTitle = M3.titleLarge(this, "Report a problem");
        reportTitle.setPadding(0, M3.dp(this, 4), 0, M3.dp(this, 4));
        reportCard.addView(reportTitle);
        reportCard.addView(M3.bodySmall(this, "Describe what goes wrong and when. The report holds your text, this laptop's model and specs, "
                + "and the logs of this start and the one before (serial numbers, network names and accounts removed). It is "
                + "encrypted so only the Project Dessert x86 maintainer can read it. Send report uploads it straight to them; only the laptop "
                + "model, the update number, the Googlebook OS build and the report's id can be read on the way. Save as file makes a file "
                + "you can attach to a GitHub issue or share."));
        reportText = new android.widget.EditText(this);
        reportText.setId(R.id.report_text);
        reportText.setHint("What happens, what you expected, and since when");
        reportText.setMinLines(4);
        reportText.setMaxLines(10);
        reportText.setGravity(Gravity.TOP | Gravity.START);
        reportText.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        reportText.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(4000)});
        LinearLayout reportField = M3.textField(this, "Problem description", reportText);
        LinearLayout.LayoutParams rtlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rtlp.setMargins(0, M3.dp(this, 16), 0, M3.dp(this, 8));
        reportCard.addView(reportField, rtlp);

        reportBar = M3.progressBar(this);
        reportBar.setIndeterminate(true);
        LinearLayout.LayoutParams rblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(this, 4));
        rblp.setMargins(0, M3.dp(this, 4), 0, M3.dp(this, 8));
        reportBar.setLayoutParams(rblp);
        reportBar.setVisibility(View.GONE);
        reportCard.addView(reportBar);

        reportStatus = M3.bodySmall(this, "");
        reportStatus.setTextIsSelectable(true);
        reportStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        reportCard.addView(reportStatus);
        ViewGroup reportActions = M3.buttonRow(this);
        reportActions.setPadding(0, M3.dp(this, 8), 0, 0);
        reportSendButton = M3.filledButton(this, "Send report", v -> sendReport());
        reportSaveButton = M3.tonalButton(this, "Save as file", v -> saveReport());
        reportCopyButton = M3.tonalButton(this, "Copy report id", v -> copyReportId(ReportJob.sentId));
        reportCopyButton.setVisibility(View.GONE);
        reportIssueButton = M3.tonalButton(this, "Open GitHub issue", v -> {
            Report.Made made = ReportJob.made;
            if (made != null && made.issueUrl != null) startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(made.issueUrl)));
        });
        reportIssueButton.setVisibility(View.GONE);
        reportShareButton = M3.tonalButton(this, "Share", v -> {
            Report.Made made = ReportJob.made;
            if (made != null && made.uri != null) startActivity(Report.shareIntent(made));
        });
        reportShareButton.setVisibility(View.GONE);
        reportActions.addView(reportSendButton);
        reportActions.addView(reportSaveButton);
        reportActions.addView(reportCopyButton);
        reportActions.addView(reportIssueButton);
        reportActions.addView(reportShareButton);
        reportCard.addView(reportActions);

        // ---------------------------------------------------------------- Card 3: Install from Folder
        LinearLayout localCard = M3.card(this, 24);
        localCard.addView(M3.eyebrow(this, "Local update"));

        TextView localTitle = M3.titleLarge(this, "Install from a folder");
        localTitle.setPadding(0, M3.dp(this, 4), 0, M3.dp(this, 4));
        localCard.addView(localTitle);

        TextView localDesc = M3.body(this, "Install an update folder (dessert86-update-...) copied to this laptop, for example in Downloads.");
        localCard.addView(localDesc);

        folderContainer = new LinearLayout(this);
        folderContainer.setOrientation(LinearLayout.VERTICAL);
        folderContainer.setPadding(M3.dp(this, 16), M3.dp(this, 12), M3.dp(this, 16), M3.dp(this, 12));
        folderContainer.setBackground(M3.roundRect(M3Theme.surfaceContainerHigh(this), M3.dp(this, 12)));
        LinearLayout.LayoutParams fclp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fclp.setMargins(0, M3.dp(this, 12), 0, M3.dp(this, 4));
        folderContainer.setLayoutParams(fclp);

        folderView = M3.titleSmall(this, "No folder selected");
        folderContainer.addView(folderView);

        folderSummaryView = M3.bodySmall(this, "");
        folderContainer.addView(folderSummaryView);
        folderContainer.setVisibility(View.GONE);
        localCard.addView(folderContainer);

        ViewGroup folderActions = M3.buttonRow(this);
        folderActions.setPadding(0, M3.dp(this, 12), 0, 0);

        pickButton = M3.tonalButton(this, "Choose update folder", v ->
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_FOLDER));
        stageFolderButton = M3.filledButton(this, "Copy to system", v -> confirmStageFolder());
        M3.setButtonEnabled(stageFolderButton, false);

        folderActions.addView(pickButton);
        folderActions.addView(stageFolderButton);
        localCard.addView(folderActions);

        // ---------------------------------------------------------------- Card 4: Maintenance
        actionCard = M3.card(this, 24);
        actionCard.addView(M3.eyebrow(this, "Maintenance"));

        TextView actionTitle = M3.titleLarge(this, "Remove waiting updates");
        actionTitle.setPadding(0, M3.dp(this, 4), 0, M3.dp(this, 4));
        actionCard.addView(actionTitle);

        actionDesc = M3.body(this, "Discard staged or waiting update files from DESSERTSYS's update.inbox.");
        actionCard.addView(actionDesc);

        ViewGroup cancelRow = M3.buttonRow(this);
        cancelRow.setPadding(0, M3.dp(this, 12), 0, 0);
        cancelButton = M3.dangerButton(this, "Remove waiting updates", v -> confirmCancel());
        cancelRow.addView(cancelButton);
        actionCard.addView(cancelRow);

        dash = new Dashboard(this);
        home.addView(dash.view);

        // ---------------------------------------------------------------- Layout: two columns on a laptop/tablet screen, one on a narrow window
        if (wide) {
            LinearLayout cols = new LinearLayout(this);
            cols.setOrientation(LinearLayout.HORIZONTAL);
            cols.setBaselineAligned(false);
            LinearLayout left = column(updateCard, googleCard, reportCard), right = column(deviceCard, actionCard, localCard);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
            llp.setMarginEnd(M3.dp(this, 24));
            cols.addView(left, llp);
            cols.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
            root.addView(cols);
        } else {
            for (View card : new View[] {updateCard, actionCard, googleCard, deviceCard, localCard, reportCard}) {
                root.addView(card);
                addMarginBottom(card, 16);
            }
            M3.animateLayout(root);
        }

        // Content up to 1440dp wide on a laptop (two columns), 840dp on a medium window
        pager = new Pager(this, first, p -> pageBar.select(p));
        pageBar = new FloatingBar(this, pager, new String[] {"Dashboard", "Updates"}, new int[] {R.drawable.ic_dashboard, R.drawable.ic_updates});
        setContentView(M3.pagedScreen(this, appBar, pageBar, pager, wide ? 1440 : (M3.medium(this) ? 840 : 600), home, root));

        Notifier.channels(this);
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 2);
        CheckJob.schedule(this, false);
        Notifier.cancelAvailable(this);
        refresh(false);
        ui.postDelayed(dash::load, 300);
    }

    private LinearLayout page() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(0, M3.dp(this, 16), 0, M3.dp(this, 24));
        return l;
    }

    /** The launcher icon (the alias) opens the dashboard; a notification and Android's Settings > Software update name this activity: updates. */
    private int pageFor(Intent i) {
        return i != null && i.getComponent() != null && MainActivity.class.getName().equals(i.getComponent().getClassName()) ? UPDATES : DASHBOARD;
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        pager.go(pageFor(i));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(PAGE, pager.page());
    }

    private LinearLayout column(View... cards) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        for (View card : cards) {
            col.addView(card);
            addMarginBottom(card, 16);
        }
        M3.animateLayout(col);
        return col;
    }

    private void addMarginBottom(View v, int dp) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
        if (lp == null) lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = M3.dp(this, dp);
        v.setLayoutParams(lp);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // "Use the system colors" changed in Settings: draw this screen again in the new colors.
        if (M3Theme.systemColors(this) != systemColorsShown) { recreate(); return; }
        visible = true;
        showGoogleWatch();   // the switch may have changed in Settings
        if (resumed) dash.resume();   // Settings has an icon card too
        resumed = true;
        tick();
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
    }

    /** Twice a second while visible: the download service's progress and the buttons. */
    private void tick() {
        if (!visible) return;
        if (M3.columns(this) != columnsShown) { recreate(); return; }   // the window crossed the width for more columns, and Android did not say so
        boolean run = UpdateService.State.running;
        showReport();
        boolean busy = this.busy || ReportJob.running;
        if (run || UpdateService.State.done || UpdateService.State.failed) {
            long t = UpdateService.State.total, d = UpdateService.State.progress;
            bar.setIndeterminate(run && t <= 0);
            bar.setProgress(t > 0 ? (int) (d * 1000 / t) : (run ? 0 : 1000));
            String s = run ? UpdateService.State.phase + (t > 0 ? "\n" + Util.size(d) + " of " + Util.size(t) : "") : UpdateService.State.message;
            if (!s.equals(progressView.getText().toString())) progressView.setText(s);
        }
        stopButton.setVisibility(run ? View.VISIBLE : View.GONE);
        bar.setVisibility(run ? View.VISIBLE : View.GONE);
        boolean waiting = UpdateService.State.done || (decision != null && decision.kind == Updater.Kind.WAITING);
        rebootButton.setVisibility(waiting ? View.VISIBLE : View.GONE);
        installButton.setVisibility(!run && decision != null && decision.kind == Updater.Kind.AVAILABLE && !UpdateService.State.done ? View.VISIBLE : View.GONE);
        googleInstallButton.setVisibility(!run && decision != null && decision.kind == Updater.Kind.AVAILABLE && decision.needsSuper
                && !UpdateService.State.done ? View.VISIBLE : View.GONE);
        googleDirectButton.setVisibility(!run && direct != null && !UpdateService.State.done ? View.VISIBLE : View.GONE);
        M3.setButtonEnabled(googleDirectButton, !busy);
        for (Button b : new Button[] {checkButton, googleCheckButton, auditButton, deepButton, pickButton, cancelButton, reportSendButton, reportSaveButton})
            M3.setButtonEnabled(b, !busy && !run);
        // the update is being confirmed in this start (sysupdate.sh boot-ok, a minute after boot_completed): look again until it is
        if (decision != null && decision.kind == Updater.Kind.FINISHING && !busy && System.currentTimeMillis() - finishingSince > 15000) {
            finishingSince = System.currentTimeMillis();
            refresh(false);
        }
        M3.setButtonEnabled(stageFolderButton, !busy && !run && relPath != null);

        if (info != null && (info.pending.equals("none") || info.pending.isEmpty()) && !waiting) {
            actionCard.setVisibility(View.GONE);
        } else {
            actionCard.setVisibility(View.VISIBLE);
            if (info != null && !info.pending.isEmpty() && !"none".equals(info.pending)) {
                actionDesc.setText("Waiting in DESSERTSYS update.inbox (" + info.pending + "). Discard staged files if you want to cancel this update.");
            }
        }

        pageBar.dot(UPDATES, waiting ? "restart to finish the update" : direct != null
                || (decision != null && decision.kind == Updater.Kind.AVAILABLE) ? "an update is ready" : null);
        if (pager.page() == DASHBOARD && System.currentTimeMillis() - statsAt >= 2000) {
            statsAt = System.currentTimeMillis();
            dash.update();
        }
        if (UpdateService.State.done && run != wasRunning) refresh(false);
        wasRunning = run;
        ui.postDelayed(this::tick, 500);
    }

    // -------------------------------------------------------------------------------- The Checks
    private void refresh(boolean userAsked) {
        if (busy) return;
        busy = true;
        if (userAsked) {
            M3.setBadge(this, updateBadge, "Checking", M3.BADGE_NEUTRAL);
            updateStatusTitle.setText("Checking for updates ...");
            updateStatusSubtitle.setText("");
            googleStatus.setText("Checking for a newer version ...");
        }
        new Thread(() -> {
            try {
                Updater.Info i = Updater.info(this);
                info = i;
                ui.post(this::showLaptop);
                // The modification check reads every system file through root: on a USB stick that took seconds of disk time on each
                // first open (boots 16-19, 2026-11-24). It runs when asked ("Check for changes") and before an update is copied.
                ui.post(auditFresh(i) ? this::showIntegrity : this::showUnchecked);
                try {
                    Feed f = Updater.fetchFeed(this, i);
                    Updater.Decision d = Updater.decide(this, i, audit, f);
                    decision = d;
                    Prefs.get(this).edit().putString("last_check", d.message).putLong("last_check_time", System.currentTimeMillis()).apply();
                    ui.post(() -> {
                        if (d.kind == Updater.Kind.UP_TO_DATE) {
                            updateStatusTitle.setText("System is up to date");
                            M3.setBadge(this, updateBadge, "Up to date", M3.BADGE_SUCCESS);
                        } else if (d.kind == Updater.Kind.AVAILABLE) {
                            updateStatusTitle.setText("Update available: " + (f.number() > 0 ? f.label() : "seq " + f.seq));
                            M3.setBadge(this, updateBadge, "Available", M3.BADGE_PRIMARY);
                        } else if (d.kind == Updater.Kind.WAITING) {
                            updateStatusTitle.setText("Update ready to install");
                            M3.setBadge(this, updateBadge, "Ready to restart", M3.BADGE_PRIMARY);
                        } else if (d.kind == Updater.Kind.FINISHING) {
                            updateStatusTitle.setText("Finishing the update ...");
                            M3.setBadge(this, updateBadge, "Confirming", M3.BADGE_NEUTRAL);
                        } else {
                            updateStatusTitle.setText("System status");
                            M3.setBadge(this, updateBadge, "Status", M3.BADGE_NEUTRAL);
                        }
                        updateStatusSubtitle.setText(d.message);
                        showGoogle(i, f, d);
                        if (!f.notes().isEmpty() && d.kind != Updater.Kind.UP_TO_DATE) {
                            notesView.setText("• " + String.join("\n• ", f.notes()));
                            notesContainer.setVisibility(View.VISIBLE);
                        } else {
                            notesContainer.setVisibility(View.GONE);
                        }
                    });
                } catch (Exception e) {
                    decision = null;
                    ui.post(() -> {
                        googleStatus.setText("Could not check for a newer version: " + e.getMessage());
                        updateStatusTitle.setText("Unable to check updates");
                        M3.setBadge(this, updateBadge, "Check failed", M3.BADGE_WARNING);
                        updateStatusSubtitle.setText(e.getMessage());
                        notesContainer.setVisibility(View.GONE);
                    });
                }
                if (GoogleCheck.enabled(this) && (userAsked || System.currentTimeMillis() - GoogleCheck.lastTime(this) > 6 * 3600 * 1000L)) {
                    ui.post(() -> googleWatch.setText("Asking Google whether it released a newer build ..."));
                    Updater.Decision d = decision;
                    GoogleCheck.run(this, d != null && d.feed != null ? d.feed.googleBuild : 0, true);
                    ui.post(this::showGoogleWatch);
                }
                Updater.Decision dd = decision;
                String[] why = {null};
                Updater.Direct dr = Updater.directOffer(this, i, dd != null ? dd.feed : null, why);
                direct = dr;
                ui.post(() -> showDirect(dr, why[0]));
            } catch (Root.NoService e) {
                ui.post(() -> {
                    laptopView.setText(e.getMessage());
                    dash.noSystemPartition("Only on Project Dessert x86 installed on the laptop's disk.");
                    updateStatusTitle.setText("Service unavailable");
                    M3.setBadge(this, updateBadge, "Unavailable", M3.BADGE_ERROR);
                });
            } catch (Exception e) {
                ui.post(() -> {
                    laptopView.setText("Failed: " + e.getMessage());
                    if (info == null) dash.noSystemPartition("Unknown");
                    updateStatusTitle.setText("Error");
                    M3.setBadge(this, updateBadge, "Error", M3.BADGE_ERROR);
                });
            } finally {
                busy = false;
            }
        }).start();
    }

    private void showLaptop() {
        Updater.Info i = info;
        if (i == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append(i.seq > 0 ? Feed.name(i.seq, Prefs.numberOf(this, i.seq)) : "Project Dessert x86 (installed from the USB stick)");
        sb.append(" • Google build ").append(i.googleBuild > 0 ? i.googleBuild : "unknown");
        if (i.freeKb >= 0) sb.append("\nFree space on system partition: ").append(Util.size(i.freeKb * 1024));
        if (!i.hasKey()) sb.append("\n⚠ No update key installed: updates are refused. Update once with the USB stick.");
        if (!"ok".equals(i.hook)) sb.append("\n⚠ Boot hook missing: update once with the USB stick (menu 1).");
        if (!i.last.isEmpty()) sb.append("\nLast result: ").append(i.last);
        M3.symbols(laptopView, sb.toString());
        dash.showSystemPartition(info);
        String v = Updater.installedGoogleVersion(i);
        googleTitle.setText("Googlebook OS " + Feed.googleName(v, i.googleBuild));
        googleDetail.setText(v != null ? "Version " + v : "Version unknown");
    }

    /** Lab: GoogleCheck's last answer under the Googlebook OS card, with its time. */
    private void showGoogleWatch() {
        if (!GoogleCheck.enabled(this)) { googleWatch.setVisibility(View.GONE); return; }
        googleWatch.setVisibility(View.VISIBLE);
        String t = GoogleCheck.lastText(this);
        long when = GoogleCheck.lastTime(this);
        googleWatch.setText(t.isEmpty() ? "Google's new builds: not checked yet."
                : "Google's new builds (" + android.text.format.DateUtils.getRelativeTimeSpanString(when) + "): " + t);
    }

    /** Lab: the direct install's line on the Googlebook OS card. */
    private void showDirect(Updater.Direct o, String why) {
        if (o == null && why == null) { googleDirectView.setVisibility(View.GONE); return; }
        googleDirectView.setVisibility(View.VISIBLE);
        if (o == null) { googleDirectView.setText("Lab: Google's newer build cannot be installed from Google here: " + why); return; }
        googleDirectView.setText("Lab: build " + o.to + (o.version.isEmpty() ? "" : " (" + o.version + ")") + (o.patch.isEmpty() ? "" : ", security patch " + o.patch)
                + " can be installed straight from Google (" + Util.size(o.size) + "), before Project Dessert x86 publishes it. Experimental.");
        googleDirectButton.setText("Install build " + o.to + " from Google");
    }

    private void confirmDirect() {
        final Updater.Direct o = direct;
        final Updater.Info i = info;
        if (o == null || i == null || UpdateService.State.running) return;
        afterAudit(() -> {
            Updater.Audit a = audit;
            if (a == null || !a.known() || !"no".equals(a.modified)) {
                M3.dialog(this, R.drawable.ic_warning, "Cannot install from Google",
                        "A direct install keeps every other file of the installed Project Dessert x86 set exactly as it is, and the laptop "
                                + "checks that at the restart. This laptop's files " + (a == null ? "could not be checked" : !a.known()
                                ? "have no usable record" : "differ from their record") + ", so it would be refused. Wait for Project Dessert x86's "
                                + "update with this build, or update with the USB stick.",
                        "OK", null, null);
                return;
            }
            android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
            boolean metered = cm != null && cm.isActiveNetworkMetered();
            String msg = "Lab, experimental. Google released Googlebook OS build " + o.to + (o.version.isEmpty() ? "" : " (" + o.version + ")")
                    + "; Project Dessert x86 has not published an update with it yet.\n\n"
                    + "• Download: " + Util.size(o.size) + " from Google (its update for exactly this build, " + o.from + ").\n"
                    + "• The app applies it to this laptop's system: about 4 GB free on the data partition while it works, about 4 GB "
                    + "on DESSERTSYS, 10 to 30 minutes. Keep the laptop plugged in and awake.\n"
                    + "• Google's signature is checked for every partition, here and again at the restart. Project Dessert x86's own files stay as "
                    + "they are.\n"
                    + "• If Google changed something Project Dessert x86 patches, it stops and nothing is installed: wait for Project Dessert x86's update then.\n"
                    + "• Project Dessert x86 has not tested this build. If it does not finish starting, the previous system comes back by itself "
                    + "(with your data as it was, when the data checkpoint is on).\n"
                    + (metered ? "\n⚠ This network is metered.\n" : "");
            M3.dialog(this, "Install build " + o.to + " from Google?", msg,
                    "Download and install", () -> { UpdateService.startDirect(this, o, i); progressView.setText("Starting ..."); }, "Cancel");
        });
    }

    /** The Googlebook OS card: is a newer Google build published (inside a Project Dessert x86 update), and can it be downloaded from Google? */
    private void showGoogle(Updater.Info i, Feed f, Updater.Decision d) {
        String have = Feed.googleName(Updater.installedGoogleVersion(i), i.googleBuild);
        if (f.googleBuild <= i.googleBuild || i.googleBuild <= 0) {
            googleStatus.setText(d.kind == Updater.Kind.FINISHING || d.kind == Updater.Kind.WAITING ? d.message
                    : "Googlebook OS " + have + " is the newest version Project Dessert x86 supports.");
            return;
        }
        String name = Feed.googleName(f.googleVersion, f.googleBuild);
        if (d.kind == Updater.Kind.AVAILABLE && d.needsSuper) {
            long git = d.asset == null ? 0 : d.asset.size, google = f.googleSuper.bytes * 2;
            googleStatus.setText("Googlebook OS " + name + " is available" + (f.googleVersion != null ? " (version " + f.googleVersion + ")" : "")
                    + ", with " + f.name() + ". Download: about " + Util.size(google)
                    + " from Google and " + Util.size(git) + " from GitHub. It is installed at the next restart; apps and data are kept.");
            googleInstallButton.setText("Download " + name + " and install");
        } else {
            googleStatus.setText("Googlebook OS " + name + " is published. " + d.message);
        }
    }

    private void showIntegrity() {
        Updater.Audit a = audit;
        if (a == null || info == null) return;
        String w = Updater.warning(a);
        String s = Updater.describe(a, info) + (w != null ? "\n\n⚠ " + w : "");
        M3.symbols(integrityView, s);

        if (w != null) {
            M3.setBadge(this, integrityBadge, "Modified", M3.BADGE_WARNING);
        } else if ("ok".equals(a.manifest)) {
            M3.setBadge(this, integrityBadge, "Verified", M3.BADGE_SUCCESS);
        } else {
            M3.setBadge(this, integrityBadge, "Unknown", M3.BADGE_NEUTRAL);
        }
    }

    private boolean auditFresh(Updater.Info i) {
        Updater.Audit a = audit;
        return a != null && i != null && a.set.equals(i.set) && System.currentTimeMillis() - a.time <= 6 * 3600 * 1000L;
    }

    private void showUnchecked() {
        integrityView.setText("Not checked since the app started. \"Check for changes\" reads every system file; it also runs before an "
                + "update is installed.");
        M3.setBadge(this, integrityBadge, "Not checked", M3.BADGE_NEUTRAL);
    }

    /** Runs the modification check first when there is no recent one, then next (on the UI thread), so the install warning is real. */
    private void afterAudit(Runnable next) {
        if (auditFresh(info)) { next.run(); return; }
        if (busy || ReportJob.running) return;
        busy = true;
        M3.setBadge(this, integrityBadge, "Checking", M3.BADGE_NEUTRAL);
        integrityView.setText("Checking for modifications before the update ...");
        progressView.setText("Checking this laptop's files before the update ...");
        new Thread(() -> {
            try {
                audit = Updater.audit(this, false);
            } catch (Exception e) {
                audit = null;   // warning(null) says the files could not be checked, and asks before going on
                ui.post(() -> integrityView.setText("The modification check failed: " + e.getMessage()));
            } finally {
                busy = false;
            }
            ui.post(() -> {
                if (audit != null) showIntegrity();
                progressView.setText("");
                next.run();
            });
        }).start();
    }

    private void runAudit(boolean deep) {
        if (busy || ReportJob.running) return;
        busy = true;
        M3.setBadge(this, integrityBadge, "Checking", M3.BADGE_NEUTRAL);
        integrityView.setText(deep ? "Checking every file, including super.img (a minute or two) ..." : "Checking for modifications ...");
        new Thread(() -> {
            try {
                audit = Updater.audit(this, deep);
                ui.post(this::showIntegrity);
            } catch (Exception e) {
                ui.post(() -> {
                    M3.setBadge(this, integrityBadge, "Check failed", M3.BADGE_ERROR);
                    integrityView.setText("The check failed: " + e.getMessage());
                });
            } finally {
                busy = false;
            }
        }).start();
    }

    // -------------------------------------------------------------------------------- Bug report
    /** The description, or null (with a message) when it is too short to be useful. */
    private String reportDescription() {
        String text = reportText.getText().toString().trim();
        if (text.length() >= 10) return text;
        reportStatus.setTextColor(M3Theme.error(this));
        reportStatus.setText("Describe the problem first (a sentence or two).");
        return null;
    }

    private void sendReport() {
        if (busy || ReportJob.running) return;
        String text = reportDescription();
        if (text == null) return;
        ReportJob.send(this, text);
        showReport();
    }

    private void saveReport() {
        if (busy || ReportJob.running) return;
        String text = reportDescription();
        if (text == null) return;
        ReportJob.save(this, text);
        showReport();
    }

    private void copyReportId(String id) {
        android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
        if (cm != null && id != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Report id", id));
    }

    /** Shows the report's progress or result (ReportJob), also in a window made after the report was started. */
    private void showReport() {
        int v = ReportJob.version;
        if (v == reportShown) return;
        reportShown = v;
        boolean running = ReportJob.running, ok = ReportJob.ok;
        Report.Made made = ReportJob.made;
        reportBar.setVisibility(running ? View.VISIBLE : View.GONE);
        reportStatus.setTextColor(running || ok ? M3Theme.onSurfaceVariant(this) : M3Theme.error(this));
        reportStatus.setText(ReportJob.message);
        reportSendButton.setText(ReportJob.prepared == null ? "Send report" : "Try again");
        reportCopyButton.setVisibility(!running && ReportJob.sentId != null ? View.VISIBLE : View.GONE);
        reportIssueButton.setVisibility(!running && made != null && made.issueUrl != null ? View.VISIBLE : View.GONE);
        reportShareButton.setVisibility(!running && made != null && made.uri != null ? View.VISIBLE : View.GONE);
        if (running || !ReportJob.announce) return;
        // Only what was sent is cleared, and the dialog says so: an emptied field alone looks like a failure.
        if (reportText.getText().toString().trim().equals(ReportJob.sentText)) reportText.setText("");
        final String id = ReportJob.sentId;
        reportDialog = M3.dialog(this, R.drawable.ic_check_circle, "Report sent", "The maintainer has your report, so you don't need to send it again. The text field "
                + "is empty for your next one.\n\nYour report is " + id + ". Mention it if you also ask on Discord or GitHub.",
                "Copy report id", () -> copyReportId(id), "Close");
        reportDialog.setOnDismissListener(d -> ReportJob.announce = false);
    }

    @Override
    protected void onDestroy() {
        // Not read yet and the window is made again: the new one shows it once more.
        if (reportDialog != null) {
            reportDialog.setOnDismissListener(null);
            reportDialog.dismiss();
        }
        if (dash != null) dash.close();
        super.onDestroy();
    }

    // -------------------------------------------------------------------------------- Install Actions
    private void confirmInstall() {
        final Updater.Decision d = decision;
        if (d == null || d.kind != Updater.Kind.AVAILABLE) return;
        afterAudit(() -> confirmInstallChecked(d));
    }

    private void confirmInstallChecked(final Updater.Decision d) {
        final Updater.Audit a = audit;
        String w = Updater.warning(a);
        if (w != null) {
            M3.dialog(this, R.drawable.ic_warning, "Modified system", w + "\n\nInstall the update anyway?",
                    "Install anyway", () -> { Prefs.setAcceptedWarning(this, Updater.warningCodes(a)); confirmDownload(d); },
                    "Cancel");
        } else {
            Prefs.setAcceptedWarning(this, null);
            confirmDownload(d);
        }
    }

    private void confirmDownload(Updater.Decision d) {
        if (d.needsSuper) { confirmGoogleDownload(d); return; }
        confirmDownloadNow(d);
    }

    /** A new Google build comes from Google itself: say how big, how long and what it needs, before anything starts. */
    private void confirmGoogleDownload(Updater.Decision d) {
        Feed f = d.feed;
        long sup = f.googleSuper.bytes, git = d.asset == null ? 0 : d.asset.size;
        android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        boolean metered = cm != null && cm.isActiveNetworkMetered();
        String msg = f.title() + " brings a new Google build (" + f.googleBuild + "). Its system image is Google's, so the app downloads "
                + "it from Google (dl.google.com) and rebuilds super.img on this laptop.\n\n"
                + "• Download: " + Util.size(git) + " from GitHub, plus about " + Util.size(sup * 2) + " from Google (at most Google's "
                + "whole file, about 7.7 GB).\n"
                + "• Free space needed: about " + Util.size(sup + git * 2 + (64L << 20)) + " on this laptop's data partition while it works, "
                + "and " + Util.size(sup + (128L << 20)) + " on DESSERTSYS.\n"
                + "• Time: often an hour or more. Keep the laptop plugged in and awake. If the app is closed or the laptop sleeps, Google's "
                + "part starts over.\n"
                + (metered ? "\n⚠ This network is metered (mobile data or a data limit). Several GB will count against it: use Wi-Fi without a limit.\n" : "")
                + "\nNothing from Google is trusted: every partition and the rebuilt image must match the signed update before it is installed.";
        M3.dialog(this, "Large download: about " + Util.size(sup * 2 + git), msg,
                metered ? "Download anyway" : "Continue", () -> confirmDownloadNow(d), "Cancel");
    }

    private void confirmDownloadNow(Updater.Decision d) {
        String msg = d.message + "\n\nIt is downloaded now and installed at the next restart, after its signature and every file are checked "
                + "again. Your apps and data are kept. If the new system does not finish starting, the previous one comes back by itself.";
        if (d.needsSuper)
            msg += "\n\nThe new Google build is downloaded from Google and super.img is rebuilt here. Use Wi-Fi; this can take "
                    + "a long time. Keep the laptop plugged in and awake.";
        M3.dialog(this, "Download " + d.feed.label() + "?", msg,
                "Download", () -> { UpdateService.start(this, d); progressView.setText("Starting ..."); }, "Cancel");
    }

    private void confirmReboot() {
        M3.dialog(this, "Restart now?", "The waiting update is checked and installed while the laptop starts. Save your work first.",
                "Restart", () -> simple("reboot"), "Cancel");
    }

    private void confirmCancel() {
        M3.dialog(this, "Remove waiting updates?", "This discards any staged update files waiting in DESSERTSYS's update.inbox.",
                "Remove", () -> simple("cancel"), "Keep");
    }

    private void simple(String action) {
        if (busy || ReportJob.running) return;
        busy = true;
        progressView.setText("Asking the system ...");
        new Thread(() -> {
            String r;
            try {
                Root.Result res = Root.call(this, action, null, null);
                r = (res.ok ? "" : "Failed: ") + res.body;
            } catch (Exception e) {
                r = "Failed: " + e.getMessage();
            }
            final String s = r;
            ui.post(() -> progressView.setText(s));
            busy = false;
            if (!"reboot".equals(action)) ui.post(() -> refresh(false));
        }).start();
    }

    // -------------------------------------------------------------------------------- Folder Picker
    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != PICK_FOLDER || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        relPath = null;
        String docId;
        try {
            docId = DocumentsContract.getTreeDocumentId(tree);
        } catch (Exception e) {
            showFolderError("This folder cannot be used: " + e.getMessage());
            return;
        }
        if (!"com.android.externalstorage.documents".equals(tree.getAuthority()) || !docId.startsWith("primary:")) {
            showFolderError("Choose a folder in this device's own storage (for example Downloads). USB drives and SD cards "
                    + "are not supported here: copy the folder to Downloads first, or from Windows into update.inbox on DESSERTSYS.");
            return;
        }
        String rel = docId.substring("primary:".length());
        if (rel.isEmpty() || !rel.matches(Root.ALLOWED) || ("/" + rel + "/").contains("/../") || ("/" + rel + "/").contains("/./")) {
            showFolderError("The folder's name or path has characters the updater does not accept: " + rel);
            return;
        }
        String summary;
        try {
            summary = readManifestSummary(DocumentsContract.buildDocumentUriUsingTree(tree, docId + "/manifest"));
        } catch (Exception e) {
            showFolderError("No update manifest in \"" + rel + "\". Choose the dessert86-update-... folder itself.");
            return;
        }
        relPath = rel;
        folderContainer.setVisibility(View.VISIBLE);
        folderView.setText(rel);
        folderSummaryView.setText(summary + "\n(Signature and files will be verified before staging and switch)");
        M3.setButtonEnabled(stageFolderButton, true);
    }

    private void showFolderError(String error) {
        folderContainer.setVisibility(View.VISIBLE);
        folderView.setText("Invalid update folder");
        folderSummaryView.setText(error);
        M3.setButtonEnabled(stageFolderButton, false);
    }

    private String readManifestSummary(Uri manifest) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (InputStream in = getContentResolver().openInputStream(manifest);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII))) {
            if (!"dessert86-system-set 1".equals(r.readLine())) throw new Exception("not a Project Dessert x86 system set");
            for (int i = 0; i < 5; i++) {
                String l = r.readLine();
                if (l == null) break;
                if (l.startsWith("seq ")) sb.append("Update ").append(l.substring(4)).append(" • ");
                else if (l.startsWith("google_build ")) sb.append("Google build ").append(l.substring(13)).append(" • ");
                else if (l.startsWith("commit ")) sb.append("Commit ").append(l.substring(7, Math.min(l.length(), 19))).append(" • ");
                else if (l.startsWith("created ")) sb.append("Made ").append(l.substring(8));
            }
        }
        return sb.toString();
    }

    private void confirmStageFolder() {
        if (relPath == null) return;
        afterAudit(this::confirmStageFolderChecked);
    }

    private void confirmStageFolderChecked() {
        if (relPath == null) return;
        final List<String> codes = Updater.warningCodes(audit);
        String w = Updater.warning(audit);
        M3.dialog(this, w != null ? R.drawable.ic_warning : 0, w != null ? "Modified system" : "Copy this update?",
                (w != null ? w + "\n\n" : "") + "It is copied to the system partition now and installed at the next restart. "
                        + "Your apps and data are kept.",
                w != null ? "Copy anyway" : "Copy",
                () -> stageFolder(codes.isEmpty() ? null : String.join(",", codes)),
                "Cancel");
    }

    private void stageFolder(final String accepted) {
        if (busy || ReportJob.running) return;
        busy = true;
        final String rel = relPath;
        progressView.setText("Asking the system ...");
        new Thread(() -> {
            String r;
            try {
                Root.Result res = Root.call(this, "stage", Root.extra("path", rel, "where", "shared", "prune_logs", Prefs.pruneLogs(this) ? "1" : null,
                        "accepted_warning", accepted),
                        body -> ui.post(() -> progressView.setText(body)));
                r = (res.ok ? "" : "Failed:\n") + res.body;
                if (res.ok) {   // CheckJob deletes the folder once this set is installed (Updater.cleanupAfterCommit)
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("dessert86-update-([0-9]{1,14})-[0-9a-f]+$").matcher(rel);
                    if (m.find()) Prefs.get(this).edit().putLong("staged_seq", Long.parseLong(m.group(1))).apply();
                }
            } catch (Exception e) {
                r = "Failed: " + e.getMessage();
            }
            final String s = r;
            ui.post(() -> progressView.setText(s));
            busy = false;
            ui.post(() -> refresh(false));
        }).start();
    }
}
