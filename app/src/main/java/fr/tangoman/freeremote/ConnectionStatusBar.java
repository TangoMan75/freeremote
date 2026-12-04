package fr.tangoman.freeremote;

import android.app.Activity;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

/**
 * Sticky card that shows the selected device and its live connection state.
 *
 * <p>The bar is shared by the Remote, TV guide, Apps and Touchpad tabs.
 * A single button switches between Connect and Connected, while screens that
 * need extra actions add them on a second row so the device line stays
 * identical everywhere.</p>
 */
final class ConnectionStatusBar {

    private final Activity activity;
    private final MaterialCardView root;
    private final LinearLayout content;
    private final TextView deviceView;
    private final MaterialButton reconnectButton;
    private final LinearLayout actionsRow;

    private Device device;
    private boolean connected;
    private Runnable reconnectAction;

    ConnectionStatusBar(Activity activity) {
        this.activity = activity;

        root = new MaterialCardView(activity);
        root.setCardBackgroundColor(
                MaterialUi.color(activity, MaterialUi.COLOR_SURFACE_CONTAINER));
        root.setRadius(MaterialUi.dp(activity, 16));
        root.setStrokeColor(MaterialUi.color(activity, MaterialUi.COLOR_OUTLINE_VARIANT));
        root.setStrokeWidth(MaterialUi.dp(activity, 1));
        root.setCardElevation(0);

        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(10), dp(14), dp(8));
        root.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout deviceRow = new LinearLayout(activity);
        deviceRow.setOrientation(LinearLayout.HORIZONTAL);
        deviceRow.setGravity(Gravity.CENTER_VERTICAL);

        deviceView = new TextView(activity);
        deviceView.setTextColor(MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE));
        MaterialUi.textAppearance(deviceView,
                com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
        deviceView.setSingleLine(true);
        deviceView.setEllipsize(TextUtils.TruncateAt.END);
        deviceRow.addView(deviceView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        reconnectButton = compactButton(activity.getString(R.string.connect));
        reconnectButton.setOnClickListener(view -> {
            if (reconnectAction != null) {
                reconnectAction.run();
            }
        });
        LinearLayout.LayoutParams reconnectParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        reconnectParams.setMarginStart(dp(8));
        deviceRow.addView(reconnectButton, reconnectParams);

        content.addView(deviceRow);

        actionsRow = new LinearLayout(activity);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        actionsRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsParams.topMargin = dp(4);
        content.addView(actionsRow, actionsParams);

        setDevice(null);
        setConnected(false);
    }

    View getView() {
        return root;
    }

    void setOnReconnect(Runnable action) {
        reconnectAction = action;
    }

    /**
     * Adds a compact action below the device row and returns it so the owner
     * can update its label or visibility later.
     */
    MaterialButton addAction(String label, Runnable action) {
        MaterialButton button = compactButton(label);
        button.setOnClickListener(view -> action.run());
        actionsRow.addView(button, actionParams());
        updateActionsVisibility();
        return button;
    }

    void setDevice(Device device) {
        this.device = device;
        deviceView.setText(device == null
                ? activity.getString(R.string.status_no_device_selected)
                : deviceLabel(device));
        updateReconnectState();
    }

    void setConnected(boolean connected) {
        this.connected = connected;
        updateReconnectState();
    }

    private void updateReconnectState() {
        // One button carries both states: enabled "Connect" while the
        // connection is down, disabled "Connected" once it is up. The
        // connected variant is smaller so it fits beside the device name.
        boolean hasDevice = device != null;
        reconnectButton.setVisibility(hasDevice ? View.VISIBLE : View.GONE);
        reconnectButton.setEnabled(!connected);
        reconnectButton.setText(connected
                ? R.string.status_connected : R.string.connect);
        reconnectButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, connected ? 11 : 12);
        reconnectButton.setAlpha(connected ? 0.6f : 1f);
        int horizontalPadding = dp(connected ? 8 : 12);
        int verticalPadding = dp(connected ? 2 : 4);
        reconnectButton.setPadding(horizontalPadding, verticalPadding,
                horizontalPadding, verticalPadding);
        int minHeight = dp(connected ? 28 : 40);
        reconnectButton.setMinHeight(minHeight);
        reconnectButton.setMinimumHeight(minHeight);
        updateActionsVisibility();
    }

    private void updateActionsVisibility() {
        boolean anyVisible = false;
        for (int i = 0; i < actionsRow.getChildCount(); i++) {
            if (actionsRow.getChildAt(i).getVisibility() == View.VISIBLE) {
                anyVisible = true;
                break;
            }
        }
        actionsRow.setVisibility(anyVisible ? View.VISIBLE : View.GONE);
    }

    private String deviceLabel(Device device) {
        String name = device.name == null ? "" : device.name.trim();
        if (!name.isEmpty() && device.host != null && !device.host.isEmpty()) {
            String hostSuffix = " (" + device.host + ")";
            if (name.endsWith(hostSuffix)) {
                name = name.substring(0, name.length() - hostSuffix.length()).trim();
            }
        }
        return name.isEmpty() ? activity.getString(R.string.status_device) : name;
    }

    private LinearLayout.LayoutParams actionParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginStart(MaterialUi.dp(activity, 6));
        return params;
    }

    private MaterialButton compactButton(String label) {
        MaterialButton button = MaterialUi.tonalButton(activity, label);
        MaterialUi.compact(button, activity);
        button.setMinHeight(dp(40));
        button.setMinimumHeight(dp(40));
        button.setPadding(dp(12), dp(4), dp(12), dp(4));
        return button;
    }

    private int dp(int value) {
        return MaterialUi.dp(activity, value);
    }
}
