package fr.tangoman.freeremote;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.widget.TextViewCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * TV guide tab.
 *
 * <p>The channel list shows the current programme per channel. Tapping a
 * channel opens a detail view with the complete programme information and a
 * large tune button. The detail view is closed with the back button, which
 * restores the list and its selected row.</p>
 */
final class GuideScreen {

    private static final int SORT_NONE = 0;
    private static final int SORT_SHOW = 1;
    private static final int SORT_CHANNEL_NAME = 2;
    private static final int SORT_CHANNEL_NUMBER = 3;

    private static final long AUTH_TIMEOUT_MS = 120000;
    private static final long REFRESH_INTERVAL_MS = 30000;
    private static final long STALE_AFTER_MS = 5 * 60 * 1000;

    private final Activity activity;
    private final SecurePrefs preferences;
    private final RemoteScreen remoteScreen;
    private final FavoritesStore favoritesStore;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<GuideItem> items = new ArrayList<>();
    private final List<GuideItem> sourceItems = new ArrayList<>();
    private final SimpleDateFormat timeFormat =
            new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final SimpleDateFormat dateFormat =
            new SimpleDateFormat("EEE d MMM", Locale.getDefault());

    private final FrameLayout root;
    private final LinearLayout listContent;
    private final RemoteScreen.ConnectionListener connectionListener;
    private LinearLayout contentRoot;
    private ConnectionStatusBar statusBar;
    private TextInputLayout searchLayout;
    private EditText searchInput;
    private MaterialButton favoriteFilterButton;
    private MaterialButton sortShowButton;
    private MaterialButton sortChannelButton;
    private MaterialButton sortNumberButton;
    private TextView statusView;
    private TextView emptyView;
    private ProgressBar spinner;
    private ListView listView;
    private SwipeRefreshLayout swipeRefresh;
    private final LinearLayout detailContainer;
    private ScrollView detailScroll;
    private MaterialButton favoriteButton;
    private MaterialButton tuneButton;
    private ImageView detailImage;
    private TextView detailChannel;
    private TextView detailTitle;
    private TextView detailSubtitle;
    private TextView detailState;
    private TextView detailTiming;
    private ProgressBar detailProgress;
    private TextView detailProgressLabel;
    private TextView detailInfo;
    private TextView detailDescription;

    private GuideAdapter adapter;
    private Device device;
    private Device.Type type;
    private String host;
    private FreeboxOsClient osClient;
    private ThumbnailLoader thumbnails;
    private AlertDialog authDialog;

