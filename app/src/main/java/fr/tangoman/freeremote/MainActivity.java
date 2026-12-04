package fr.tangoman.freeremote;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.tabs.TabLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Single-activity host for the five top-level tabs.
 *
 * <p>The scanner starts as soon as the app opens. The first device found is
 * opened immediately in the Remote tab, while discovery keeps running in the
 * background. The Devices tab remains available so another device can be
 * selected when the network hosts more than one.</p>
 */
public final class MainActivity extends AppCompatActivity {

    private static final int TAB_SCANNER = 0;
    private static final int TAB_REMOTE = 1;
    private static final int TAB_GUIDE = 2;
    private static final int TAB_APPS = 3;
    private static final int TAB_TOUCHPAD = 4;
    private static final int TAB_OPTIONS = 5;
    private static final int TAB_COUNT = 6;

    private static final int[] TAB_LABELS = {
            R.string.tab_devices,
            R.string.tab_remote,
            R.string.tab_guide,
            R.string.tab_apps,
            R.string.tab_touchpad,
            R.string.tab_options
    };

    private static final int HID_PORT = 24322;
    private static final int ATV_PORT = 6466;
    private static final long RESOLVE_TIMEOUT_MS = 5000;

    private static final String PREF_SCAN_HID = "scan_freebox_player";
    private static final String PREF_SCAN_ATV = "scan_android_tv";
    private static final String PREF_KNOWN_DEVICES = "known_devices";
    static final String PREF_THEME = "theme_mode";
    private static final String STATE_TAB = "selected_tab";
    private static final String STATE_DEVICE_TYPE = "selected_device_type";
    private static final String STATE_DEVICE_NAME = "selected_device_name";
    private static final String STATE_DEVICE_HOST = "selected_device_host";
    private static final String STATE_DEVICE_PORT = "selected_device_port";

    private enum DeviceStatus {
        ONLINE,
        CONNECTED,
        UNREACHABLE
    }

    private final List<Device> devices = new ArrayList<>();
    private final Map<String, DeviceStatus> deviceStatuses = new HashMap<>();
    private final List<NsdManager.DiscoveryListener> discoveryListeners = new ArrayList<>();
    private final List<String> logLines = new ArrayList<>();
    private final ArrayDeque<PendingResolve> resolveQueue = new ArrayDeque<>();
    private final AtomicInteger probedHosts = new AtomicInteger();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final SimpleDateFormat logTime =
            new SimpleDateFormat("HH:mm:ss", Locale.US);
    private final View[] tabViews = new View[TAB_COUNT];

