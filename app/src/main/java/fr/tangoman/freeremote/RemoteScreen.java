package fr.tangoman.freeremote;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Remote control tab.
 *
 * <p>Owns the live connection to the selected device so the connection stays
 * open while the user switches between the Devices, Remote and TV guide
 * tabs.</p>
 */
final class RemoteScreen {

    interface ConnectionListener {
        void onConnectionChanged(Device device, boolean connected);

        /**
         * Called when an error drops or prevents the connection. The Devices
         * tab labels the device as unreachable, while the Remote tab only has
         * to show the disconnected state.
         */
        default void onConnectionFailed(Device device) {
        }
    }

    private final Activity activity;
    private final SecurePrefs preferences;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<FreeboxClient.Channel> channels = new ArrayList<>();
    private final List<ConnectionListener> connectionListeners = new ArrayList<>();

    private final FrameLayout root;
    private ConnectionStatusBar statusBar;
    private TextView statusView;
    private MaterialButton actionButton;
    private LinearLayout buttons;

    private Device device;
    private Device.Type type;
    private String host;
    private int port;
    private String freeboxCode;
    private AtvClient atv;
    private FreeboxHidClient hid;
    private AlertDialog codeDialog;
    private AlertDialog freeboxDialog;
    private boolean codeDialogShowing;
    private boolean connected;
    private int generation;

    RemoteScreen(Activity activity, SecurePrefs preferences) {
        this.activity = activity;
        this.preferences = preferences;
        this.root = buildUi();
    }

    View getView() {
        return root;
    }