    private volatile boolean destroyed;
    private volatile boolean authCancelled;
    private boolean loading;
    private boolean loaded;
    private boolean shown;
    private volatile int generation;
    private long lastLoadAt;
    private int detailPosition = -1;
    private int sortMode = SORT_CHANNEL_NUMBER;
    private boolean sortDescending;
    private boolean favoriteOnly;
    private List<FavoriteChannel> favorites = Collections.emptyList();
    private GuideItem detailItem;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (destroyed) {
                return;
            }
            if (adapter != null) {
                adapter.notifyDataSetChanged();
            }
            if (detailItem != null) {
                updateDetailState(detailItem);
            }
            long now = System.currentTimeMillis();
            boolean ended = false;
            for (GuideItem item : sourceItems) {
                if (item.hasEpg() && item.endMs > 0 && item.endMs <= now) {
                    ended = true;
                    break;
                }
            }
            if (ended && !loading && now - lastLoadAt > 60000) {
                loadGuide(false);
            }
            handler.postDelayed(this, REFRESH_INTERVAL_MS);
        }
    };

    GuideScreen(Activity activity, SecurePrefs preferences,
                RemoteScreen remoteScreen, FavoritesStore favoritesStore) {
        this.activity = activity;
        this.preferences = preferences;
        this.remoteScreen = remoteScreen;
        this.favoritesStore = favoritesStore;
        this.root = buildUi();
        this.listContent = buildListContent();
        this.detailContainer = buildDetailContainer();
        contentRoot.addView(listContent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        contentRoot.addView(detailContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        detailContainer.setVisibility(View.GONE);
        connectionListener = (device, connected) -> {
            statusBar.setDevice(device);
            statusBar.setConnected(connected);
        };
        remoteScreen.addConnectionListener(connectionListener);
    }

    View getView() {
        return root;
    }

    private FrameLayout buildUi() {
        FrameLayout window = new FrameLayout(activity);
        window.setBackgroundColor(MaterialUi.color(activity, MaterialUi.COLOR_SURFACE));

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(6));
        contentRoot = root;
        window.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_HORIZONTAL));

        statusBar = new ConnectionStatusBar(activity);
        statusBar.setOnReconnect(remoteScreen::reconnect);
        LinearLayout.LayoutParams statusBarParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusBarParams.setMargins(0, 0, 0, dp(8));
        root.addView(statusBar.getView(), statusBarParams);

        return window;
    }

    private LinearLayout buildListContent() {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);

        LinearLayout statusRow = new LinearLayout(activity);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);

        spinner = new ProgressBar(activity, null, android.R.attr.progressBarStyleSmall);
        spinner.setIndeterminate(true);
        spinner.setIndeterminateTintList(
                ColorStateList.valueOf(MaterialUi.color(activity, MaterialUi.COLOR_PRIMARY)));
        spinner.setVisibility(View.GONE);
        statusRow.addView(spinner, new LinearLayout.LayoutParams(dp(22), dp(22)));

        statusView = new TextView(activity);
        statusView.setText(R.string.guide_no_guide);
        statusView.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(statusView,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        statusView.setPadding(dp(8), 0, 0, 0);
        statusRow.addView(statusView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(statusRow);

        searchLayout = new TextInputLayout(activity);
        searchLayout.setHint(activity.getString(R.string.guide_search_hint));
        searchLayout.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        searchLayout.setBoxCornerRadii(dp(8), dp(8), dp(8), dp(8));
        searchLayout.setEndIconMode(TextInputLayout.END_ICON_CUSTOM);
        searchLayout.setEndIconDrawable(R.drawable.ic_clear);
        searchLayout.setEndIconContentDescription(
                activity.getString(R.string.guide_clear_search));
        searchLayout.setEndIconTintList(ColorStateList.valueOf(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT)));
        searchLayout.setEndIconVisible(false);
        searchInput = new TextInputEditText(searchLayout.getContext());
        searchInput.setSingleLine(true);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable text) {
                updateClearSearchButton();
                refreshList();
            }
        });
        searchLayout.addView(searchInput);
        searchLayout.setEndIconOnClickListener(view -> {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            searchInput.setText("");
        });

        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchParams.setMargins(0, dp(6), 0, dp(6));
        content.addView(searchLayout, searchParams);

        LinearLayout sortRow = new LinearLayout(activity);
        sortRow.setOrientation(LinearLayout.HORIZONTAL);
        favoriteFilterButton = buildFavoriteFilterButton();
        sortShowButton = sortButton(activity.getString(R.string.guide_sort_show), SORT_SHOW);
        sortChannelButton = sortButton(activity.getString(R.string.guide_sort_channel),
                SORT_CHANNEL_NAME);
        sortNumberButton = sortButton(activity.getString(R.string.guide_sort_number),
                SORT_CHANNEL_NUMBER);
        LinearLayout.LayoutParams sortParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sortParams.setMarginEnd(dp(4));
        sortRow.addView(favoriteFilterButton, sortParams);
        sortParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sortParams.setMarginEnd(dp(4));
        sortRow.addView(sortShowButton, sortParams);
        sortParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sortParams.setMarginEnd(dp(4));
        sortRow.addView(sortChannelButton, sortParams);
        sortRow.addView(sortNumberButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(sortRow);
        updateSortButtons();
        updateFavoriteFilterButton();

        listView = new ListView(activity);
        listView.setDivider(new ColorDrawable(Color.TRANSPARENT));
        listView.setDividerHeight(dp(6));
        listView.setClipToPadding(false);
        listView.setPadding(0, dp(2), 0, dp(8));
        listView.setBackgroundColor(Color.TRANSPARENT);
        // The dark guide background hides the default scrollbar; keep the
        // brighter custom thumb permanently visible so the list is easy to
        // scroll with.
        listView.setScrollbarFadingEnabled(false);
        listView.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);
        listView.setScrollBarSize(dp(8));
        adapter = new GuideAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            showDetail(position);
        });

        emptyView = new TextView(activity);
        emptyView.setText(R.string.guide_no_guide);
        emptyView.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(emptyView,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(dp(24), dp(32), dp(24), dp(32));

        // The guide refreshes by pulling the list down instead of using a
        // dedicated toolbar button. Keep the ListView as the direct child of
        // SwipeRefreshLayout so it can detect when the list is already
        // scrolled and should not start a refresh.
        swipeRefresh = new SwipeRefreshLayout(activity);
        swipeRefresh.setColorSchemeColors(
                MaterialUi.color(activity, MaterialUi.COLOR_PRIMARY));
        swipeRefresh.setOnRefreshListener(() -> loadGuide(true));
        swipeRefresh.addView(listView, new SwipeRefreshLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout listContainer = new FrameLayout(activity);
        listContainer.addView(swipeRefresh, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        listContainer.addView(emptyView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        listView.setEmptyView(emptyView);

        content.addView(listContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return content;
    }

    private LinearLayout buildDetailContainer() {
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);

        detailScroll = new ScrollView(activity);
        detailScroll.setScrollbarFadingEnabled(false);
        detailScroll.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);
        detailScroll.setScrollBarSize(dp(8));
        LinearLayout detail = new LinearLayout(activity);
        detail.setOrientation(LinearLayout.VERTICAL);
        detail.setPadding(0, dp(8), 0, dp(16));

        tuneButton = MaterialUi.filledButton(activity, activity.getString(R.string.guide_tune));
        tuneButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        tuneButton.setTypeface(Typeface.DEFAULT_BOLD);
        tuneButton.setCornerRadius(dp(12));
        tuneButton.setMinHeight(0);
        tuneButton.setMinimumHeight(0);
        tuneButton.setSingleLine(true);
        tuneButton.setEllipsize(TextUtils.TruncateAt.END);
        tuneButton.setPadding(dp(16), dp(14), dp(16), dp(14));
        tuneButton.setOnClickListener(view -> tuneSelectedChannel());

        detailImage = new ImageView(activity);
        detailImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        detailImage.setBackgroundColor(
                MaterialUi.color(activity, MaterialUi.COLOR_SURFACE_VARIANT));
        LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(190));
        imageParams.setMargins(0, 0, 0, dp(12));
        detail.addView(detailImage, imageParams);

        detailChannel = new TextView(activity);
        detailChannel.setTextColor(MaterialUi.color(activity, MaterialUi.COLOR_PRIMARY));
        MaterialUi.textAppearance(detailChannel,
                com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
        detailChannel.setSingleLine(true);
        detailChannel.setEllipsize(TextUtils.TruncateAt.END);
        detail.addView(detailChannel);

        detailTitle = new TextView(activity);
        detailTitle.setTextColor(MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE));
        MaterialUi.textAppearance(detailTitle,
                com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall);
        detailTitle.setTypeface(Typeface.DEFAULT_BOLD);
        detailTitle.setPadding(0, dp(3), 0, 0);
        detail.addView(detailTitle);

        detailSubtitle = new TextView(activity);
        detailSubtitle.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(detailSubtitle,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        detailSubtitle.setPadding(0, dp(2), 0, 0);
        detail.addView(detailSubtitle);

        detailState = new TextView(activity);
        detailState.setTextColor(MaterialUi.color(activity, MaterialUi.COLOR_ERROR));
        MaterialUi.textAppearance(detailState,
                com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);
        detailState.setTypeface(Typeface.DEFAULT_BOLD);
        detailState.setLetterSpacing(0.08f);
        detailState.setPadding(0, dp(10), 0, dp(2));
        detail.addView(detailState);

        detailTiming = new TextView(activity);
        detailTiming.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(detailTiming,
                com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        detail.addView(detailTiming);

        detailProgress = new ProgressBar(activity, null,
                android.R.attr.progressBarStyleHorizontal);
        detailProgress.setMax(1000);
        detailProgress.setMinimumHeight(0);
        detailProgress.setProgressTintList(ColorStateList.valueOf(
                MaterialUi.color(activity, MaterialUi.COLOR_PRIMARY)));
        detailProgress.setProgressBackgroundTintList(ColorStateList.valueOf(
                MaterialUi.color(activity, MaterialUi.COLOR_SURFACE_VARIANT)));
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
        progressParams.setMargins(0, dp(7), 0, 0);
        detail.addView(detailProgress, progressParams);

        detailProgressLabel = new TextView(activity);
        detailProgressLabel.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(detailProgressLabel,
                com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        detailProgressLabel.setPadding(0, dp(3), 0, 0);
        detail.addView(detailProgressLabel);

        detailInfo = new TextView(activity);
        detailInfo.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(detailInfo,
                com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        detailInfo.setPadding(0, dp(8), 0, 0);
        detail.addView(detailInfo);

        detailDescription = new TextView(activity);
        detailDescription.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE));
        MaterialUi.textAppearance(detailDescription,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        detailDescription.setLineSpacing(dp(2), 1f);
        detailDescription.setPadding(0, dp(12), 0, 0);
        detailDescription.setTextIsSelectable(true);
        detail.addView(detailDescription);

        detailScroll.addView(detail);
        container.addView(detailScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        favoriteButton = MaterialUi.outlinedButton(activity, "");
        favoriteButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        favoriteButton.setMinHeight(0);
        favoriteButton.setMinimumHeight(0);
        favoriteButton.setSingleLine(true);
        favoriteButton.setEllipsize(TextUtils.TruncateAt.END);
        favoriteButton.setPadding(dp(16), dp(10), dp(16), dp(10));
        favoriteButton.setOnClickListener(view -> toggleFavorite());
        LinearLayout.LayoutParams favoriteParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        favoriteParams.setMargins(0, dp(6), 0, 0);
        container.addView(favoriteButton, favoriteParams);

        LinearLayout.LayoutParams tuneParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(60));
        tuneParams.setMargins(0, dp(8), 0, 0);
        container.addView(tuneButton, tuneParams);
        return container;
    }

    void onShown() {
        if (destroyed) {
            return;
        }
        shown = true;
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker, REFRESH_INTERVAL_MS);
        if (device == null) {
            setStatusText(activity.getString(R.string.guide_no_device_selected));
            emptyView.setText(activity.getString(R.string.guide_select_device));
            return;
        }
        long now = System.currentTimeMillis();
        if (!loading && (!loaded || now - lastLoadAt > STALE_AFTER_MS)) {
            loadGuide(!loaded);
        }
    }

    void onHidden() {
        shown = false;
        handler.removeCallbacks(ticker);
        if (authDialog != null && authDialog.isShowing()) {
            authCancelled = true;
            dismissAuthDialog();
        }
    }

    void setDevice(Device device) {
        if (device == null) {
            favorites = Collections.emptyList();
            return;
        }
        if (this.device != null
                && this.device.type == device.type
                && this.device.host.equals(device.host)
                && this.device.port == device.port) {
            return;
        }

        generation++;
        loading = false;
        loaded = false;
        authCancelled = false;
        lastLoadAt = 0;
        dismissAuthDialog();
        showListContent(false);
        sourceItems.clear();
        sortMode = SORT_CHANNEL_NUMBER;
        sortDescending = false;
        favoriteOnly = false;
        updateSortButtons();
        updateFavoriteFilterButton();
        if (searchInput != null) {
            searchInput.setText("");
        }
        updateClearSearchButton();
        items.clear();
        adapter.notifyDataSetChanged();

        this.device = device;
        type = device.type;
        host = device.host;
        favorites = favoritesStore.load(device);
        statusBar.setDevice(device);
        statusBar.setConnected(remoteScreen.isConnected());

        if (thumbnails != null) {
            thumbnails.shutdown();
            thumbnails = null;
        }
        if (type == Device.Type.FREEBOX_HID) {
            // The Freebox Player shares the server's local gateway API; its
            // own address serves the player UI, not the Freebox OS API.
            osClient = new FreeboxOsClient(activity, preferences);
        } else {
            osClient = null;
        }
        thumbnails = new ThumbnailLoader(activity, osClient);

        spinner.setVisibility(View.GONE);
        setStatusText(activity.getString(R.string.guide_ready));
        emptyView.setText(type == Device.Type.FREEBOX
                ? activity.getString(R.string.guide_no_channel_list)
                : activity.getString(R.string.guide_no_guide_loaded));

        if (shown) {
            loadGuide(true);
        }
    }

    boolean handleBack() {
        if (detailContainer.getVisibility() != View.VISIBLE) {
            return false;
        }
        goBackToList(true);
        return true;
    }

    private void tuneSelectedChannel() {
        GuideItem item = detailItem;
        if (item == null) {
            return;
        }
        if (item.channelDigits == null || item.channelDigits.isEmpty()) {
            toast(activity.getString(R.string.guide_channel_number_unknown));
            return;
        }
        remoteScreen.tuneChannel(item.channelDigits, item.channelName);
    }

    private void showDetail(int position) {
        if (position < 0 || position >= items.size()) {
            return;
        }
        detailPosition = position;
        detailItem = items.get(position);
        updateDetailViews(detailItem);
        listContent.setVisibility(View.GONE);
        detailContainer.setVisibility(View.VISIBLE);
        detailScroll.post(() -> detailScroll.scrollTo(0, 0));
    }

    private void showListContent(boolean restoreSelection) {
        int position = detailPosition;
        detailItem = null;
        detailPosition = -1;
        detailContainer.setVisibility(View.GONE);
        listContent.setVisibility(View.VISIBLE);
        if (restoreSelection && position >= 0 && !items.isEmpty()) {
            final int target = Math.min(position, items.size() - 1);
            listView.post(() -> listView.setSelection(target));
        }
    }

    private void goBackToList(boolean restoreSelection) {
        int position = detailPosition;
        showListContent(false);
        if (restoreSelection && position >= 0 && !items.isEmpty()) {
            final int target = Math.min(position, items.size() - 1);
            listView.post(() -> listView.setSelection(target));
        }
    }

    private void updateDetailViews(GuideItem item) {
        detailTitle.setText(item.title.isEmpty() ? item.channelName : item.title);
        detailChannel.setText(item.channelNumber == null || item.channelNumber.isEmpty()
                ? item.channelName
                : activity.getString(R.string.guide_channel_line,
                item.channelNumber, item.channelName));
        if (item.subtitle == null || item.subtitle.isEmpty()) {
            detailSubtitle.setVisibility(View.GONE);
        } else {
            detailSubtitle.setVisibility(View.VISIBLE);
            detailSubtitle.setText(item.subtitle);
        }

        StringBuilder extra = new StringBuilder();
        if (item.hasEpg()) {
            appendPart(extra, durationLabel(item.endMs - item.startMs));
        }
        if (item.genre != null && !item.genre.isEmpty()) {
            appendPart(extra, item.genre);
        }
        if (item.year > 0) {
            appendPart(extra, Integer.toString(item.year));
        }
        if (extra.length() == 0) {
            detailInfo.setVisibility(View.GONE);
        } else {
            detailInfo.setVisibility(View.VISIBLE);
            detailInfo.setText(extra.toString());
        }

        if (item.description == null || item.description.isEmpty()) {
            detailDescription.setText(item.hasEpg()
                    ? activity.getString(R.string.guide_no_description)
                    : activity.getString(R.string.guide_no_programme));
        } else {
            detailDescription.setText(item.description);
        }

        if (item.channelDigits == null || item.channelDigits.isEmpty()) {
            tuneButton.setEnabled(false);
            tuneButton.setText(R.string.guide_channel_number_unknown);
        } else {
            tuneButton.setEnabled(true);
            tuneButton.setText(activity.getString(R.string.guide_tune_to,
                    item.channelName + (item.channelNumber == null
                            || item.channelNumber.isEmpty()
                            ? "" : " (" + item.channelNumber + ")")));
        }

        updateDetailState(item);
        updateFavoriteButton(item);

        String key = item.imageUrl == null
                ? "detail:" + item.channelName + ":" + item.channelNumber
                : item.imageUrl;
        thumbnails.load(detailImage, key, item.imageUrl,
                item.channelName, item.channelNumber);
    }

    private void updateFavoriteButton(GuideItem item) {
        if (favoriteButton == null) {
            return;
        }
        if (item == null || device == null) {
            favoriteButton.setEnabled(false);
            favoriteButton.setText(R.string.guide_add_favorite);
            favoriteButton.setBackgroundTintList(
                    ColorStateList.valueOf(Color.TRANSPARENT));
            favoriteButton.setStrokeColor(ColorStateList.valueOf(
                    MaterialUi.color(activity, MaterialUi.COLOR_OUTLINE)));
            return;
        }
        boolean favorite = isFavorite(item, favorites);
        favoriteButton.setEnabled(true);
        favoriteButton.setText(favorite
                ? R.string.guide_remove_favorite : R.string.guide_add_favorite);
        favoriteButton.setBackgroundTintList(ColorStateList.valueOf(
                favorite
                        ? MaterialUi.color(activity, MaterialUi.COLOR_PRIMARY_CONTAINER)
                        : Color.TRANSPARENT));
        favoriteButton.setTextColor(MaterialUi.color(activity, favorite
                ? MaterialUi.COLOR_ON_PRIMARY_CONTAINER : MaterialUi.COLOR_PRIMARY));
        favoriteButton.setStrokeColor(ColorStateList.valueOf(
                MaterialUi.color(activity, MaterialUi.COLOR_OUTLINE)));
    }

    private void toggleFavorite() {
        GuideItem item = detailItem;
        if (item == null || device == null) {
            return;
        }
        FavoriteChannel favorite = favoriteFor(item);
        boolean added = favoritesStore.toggle(device, favorite);
        favorites = favoritesStore.load(device);
        updateFavoriteButton(item);
        if (favoriteOnly) {
            refreshList();
            // refreshList rebuilds the displayed list, so the detail position
            // recorded for the old list may now point at another channel.
            int index = items.indexOf(detailItem);
            if (index < 0) {
                goBackToList(false);
            } else {
                detailPosition = index;
            }
        }
        toast(activity.getString(added
                ? R.string.guide_added_favorites : R.string.guide_removed_favorites));
    }

    private static FavoriteChannel favoriteFor(GuideItem item) {
        return new FavoriteChannel(item.channelName, item.channelNumber,
                item.channelDigits, item.imageUrl);
    }

    private void updateDetailState(GuideItem item) {
        if (item == null || !item.hasEpg()) {
            detailState.setText(R.string.guide_channel);
            detailState.setTextColor(
                    MaterialUi.color(activity, MaterialUi.COLOR_PRIMARY));
            detailTiming.setVisibility(View.GONE);
            detailProgress.setVisibility(View.GONE);
            detailProgressLabel.setVisibility(View.GONE);
            return;
        }

        long now = System.currentTimeMillis();
        boolean live = item.startMs <= now && now < item.endMs;
        boolean upcoming = item.startMs > now;
        detailTiming.setVisibility(View.VISIBLE);
        detailTiming.setText(formatDate(item.startMs) + " · "
                + formatTime(item.startMs) + " – " + formatTime(item.endMs));

        if (live) {
            detailState.setText(R.string.guide_live_now);
            detailState.setTextColor(
                    MaterialUi.color(activity, MaterialUi.COLOR_ERROR));
            detailProgress.setVisibility(View.VISIBLE);
            detailProgressLabel.setVisibility(View.VISIBLE);
            long total = item.endMs - item.startMs;
            long elapsed = Math.max(0, Math.min(total, now - item.startMs));
            detailProgress.setProgress((int) (elapsed * 1000L / total));
            long left = Math.max(0, item.endMs - now);
            long minutes = (left + 59999) / 60000;
            detailProgressLabel.setText(minutes > 0
                    ? activity.getString(R.string.guide_min_left, minutes)
                    : activity.getString(R.string.guide_ending_now));
        } else if (upcoming) {
            detailState.setText(R.string.guide_up_next);
            detailState.setTextColor(
                    MaterialUi.color(activity, MaterialUi.COLOR_PRIMARY));
            detailProgress.setVisibility(View.GONE);
            detailProgressLabel.setVisibility(View.VISIBLE);
            long minutes = Math.max(0, (item.startMs - now + 59999) / 60000);
            detailProgressLabel.setText(minutes > 0
                    ? activity.getString(R.string.guide_starts_in, minutes)
                    : activity.getString(R.string.guide_starting_now));
        } else {
            detailState.setText(R.string.guide_ended);
            detailState.setTextColor(
                    MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
            detailProgress.setVisibility(View.GONE);
            detailProgressLabel.setVisibility(View.VISIBLE);
            detailProgressLabel.setText(R.string.guide_ended_label);
        }
    }

    private void loadGuide(boolean showSpinner) {
        if (loading) {
            stopRefreshing();
            return;
        }
        if (device == null) {
            stopRefreshing();
            setStatusText(activity.getString(R.string.guide_no_device_selected));
            emptyView.setText(activity.getString(R.string.guide_select_device));
            return;
        }
        loading = true;
        authCancelled = false;
        generation++;
        final int currentGeneration = generation;
        final Device.Type targetType = type;
        final String targetHost = host;
        final FreeboxOsClient client = osClient;
        if (showSpinner) {
            // The pull-to-refresh indicator already shows progress, so only
            // use the inline spinner for programmatic loads.
            if (swipeRefresh == null || !swipeRefresh.isRefreshing()) {
                spinner.setVisibility(View.VISIBLE);
            }
            setStatusText(activity.getString(R.string.guide_loading_programmes));
            emptyView.setText(R.string.guide_loading_programmes);
        }
        executor.execute(() -> {
            try {
                List<GuideItem> loaded;
                if (targetType == Device.Type.FREEBOX) {
                    loaded = loadLegacyChannels(targetHost);
                } else if (targetType == Device.Type.FREEBOX_HID) {
                    loaded = loadFreeboxOsGuide(client, currentGeneration);
                } else {
                    // The Android TV remote protocol exposes no guide data.
                    loaded = new ArrayList<>();
                }
                handler.post(() -> applyGuide(currentGeneration, loaded));
            } catch (CancelledException e) {
                handler.post(() -> cancelGuide(currentGeneration));
            } catch (Exception e) {
                handler.post(() -> showError(currentGeneration, e));
            }
        });
    }

    private List<GuideItem> loadLegacyChannels(String targetHost) throws Exception {
        List<FreeboxClient.Channel> channels = FreeboxClient.loadChannels(targetHost);
        List<GuideItem> loaded = new ArrayList<>();
        for (FreeboxClient.Channel channel : channels) {
            String digits = channel.id >= 0 ? Integer.toString(channel.id) : null;
            String number = channel.id >= 0 ? Integer.toString(channel.id) : null;
            loaded.add(GuideItem.channelOnly(
                    activity.getApplicationContext(), digits, channel.name, number, null));
        }
        return loaded;
    }

    private List<GuideItem> loadFreeboxOsGuide(FreeboxOsClient client,
                                               int currentGeneration) throws Exception {
        if (client == null) {
            throw new FreeboxOsClient.ApiException(
                    "network", activity.getApplicationContext().getString(
                            R.string.guide_no_freebox_os_client));
        }
        ensureAuthorized(client, currentGeneration);
        FreeboxOsClient.Guide guide = client.loadGuide();
        List<GuideItem> loaded = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (FreeboxOsClient.Channel channel : guide.channels) {
            FreeboxOsClient.Program program = guide.programs.get(channel.uuid);
            String digits = channel.number >= 0
                    ? Integer.toString(channel.number) : null;
            String number = channel.number >= 0
                    ? Integer.toString(channel.number) : null;
            String channelImage = client.absoluteUrl(channel.logoPath);
            if (program == null) {
                loaded.add(GuideItem.channelOnly(
                        activity.getApplicationContext(), digits, channel.name, number,
                        channelImage));
                continue;
            }
            boolean live = program.startMillis() <= now
                    && now < program.endMillis();
            String time = formatTime(program.startMillis())
                    + " – " + formatTime(program.endMillis());
            String detail = join(" · ", number, channel.name,
                    live ? time : activity.getApplicationContext().getString(
                            R.string.guide_next, time));
            String title = program.title.isEmpty()
                    ? channel.name : program.title;
            String image = client.absoluteUrl(
                    !program.picturePath.isEmpty()
                            ? program.picturePath : channel.logoPath);
            loaded.add(new GuideItem(
                    digits,
                    channel.name,
                    number,
                    title,
                    program.subtitle,
                    program.description,
                    image,
                    detail,
                    program.genre,
                    program.year,
                    program.startMillis(),
                    program.endMillis(),
                    live));
        }
        return loaded;
    }

    private void ensureAuthorized(FreeboxOsClient client, int currentGeneration)
            throws Exception {
        if (!client.hasToken()) {
            client.requestAuthorization();
            waitForAuthorization(client, currentGeneration);
            return;
        }
        try {
            client.openSession();
        } catch (FreeboxOsClient.ApiException e) {
            if ("pending_token".equals(e.code)) {
                waitForAuthorization(client, currentGeneration);
                client.openSession();
            } else if ("invalid_token".equals(e.code)) {
                client.forgetToken();
                client.requestAuthorization();
                waitForAuthorization(client, currentGeneration);
            } else {
                throw e;
            }
        }
    }

    private void waitForAuthorization(FreeboxOsClient client, int currentGeneration)
            throws Exception {
        handler.post(this::showAuthDialog);
        long deadline = System.currentTimeMillis() + AUTH_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            if (destroyed || currentGeneration != generation || authCancelled) {
                throw new CancelledException();
            }
            String status;
            try {
                status = client.pollAuthorization();
            } catch (FreeboxOsClient.ApiException e) {
                if ("no_track".equals(e.code)) {
                    client.forgetToken();
                    client.requestAuthorization();
                    continue;
                }
                throw e;
            }
            if ("granted".equals(status)) {
                handler.post(this::dismissAuthDialog);
                return;
            }
            if ("denied".equals(status)) {
                handler.post(this::dismissAuthDialog);
                client.forgetToken();
                throw new FreeboxOsClient.ApiException(
                        "denied", "Authorization denied on the Freebox");
            }
            if ("timeout".equals(status)) {
                handler.post(this::dismissAuthDialog);
                client.forgetToken();
                throw new FreeboxOsClient.ApiException(
                        "timeout", "Authorization timed out on the Freebox");
            }
            if ("unknown".equals(status)) {
                handler.post(this::dismissAuthDialog);
                client.forgetToken();
                throw new FreeboxOsClient.ApiException(
                        "invalid_token", "Authorization was revoked");
            }
            sleep(1500);
        }
        handler.post(this::dismissAuthDialog);
        throw new FreeboxOsClient.ApiException(
                "timeout", "Authorization timed out on the Freebox");
    }

    private void showAuthDialog() {
        if (!shown) {
            authCancelled = true;
            return;
        }
        if (destroyed || activity.isFinishing() || activity.isDestroyed()
                || (authDialog != null && authDialog.isShowing())) {
            return;
        }
        authDialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.guide_authorization_title)
                .setMessage(R.string.guide_authorization_message)
                .setNegativeButton(R.string.cancel, (dialog, which) -> {
                    authCancelled = true;
                    setStatusText(activity.getString(R.string.guide_authorization_cancelled));
                })
                .setCancelable(false)
                .create();
        setStatusText(activity.getString(R.string.guide_waiting_authorization));
        authDialog.show();
    }

    private void dismissAuthDialog() {
        AlertDialog dialog = authDialog;
        authDialog = null;
        if (dialog != null && dialog.isShowing()) {
            try {
                dialog.dismiss();
            } catch (Exception ignored) {
            }
        }
    }

    private void applyGuide(int currentGeneration, List<GuideItem> guideItems) {
        if (currentGeneration != generation || destroyed) {
            return;
        }
        dismissAuthDialog();
        loading = false;
        loaded = true;
        spinner.setVisibility(View.GONE);
        stopRefreshing();
        sourceItems.clear();
        sourceItems.addAll(guideItems);
        refreshList();
        lastLoadAt = System.currentTimeMillis();

        if (detailItem != null) {
            int index = findChannel(detailItem);
            if (index >= 0) {
                detailItem = sourceItems.get(index);
                int displayedIndex = items.indexOf(detailItem);
                if (displayedIndex >= 0) {
                    detailPosition = displayedIndex;
                    updateDetailViews(detailItem);
                } else {
                    goBackToList(false);
                }
            } else {
                goBackToList(false);
            }
        }

        if (sourceItems.isEmpty()) {
            if (type == Device.Type.ANDROID_TV) {
                setStatusText(activity.getString(R.string.guide_android_tv_no_guide));
                emptyView.setText(R.string.guide_android_tv_no_guide_detail);
            } else {
                setStatusText(activity.getString(R.string.guide_no_channels));
                emptyView.setText(type == Device.Type.FREEBOX
                        ? R.string.guide_no_channel_list_available
                        : R.string.guide_no_channels_freebox_os);
            }
        } else {
            // The channel count, programme availability and load time were
            // redundant next to the list itself.
            setStatusText(null);
        }
    }

    private int findChannel(GuideItem item) {
        for (int i = 0; i < sourceItems.size(); i++) {
            GuideItem candidate = sourceItems.get(i);
            boolean sameDigits = candidate.channelDigits == null
                    ? item.channelDigits == null
                    : candidate.channelDigits.equals(item.channelDigits);
            if (sameDigits && candidate.channelName.equals(item.channelName)) {
                return i;
            }
        }
        return -1;
    }

    private void cancelGuide(int currentGeneration) {
        if (currentGeneration != generation || destroyed) {
            return;
        }
        dismissAuthDialog();
        loading = false;
        lastLoadAt = System.currentTimeMillis();
        spinner.setVisibility(View.GONE);
        stopRefreshing();
        if (sourceItems.isEmpty()) {
            setStatusText(activity.getString(R.string.guide_authorization_cancelled));
            emptyView.setText(R.string.guide_authorization_cancelled_try);
        }
    }

    private void showError(int currentGeneration, Exception exception) {
        if (currentGeneration != generation || destroyed) {
            return;
        }
        dismissAuthDialog();
        loading = false;
        spinner.setVisibility(View.GONE);
        stopRefreshing();
        lastLoadAt = System.currentTimeMillis();

        String message = friendlyError(exception);
        setStatusText(message);
        if (sourceItems.isEmpty()) {
            adapter.notifyDataSetChanged();
            if (type == Device.Type.FREEBOX) {
                emptyView.setText(message
                        + activity.getString(R.string.guide_error_check_network));
            } else {
                emptyView.setText(message
                        + activity.getString(R.string.guide_error_freebox_os));
            }
        }
    }

    private String friendlyError(Exception exception) {
        if (exception instanceof CancelledException) {
            return activity.getString(R.string.guide_authorization_cancelled);
        }
        if (exception instanceof FreeboxOsClient.ApiException) {
            FreeboxOsClient.ApiException api = (FreeboxOsClient.ApiException) exception;
            switch (api.code) {
                case "network":
                    return activity.getString(R.string.guide_error_network,
                            api.getMessage());
                case "denied":
                    return activity.getString(R.string.guide_error_denied);
                case "timeout":
                    return activity.getString(R.string.guide_error_timeout);
                case "invalid_token":
                    return activity.getString(R.string.guide_error_invalid_token);
                case "ratelimited":
                    return activity.getString(R.string.guide_error_ratelimited);
                default:
                    return activity.getString(R.string.guide_error_unexpected);
            }
        }
        return activity.getString(R.string.guide_error_load);
    }

    private void setStatusText(String text) {
        if (statusView == null) {
            return;
        }
        boolean hasText = text != null && !text.isEmpty();
        statusView.setText(hasText ? text : "");
        statusView.setVisibility(hasText ? View.VISIBLE : View.GONE);
    }

    private void stopRefreshing() {
        if (swipeRefresh != null && swipeRefresh.isRefreshing()) {
            swipeRefresh.setRefreshing(false);
        }
    }

    private synchronized String formatTime(long millis) {
        return timeFormat.format(new Date(millis));
    }

    private synchronized String formatDate(long millis) {
        return dateFormat.format(new Date(millis));
    }

    private String durationLabel(long millis) {
        long minutes = Math.max(1, (millis + 59999) / 60000);
        long hours = minutes / 60;
        long rest = minutes % 60;
        if (hours == 0) {
            return activity.getString(R.string.guide_duration_min, rest);
        }
        return rest == 0
                ? activity.getString(R.string.guide_duration_hours, hours)
                : activity.getString(R.string.guide_duration_hours_min, hours, rest);
    }

    private static String join(String separator, String... values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (value == null || value.trim().isEmpty()) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(separator);
            }
            builder.append(value.trim());
        }
        return builder.toString();
    }

    private static void appendPart(StringBuilder builder, String value) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        if (builder.length() > 0) {
            builder.append(" · ");
        }
        builder.append(value.trim());
    }

    private MaterialButton compactButton(String label) {
        MaterialButton button = MaterialUi.tonalButton(activity, label);
        // Keep every sort label on a single line: shrink the text slightly on
        // narrow screens instead of wrapping it onto a second line.
        button.setSingleLine(true);
        button.setMaxLines(1);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        button.setIconSize(dp(16));
        button.setIconPadding(dp(2));
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                button, 10, 12, 1, TypedValue.COMPLEX_UNIT_SP);
        button.setCornerRadius(dp(20));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(6), dp(4), dp(6), dp(4));
        return button;
    }

    private MaterialButton buildFavoriteFilterButton() {
        MaterialButton button = compactButton(activity.getString(R.string.guide_favorite_short));
        button.setOnClickListener(view -> {
            favoriteOnly = !favoriteOnly;
            updateFavoriteFilterButton();
            refreshList();
        });
        return button;
    }

    private void updateClearSearchButton() {
        if (searchLayout != null && searchInput != null) {
            searchLayout.setEndIconVisible(searchInput.getText().length() > 0);
        }
    }

    private void updateFavoriteFilterButton() {
        if (favoriteFilterButton != null) {
            favoriteFilterButton.setText(R.string.guide_favorite);
            // The background colour is the only visual cue for the active
            // state, so spell it out for screen readers.
            favoriteFilterButton.setContentDescription(favoriteOnly
                    ? activity.getString(R.string.guide_favorites_on)
                    : activity.getString(R.string.guide_favorites_off));
        }
        styleSortButton(favoriteFilterButton, favoriteOnly);
    }

    private MaterialButton sortButton(String label, int mode) {
        MaterialButton button = compactButton(label);
        // The direction arrow follows the label so the button reads like
        // "Show ↑" instead of putting a glyph before the text.
        button.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_END);
        button.setOnClickListener(view -> {
            if (sortMode == mode) {
                sortDescending = !sortDescending;
            } else {
                sortMode = mode;
                sortDescending = false;
            }
            updateSortButtons();
            refreshList();
        });
        return button;
    }

    private void updateSortButtons() {
        updateSortButton(sortShowButton, SORT_SHOW,
                activity.getString(R.string.guide_sort_show));
        updateSortButton(sortChannelButton, SORT_CHANNEL_NAME,
                activity.getString(R.string.guide_sort_channel));
        updateSortButton(sortNumberButton, SORT_CHANNEL_NUMBER,
                activity.getString(R.string.guide_sort_number));
    }

    private void updateSortButton(MaterialButton button, int mode, String label) {
        if (button == null) {
            return;
        }
        boolean active = sortMode == mode;
        boolean descending = active && sortDescending;
        button.setText(label);
        // Ascending lists read from the top down (A→Z, 1→9), so they use a
        // down arrow; descending lists use an up arrow.
        button.setIconResource(descending
                ? R.drawable.ic_sort_up : R.drawable.ic_sort_down);
        styleSortButton(button, active);
    }

    private void styleSortButton(MaterialButton button, boolean active) {
        if (button == null) {
            return;
        }
        button.setBackgroundTintList(ColorStateList.valueOf(MaterialUi.color(activity,
                active ? MaterialUi.COLOR_PRIMARY : MaterialUi.COLOR_SURFACE_CONTAINER_HIGH)));
        button.setTextColor(MaterialUi.color(activity,
                active ? MaterialUi.COLOR_ON_PRIMARY : MaterialUi.COLOR_ON_SURFACE_VARIANT));
        button.setIconTint(ColorStateList.valueOf(MaterialUi.color(activity,
                active ? MaterialUi.COLOR_ON_PRIMARY : MaterialUi.COLOR_ON_SURFACE_VARIANT)));
    }

    /**
     * Rebuilds the displayed list from the loaded guide using the current
     * search text, favorite filter and sort order.
     */
    private void refreshList() {
        if (adapter == null) {
            return;
        }
        String query = searchInput == null
                ? "" : searchInput.getText().toString().trim();
        String needle = query.toLowerCase(Locale.ROOT);
        List<GuideItem> displayed = new ArrayList<>();
        for (GuideItem item : sourceItems) {
            if (!needle.isEmpty() && !matches(item, needle)) {
                continue;
            }
            if (favoriteOnly && !isFavorite(item, favorites)) {
                continue;
            }
            displayed.add(item);
        }
        sort(displayed);
        items.clear();
        items.addAll(displayed);
        adapter.notifyDataSetChanged();

        if (sourceItems.isEmpty()) {
            return;
        }
        if (items.isEmpty()) {
            if (favoriteOnly && query.isEmpty()) {
                emptyView.setText(R.string.guide_favorite_empty);
            } else if (favoriteOnly) {
                emptyView.setText(activity.getString(R.string.guide_no_favorite_match,
                        query));
            } else {
                emptyView.setText(activity.getString(R.string.guide_no_channel_match,
                        query));
            }
        } else {
            emptyView.setText("");
        }
    }

    private static boolean isFavorite(GuideItem item, List<FavoriteChannel> favorites) {
        for (FavoriteChannel favorite : favorites) {
            if (favorite.matches(item.channelName, item.channelNumber,
                    item.channelDigits)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matches(GuideItem item, String needle) {
        return contains(item.title, needle)
                || contains(item.channelName, needle)
                || contains(item.channelNumber, needle)
                || contains(item.subtitle, needle);
    }

    private static boolean contains(String value, String needle) {
        return value != null && !value.isEmpty()
                && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    private void sort(List<GuideItem> list) {
        if (sortMode == SORT_NONE) {
            return;
        }
        Comparator<GuideItem> comparator;
        if (sortMode == SORT_SHOW) {
            comparator = (left, right) -> {
                int result = left.title.compareToIgnoreCase(right.title);
                return result != 0
                        ? result : left.channelName.compareToIgnoreCase(right.channelName);
            };
        } else if (sortMode == SORT_CHANNEL_NAME) {
            comparator = (left, right) -> {
                int result = left.channelName.compareToIgnoreCase(right.channelName);
                if (result != 0) {
                    return result;
                }
                return Integer.compare(
                        channelNumberValue(left), channelNumberValue(right));
            };
        } else {
            comparator = (left, right) -> {
                int result = Integer.compare(
                        channelNumberValue(left), channelNumberValue(right));
                return result != 0
                        ? result : left.channelName.compareToIgnoreCase(right.channelName);
            };
        }
        Collections.sort(list, comparator);
        if (sortDescending) {
            Collections.reverse(list);
        }
    }

    private static int channelNumberValue(GuideItem item) {
        if (item.channelNumber == null || item.channelNumber.isEmpty()) {
            return Integer.MAX_VALUE;
        }
        try {
            return Integer.parseInt(item.channelNumber.trim());
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    private Drawable rowBackground() {
        return MaterialUi.selectableSurface(activity,
                MaterialUi.COLOR_SURFACE_CONTAINER, 12);
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, activity.getResources().getDisplayMetrics()));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    void close() {
        destroyed = true;
        generation++;
        remoteScreen.removeConnectionListener(connectionListener);
        handler.removeCallbacksAndMessages(null);
        dismissAuthDialog();
        if (thumbnails != null) {
            thumbnails.shutdown();
            thumbnails = null;
        }
        executor.shutdownNow();
    }

    private final class GuideAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public GuideItem getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder holder;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(dp(10), dp(10), dp(10), dp(9));
                row.setMinimumHeight(dp(92));
                row.setBackground(rowBackground());

                ImageView thumb = new ImageView(activity);
                thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumb.setBackgroundColor(
                        MaterialUi.color(activity, MaterialUi.COLOR_SURFACE_VARIANT));
                LinearLayout.LayoutParams thumbParams = new LinearLayout.LayoutParams(
                        dp(96), dp(64));
                thumbParams.setMarginEnd(dp(12));
                row.addView(thumb, thumbParams);

                LinearLayout text = new LinearLayout(activity);
                text.setOrientation(LinearLayout.VERTICAL);

                TextView title = new TextView(activity);
                title.setTextColor(
                        MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE));
                MaterialUi.textAppearance(title,
                        com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                text.addView(title);

                TextView detail = new TextView(activity);
                detail.setTextColor(
                        MaterialUi.color(activity, MaterialUi.COLOR_PRIMARY));
                MaterialUi.textAppearance(detail,
                        com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
                detail.setSingleLine(true);
                detail.setEllipsize(TextUtils.TruncateAt.END);
                detail.setPadding(0, dp(2), 0, 0);
                text.addView(detail);

                TextView description = new TextView(activity);
                description.setTextColor(MaterialUi.color(activity,
                        MaterialUi.COLOR_ON_SURFACE_VARIANT));
                MaterialUi.textAppearance(description,
                        com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
                description.setMaxLines(2);
                description.setEllipsize(TextUtils.TruncateAt.END);
                description.setPadding(0, dp(3), 0, 0);
                text.addView(description);

                ProgressBar progress = new ProgressBar(activity,
                        null, android.R.attr.progressBarStyleHorizontal);
                progress.setMax(1000);
                progress.setMinimumHeight(0);
                progress.setProgressTintList(ColorStateList.valueOf(
                        MaterialUi.color(activity, MaterialUi.COLOR_PRIMARY)));
                progress.setProgressBackgroundTintList(ColorStateList.valueOf(
                        MaterialUi.color(activity, MaterialUi.COLOR_SURFACE_VARIANT)));
                LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
                progressParams.setMargins(0, dp(7), 0, 0);
                text.addView(progress, progressParams);

                TextView timing = new TextView(activity);
                timing.setTextColor(MaterialUi.color(activity,
                        MaterialUi.COLOR_ON_SURFACE_VARIANT));
                MaterialUi.textAppearance(timing,
                        com.google.android.material.R.style.TextAppearance_Material3_LabelSmall);
                timing.setSingleLine(true);
                timing.setPadding(0, dp(3), 0, 0);
                text.addView(timing);

                row.addView(text, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                holder = new ViewHolder();
                holder.thumb = thumb;
                holder.title = title;
                holder.detail = detail;
                holder.description = description;
                holder.progress = progress;
                holder.timing = timing;
                row.setTag(holder);
                convertView = row;
            } else {
                holder = (ViewHolder) convertView.getTag();
            }

            GuideItem item = items.get(position);
            holder.title.setText(item.title);
            holder.detail.setText(item.detail);
            holder.thumb.setContentDescription(item.channelName);
            if (item.description == null || item.description.isEmpty()) {
                holder.description.setVisibility(View.GONE);
            } else {
                holder.description.setVisibility(View.VISIBLE);
                holder.description.setText(item.description);
            }

            if (item.live && item.endMs > item.startMs) {
                long now = System.currentTimeMillis();
                long total = item.endMs - item.startMs;
                long elapsed = Math.max(0, Math.min(total, now - item.startMs));
                int progressValue = (int) (elapsed * 1000L / total);
                long left = Math.max(0, item.endMs - now);
                long minutes = (left + 59999) / 60000;
                holder.progress.setVisibility(View.VISIBLE);
                holder.progress.setProgress(progressValue);
                holder.timing.setVisibility(View.VISIBLE);
                holder.timing.setText(formatTime(item.startMs) + " – "
                        + formatTime(item.endMs) + " · "
                        + (minutes > 0
                        ? activity.getString(R.string.guide_min_left, minutes)
                        : activity.getString(R.string.guide_ending_now)));
            } else {
                holder.progress.setVisibility(View.GONE);
                holder.timing.setVisibility(View.GONE);
            }

            String key = item.imageUrl == null
                    ? "tile:" + item.channelName + ":" + item.channelNumber
                    : item.imageUrl;
            thumbnails.load(holder.thumb, key, item.imageUrl,
                    item.channelName, item.channelNumber);
            return convertView;
        }
    }

    private static final class ViewHolder {
        ImageView thumb;
        TextView title;
        TextView detail;
        TextView description;
        ProgressBar progress;
        TextView timing;
    }

    private static final class GuideItem {
        final String channelDigits;
        final String channelName;
        final String channelNumber;
        final String title;
        final String subtitle;
        final String description;
        final String imageUrl;
        final String detail;
        final String genre;
        final int year;
        final long startMs;
        final long endMs;
        final boolean live;

        GuideItem(String channelDigits, String channelName, String channelNumber,
                  String title, String subtitle, String description, String imageUrl,
                  String detail, String genre, int year, long startMs, long endMs,
                  boolean live) {
            this.channelDigits = channelDigits;
            this.channelName = channelName;
            this.channelNumber = channelNumber;
            this.title = title == null ? "" : title;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.description = description == null ? "" : description;
            this.imageUrl = imageUrl;
            this.detail = detail == null ? "" : detail;
            this.genre = genre == null ? "" : genre;
            this.year = year;
            this.startMs = startMs;
            this.endMs = endMs;
            this.live = live;
        }

        static GuideItem channelOnly(android.content.Context context, String digits,
                                     String channelName, String channelNumber,
                                     String imageUrl) {
            return new GuideItem(
                    digits,
                    channelName,
                    channelNumber,
                    channelName,
                    "",
                    "",
                    imageUrl,
                    channelNumber == null
                            ? context.getString(R.string.guide_live_channel)
                            : context.getString(R.string.guide_channel_number_only,
                            channelNumber),
                    "",
                    0,
                    0,
                    0,
                    false);
        }

        boolean hasEpg() {
            return endMs > startMs;
        }
    }

    private static final class CancelledException extends Exception {
    }
}