    private NsdManager nsdManager;
    private WifiManager.MulticastLock multicastLock;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback wifiNetworkCallback;
    private boolean scanSkippedForWifi;
    private boolean pendingScanFindsNewDevices;
    private boolean resumed;
    private Device pendingWifiDevice;
    private SecurePrefs preferences;
    private FavoritesStore favoritesStore;
    private RemoteScreen remoteScreen;
    private GuideScreen guideScreen;
    private AppsScreen appsScreen;
    private TouchpadScreen touchpadScreen;
    private OptionsScreen optionsScreen;
    private ArrayAdapter<Device> adapter;
    private ProgressBar spinner;
    private TextView status;
    private TextView logView;
    private ScrollView logScroll;
    private TabLayout tabLayout;
    private boolean selectingTab;
    private ExecutorService subnetExecutor;
    private FrameLayout tabContent;
    private View scannerView;
    private View remoteView;
    private View guideView;
    private View appsView;
    private View touchpadView;
    private View optionsView;
    private Device selectedDevice;
    private int currentTab = TAB_SCANNER;
    private boolean scanHidPort = true;
    private boolean scanAtvPort = true;
    private MaterialButton scanButton;
    private int probeTotal;
    private boolean scanning;
    private boolean autoOpenSuppressed;
    private PendingResolve activeResolve;
    private boolean logFlushScheduled;
    private boolean autoOpenOnFind;
    private int scanGeneration;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        nsdManager = (NsdManager) getSystemService(NSD_SERVICE);
        WifiManager wifi = (WifiManager) getApplicationContext()
                .getSystemService(WIFI_SERVICE);
        if (wifi != null) {
            multicastLock = wifi.createMulticastLock("FreeRemote");
            multicastLock.setReferenceCounted(false);
        }
        preferences = new SecurePrefs(this);
        loadScanSettings();
        applySavedTheme();
        favoritesStore = new FavoritesStore(preferences);
        remoteScreen = new RemoteScreen(this, preferences);
        guideScreen = new GuideScreen(this, preferences, remoteScreen, favoritesStore);
        appsScreen = new AppsScreen(this, remoteScreen);
        touchpadScreen = new TouchpadScreen(this, remoteScreen);
        optionsScreen = new OptionsScreen(this, preferences);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(buildUi());
        registerBackCallback();
        loadRememberedDevices();
        remoteScreen.addConnectionListener(new RemoteScreen.ConnectionListener() {
            @Override
            public void onConnectionChanged(Device device, boolean connected) {
                MainActivity.this.onConnectionChanged(device, connected);
            }

            @Override
            public void onConnectionFailed(Device device) {
                MainActivity.this.onConnectionFailed(device);
            }
        });
        int initialTab = savedInstanceState == null
                ? TAB_SCANNER : savedInstanceState.getInt(STATE_TAB, TAB_SCANNER);
        autoOpenSuppressed = savedInstanceState != null;
        selectTab(initialTab);
        Device restoredDevice = restoreSelectedDevice(savedInstanceState);
        if (restoredDevice != null) {
            connectRestoredDevice(restoredDevice);
        }
        // Always recheck remembered devices. On recreation this also refreshes
        // statuses after a language or theme change changed the activity.
        startScan(false);
        registerWifiCallback();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putInt(STATE_TAB, currentTab);
        if (selectedDevice != null) {
            outState.putString(STATE_DEVICE_TYPE, selectedDevice.type.name());
            outState.putString(STATE_DEVICE_NAME, selectedDevice.name);
            outState.putString(STATE_DEVICE_HOST, selectedDevice.host);
            outState.putInt(STATE_DEVICE_PORT, selectedDevice.port);
        }
        super.onSaveInstanceState(outState);
    }

    private static Device restoreSelectedDevice(Bundle state) {
        if (state == null) {
            return null;
        }
        String typeName = state.getString(STATE_DEVICE_TYPE);
        String host = state.getString(STATE_DEVICE_HOST, "");
        int port = state.getInt(STATE_DEVICE_PORT, 0);
        if (typeName == null || host.isEmpty() || port <= 0) {
            return null;
        }
        Device.Type type;
        try {
            type = Device.Type.valueOf(typeName);
        } catch (IllegalArgumentException e) {
            return null;
        }
        String name = state.getString(STATE_DEVICE_NAME, "");
        if (type == Device.Type.ANDROID_TV) {
            return Device.androidTv(name, host, port);
        }
        if (type == Device.Type.FREEBOX_HID) {
            return Device.freeboxHid(name, host, port);
        }
        return Device.freebox(host, null);
    }

    private void connectRestoredDevice(Device device) {
        selectedDevice = device;
        String key = deviceKey(device);
        int index = -1;
        for (int i = 0; i < devices.size(); i++) {
            if (key.equals(deviceKey(devices.get(i)))) {
                index = i;
                break;
            }
        }
        if (index >= 0) {
            devices.set(index, device);
        } else {
            devices.add(device);
        }
        if (deviceStatuses.get(key) != DeviceStatus.CONNECTED) {
            deviceStatuses.put(key, DeviceStatus.ONLINE);
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        remoteScreen.setDevice(device);
        guideScreen.setDevice(device);
        appsScreen.setDevice(device);
        touchpadScreen.setDevice(device);
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(MaterialUi.color(this, MaterialUi.COLOR_SURFACE));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(),
                    insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),
                    insets.getSystemWindowInsetBottom());
            return insets;
        });

        tabLayout = new TabLayout(this);
        tabLayout.setTabMode(TabLayout.MODE_SCROLLABLE);
        tabLayout.setTabGravity(TabLayout.GRAVITY_CENTER);
        tabLayout.setBackgroundColor(MaterialUi.color(this, MaterialUi.COLOR_SURFACE));
        tabLayout.setSelectedTabIndicatorColor(
                MaterialUi.color(this, MaterialUi.COLOR_PRIMARY));
        tabLayout.setTabTextColors(
                MaterialUi.color(this, MaterialUi.COLOR_ON_SURFACE_VARIANT),
                MaterialUi.color(this, MaterialUi.COLOR_PRIMARY));
        for (int label : TAB_LABELS) {
            tabLayout.addTab(tabLayout.newTab().setText(getString(label)));
        }
        tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                if (!selectingTab) {
                    selectTab(tab.getPosition());
                }
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });
        root.addView(tabLayout, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        tabContent = new FrameLayout(this);
        tabContent.setBackgroundColor(MaterialUi.color(this, MaterialUi.COLOR_SURFACE));

        scannerView = buildScannerUi();
        remoteView = remoteScreen.getView();
        guideView = guideScreen.getView();
        appsView = appsScreen.getView();
        touchpadView = touchpadScreen.getView();
        optionsView = optionsScreen.getView();
        tabViews[TAB_SCANNER] = scannerView;
        tabViews[TAB_REMOTE] = remoteView;
        tabViews[TAB_GUIDE] = guideView;
        tabViews[TAB_APPS] = appsView;
        tabViews[TAB_TOUCHPAD] = touchpadView;
        tabViews[TAB_OPTIONS] = optionsView;
        for (View view : tabViews) {
            tabContent.addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }

        LinearLayout.LayoutParams contentParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(tabContent, contentParams);
        return root;
    }

    private View buildScannerUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(MaterialUi.color(this, MaterialUi.COLOR_SURFACE));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(8), dp(16), dp(8));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        scanButton = MaterialUi.filledButton(this, getString(R.string.scan));
        scanButton.setOnClickListener(view -> {
            if (scanning) {
                stopScan();
            } else {
                startScan(true);
            }
        });
        root.addView(scanButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout portSection = new LinearLayout(this);
        portSection.setOrientation(LinearLayout.VERTICAL);
        portSection.setPadding(0, dp(10), 0, dp(2));

        MaterialCheckBox hidPort = new MaterialCheckBox(this);
        hidPort.setText(R.string.devices_type_freebox_player);
        hidPort.setChecked(scanHidPort);
        MaterialCheckBox atvPort = new MaterialCheckBox(this);
        atvPort.setText(R.string.devices_type_android_tv);
        atvPort.setChecked(scanAtvPort);

        hidPort.setOnCheckedChangeListener((button, checked) -> {
            if (!checked && !atvPort.isChecked()) {
                button.setChecked(true);
                return;
            }
            scanHidPort = checked;
            preferences.putString(PREF_SCAN_HID, Boolean.toString(checked));
        });
        atvPort.setOnCheckedChangeListener((button, checked) -> {
            if (!checked && !hidPort.isChecked()) {
                button.setChecked(true);
                return;
            }
            scanAtvPort = checked;
            preferences.putString(PREF_SCAN_ATV, Boolean.toString(checked));
        });

        LinearLayout portChoices = new LinearLayout(this);
        portChoices.setOrientation(LinearLayout.HORIZONTAL);
        portChoices.addView(hidPort, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        portChoices.addView(atvPort, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        portSection.addView(portChoices);
        root.addView(portSection);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(0, dp(2), 0, dp(6));

        CircularProgressIndicator progress = new CircularProgressIndicator(this);
        progress.setIndeterminate(true);
        progress.setIndicatorSize(dp(20));
        progress.setTrackThickness(dp(2));
        progress.setIndicatorColor(MaterialUi.color(this, MaterialUi.COLOR_PRIMARY));
        progress.setVisibility(View.GONE);
        spinner = progress;
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                dp(22), dp(22));
        progressParams.setMarginEnd(dp(8));
        statusRow.addView(progress, progressParams);

        status = new TextView(this);
        status.setText(R.string.status_ready);
        MaterialUi.textAppearance(status,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        status.setTextColor(MaterialUi.color(this, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        statusRow.addView(status, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        MaterialCheckBox logToggle = new MaterialCheckBox(this);
        logToggle.setText(R.string.devices_show_log);
        logToggle.setChecked(false);
        logToggle.setOnCheckedChangeListener((button, checked) -> {
            logToggle.setText(checked ? R.string.devices_hide_log : R.string.devices_show_log);
            if (logScroll != null) {
                logScroll.setVisibility(checked ? View.VISIBLE : View.GONE);
            }
        });
        LinearLayout.LayoutParams logToggleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        logToggleParams.setMarginStart(dp(8));
        statusRow.addView(logToggle, logToggleParams);
        root.addView(statusRow);

        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        logView.setTextColor(MaterialUi.color(this, MaterialUi.COLOR_ON_SURFACE_VARIANT));

        logScroll = new ScrollView(this);
        logScroll.setBackground(MaterialUi.shape(this,
                MaterialUi.COLOR_SURFACE_CONTAINER_HIGH, 12));
        logScroll.setClipToOutline(true);
        logScroll.setPadding(dp(10), dp(8), dp(10), dp(8));
        logScroll.addView(logView);
        logScroll.setVisibility(View.GONE);

        LinearLayout.LayoutParams logParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(140));
        logParams.setMargins(0, dp(4), 0, dp(8));
        root.addView(logScroll, logParams);

        adapter = new ArrayAdapter<Device>(this, 0, devices) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View view = convertView;
                if (view == null) {
                    view = getLayoutInflater().inflate(
                            R.layout.item_device, parent, false);
                }
                TextView name = view.findViewById(android.R.id.text1);
                TextView address = view.findViewById(android.R.id.text2);
                TextView statusView = view.findViewById(R.id.device_status);
                TextView deleteButton = view.findViewById(R.id.delete_device);
                Device device = getItem(position);
                if (device == null) {
                    name.setText("");
                    address.setText("");
                    statusView.setText("");
                    deleteButton.setVisibility(View.GONE);
                } else {
                    name.setText(deviceDisplayName(device));
                    address.setText(device.host + ":" + device.port);
                    DeviceStatus deviceStatus = statusOf(device);
                    statusView.setText(deviceStatusLabel(deviceStatus));
                    statusView.setTextColor(MaterialUi.color(MainActivity.this,
                            deviceStatus == DeviceStatus.UNREACHABLE
                                    ? R.color.status_disconnected
                                    : R.color.status_connected));
                    boolean unreachable = deviceStatus == DeviceStatus.UNREACHABLE;
                    deleteButton.setVisibility(unreachable ? View.VISIBLE : View.GONE);
                    if (unreachable) {
                        deleteButton.setContentDescription(getString(
                                R.string.devices_delete_content_description,
                                deviceDisplayName(device)));
                        deleteButton.setOnClickListener(v -> deleteDevice(device));
                    }
                }
                return view;
            }
        };
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setDivider(null);
        list.setDividerHeight(dp(6));
        list.setPadding(0, 0, 0, dp(4));
        list.setClipToPadding(false);
        list.setBackgroundColor(Color.TRANSPARENT);
        list.setOnItemClickListener((parent, view, position, id) ->
                openDevice(devices.get(position)));

        TextView noDevices = new TextView(this);
        noDevices.setText(R.string.devices_empty);
        noDevices.setTextColor(
                MaterialUi.color(this, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(noDevices,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        noDevices.setGravity(Gravity.CENTER);
        noDevices.setPadding(dp(24), dp(16), dp(24), dp(16));

        FrameLayout listContainer = new FrameLayout(this);
        listContainer.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        listContainer.addView(noDevices, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        list.setEmptyView(noDevices);
        root.addView(listContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        infoParams.setMargins(0, dp(6), 0, 0);
        root.addView(buildInfoSection(), infoParams);

        return scroll;
    }

    private View buildInfoSection() {
        MaterialCardView card = MaterialUi.card(this);
        card.setContentPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        card.addView(content);

        TextView title = new TextView(this);
        title.setText(R.string.devices_info_title);
        MaterialUi.textAppearance(title,
                com.google.android.material.R.style.TextAppearance_Material3_TitleLarge);
        title.setTextColor(MaterialUi.color(this, MaterialUi.COLOR_ON_SURFACE));
        content.addView(title);

        TextView caption = new TextView(this);
        caption.setText(R.string.devices_info_caption);
        MaterialUi.textAppearance(caption,
                com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        caption.setTextColor(
                MaterialUi.color(this, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        caption.setPadding(0, dp(2), 0, dp(6));
        content.addView(caption);

        addInfoRow(content, getString(R.string.info_license), "MIT", null);
        addInfoRow(content, getString(R.string.info_author), "Matthias Morin (TangoMan75)",
                "https://github.com/TangoMan75");
        addInfoRow(content, getString(R.string.info_contact), "mat@tangoman.io", "mailto:mat@tangoman.io");
        addInfoRow(content, getString(R.string.info_website), "tangoman.io", "https://tangoman.io");
        addInfoRow(content, getString(R.string.info_github), "github.com/TangoMan75/freeremote",
                "https://github.com/TangoMan75/freeremote");
        return card;
    }

    private void addInfoRow(LinearLayout parent, String label, String value,
                            String link) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(3), 0, dp(3));

        TextView name = new TextView(this);
        name.setText(label);
        MaterialUi.textAppearance(name,
                com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);
        name.setTextColor(MaterialUi.color(this, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        name.setSingleLine(true);
        row.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.32f));

        TextView text = new TextView(this);
        text.setText(value);
        MaterialUi.textAppearance(text,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        text.setTextColor(MaterialUi.color(this, link == null
                ? MaterialUi.COLOR_ON_SURFACE : MaterialUi.COLOR_PRIMARY));
        text.setLineSpacing(dp(1), 1f);
        if (link != null) {
            text.setOnClickListener(view -> openLink(link));
        }
        row.addView(text, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.68f));
        parent.addView(row);
    }

    private void openLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.open_link_failed, url),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void selectTab(int tab) {
        if (tab < 0 || tab >= tabViews.length) {
            return;
        }
        currentTab = tab;
        for (int i = 0; i < tabViews.length; i++) {
            tabViews[i].setVisibility(i == tab ? View.VISIBLE : View.GONE);
        }
        if (tabLayout != null && tabLayout.getSelectedTabPosition() != tab) {
            TabLayout.Tab selected = tabLayout.getTabAt(tab);
            if (selected != null) {
                selectingTab = true;
                selected.select();
                selectingTab = false;
            }
        }
        if (tab == TAB_GUIDE) {
            guideScreen.onShown();
        } else {
            guideScreen.onHidden();
        }
    }

    private void clearLog() {
        logLines.clear();
        if (logView != null) {
            logView.setText("");
        }
    }

    private void log(String message) {
        if (logView == null) {
            return;
        }
        logLines.add(logTime.format(new Date()) + "  " + message);
        while (logLines.size() > 400) {
            logLines.remove(0);
        }
        if (logFlushScheduled) {
            return;
        }
        logFlushScheduled = true;
        handler.postDelayed(this::flushLog, 100);
    }

    private void flushLog() {
        logFlushScheduled = false;
        if (logView == null) {
            return;
        }
        boolean atBottom = logScroll == null || !logScroll.canScrollVertically(1);
        logView.setText(TextUtils.join("\n", logLines));
        if (atBottom && logScroll != null) {
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private boolean isWifiConnected() {
        ConnectivityManager manager =
                (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (manager == null) {
            return false;
        }
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            if (capabilities != null
                    && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return true;
            }
        }
        return false;
    }

    private void showWifiWarning() {
        if (spinner != null) {
            spinner.setVisibility(View.GONE);
        }
        if (status != null) {
            status.setText(R.string.wifi_required_message);
        }
        log(getString(R.string.log_scan_not_started));
        Toast.makeText(this, R.string.wifi_required, Toast.LENGTH_LONG).show();
    }

    /**
     * Watches for a Wi-Fi network so the scan skipped at launch, and any device
     * tap made while offline, can run as soon as the network is usable.
     */
    private void registerWifiCallback() {
        ConnectivityManager manager =
                (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (manager == null) {
            log(getString(R.string.log_wifi_watch_failed, "no service"));
            return;
        }
        connectivityManager = manager;
        wifiNetworkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                handler.post(MainActivity.this::onWifiAvailable);
            }

            @Override
            public void onCapabilitiesChanged(Network network,
                                              NetworkCapabilities capabilities) {
                if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        && capabilities.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) {
                    handler.post(MainActivity.this::onWifiAvailable);
                }
            }

            @Override
            public void onLost(Network network) {
                handler.post(() -> {
                    if (!isWifiConnected()) {
                        scanSkippedForWifi = true;
                        pendingScanFindsNewDevices = false;
                    }
                });
            }
        };
        NetworkRequest request = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build();
        try {
            manager.registerNetworkCallback(request, wifiNetworkCallback);
        } catch (Exception e) {
            connectivityManager = null;
            wifiNetworkCallback = null;
            log(getString(R.string.log_wifi_watch_failed,
                    e.getMessage() == null ? e.getClass().getSimpleName()
                            : e.getMessage()));
        }
    }

    private void unregisterWifiCallback() {
        if (connectivityManager == null || wifiNetworkCallback == null) {
            return;
        }
        try {
            connectivityManager.unregisterNetworkCallback(wifiNetworkCallback);
        } catch (Exception ignored) {
            // The process may already have released the callback.
        }
        connectivityManager = null;
        wifiNetworkCallback = null;
    }

    private void onWifiAvailable() {
        if (!resumed || isFinishing() || isDestroyed()) {
            return;
        }
        if (pendingWifiDevice != null) {
            Device pending = pendingWifiDevice;
            pendingWifiDevice = null;
            // The explicit tap wins over an automatic scan.
            scanSkippedForWifi = false;
            pendingScanFindsNewDevices = false;
            Device listed = findListedDevice(pending);
            if (listed != null) {
                openDevice(listed);
            }
            return;
        }
        if (scanSkippedForWifi && !scanning) {
            boolean findNewDevices = pendingScanFindsNewDevices;
            scanSkippedForWifi = false;
            pendingScanFindsNewDevices = false;
            startScan(findNewDevices);
        }
    }

    private Device findListedDevice(Device device) {
        if (device == null) {
            return null;
        }
        String key = deviceKey(device);
        for (Device current : devices) {
            if (key.equals(deviceKey(current))) {
                return current;
            }
        }
        return null;
    }

    private void loadScanSettings() {
        scanHidPort = !"false".equals(preferences.getString(PREF_SCAN_HID, "true"));
        scanAtvPort = !"false".equals(preferences.getString(PREF_SCAN_ATV, "true"));
        if (!scanHidPort && !scanAtvPort) {
            scanHidPort = true;
            scanAtvPort = true;
        }
    }

    private void applySavedTheme() {
        String mode = preferences.getString(PREF_THEME, "system");
        int nightMode;
        if ("light".equals(mode)) {
            nightMode = AppCompatDelegate.MODE_NIGHT_NO;
        } else if ("dark".equals(mode)) {
            nightMode = AppCompatDelegate.MODE_NIGHT_YES;
        } else {
            int current = AppCompatDelegate.getDefaultNightMode();
            if (current == AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                    || current == AppCompatDelegate.MODE_NIGHT_UNSPECIFIED) {
                return;
            }
            nightMode = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
        if (AppCompatDelegate.getDefaultNightMode() != nightMode) {
            AppCompatDelegate.setDefaultNightMode(nightMode);
        }
    }

    private void startScan(boolean findNewDevices) {
        if (scanning) {
            return;
        }
        boolean suppressAutoOpen = autoOpenSuppressed;
        autoOpenSuppressed = false;
        if (!isWifiConnected()) {
            scanSkippedForWifi = true;
            pendingScanFindsNewDevices = findNewDevices;
            showWifiWarning();
            return;
        }
        scanSkippedForWifi = false;
        pendingScanFindsNewDevices = false;
        scanning = true;
        if (scanButton != null) {
            scanButton.setText(R.string.abort_scan);
        }
        scanGeneration++;
        resetDeviceStatuses();
        adapter.notifyDataSetChanged();
        clearLog();
        spinner.setVisibility(View.VISIBLE);
        status.setText(R.string.status_scanning);

        autoOpenOnFind = selectedDevice == null && !suppressAutoOpen;
        final int generation = scanGeneration;
        log(findNewDevices
                ? getString(R.string.log_find_started)
                : getString(R.string.log_checking_remembered));
        LocalNetwork local = findLocalNetwork();
        if (local == null) {
            log(getString(R.string.log_no_wifi_ipv4));
        } else {
            log(getString(R.string.log_phone, local.address.getHostAddress(),
                    local.prefix, local.interfaceName));
        }

        if (findNewDevices) {
            startNetworkDiscovery(local, generation);
        } else {
            checkRememberedDevices(local, generation);
        }
    }

    private void checkRememberedDevices(LocalNetwork local, int generation) {
        final List<SavedDevice> saved = loadSavedDevices();
        boolean hasSelectedDevice = false;
        for (SavedDevice savedDevice : saved) {
            if (isScanTypeSelected(savedDevice.type)) {
                hasSelectedDevice = true;
                break;
            }
        }
        if (!hasSelectedDevice) {
            startNetworkDiscovery(local, generation);
            return;
        }
        executor.execute(() -> {
            List<Device> online = new ArrayList<>();
            for (SavedDevice savedDevice : saved) {
                if (!isScanTypeSelected(savedDevice.type)) {
                    continue;
                }
                Device device = probeSavedDevice(savedDevice);
                if (device != null) {
                    online.add(device);
                }
            }
            handler.post(() -> {
                if (!scanning || generation != scanGeneration) {
                    return;
                }
                for (SavedDevice savedDevice : saved) {
                    if (!isScanTypeSelected(savedDevice.type)) {
                        continue;
                    }
                    Device known = deviceFromSaved(savedDevice);
                    if (known == null || isOnline(known, online)) {
                        continue;
                    }
                    String knownKey = deviceKey(known);
                    if (deviceStatuses.get(knownKey) != DeviceStatus.CONNECTED) {
                        deviceStatuses.put(knownKey, DeviceStatus.UNREACHABLE);
                    }
                }
                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
                if (online.isEmpty()) {
                    log(getString(R.string.log_no_remembered_online));
                    startNetworkDiscovery(local, generation);
                    return;
                }
                for (Device device : online) {
                    log(getString(R.string.log_known_online,
                            device.host, device.port));
                    addDevice(device);
                }
                log(getString(R.string.log_known_skip));
                stopScan();
            });
        });
    }

    private void startNetworkDiscovery(LocalNetwork local, int generation) {
        acquireMulticastLock();
        if (scanHidPort) {
            startNsd("_hid._udp.", Device.Type.FREEBOX_HID);
        }
        if (scanAtvPort) {
            handler.postDelayed(() -> {
                if (scanning && generation == scanGeneration) {
                    startNsd("_androidtvremote2._tcp.", Device.Type.ANDROID_TV);
                }
            }, 300);
            handler.postDelayed(() -> {
                if (scanning && generation == scanGeneration) {
                    startNsd("_androidtvremote._tcp.", Device.Type.ANDROID_TV);
                }
            }, 600);
        }

        startSubnetProbe(local, generation);

        if (scanHidPort) {
            executor.execute(() -> {
                for (String host : new String[]{"hd1.freebox.fr", "hd2.freebox.fr"}) {
                    handler.post(() -> {
                        if (scanning && generation == scanGeneration) {
                            log(getString(R.string.log_http_probe, host));
                        }
                    });
                    FreeboxClient.FreeboxDevice freebox = FreeboxClient.probe(host);
                    handler.post(() -> {
                        if (!scanning || generation != scanGeneration) {
                            return;
                        }
                        if (freebox == null) {
                            log(getString(R.string.log_http_none, host));
                        } else {
                            log(getString(R.string.log_http_freebox, host,
                                    freebox.host, freebox.channels.size()));
                            addDevice(Device.freebox(freebox.host, freebox.channels));
                        }
                    });
                }
            });
        }

        handler.postDelayed(() -> {
            if (scanning && generation == scanGeneration) {
                stopScan();
            }
        }, 9000);
    }

    private boolean isScanTypeSelected(Device.Type type) {
        if (type == Device.Type.ANDROID_TV) {
            return scanAtvPort;
        }
        return scanHidPort;
    }

    private Device probeSavedDevice(SavedDevice saved) {
        try {
            InetAddress address = InetAddress.getByName(saved.host);
            if (saved.type == Device.Type.ANDROID_TV) {
                return probeTcp(address, saved.port, 350)
                        ? Device.androidTv(savedName(saved), saved.host, saved.port)
                        : null;
            }
            if (saved.type == Device.Type.FREEBOX_HID) {
                return probeHid(address, saved.port, 350)
                        ? Device.freeboxHid(savedName(saved), saved.host, saved.port)
                        : null;
            }
            if (!probeTcp(address, saved.port, 350)) {
                return null;
            }
            FreeboxClient.FreeboxDevice freebox = FreeboxClient.probe(saved.host);
            return freebox == null
                    ? null : Device.freebox(freebox.host, freebox.channels);
        } catch (Exception ignored) {
            return null;
        }
    }

    private String savedName(SavedDevice saved) {
        if (saved.name != null && !saved.name.trim().isEmpty()) {
            return saved.name;
        }
        return saved.type == Device.Type.ANDROID_TV
                ? getString(R.string.devices_type_android_tv) + " (" + saved.host + ")"
                : getString(R.string.devices_type_freebox_player) + " (" + saved.host + ")";
    }

    private List<SavedDevice> loadSavedDevices() {
        List<SavedDevice> result = new ArrayList<>();
        String raw = preferences.getString(PREF_KNOWN_DEVICES, "");
        if (raw == null || raw.isEmpty()) {
            return result;
        }
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) {
                    continue;
                }
                Device.Type type;
                try {
                    type = Device.Type.valueOf(object.optString("type"));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                String host = object.optString("host", "");
                int port = object.optInt("port", -1);
                if (host.isEmpty() || port <= 0) {
                    continue;
                }
                result.add(new SavedDevice(type, object.optString("name", ""),
                        host, port));
            }
        } catch (Exception ignored) {
            // Corrupt or old preference data is treated as an empty cache.
        }
        return result;
    }

    private void saveDetectedDevices() {
        JSONArray array = new JSONArray();
        for (Device device : devices) {
            JSONObject object = new JSONObject();
            try {
                object.put("type", device.type.name());
                object.put("name", device.name);
                object.put("host", device.host);
                object.put("port", device.port);
                array.put(object);
            } catch (Exception ignored) {
                // Skip a device that cannot be serialized.
            }
        }
        preferences.putString(PREF_KNOWN_DEVICES, array.toString());
    }

    private void startSubnetProbe(LocalNetwork local, int generation) {
        if (local == null) {
            log(getString(R.string.log_ip_scan_skipped_wifi));
            return;
        }

        final List<Integer> ports = new ArrayList<>();
        if (scanHidPort) {
            ports.add(HID_PORT);
        }
        if (scanAtvPort) {
            ports.add(ATV_PORT);
        }
        if (ports.isEmpty()) {
            log(getString(R.string.log_ip_scan_skipped_type));
            return;
        }
        int prefix = local.prefix;
        long size = prefix >= 31 ? 1L : (1L << (32 - prefix));
        if (size > 1024) {
            prefix = 22;
            size = 1024;
        }
        int ip = ipv4ToInt(local.address);
        int mask = prefix == 0 ? 0 : (int) (0xffffffffL << (32 - prefix));
        int base = ip & mask;
        long network = base & 0xffffffffL;
        long self = ip & 0xffffffffL;

        List<InetAddress> targets = new ArrayList<>();
        if (prefix == 31) {
            // Both addresses in a /31 are usable; probe the peer, not ourselves.
            long peer = network ^ 1L;
            if (peer != self) {
                targets.add(intToAddress((int) peer));
            }
        } else if (prefix >= 32) {
            // A /32 has no peer.
        } else {
            for (long value = network + 1; value < network + size - 1; value++) {
                if (value != self) {
                    targets.add(intToAddress((int) value));
                }
            }
        }
        if (targets.isEmpty()) {
            log(getString(R.string.log_ip_scan_skipped_addr));
            return;
        }

        probeTotal = targets.size() * ports.size();
        probedHosts.set(0);
        subnetExecutor = Executors.newFixedThreadPool(24);
        StringBuilder portList = new StringBuilder();
        for (int port : ports) {
            if (portList.length() > 0) {
                portList.append(" + ");
            }
            portList.append(port == ATV_PORT ? "TCP/" : "UDP/").append(port);
        }
        log(getString(R.string.log_ip_scan,
                targets.get(0).getHostAddress(),
                targets.get(targets.size() - 1).getHostAddress(),
                portList.toString(), probeTotal));

        for (InetAddress target : targets) {
            for (int portValue : ports) {
                final int port = portValue;
                final boolean androidTvScan = port == ATV_PORT;
                subnetExecutor.execute(() -> {
                    boolean found = androidTvScan
                            ? probeTcp(target, port, 350)
                            : probeHid(target, port, 350);
                    handler.post(() -> {
                        if (!scanning || generation != scanGeneration) {
                            return;
                        }
                        int done = probedHosts.incrementAndGet();
                        String address = target.getHostAddress();
                        String type = androidTvScan ? "Android TV" : "HID";
                        if (found) {
                            log(getString(R.string.log_probe_responder,
                                    address, port, type));
                            String name = (androidTvScan
                                    ? getString(R.string.devices_type_android_tv)
                                    : getString(R.string.devices_type_freebox_player))
                                    + " (" + address + ")";
                            addDevice(androidTvScan
                                    ? Device.androidTv(name, address, port)
                                    : Device.freeboxHid(name, address, port));
                        } else {
                            log(getString(R.string.log_probe_no_answer,
                                    address, port));
                        }
                        if (found || done == probeTotal || done % 8 == 0) {
                            status.setText(getString(R.string.devices_scan_progress,
                                    done, probeTotal, onlineDeviceCount()));
                        }
                    });
                });
            }
        }
        subnetExecutor.shutdown();
    }

    private static boolean probeHid(InetAddress address, int port, int timeoutMs) {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.connect(address, port);
            socket.setSoTimeout(timeoutMs);

            byte[] request = new byte[12];
            request[0] = 0x02; // RUDP connection request
            request[1] = 0x01; // reliable
            int sequence = (int) (System.nanoTime() & 0xffff);
            request[4] = (byte) (sequence >> 8);
            request[5] = (byte) sequence;
            socket.send(new DatagramPacket(request, request.length));

            byte[] response = new byte[128];
            DatagramPacket packet = new DatagramPacket(response, response.length);
            socket.receive(packet);
            return packet.getLength() >= 8 && (response[0] & 0xff) == 0x03;
        } catch (Exception e) {
            return false;
        } finally {
            if (socket != null) {
                socket.close();
            }
        }
    }

    private static boolean probeTcp(InetAddress address, int port, int timeoutMs) {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(address, port), timeoutMs);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
    }

    private LocalNetwork findLocalNetwork() {
        ConnectivityManager manager =
                (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (manager == null) {
            return null;
        }
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            if (capabilities == null
                    || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                continue;
            }
            LinkProperties properties = manager.getLinkProperties(network);
            if (properties == null) {
                continue;
            }
            for (LinkAddress link : properties.getLinkAddresses()) {
                InetAddress address = link.getAddress();
                if (address instanceof Inet4Address
                        && !address.isLoopbackAddress()
                        && !address.isLinkLocalAddress()) {
                    return new LocalNetwork((Inet4Address) address,
                            link.getPrefixLength(), properties.getInterfaceName());
                }
            }
        }
        return null;
    }

    private static int ipv4ToInt(Inet4Address address) {
        byte[] bytes = address.getAddress();
        return ((bytes[0] & 0xff) << 24)
                | ((bytes[1] & 0xff) << 16)
                | ((bytes[2] & 0xff) << 8)
                | (bytes[3] & 0xff);
    }

    private static InetAddress intToAddress(int value) {
        byte[] bytes = new byte[]{
                (byte) (value >> 24),
                (byte) (value >> 16),
                (byte) (value >> 8),
                (byte) value
        };
        try {
            return InetAddress.getByAddress(bytes);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void acquireMulticastLock() {
        if (multicastLock == null || multicastLock.isHeld()) {
            return;
        }
        try {
            multicastLock.acquire();
        } catch (Exception ignored) {
            // Discovery can still work without the lock on some devices.
        }
    }

    private void releaseMulticastLock() {
        if (multicastLock == null || !multicastLock.isHeld()) {
            return;
        }
        try {
            multicastLock.release();
        } catch (Exception ignored) {
        }
    }

    private void startNsd(String serviceType, Device.Type deviceType) {
        if (!scanning) {
            return;
        }
        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override
            public void onDiscoveryStarted(String registeredServiceType) {
                handler.post(() -> {
                    if (scanning) {
                        log(getString(R.string.log_mdns_browsing,
                                registeredServiceType));
                    }
                });
            }

            @Override
            public void onServiceFound(NsdServiceInfo serviceInfo) {
                enqueueResolve(serviceInfo, deviceType);
            }

            @Override
            public void onServiceLost(NsdServiceInfo serviceInfo) {
                // Keep the entry until the next scan; the device may be temporarily busy.
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
                // Nothing to do.
            }

            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                handler.post(() -> {
                    if (scanning) {
                        log(getString(R.string.log_mdns_start_failed,
                                serviceType, errorCode));
                    }
                });
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
                // Nothing to do.
            }
        };
        discoveryListeners.add(listener);
        try {
            nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (Exception e) {
            log(getString(R.string.log_mdns_unavailable, serviceType,
                    e.getMessage()));
        }
    }

    private void enqueueResolve(NsdServiceInfo serviceInfo, Device.Type deviceType) {
        handler.post(() -> {
            if (!scanning) {
                return;
            }
            String name = serviceInfo.getServiceName();
            log(getString(R.string.log_mdns_found, name, deviceType.name()));
            synchronized (resolveQueue) {
                for (PendingResolve queued : resolveQueue) {
                    if (queued.matches(serviceInfo, deviceType)) {
                        return;
                    }
                }
                resolveQueue.add(new PendingResolve(
                        serviceInfo, deviceType, scanGeneration));
            }
            resolveNext();
        });
    }

    private void resolveNext() {
        PendingResolve pending;
        synchronized (resolveQueue) {
            if (activeResolve != null || resolveQueue.isEmpty()) {
                return;
            }
            pending = resolveQueue.poll();
            activeResolve = pending;
        }
        try {
            nsdManager.resolveService(pending.serviceInfo,
                    new NsdManager.ResolveListener() {
                        @Override
                        public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) {
                            finishResolve(pending, null, errorCode);
                        }

                        @Override
                        public void onServiceResolved(NsdServiceInfo serviceInfo) {
                            finishResolve(pending, serviceInfo, 0);
                        }
                    });
            handler.postDelayed(() -> {
                synchronized (resolveQueue) {
                    if (activeResolve != pending) {
                        return;
                    }
                    activeResolve = null;
                }
                log(getString(R.string.log_mdns_timeout,
                        pending.serviceInfo.getServiceName()));
                resolveNext();
            }, RESOLVE_TIMEOUT_MS);
        } catch (Exception e) {
            synchronized (resolveQueue) {
                if (activeResolve == pending) {
                    activeResolve = null;
                }
            }
            resolveNext();
        }
    }

    private void finishResolve(PendingResolve pending, NsdServiceInfo resolved,
                               int errorCode) {
        handler.post(() -> {
            boolean current;
            synchronized (resolveQueue) {
                current = activeResolve == pending;
                if (current) {
                    activeResolve = null;
                }
            }
            if (!current) {
                return;
            }
            if (pending.generation != scanGeneration) {
                resolveNext();
                return;
            }
            String serviceName = pending.serviceInfo.getServiceName();
            if (resolved == null) {
                log(getString(R.string.log_mdns_resolve_failed,
                        serviceName, errorCode));
            } else {
                String host = preferredHost(resolved);
                if (host == null) {
                    log(getString(R.string.log_mdns_no_address, serviceName));
                } else {
                    String name = cleanServiceName(serviceName,
                            pending.type == Device.Type.FREEBOX_HID
                                    ? getString(R.string.devices_type_freebox_player)
                                    : getString(R.string.devices_type_android_tv));
                    log(getString(R.string.log_mdns_resolved, name, host,
                            resolved.getPort()));
                    Device device = pending.type == Device.Type.FREEBOX_HID
                            ? Device.freeboxHid(name, host, resolved.getPort())
                            : Device.androidTv(name, host, resolved.getPort());
                    addDevice(device);
                }
            }
            resolveNext();
        });
    }

    private static String preferredHost(NsdServiceInfo info) {
        if (info == null) {
            return null;
        }
        if (Build.VERSION.SDK_INT >= 34) {
            List<InetAddress> addresses = info.getHostAddresses();
            if (addresses != null) {
                for (InetAddress address : addresses) {
                    if (address instanceof Inet4Address) {
                        return address.getHostAddress();
                    }
                }
                for (InetAddress address : addresses) {
                    if (address != null) {
                        return address.getHostAddress();
                    }
                }
            }
        }
        InetAddress host = info.getHost();
        return host == null ? null : host.getHostAddress();
    }

    private static String cleanServiceName(String name, String fallback) {
        if (name == null || name.isEmpty()) {
            return fallback;
        }
        for (String suffix : new String[]{
                "._hid._udp.local.", "._hid._udp.local", "._hid._udp.",
                ".local."}) {
            if (name.endsWith(suffix)) {
                String cleaned = name.substring(0, name.length() - suffix.length());
                return cleaned.isEmpty() ? fallback : cleaned;
            }
        }
        return name;
    }

    private void stopScan() {
        if (!scanning) {
            return;
        }
        scanning = false;
        if (scanButton != null) {
            scanButton.setText(R.string.scan);
        }
        scanGeneration++;
        for (NsdManager.DiscoveryListener listener : discoveryListeners) {
            try {
                nsdManager.stopServiceDiscovery(listener);
            } catch (Exception ignored) {
            }
        }
        discoveryListeners.clear();
        synchronized (resolveQueue) {
            resolveQueue.clear();
        }
        if (subnetExecutor != null) {
            subnetExecutor.shutdownNow();
            subnetExecutor = null;
        }
        releaseMulticastLock();
        spinner.setVisibility(View.GONE);
        if (!devices.isEmpty()) {
            saveDetectedDevices();
        }
        int online = onlineDeviceCount();
        String summary = online == 0
                ? getString(R.string.devices_none_online)
                : getString(R.string.devices_found_count, online);
        status.setText(summary);
        log(getString(R.string.log_scan_finished, online));
    }

    private String deviceDisplayName(Device device) {
        String name = device.name == null ? "" : device.name.trim();
        if (device.host != null) {
            String suffix = " (" + device.host + ")";
            if (name.endsWith(suffix)) {
                name = name.substring(0, name.length() - suffix.length()).trim();
            }
        }
        if (!name.isEmpty()) {
            return name;
        }
        if (device.type == Device.Type.ANDROID_TV) {
            return getString(R.string.devices_type_android_tv);
        }
        if (device.type == Device.Type.FREEBOX_HID) {
            return getString(R.string.devices_type_freebox_player);
        }
        return getString(R.string.devices_type_freebox);
    }

    private static String deviceKey(Device device) {
        return device.type.name() + "|" + device.host + "|" + device.port;
    }

    private static boolean isOnline(Device device, List<Device> online) {
        String key = deviceKey(device);
        for (Device candidate : online) {
            if (key.equals(deviceKey(candidate))) {
                return true;
            }
        }
        return false;
    }

    private DeviceStatus statusOf(Device device) {
        DeviceStatus status = deviceStatuses.get(deviceKey(device));
        return status == null ? DeviceStatus.UNREACHABLE : status;
    }

    private String deviceStatusLabel(DeviceStatus status) {
        if (status == DeviceStatus.CONNECTED) {
            return getString(R.string.devices_status_connected);
        }
        if (status == DeviceStatus.ONLINE) {
            return getString(R.string.devices_status_online);
        }
        return getString(R.string.devices_status_unreachable);
    }

    private int onlineDeviceCount() {
        int count = 0;
        for (Device device : devices) {
            DeviceStatus status = statusOf(device);
            if (status == DeviceStatus.ONLINE || status == DeviceStatus.CONNECTED) {
                count++;
            }
        }
        return count;
    }

    private void resetDeviceStatuses() {
        for (Device device : devices) {
            boolean connected = selectedDevice != null
                    && remoteScreen != null
                    && remoteScreen.isConnected()
                    && deviceKey(device).equals(deviceKey(selectedDevice));
            deviceStatuses.put(deviceKey(device),
                    connected ? DeviceStatus.CONNECTED : DeviceStatus.UNREACHABLE);
        }
    }

    private void loadRememberedDevices() {
        List<SavedDevice> saved = loadSavedDevices();
        devices.clear();
        deviceStatuses.clear();
        for (SavedDevice savedDevice : saved) {
            Device device = deviceFromSaved(savedDevice);
            if (device == null) {
                continue;
            }
            devices.add(device);
            deviceStatuses.put(deviceKey(device), DeviceStatus.UNREACHABLE);
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    private Device deviceFromSaved(SavedDevice saved) {
        if (saved.type == Device.Type.ANDROID_TV) {
            return Device.androidTv(savedName(saved), saved.host, saved.port);
        }
        if (saved.type == Device.Type.FREEBOX_HID) {
            return Device.freeboxHid(savedName(saved), saved.host, saved.port);
        }
        return Device.freebox(saved.host, null);
    }

    private void onConnectionChanged(Device device, boolean connected) {
        if (device == null) {
            return;
        }
        String key = deviceKey(device);
        boolean changed = false;
        if (connected) {
            for (Device current : devices) {
                String currentKey = deviceKey(current);
                DeviceStatus status = statusOf(current);
                if (currentKey.equals(key)) {
                    if (status != DeviceStatus.CONNECTED) {
                        deviceStatuses.put(currentKey, DeviceStatus.CONNECTED);
                        changed = true;
                    }
                } else if (status == DeviceStatus.CONNECTED) {
                    deviceStatuses.put(currentKey, DeviceStatus.ONLINE);
                    changed = true;
                }
            }
        } else if (deviceStatuses.get(key) == DeviceStatus.CONNECTED) {
            deviceStatuses.put(key, DeviceStatus.ONLINE);
            changed = true;
        }
        if (changed && adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    /**
     * An error drops the connection on the Remote tab and moves the label to
     * the Devices tab, where the device is shown as unreachable.
     */
    private void onConnectionFailed(Device device) {
        if (device == null) {
            return;
        }
        if (!isWifiConnected() && findListedDevice(device) != null) {
            // The tap happened before Wi-Fi was usable; retry once the network
            // comes back instead of leaving the device unreachable.
            pendingWifiDevice = device;
        }
        String key = deviceKey(device);
        if (deviceStatuses.get(key) == DeviceStatus.UNREACHABLE) {
            return;
        }
        deviceStatuses.put(key, DeviceStatus.UNREACHABLE);
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    private void deleteDevice(Device device) {
        if (statusOf(device) != DeviceStatus.UNREACHABLE) {
            return;
        }
        String key = deviceKey(device);
        if (pendingWifiDevice != null
                && key.equals(deviceKey(pendingWifiDevice))) {
            pendingWifiDevice = null;
        }
        for (int i = devices.size() - 1; i >= 0; i--) {
            if (key.equals(deviceKey(devices.get(i)))) {
                devices.remove(i);
            }
        }
        deviceStatuses.remove(key);
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        saveDetectedDevices();
        log(getString(R.string.log_removed, deviceDisplayName(device)));
    }

    private void addDevice(Device device) {
        String key = deviceKey(device);
        DeviceStatus current = deviceStatuses.get(key);
        int index = -1;
        for (int i = 0; i < devices.size(); i++) {
            if (key.equals(deviceKey(devices.get(i)))) {
                index = i;
                break;
            }
        }
        if (index >= 0) {
            devices.set(index, device);
        } else {
            devices.add(device);
        }
        if (current != DeviceStatus.CONNECTED) {
            deviceStatuses.put(key, DeviceStatus.ONLINE);
        }
        adapter.notifyDataSetChanged();
        if (autoOpenOnFind) {
            autoOpenOnFind = false;
            openDevice(device);
        }
    }

    private void openDevice(Device device) {
        // Tapping a saved device forces a connection to that device, even when
        // it is already the active target. The force flag makes setDevice
        // reconnect in place instead of treating the tap as a no-op.
        pendingWifiDevice = null;
        selectedDevice = device;
        autoOpenOnFind = false;
        remoteScreen.setDevice(device, true);
        guideScreen.setDevice(device);
        appsScreen.setDevice(device);
        touchpadScreen.setDevice(device);
        selectTab(TAB_REMOTE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (currentTab == TAB_GUIDE) {
            guideScreen.onShown();
        }
        // Covers the user enabling Wi-Fi in the system settings and coming
        // back, even if the network callback fired while the app was paused.
        if (isWifiConnected()) {
            onWifiAvailable();
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        guideScreen.onHidden();
        super.onPause();
    }

    private void handleBackNavigation() {
        if (currentTab == TAB_GUIDE && guideScreen.handleBack()) {
            return;
        }
        if (currentTab != TAB_SCANNER) {
            selectTab(TAB_SCANNER);
            return;
        }
        finish();
    }

    private void registerBackCallback() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleBackNavigation();
            }
        });
    }

    @Override
    protected void onDestroy() {
        unregisterWifiCallback();
        stopScan();
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        if (remoteScreen != null) {
            remoteScreen.close();
        }
        if (guideScreen != null) {
            guideScreen.close();
        }
        if (appsScreen != null) {
            appsScreen.close();
        }
        if (touchpadScreen != null) {
            touchpadScreen.close();
        }
        if (optionsScreen != null) {
            optionsScreen.close();
        }
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private static final class LocalNetwork {
        final Inet4Address address;
        final int prefix;
        final String interfaceName;

        LocalNetwork(Inet4Address address, int prefix, String interfaceName) {
            this.address = address;
            this.prefix = prefix;
            this.interfaceName = interfaceName;
        }
    }

    private static final class SavedDevice {
        final Device.Type type;
        final String name;
        final String host;
        final int port;

        SavedDevice(Device.Type type, String name, String host, int port) {
            this.type = type;
            this.name = name;
            this.host = host;
            this.port = port;
        }
    }

    private static final class PendingResolve {
        final NsdServiceInfo serviceInfo;
        final Device.Type type;
        final int generation;

        PendingResolve(NsdServiceInfo serviceInfo, Device.Type type, int generation) {
            this.serviceInfo = serviceInfo;
            this.type = type;
            this.generation = generation;
        }

        boolean matches(NsdServiceInfo other, Device.Type otherType) {
            return type == otherType
                    && serviceInfo.getServiceName() != null
                    && serviceInfo.getServiceName().equals(other.getServiceName());
        }
    }
}
