package fr.tangoman.freeremote;

import android.app.Activity;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.List;

/**
 * Apps tab: launches the applications exposed by the selected device.
 *
 * <p>A Freebox Player provides vendor app-launch keys. Android TV provides
 * app-link launch but not an installed-app list, so the entries are common
 * shortcuts plus an app-link field for anything else.</p>
 */
final class AppsScreen {

    private final Activity activity;
    private final RemoteScreen remoteScreen;
    private final FrameLayout root;
    private final LinearLayout appList;
    private final TextView statusView;
    private final ConnectionStatusBar statusBar;
    private final RemoteScreen.ConnectionListener connectionListener;

    private Device device;
    private Device.Type type;

    AppsScreen(Activity activity, RemoteScreen remoteScreen) {
        this.activity = activity;
        this.remoteScreen = remoteScreen;
        this.statusBar = new ConnectionStatusBar(activity);
        this.statusBar.setOnReconnect(remoteScreen::reconnect);
        this.statusView = new TextView(activity);
        this.appList = new LinearLayout(activity);
        this.root = buildUi();
        connectionListener = (selected, connected) -> {
            statusBar.setDevice(selected);
            statusBar.setConnected(connected);
        };
        remoteScreen.addConnectionListener(connectionListener);
        updateStatus();
    }

    View getView() {
        return root;
    }

    void setDevice(Device device) {
        this.device = device;
        this.type = device == null ? null : device.type;
        statusBar.setDevice(device);
        statusBar.setConnected(remoteScreen.isConnected());
        rebuild();
        updateStatus();
    }

    void close() {
        remoteScreen.removeConnectionListener(connectionListener);
    }

    private FrameLayout buildUi() {
        FrameLayout window = new FrameLayout(activity);
        window.setBackgroundColor(MaterialUi.color(activity, MaterialUi.COLOR_SURFACE));

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), dp(10), dp(12), dp(6));
        window.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_HORIZONTAL));
        content.addView(statusBar.getView(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        statusView.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(statusView,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        statusView.setPadding(dp(2), dp(9), dp(2), dp(4));
        content.addView(statusView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(activity);
        appList.setOrientation(LinearLayout.VERTICAL);
        appList.setPadding(0, dp(2), 0, dp(12));
        scroll.addView(appList);
        content.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return window;
    }

    private void rebuild() {
        appList.removeAllViews();
        if (device == null) {
            appList.addView(emptyView(activity.getString(R.string.apps_select_device)));
            return;
        }
        List<AppCatalog.Entry> entries = AppCatalog.forType(type);
        if (entries.isEmpty()) {
            appList.addView(emptyView(activity.getString(R.string.apps_unavailable_legacy)));
            return;
        }

        addSection(activity.getString(type == Device.Type.FREEBOX_HID
                ? R.string.apps_section_freebox : R.string.apps_section_android));
        int index = 0;
        while (index < entries.size()) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(3), 0, dp(3));
            row.addView(appButton(entries.get(index)), appButtonParams(index));
            if (index + 1 < entries.size()) {
                row.addView(appButton(entries.get(index + 1)),
                        appButtonParams(index + 1));
            } else {
                row.addView(new Space(activity), appButtonParams(index + 1));
            }
            appList.addView(row);
            index += 2;
        }

        if (type == Device.Type.ANDROID_TV) {
            addSection(activity.getString(R.string.apps_other));
            MaterialButton custom = actionButton(
                    activity.getString(R.string.apps_open_link));
            custom.setOnClickListener(view -> showAppLinkDialog());
            appList.addView(custom, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
            TextView note = new TextView(activity);
            note.setText(R.string.apps_no_app_list);
            note.setTextColor(
                    MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
            MaterialUi.textAppearance(note,
                    com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            note.setLineSpacing(dp(1), 1f);
            note.setPadding(dp(4), dp(8), dp(4), dp(8));
            appList.addView(note);
        }
    }

    private MaterialButton appButton(AppCatalog.Entry entry) {
        MaterialButton button = actionButton(activity.getString(entry.labelRes));
        button.setOnClickListener(view -> launch(entry));
        return button;
    }

    private LinearLayout.LayoutParams appButtonParams(int index) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, dp(54), 1f);
        params.setMarginStart(index % 2 == 0 ? 0 : dp(4));
        params.setMarginEnd(index % 2 == 0 ? dp(4) : 0);
        return params;
    }

    private void launch(AppCatalog.Entry entry) {
        if (entry.isAppKey()) {
            remoteScreen.launchAppKey(entry.appKey);
        } else if (entry.isAppLink()) {
            remoteScreen.launchAppLink(entry.appLink);
        } else if (entry.keyCode != 0) {
            remoteScreen.sendKeyPress(null, entry.keyCode);
        }
    }

    private void showAppLinkDialog() {
        TextInputLayout field = MaterialUi.input(activity,
                activity.getString(R.string.apps_link_hint));
        TextInputEditText input = MaterialUi.editText(field);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);

        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.apps_dialog_open_link)
                .setMessage(R.string.apps_dialog_message)
                .setView(MaterialUi.dialogField(activity, field))
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    String link = input.getText().toString().trim();
                    if (link.isEmpty()) {
                        toast(activity.getString(R.string.apps_enter_link));
                        return;
                    }
                    remoteScreen.launchAppLink(link);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void updateStatus() {
        if (device == null) {
            statusView.setVisibility(View.VISIBLE);
            statusView.setText(R.string.apps_status_select_device);
            return;
        }
        if (type == Device.Type.FREEBOX) {
            statusView.setVisibility(View.VISIBLE);
            statusView.setText(R.string.apps_status_unavailable_legacy);
            return;
        }
        statusView.setText("");
        statusView.setVisibility(View.GONE);
    }

    private void addSection(String title) {
        TextView label = new TextView(activity);
        label.setText(title.toUpperCase(java.util.Locale.ROOT));
        label.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(label,
                com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);
        label.setLetterSpacing(0.08f);
        label.setPadding(dp(4), dp(12), 0, dp(2));
        appList.addView(label);
    }

    private TextView emptyView(String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(view,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(24), dp(36), dp(24), dp(36));
        return view;
    }

    private MaterialButton actionButton(String label) {
        MaterialButton button = MaterialUi.tonalButton(activity, label);
        button.setCornerRadius(dp(12));
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        return button;
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value,
                activity.getResources().getDisplayMetrics()));
    }
}