    private FrameLayout buildUi() {
        FrameLayout window = new FrameLayout(activity);
        window.setBackgroundColor(MaterialUi.color(activity, MaterialUi.COLOR_SURFACE));

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), dp(10), dp(12), dp(4));
        window.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_HORIZONTAL));

        statusBar = new ConnectionStatusBar(activity);
        statusBar.setOnReconnect(this::reconnect);
        actionButton = statusBar.addAction(
                activity.getString(R.string.remote_repair), this::onActionClicked);
        actionButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusBarParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusBarParams.setMargins(0, 0, 0, dp(6));
        content.addView(statusBar.getView(), statusBarParams);

        statusView = new TextView(activity);
        statusView.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(statusView,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        statusView.setPadding(dp(2), dp(4), dp(2), dp(8));
        content.addView(statusView);
        setStatusDetail(activity.getString(R.string.remote_select_device));

        ScrollView scroll = new ScrollView(activity);
        buttons = new LinearLayout(activity);
        buttons.setOrientation(LinearLayout.VERTICAL);
        buttons.setPadding(dp(2), dp(2), dp(2), dp(6));
        scroll.addView(buttons);
        content.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        return window;
    }

    /**
     * Selects a device and starts its connection. Selecting the device that is
     * already active is a no-op so tapping the same scanner row again does not
     * reconnect.
     */
    void setDevice(Device device) {
        setDevice(device, false);
    }

    /**
     * Selects a device and starts its connection, optionally retrying the
     * current target even when it is already selected. The retry reuses the
     * stored address and pairing data, so it never triggers a new discovery
     * scan.
     */
    void setDevice(Device device, boolean reconnectIfCurrent) {
        if (device == null) {
            return;
        }
        if (isCurrentDevice(device)) {
            if (reconnectIfCurrent) {
                reconnect();
            }
            return;
        }

        generation++;
        dismissDialogs();
        closeClients();

        // Report the old target as disconnected before switching, so the
        // Devices tab does not keep showing it as connected.
        setConnected(false);

        this.device = device;
        this.type = device.type;
        this.host = device.host;
        this.port = device.port;

        freeboxCode = type == Device.Type.FREEBOX
                ? preferences.getString(freeboxKey(), null) : null;

        statusBar.setDevice(device);
        actionButton.setVisibility(type == Device.Type.FREEBOX_HID
                ? View.GONE : View.VISIBLE);
        actionButton.setText(type == Device.Type.ANDROID_TV
                ? R.string.remote_repair : R.string.remote_code);
        rebuildButtons();

        final int currentGeneration = generation;
        if (type == Device.Type.ANDROID_TV) {
            startAtv(currentGeneration);
        } else if (type == Device.Type.FREEBOX_HID) {
            startHid(currentGeneration);
        } else if (freeboxCode == null || freeboxCode.isEmpty()) {
            setStatusDetail(activity.getString(R.string.remote_code_required));
            showFreeboxCodeDialog(true, currentGeneration);
        } else {
            setStatusDetail(activity.getString(R.string.status_ready));
            loadChannels(currentGeneration);
        }
    }

    private boolean isCurrentDevice(Device device) {
        return device != null
                && this.device != null
                && this.device.type == device.type
                && this.device.host.equals(device.host)
                && this.device.port == device.port;
    }

    void tuneChannel(String digits, String channelName) {
        if (digits == null || digits.isEmpty()) {
            toast(activity.getString(R.string.remote_channel_unknown));
            return;
        }
        final String message = channelName == null
                ? activity.getString(R.string.remote_tuning_channel, digits)
                : activity.getString(R.string.remote_tuning_name, channelName);
        final Device.Type deviceType = type;
        final String targetHost = host;
        final String code = freeboxCode;

        if (deviceType == Device.Type.ANDROID_TV) {
            final AtvClient client = atv;
            if (client == null) {
                toast(activity.getString(R.string.remote_not_connected));
                return;
            }
            toast(message);
            submit(() -> {
                for (int i = 0; i < digits.length(); i++) {
                    int keyCode = atvDigitKeyCode(digits.charAt(i));
                    if (keyCode == 0) {
                        continue;
                    }
                    client.sendKey(keyCode, true);
                    sleep(70);
                    client.sendKey(keyCode, false);
                    sleep(150);
                }
            });
        } else if (deviceType == Device.Type.FREEBOX_HID) {
            final FreeboxHidClient client = hid;
            if (client == null) {
                toast(activity.getString(R.string.remote_not_connected));
                return;
            }
            toast(message);
            submit(() -> {
                boolean sent = true;
                for (int i = 0; i < digits.length(); i++) {
                    sent = client.sendKey(String.valueOf(digits.charAt(i)));
                    if (!sent) {
                        break;
                    }
                    sleep(160);
                }
                if (!sent) {
                    handler.post(() -> toast(
                            activity.getString(R.string.remote_not_connected_short)));
                }
            });
        } else if (deviceType == Device.Type.FREEBOX) {
            if (code == null || code.isEmpty()) {
                toast(activity.getString(R.string.remote_set_code_first));
                return;
            }
            int channel;
            try {
                channel = Integer.parseInt(digits);
            } catch (NumberFormatException e) {
                return;
            }
            toast(message);
            submit(() -> {
                if (!FreeboxClient.sendChannel(targetHost, code, channel)) {
                    handler.post(() -> toast(
                            activity.getString(R.string.remote_change_channel_failed)));
                }
            });
        }
    }

    void addConnectionListener(ConnectionListener listener) {
        if (listener != null && !connectionListeners.contains(listener)) {
            connectionListeners.add(listener);
        }
    }

    void removeConnectionListener(ConnectionListener listener) {
        connectionListeners.remove(listener);
    }

    boolean isConnected() {
        return connected;
    }

    /**
     * Reopens the current device connection. Pairing data is kept, so this
     * reconnects instead of pairing from scratch.
     */
    void reconnect() {
        if (device == null) {
            return;
        }
        generation++;
        dismissDialogs();
        rebuildButtons();
        if (type == Device.Type.ANDROID_TV) {
            if (atv != null) {
                atv.close();
                atv = null;
            }
            startAtv(generation);
        } else if (type == Device.Type.FREEBOX_HID) {
            if (hid != null) {
                hid.close();
                hid = null;
            }
            startHid(generation);
        } else if (freeboxCode == null || freeboxCode.isEmpty()) {
            setConnected(false);
            setStatusDetail(activity.getString(R.string.remote_code_required));
            showFreeboxCodeDialog(true, generation);
        } else {
            loadChannels(generation);
        }
    }

    void close() {
        generation++;
        dismissDialogs();
        closeClients();
        connectionListeners.clear();
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
    }

    /**
     * Runs background work unless the screen has already been closed. Late
     * taps, repeat timers and posted callbacks must not reach a shut-down
     * executor.
     */
    private void submit(Runnable task) {
        if (task == null || executor.isShutdown()) {
            return;
        }
        try {
            executor.execute(task);
        } catch (RejectedExecutionException ignored) {
            // The screen closed between the check and the submission.
        }
    }

    private void setConnected(boolean value) {
        boolean changed = connected != value;
        connected = value;
        statusBar.setConnected(value);
        if (!changed) {
            return;
        }
        for (ConnectionListener listener : new ArrayList<>(connectionListeners)) {
            listener.onConnectionChanged(device, value);
        }
    }

    private void notifyConnectionFailed() {
        Device failed = device;
        if (failed == null) {
            return;
        }
        for (ConnectionListener listener : new ArrayList<>(connectionListeners)) {
            listener.onConnectionFailed(failed);
        }
    }

    /**
     * Drops the connection on an error or an unreachable device. The Devices
     * tab carries the unreachable label; never leak a raw error into the Remote
     * detail line.
     */
    private void handleConnectionFailure() {
        setConnected(false);
        setStatusDetail(null);
        notifyConnectionFailed();
    }

    /**
     * Updates the detail line below the connection bar. The bar already shows
     * the connection state, so an empty detail hides the line rather than
     * repeating that state.
     */
    private void setStatusDetail(String message) {
        if (message == null || message.trim().isEmpty()) {
            statusView.setText("");
            statusView.setVisibility(View.GONE);
            return;
        }
        statusView.setText(message);
        statusView.setVisibility(View.VISIBLE);
    }

    private void onActionClicked() {
        if (type == Device.Type.ANDROID_TV) {
            restartAtv();
        } else if (type == Device.Type.FREEBOX) {
            showFreeboxCodeDialog(false, generation);
        }
    }

    private void restartAtv() {
        generation++;
        dismissDialogs();
        rebuildButtons();
        if (atv != null) {
            atv.forgetPairing();
            atv.close();
            atv = null;
        }
        startAtv(generation);
    }

    private void startAtv(int currentGeneration) {
        setConnected(false);
        setStatusDetail(activity.getString(R.string.remote_connecting));
        AtvClient client = new AtvClient(activity, host, port,
                new ScreenAtvListener(currentGeneration));
        atv = client;
        client.start();
    }

    private void startHid(int currentGeneration) {
        setConnected(false);
        setStatusDetail(activity.getString(R.string.remote_connecting));
        FreeboxHidClient client = new FreeboxHidClient(activity, host, port,
                new ScreenHidListener(currentGeneration));
        hid = client;
        client.start();
    }

    private void closeClients() {
        if (atv != null) {
            atv.close();
            atv = null;
        }
        if (hid != null) {
            hid.close();
            hid = null;
        }
        channels.clear();
    }

    private void loadChannels(int currentGeneration) {
        final String targetHost = host;
        setConnected(false);
        setStatusDetail(StatusText.loadingChannels(activity));
        submit(() -> {
            try {
                List<FreeboxClient.Channel> loaded =
                        FreeboxClient.loadChannels(targetHost);
                post(currentGeneration, () -> {
                    channels.clear();
                    channels.addAll(loaded);
                    setConnected(true);
                    setStatusDetail(StatusText.channels(activity, loaded.size()));
                });
            } catch (Exception e) {
                post(currentGeneration, () -> {
                    setConnected(false);
                    setStatusDetail(activity.getString(
                            R.string.remote_channel_list_unavailable));
                });
            }
        });
    }

    private void rebuildButtons() {
        buttons.removeAllViews();
        if (type == Device.Type.ANDROID_TV) {
            addAtvButtons();
        } else if (type == Device.Type.FREEBOX_HID) {
            addHidButtons();
        } else if (type == Device.Type.FREEBOX) {
            addFreeboxButtons();
        }
    }

    private void addAtvButtons() {
        addRow(
                button(activity.getString(R.string.remote_power), "power", 26, false),
                button(activity.getString(R.string.remote_mute), "mute", 164, false),
                button(activity.getString(R.string.remote_back), "back", 4, false),
                button(activity.getString(R.string.remote_home), "home", 3, false));

        addDpad();

        addRow(
                button(activity.getString(R.string.remote_vol_down), "vol_dec", 25, true),
                button(activity.getString(R.string.remote_vol_up), "vol_inc", 24, true),
                button(activity.getString(R.string.remote_ch_down), "prgm_dec", 167, true),
                button(activity.getString(R.string.remote_ch_up), "prgm_inc", 166, true));

        addRow(
                button(activity.getString(R.string.remote_play_pause), "play", 85, false),
                button(activity.getString(R.string.remote_rewind), "bwd", 89, true),
                button(activity.getString(R.string.remote_fast_forward), "fwd", 90, true),
                button(activity.getString(R.string.remote_record), "rec", 130, false));

        addRow(
                button(activity.getString(R.string.remote_menu), "menu", 82, false),
                button(activity.getString(R.string.remote_info), "info", 165, false),
                button(activity.getString(R.string.remote_red), "red", 183, false),
                button(activity.getString(R.string.remote_green), "green", 184, false));

        addRow(
                button(activity.getString(R.string.remote_yellow), "yellow", 185, false),
                button(activity.getString(R.string.remote_blue), "blue", 186, false),
                button(activity.getString(R.string.remote_search), "search", 84, false),
                button(activity.getString(R.string.remote_settings), "settings", 176, false));

        addNumberPad();
    }

    private void addFreeboxButtons() {
        addRow(
                button(activity.getString(R.string.remote_power), "power", 26, false),
                button(activity.getString(R.string.remote_mute), "mute", 164, false),
                button(activity.getString(R.string.remote_back), "back", 4, false),
                button(activity.getString(R.string.remote_free), "free", 3, false));

        addDpad();

        addRow(
                button(activity.getString(R.string.remote_vol_down), "vol_dec", 25, true),
                button(activity.getString(R.string.remote_vol_up), "vol_inc", 24, true),
                button(activity.getString(R.string.remote_ch_down), "prgm_dec", 167, true),
                button(activity.getString(R.string.remote_ch_up), "prgm_inc", 166, true));

        addRow(
                button(activity.getString(R.string.remote_play_pause), "play", 85, false),
                button(activity.getString(R.string.remote_rewind), "bwd", 89, true),
                button(activity.getString(R.string.remote_fast_forward), "fwd", 90, true),
                button(activity.getString(R.string.remote_record), "rec", 130, false));

        addRow(
                button(activity.getString(R.string.remote_menu), "menu", 82, false),
                button(activity.getString(R.string.remote_info), "info", 165, false),
                button(activity.getString(R.string.remote_red), "red", 183, false),
                button(activity.getString(R.string.remote_green), "green", 184, false));

        addRow(
                button(activity.getString(R.string.remote_yellow), "yellow", 185, false),
                button(activity.getString(R.string.remote_blue), "blue", 186, false),
                button(activity.getString(R.string.remote_search), "search", 84, false),
                button(activity.getString(R.string.remote_settings), "settings", 176, false));

        addNumberPad();

        MaterialButton channelsButton =
                textButton(activity.getString(R.string.remote_channel_list));
        channelsButton.setOnClickListener(view -> showChannelList());
        addRow(channelsButton);
    }

    private void addHidButtons() {
        // Layout follows the remotefreebox-gui reference: power/AV, the
        // numeric keypad, navigation keys around the D-pad, then the volume,
        // channel and transport cluster which includes the mute key.
        addSection(activity.getString(R.string.remote_power));
        addRow(
                button(activity.getString(R.string.remote_power), "power", 26, false),
                button(activity.getString(R.string.remote_av), "av", 0, false),
                button(activity.getString(R.string.remote_free), "free", 3, false));

        addSection(activity.getString(R.string.remote_numbers));
        addNumberPad();

        addSection(activity.getString(R.string.remote_navigation));
        addRow(
                button(activity.getString(R.string.remote_back), "back", 4, false),
                button("▲", "up", 19, true),
                button(activity.getString(R.string.remote_search), "search", 84, false));
        addRow(
                button("◀", "left", 21, true),
                button(activity.getString(R.string.remote_ok), "ok", 23, false),
                button("▶", "right", 22, true));
        addRow(
                button(activity.getString(R.string.remote_menu), "menu", 82, false),
                button("▼", "down", 20, true),
                button(activity.getString(R.string.remote_info), "info", 165, false));

        addSection(activity.getString(R.string.remote_volume_playback));
        addRow(
                button(activity.getString(R.string.remote_vol_up), "vol_inc", 24, true),
                button(activity.getString(R.string.remote_mute), "mute", 164, false),
                button(activity.getString(R.string.remote_ch_up), "prgm_inc", 166, true));
        addRow(
                button(activity.getString(R.string.remote_vol_down), "vol_dec", 25, true),
                button(activity.getString(R.string.remote_record), "rec", 130, false),
                button(activity.getString(R.string.remote_ch_down), "prgm_dec", 167, true));
        addRow(
                button(activity.getString(R.string.remote_rewind), "bwd", 89, true),
                button(activity.getString(R.string.remote_play_pause), "play_pause", 85, false),
                button(activity.getString(R.string.remote_fast_forward), "fwd", 90, true));

        MaterialButton appsButton =
                textButton(activity.getString(R.string.remote_apps));
        appsButton.setOnClickListener(view -> showHidAppsDialog());
        MaterialButton sendTextButton =
                textButton(activity.getString(R.string.remote_send_text));
        sendTextButton.setOnClickListener(view -> showTextDialog());
        addRow(
                button(activity.getString(R.string.remote_stop), "stop", 86, false),
                appsButton,
                sendTextButton);
    }

    private void addDpad() {
        addRow(
                new Space(activity),
                button("▲", "up", 19, true),
                new Space(activity));
        addRow(
                button("◀", "left", 21, true),
                button(activity.getString(R.string.remote_ok), "ok", 23, false),
                button("▶", "right", 22, true));
        addRow(
                new Space(activity),
                button("▼", "down", 20, true),
                new Space(activity));
    }

    private void addNumberPad() {
        addRow(
                button("1", "1", 8, false),
                button("2", "2", 9, false),
                button("3", "3", 10, false));
        addRow(
                button("4", "4", 11, false),
                button("5", "5", 12, false),
                button("6", "6", 13, false));
        addRow(
                button("7", "7", 14, false),
                button("8", "8", 15, false),
                button("9", "9", 16, false));
        addRow(
                new Space(activity),
                button("0", "0", 7, false),
                new Space(activity));
    }

    private View button(String label, String keyName, int keyCode, boolean repeatable) {
        MaterialButton button;
        int icon = iconFor(keyName);
        if (icon != 0) {
            button = MaterialUi.tonalButton(activity, null);
            button.setIconResource(icon);
            button.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
            button.setIconPadding(0);
            button.setIconSize(dp(26));
            button.setIconTint(ColorStateList.valueOf(
                    MaterialUi.color(activity, MaterialUi.COLOR_ON_SECONDARY_CONTAINER)));
            button.setContentDescription(label);
            button.setPadding(0, 0, 0, 0);
            styleButton(button);
        } else {
            button = textButton(label);
        }
        button.setOnTouchListener(new KeyTouchListener(keyName, keyCode, repeatable));
        return button;
    }

    /** Shared geometry so every key and action button has the same footprint. */
    private void styleButton(MaterialButton button) {
        button.setCornerRadius(dp(16));
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setInsetTop(0);
        button.setInsetBottom(0);
    }

    /**
     * Turns touch events on a remote key into key presses.
     *
     * <p>The key is not sent on {@link MotionEvent#ACTION_DOWN}, because that
     * same event starts a scroll in the surrounding {@link ScrollView}. A
     * gesture that moves past the touch slop before the hold delay is treated
     * as a scroll and sends nothing. A gesture held past the delay sends the
     * key and starts the repeat loop; releasing or cancelling it always pairs
     * the key-up.</p>
     */
    private final class KeyTouchListener implements View.OnTouchListener {

        private static final long HOLD_DELAY_MS = 400;
        private static final long REPEAT_INTERVAL_MS = 140;

        private final String keyName;
        private final int keyCode;
        private final boolean repeatable;
        private final int buttonGeneration;
        private final int touchSlop;
        private final Runnable holdRunnable;
        private final Runnable repeatRunnable;

        private View touchView;
        private float downX;
        private float downY;
        private boolean keyDown;
        private boolean scrolling;

        KeyTouchListener(String keyName, int keyCode, boolean repeatable) {
            this.keyName = keyName;
            this.keyCode = keyCode;
            this.repeatable = repeatable;
            this.buttonGeneration = generation;
            this.touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
            this.holdRunnable = this::beginHold;
            this.repeatRunnable = this::sendRepeat;
        }

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cancelPending();
                    touchView = view;
                    downX = event.getRawX();
                    downY = event.getRawY();
                    keyDown = false;
                    scrolling = false;
                    view.setPressed(true);
                    handler.postDelayed(holdRunnable, HOLD_DELAY_MS);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!keyDown && !scrolling && movedBeyondSlop(event)) {
                        scrolling = true;
                        handler.removeCallbacks(holdRunnable);
                        view.setPressed(false);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    cancelPending();
                    view.setPressed(false);
                    if (keyDown) {
                        releaseKey();
                    } else if (!scrolling) {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        sendDown(keyName, keyCode);
                        sendUp(keyName, keyCode);
                        view.performClick();
                    }
                    reset();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    cancelPending();
                    view.setPressed(false);
                    releaseKey();
                    reset();
                    return true;
                default:
                    return false;
            }
        }

        private void beginHold() {
            if (buttonGeneration != generation || scrolling || touchView == null) {
                return;
            }
            keyDown = true;
            touchView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            sendDown(keyName, keyCode);
            if (repeatable) {
                handler.postDelayed(repeatRunnable, REPEAT_INTERVAL_MS);
            }
        }

        private void sendRepeat() {
            if (buttonGeneration != generation || !keyDown) {
                return;
            }
            sendDown(keyName, keyCode);
            handler.postDelayed(repeatRunnable, REPEAT_INTERVAL_MS);
        }

        private boolean movedBeyondSlop(MotionEvent event) {
            float dx = event.getRawX() - downX;
            float dy = event.getRawY() - downY;
            return dx * dx + dy * dy > (float) touchSlop * touchSlop;
        }

        private void releaseKey() {
            if (!keyDown || buttonGeneration != generation) {
                return;
            }
            sendUp(keyName, keyCode);
        }

        private void cancelPending() {
            handler.removeCallbacks(holdRunnable);
            handler.removeCallbacks(repeatRunnable);
        }

        private void reset() {
            keyDown = false;
            scrolling = false;
            touchView = null;
        }
    }

    private int iconFor(String keyName) {
        switch (keyName) {
            case "power":
                return R.drawable.ic_remote_power;
            case "mute":
                return R.drawable.ic_remote_mute;
            case "back":
                return R.drawable.ic_remote_back;
            case "free":
                return R.drawable.ic_remote_free;
            case "menu":
                return R.drawable.ic_remote_menu;
            case "info":
                return R.drawable.ic_remote_info;
            case "search":
                return R.drawable.ic_remote_search;
            case "bwd":
                return R.drawable.ic_remote_rewind;
            case "fwd":
                return R.drawable.ic_remote_forward;
            case "play":
            case "play_pause":
                return R.drawable.ic_remote_play_pause;
            default:
                return 0;
        }
    }

    private MaterialButton textButton(String label) {
        MaterialButton button = MaterialUi.tonalButton(activity, label);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        button.setMaxLines(2);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setPadding(dp(4), 0, dp(4), 0);
        styleButton(button);
        return button;
    }

    private void addSection(String title) {
        TextView label = new TextView(activity);
        label.setText(title.toUpperCase(Locale.ROOT));
        label.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(label,
                com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);
        label.setLetterSpacing(0.08f);
        label.setPadding(dp(4), dp(12), 0, dp(2));
        buttons.addView(label);
    }

    private void addRow(View... views) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(2), 0, dp(2));
        for (View view : views) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, dp(54), 1f);
            params.setMarginStart(dp(2));
            params.setMarginEnd(dp(2));
            row.addView(view, params);
        }
        buttons.addView(row);
    }

    private void sendDown(String keyName, int keyCode) {
        if (type == Device.Type.ANDROID_TV) {
            AtvClient client = atv;
            if (client != null) {
                submit(() -> client.sendKey(keyCode, true));
            }
        } else if (type == Device.Type.FREEBOX_HID) {
            FreeboxHidClient client = hid;
            if (client != null) {
                submit(() -> client.sendKey(keyName));
            }
        } else if (freeboxCode != null && !freeboxCode.isEmpty()) {
            final String targetHost = host;
            final String code = freeboxCode;
            submit(() -> FreeboxClient.sendKey(targetHost, code, keyName, true));
        }
    }

    private void sendUp(String keyName, int keyCode) {
        if (type == Device.Type.ANDROID_TV) {
            AtvClient client = atv;
            if (client != null) {
                submit(() -> client.sendKey(keyCode, false));
            }
        }
        // HID reports are complete presses; they do not need a separate key-up.
    }

    private void showAtvCodeDialog() {
        if (codeDialogShowing || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        codeDialogShowing = true;
        TextInputLayout field = MaterialUi.input(activity,
                activity.getString(R.string.remote_pairing_hint));
        TextInputEditText input = MaterialUi.editText(field);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        input.setGravity(Gravity.CENTER);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);

        codeDialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.pairing_code_title)
                .setMessage(R.string.pairing_code_message)
                .setView(MaterialUi.dialogField(activity, field))
                .setPositiveButton(R.string.connect, (dialog, which) -> {
                    codeDialogShowing = false;
                    String code = input.getText().toString().trim().toUpperCase(Locale.ROOT);
                    AtvClient client = atv;
                    if (client != null) {
                        client.provideCode(code);
                    }
                })
                .setNegativeButton(R.string.cancel, (dialog, which) -> {
                    codeDialogShowing = false;
                    generation++;
                    AtvClient client = atv;
                    atv = null;
                    if (client != null) {
                        client.close();
                    }
                    rebuildButtons();
                    setStatusDetail(activity.getString(R.string.remote_pairing_cancelled));
                })
                .create();
        codeDialog.setOnDismissListener(dialog -> {
            codeDialogShowing = false;
            codeDialog = null;
        });
        codeDialog.show();
    }

    private void showFreeboxCodeDialog(boolean required, int currentGeneration) {
        TextInputLayout field = MaterialUi.input(activity,
                activity.getString(R.string.freebox_code_title));
        TextInputEditText input = MaterialUi.editText(field);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setGravity(Gravity.CENTER);
        if (freeboxCode != null) {
            input.setText(freeboxCode);
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.freebox_code_title)
                .setMessage(R.string.freebox_code_message)
                .setView(MaterialUi.dialogField(activity, field))
                .setPositiveButton(R.string.ok, (d, which) -> {
                    if (currentGeneration != generation) {
                        return;
                    }
                    freeboxCode = input.getText().toString().trim();
                    boolean saved = preferences.putString(freeboxKey(), freeboxCode);
                    setStatusDetail(saved
                            ? activity.getString(R.string.remote_code_saved)
                            : activity.getString(R.string.remote_code_store_failed));
                    loadChannels(currentGeneration);
                })
                .setNegativeButton(R.string.cancel, (d, which) -> {
                    if (required) {
                        setStatusDetail(activity.getString(R.string.remote_code_required_tap));
                    }
                })
                .create();
        dialog.setCancelable(!required);
        freeboxDialog = dialog;
        dialog.setOnDismissListener(d -> freeboxDialog = null);
        dialog.show();
    }

    private void showHidAppsDialog() {
        List<AppCatalog.Entry> entries = AppCatalog.forType(Device.Type.FREEBOX_HID);
        if (entries.isEmpty()) {
            return;
        }
        final String[] labels = new String[entries.size()];
        final String[] keys = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            AppCatalog.Entry entry = entries.get(i);
            labels[i] = activity.getString(entry.labelRes);
            keys[i] = entry.appKey;
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.freebox_apps_title)
                .setItems(labels, (dialog, which) -> sendHidKey(keys[which]))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void sendHidKey(String keyName) {
        FreeboxHidClient client = hid;
        if (client == null) {
            toast(activity.getString(R.string.remote_not_connected));
            return;
        }
        submit(() -> {
            if (!client.sendKey(keyName)) {
                handler.post(() -> toast(
                        activity.getString(R.string.remote_not_connected_short)));
            }
        });
    }

    void showTextDialog() {
        if (type == null) {
            toast(activity.getString(R.string.remote_select_device_first));
            return;
        }
        if (type == Device.Type.FREEBOX) {
            toast(activity.getString(R.string.remote_text_legacy_unavailable));
            return;
        }
        TextInputLayout field = MaterialUi.input(activity, null);
        TextInputEditText input = MaterialUi.editText(field);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint(R.string.send_text_hint);
        input.setGravity(Gravity.CENTER_HORIZONTAL);

        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.send_text_title)
                .setMessage(type == Device.Type.ANDROID_TV
                        ? R.string.send_text_message_atv
                        : R.string.send_text_message)
                .setView(MaterialUi.dialogField(activity, field))
                .setPositiveButton(R.string.send, (dialog, which) -> {
                    String text = input.getText().toString();
                    if (text.isEmpty()) {
                        return;
                    }
                    sendText(text);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /**
     * Sends text to the selected target. The Freebox Player uses its Unicode
     * HID report and Android TV uses the input-method bridge.
     */
    void sendText(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (type == Device.Type.ANDROID_TV) {
            AtvClient client = atv;
            if (client == null || !client.isConnected()) {
                toast(activity.getString(R.string.remote_not_connected));
                return;
            }
            submit(() -> {
                if (!client.sendText(text)) {
                    handler.post(() -> toast(
                            activity.getString(R.string.remote_not_connected_short)));
                }
            });
        } else if (type == Device.Type.FREEBOX_HID) {
            FreeboxHidClient client = hid;
            if (client == null) {
                toast(activity.getString(R.string.remote_not_connected));
                return;
            }
            submit(() -> {
                if (!client.sendText(text)) {
                    handler.post(() -> toast(
                            activity.getString(R.string.remote_not_connected_short)));
                }
            });
        } else if (type == Device.Type.FREEBOX) {
            toast(activity.getString(R.string.remote_text_legacy_unavailable));
        } else {
            toast(activity.getString(R.string.remote_select_device_first));
        }
    }

    /**
     * Launches a Freebox Player app through its vendor app key.
     */
    void launchAppKey(String keyName) {
        if (type != Device.Type.FREEBOX_HID) {
            toast(activity.getString(R.string.remote_app_unavailable));
            return;
        }
        sendHidKey(keyName);
    }

    /**
     * Launches an Android TV app by its deep link.
     */
    void launchAppLink(String link) {
        if (type != Device.Type.ANDROID_TV) {
            toast(activity.getString(R.string.remote_app_links_atv));
            return;
        }
        AtvClient client = atv;
        if (client == null || !client.isConnected()) {
            toast(activity.getString(R.string.remote_not_connected));
            return;
        }
        submit(() -> client.sendAppLink(link));
    }

    /**
     * Sends a complete key press for the Touchpad tab and the app shortcut
     * buttons. {@code keyName} is the Freebox HID/HTTP name, while
     * {@code atvKeyCode} is the Android TV key code.
     */
    void sendKeyPress(String keyName, int atvKeyCode) {
        if (type == Device.Type.ANDROID_TV) {
            AtvClient client = atv;
            if (client == null || !client.isConnected()) {
                toast(activity.getString(R.string.remote_not_connected));
                return;
            }
            submit(() -> {
                client.sendKey(atvKeyCode, true);
                sleep(40);
                client.sendKey(atvKeyCode, false);
            });
        } else if (type == Device.Type.FREEBOX_HID) {
            if (keyName != null) {
                sendHidKey(keyName);
            }
        } else if (type == Device.Type.FREEBOX) {
            if (keyName == null) {
                return;
            }
            if (freeboxCode == null || freeboxCode.isEmpty()) {
                toast(activity.getString(R.string.remote_set_code_first));
                return;
            }
            final String targetHost = host;
            final String code = freeboxCode;
            submit(() -> {
                if (!FreeboxClient.sendKey(targetHost, code, keyName, false)) {
                    handler.post(() -> toast(
                            activity.getString(R.string.remote_key_failed)));
                }
            });
        } else {
            toast(activity.getString(R.string.remote_select_device_first));
        }
    }

    void sendMouseMove(int dx, int dy) {
        if (type != Device.Type.FREEBOX_HID || (dx == 0 && dy == 0)) {
            return;
        }
        FreeboxHidClient client = hid;
        if (client != null) {
            submit(() -> client.sendMouseMove(dx, dy));
        }
    }

    void sendMouseClick() {
        if (type != Device.Type.FREEBOX_HID) {
            return;
        }
        FreeboxHidClient client = hid;
        if (client != null) {
            submit(() -> client.sendMouseClick());
        }
    }

    private void showChannelList() {
        if (channels.isEmpty()) {
            toast(activity.getString(R.string.remote_no_channels));
            if (type == Device.Type.FREEBOX) {
                loadChannels(generation);
            }
            return;
        }
        String[] names = new String[channels.size()];
        int[] ids = new int[channels.size()];
        for (int i = 0; i < channels.size(); i++) {
            names[i] = channels.get(i).name;
            ids[i] = channels.get(i).id;
        }
        final String targetHost = host;
        final String code = freeboxCode;
        new MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.remote_channels))
                .setItems(names, (dialog, which) -> {
                    int channel = ids[which];
                    submit(() -> {
                        if (!FreeboxClient.sendChannel(targetHost, code, channel)) {
                            handler.post(() -> toast(
                                    activity.getString(R.string.remote_change_channel_failed)));
                        }
                    });
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private String freeboxKey() {
        return "freebox_code_" + host;
    }

    private void dismissDialogs() {
        AlertDialog dialog = codeDialog;
        codeDialog = null;
        codeDialogShowing = false;
        if (dialog != null && dialog.isShowing()) {
            try {
                dialog.dismiss();
            } catch (Exception ignored) {
            }
        }
        AlertDialog freebox = freeboxDialog;
        freeboxDialog = null;
        if (freebox != null && freebox.isShowing()) {
            try {
                freebox.dismiss();
            } catch (Exception ignored) {
            }
        }
    }

    private void post(int expectedGeneration, Runnable action) {
        handler.post(() -> {
            if (expectedGeneration == generation
                    && !activity.isFinishing() && !activity.isDestroyed()) {
                action.run();
            }
        });
    }

    private void postDelayed(int expectedGeneration, Runnable action, long delayMs) {
        handler.postDelayed(() -> {
            if (expectedGeneration == generation
                    && !activity.isFinishing() && !activity.isDestroyed()) {
                action.run();
            }
        }, delayMs);
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, activity.getResources().getDisplayMetrics()));
    }

    private static int atvDigitKeyCode(char digit) {
        switch (digit) {
            case '0':
                return 7;
            case '1':
                return 8;
            case '2':
                return 9;
            case '3':
                return 10;
            case '4':
                return 11;
            case '5':
                return 12;
            case '6':
                return 13;
            case '7':
                return 14;
            case '8':
                return 15;
            case '9':
                return 16;
            default:
                return 0;
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private final class ScreenAtvListener implements AtvClient.Listener {
        private final int expectedGeneration;

        ScreenAtvListener(int expectedGeneration) {
            this.expectedGeneration = expectedGeneration;
        }

        @Override
        public void onStatus(String message) {
            post(expectedGeneration, () -> setStatusDetail(message));
        }

        @Override
        public void onPairingCodeRequired() {
            postDelayed(expectedGeneration, RemoteScreen.this::showAtvCodeDialog, 250);
        }

        @Override
        public void onPairingCodeInvalid() {
            post(expectedGeneration, () -> setStatusDetail(
                    activity.getString(R.string.remote_pairing_rejected)));
        }

        @Override
        public void onPaired() {
            post(expectedGeneration, () -> {
                setStatusDetail(activity.getString(R.string.remote_paired_connecting));
                toast(activity.getString(R.string.remote_paired));
            });
        }

        @Override
        public void onConnected() {
            post(expectedGeneration, () -> {
                setConnected(true);
                setStatusDetail(null);
            });
        }

        @Override
        public void onDisconnected(String reason) {
            post(expectedGeneration, () -> {
                setConnected(false);
                setStatusDetail(StatusText.disconnected(activity, reason));
            });
        }

        @Override
        public void onError() {
            // A local/protocol failure is not proof that the TV is unreachable:
            // drop the client state but do not mark the device unreachable.
            post(expectedGeneration, () -> {
                setConnected(false);
                setStatusDetail(activity.getString(R.string.remote_connection_failed));
            });
        }

        @Override
        public void onUnreachable() {
            post(expectedGeneration, RemoteScreen.this::handleConnectionFailure);
        }
    }

    private final class ScreenHidListener implements FreeboxHidClient.Listener {
        private final int expectedGeneration;

        ScreenHidListener(int expectedGeneration) {
            this.expectedGeneration = expectedGeneration;
        }

        @Override
        public void onStatus(String message) {
            post(expectedGeneration, () -> setStatusDetail(message));
        }

        @Override
        public void onReady() {
            post(expectedGeneration, () -> {
                setConnected(true);
                setStatusDetail(null);
            });
        }

        @Override
        public void onPlayerState(boolean open) {
            post(expectedGeneration, () -> {
                setConnected(true);
                setStatusDetail(open ? null : StatusText.waitingForPlayer(activity));
            });
        }

        @Override
        public void onUnreachable() {
            post(expectedGeneration, RemoteScreen.this::handleConnectionFailure);
        }

        @Override
        public void onDisconnected(String reason) {
            post(expectedGeneration, () -> {
                setConnected(false);
                // A null reason is an intentional silent timeout: hide any
                // previous detail instead of repeating the connection state.
                setStatusDetail(reason == null
                        ? null : StatusText.disconnected(activity, reason));
            });
        }
    }
}
