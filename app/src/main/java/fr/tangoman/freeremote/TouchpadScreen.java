package fr.tangoman.freeremote;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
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
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.button.MaterialButton;

/**
 * Touchpad tab.
 *
 * <p>A Freebox Player accepts a standard HID mouse report, so the touch panel
 * sends relative pointer movement and taps become clicks. Android TV and the
 * legacy Freebox expose no pointer API; on those targets the same panel maps
 * gestures to D-pad navigation and taps to OK.</p>
 */
final class TouchpadScreen {

    private final Activity activity;
    private final RemoteScreen remoteScreen;
    private final FrameLayout root;
    private final ConnectionStatusBar statusBar;
    private final TextView hintView;
    private final TouchPad touchPad;
    private LinearLayout panel;
    private final RemoteScreen.ConnectionListener connectionListener;

    private Device device;
    private Device.Type type;
    private int stepThreshold;

    TouchpadScreen(Activity activity, RemoteScreen remoteScreen) {
        this.activity = activity;
        this.remoteScreen = remoteScreen;
        this.statusBar = new ConnectionStatusBar(activity);
        this.statusBar.setOnReconnect(remoteScreen::reconnect);
        this.hintView = new TextView(activity);
        this.touchPad = new TouchPad(activity);
        this.stepThreshold = dp(30);
        this.root = buildUi();
        connectionListener = (selected, connected) -> {
            statusBar.setDevice(selected);
            statusBar.setConnected(connected);
            updateControlsVisibility();
        };
        remoteScreen.addConnectionListener(connectionListener);
        updateControlsVisibility();
    }

    View getView() {
        return root;
    }

    void setDevice(Device device) {
        this.device = device;
        this.type = device == null ? null : device.type;
        statusBar.setDevice(device);
        statusBar.setConnected(remoteScreen.isConnected());
        updateControlsVisibility();
    }

    void close() {
        remoteScreen.removeConnectionListener(connectionListener);
        touchPad.cancelPendingWork();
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

        hintView.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        MaterialUi.textAppearance(hintView,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        hintView.setPadding(dp(2), dp(8), dp(2), dp(6));
        content.addView(hintView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        content.addView(panel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout.LayoutParams padParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        padParams.setMargins(0, 0, 0, dp(6));
        panel.addView(touchPad, padParams);

        MaterialButton keyboard = MaterialUi.filledButton(activity,
                activity.getString(R.string.touchpad_keyboard));
        keyboard.setOnClickListener(view -> remoteScreen.showTextDialog());
        panel.addView(keyboard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        addArrowRow(panel, new Space(activity),
                controlButton("↑", activity.getString(R.string.touchpad_move_up),
                        () -> sendDirection("up", 19)),
                new Space(activity));
        addArrowRow(panel,
                controlButton("←", activity.getString(R.string.touchpad_move_left),
                        () -> sendDirection("left", 21)),
                controlButton("↓", activity.getString(R.string.touchpad_move_down),
                        () -> sendDirection("down", 20)),
                controlButton("→", activity.getString(R.string.touchpad_move_right),
                        () -> sendDirection("right", 22)));

        MaterialButton zoomOut = controlButton("−",
                activity.getString(R.string.touchpad_zoom_out), () -> zoom(false));
        MaterialButton zoomIn = controlButton("+",
                activity.getString(R.string.touchpad_zoom_in), () -> zoom(true));
        addPairRow(panel, zoomOut, zoomIn);
        return window;
    }

    private void addArrowRow(LinearLayout content, View left, View center, View right) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(3), 0, dp(3));
        row.addView(left, new LinearLayout.LayoutParams(0, dp(50), 1f));
        row.addView(center, new LinearLayout.LayoutParams(0, dp(50), 1f));
        row.addView(right, new LinearLayout.LayoutParams(0, dp(50), 1f));
        content.addView(row);
    }

    private void addPairRow(LinearLayout content, View left, View right) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(3), 0, dp(3));
        LinearLayout.LayoutParams leftParams =
                new LinearLayout.LayoutParams(0, dp(50), 1f);
        leftParams.setMarginEnd(dp(4));
        row.addView(left, leftParams);
        LinearLayout.LayoutParams rightParams =
                new LinearLayout.LayoutParams(0, dp(50), 1f);
        rightParams.setMarginStart(dp(4));
        row.addView(right, rightParams);
        content.addView(row);
    }

    private void sendDirection(String keyName, int atvKeyCode) {
        if (type == Device.Type.FREEBOX_HID) {
            int step = dp(12);
            switch (keyName) {
                case "up":
                    remoteScreen.sendMouseMove(0, -step);
                    break;
                case "down":
                    remoteScreen.sendMouseMove(0, step);
                    break;
                case "left":
                    remoteScreen.sendMouseMove(-step, 0);
                    break;
                case "right":
                    remoteScreen.sendMouseMove(step, 0);
                    break;
                default:
                    break;
            }
            return;
        }
        remoteScreen.sendKeyPress(keyName, atvKeyCode);
    }

    private void zoom(boolean zoomIn) {
        if (type == Device.Type.FREEBOX) {
            toast(activity.getString(R.string.touchpad_zoom_unavailable));
            return;
        }
        remoteScreen.sendKeyPress(zoomIn ? "zoom_in" : "zoom_out",
                zoomIn ? 168 : 169);
    }

    private void updateControlsVisibility() {
        boolean connected = device != null && remoteScreen.isConnected();
        if (connected) {
            hintView.setText("");
            hintView.setVisibility(View.GONE);
            panel.setVisibility(View.VISIBLE);
            touchPad.setPadHint("");
            return;
        }
        touchPad.cancelPendingWork();
        touchPad.setPadHint("");
        panel.setVisibility(View.GONE);
        hintView.setVisibility(View.VISIBLE);
        hintView.setText(device == null
                ? R.string.touchpad_select_device
                : R.string.touchpad_connect_device);
    }

    private MaterialButton controlButton(String label) {
        return controlButton(label, label, null);
    }

    private MaterialButton controlButton(String label, String description, Runnable action) {
        MaterialButton button = MaterialUi.tonalButton(activity, label);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                label.length() == 1 ? 22 : 14);
        button.setContentDescription(description);
        button.setCornerRadius(dp(12));
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(6), 0, dp(6), 0);
        if (action != null) {
            button.setOnClickListener(view -> action.run());
        }
        return button;
    }

    private final class TouchPad extends View {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private final int touchSlop;
        private final int padNormal;
        private final int padPressed;
        private final int padOutline;
        private final int padCrosshair;
        private final int padDot;
        private String padHint = "";

        private float lastX;
        private float lastY;
        private float downX;
        private float downY;
        private float pendingX;
        private float pendingY;
        private float stepX;
        private float stepY;
        private boolean moved;
        private boolean pressed;
        private boolean flushScheduled;
        private long lastFlushAt;
        private final Runnable flushRunnable = this::flushMouse;

        TouchPad(Context context) {
            super(context);
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            padNormal = MaterialUi.color(context, MaterialUi.COLOR_SURFACE_CONTAINER);
            padPressed = MaterialUi.color(context,
                    MaterialUi.COLOR_SURFACE_CONTAINER_HIGH);
            padOutline = MaterialUi.color(context, MaterialUi.COLOR_OUTLINE_VARIANT);
            padCrosshair = MaterialUi.alpha(
                    MaterialUi.color(context, MaterialUi.COLOR_OUTLINE), 0.55f);
            padDot = MaterialUi.color(context, MaterialUi.COLOR_PRIMARY);
            padHint = context.getString(R.string.touchpad_no_device);
            setContentDescription(context.getString(R.string.touchpad_panel));
            setFocusable(true);
            textPaint.setColor(MaterialUi.color(context,
                    MaterialUi.COLOR_ON_SURFACE_VARIANT));
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(dp(13));
        }

        void setPadHint(String hint) {
            padHint = hint == null ? "" : hint;
            invalidate();
        }

        /**
         * Drops a pending flush so a callback queued before teardown cannot
         * reach a closed RemoteScreen executor.
         */
        void cancelPendingWork() {
            removeCallbacks(flushRunnable);
            flushScheduled = false;
            pendingX = 0;
            pendingY = 0;
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelPendingWork();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float inset = dp(2);
            bounds.set(inset, inset, getWidth() - inset, getHeight() - inset);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(pressed ? padPressed : padNormal);
            canvas.drawRoundRect(bounds, dp(14), dp(14), paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(padOutline);
            canvas.drawRoundRect(bounds, dp(14), dp(14), paint);

            paint.setStrokeWidth(dp(1));
            paint.setColor(padCrosshair);
            canvas.drawLine(getWidth() / 2f, dp(18),
                    getWidth() / 2f, getHeight() - dp(18), paint);
            canvas.drawLine(dp(18), getHeight() / 2f,
                    getWidth() - dp(18), getHeight() / 2f, paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(padDot);
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, dp(3), paint);

            if (!TextUtils.isEmpty(padHint)) {
                String[] lines = padHint.split("\n");
                float lineHeight = textPaint.getTextSize() * 1.35f;
                float start = getHeight() / 2f
                        - ((lines.length - 1) * lineHeight) / 2f + dp(24);
                for (String line : lines) {
                    canvas.drawText(line, getWidth() / 2f, start, textPaint);
                    start += lineHeight;
                }
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    lastX = event.getX();
                    lastY = event.getY();
                    downX = lastX;
                    downY = lastY;
                    pendingX = 0;
                    pendingY = 0;
                    stepX = 0;
                    stepY = 0;
                    moved = false;
                    pressed = true;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    handleMove(event.getX(), event.getY());
                    return true;
                case MotionEvent.ACTION_UP:
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    if (type == Device.Type.FREEBOX_HID) {
                        flushMouse();
                    }
                    if (!moved) {
                        performClick();
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        if (type == Device.Type.FREEBOX_HID) {
                            remoteScreen.sendMouseClick();
                        } else if (type != null) {
                            remoteScreen.sendKeyPress("ok", 23);
                        }
                    }
                    resetTouch();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    resetTouch();
                    return true;
                default:
                    return false;
            }
        }

        private void handleMove(float x, float y) {
            float dx = x - lastX;
            float dy = y - lastY;
            lastX = x;
            lastY = y;
            if (!moved) {
                float totalX = x - downX;
                float totalY = y - downY;
                if (totalX * totalX + totalY * totalY
                        > (float) touchSlop * touchSlop) {
                    moved = true;
                }
            }

            if (type == Device.Type.FREEBOX_HID) {
                pendingX += dx * 0.8f;
                pendingY += dy * 0.8f;
                long now = SystemClock.uptimeMillis();
                if (now - lastFlushAt >= 20) {
                    flushMouse();
                } else if (!flushScheduled) {
                    flushScheduled = true;
                    postDelayed(flushRunnable, 20);
                }
            } else if (type != null) {
                stepX += dx;
                stepY += dy;
                while (Math.abs(stepX) >= stepThreshold
                        || Math.abs(stepY) >= stepThreshold) {
                    if (Math.abs(stepX) >= Math.abs(stepY)) {
                        if (stepX > 0) {
                            sendDirection("right", 22);
                            stepX -= stepThreshold;
                        } else {
                            sendDirection("left", 21);
                            stepX += stepThreshold;
                        }
                    } else {
                        if (stepY > 0) {
                            sendDirection("down", 20);
                            stepY -= stepThreshold;
                        } else {
                            sendDirection("up", 19);
                            stepY += stepThreshold;
                        }
                    }
                }
            }
        }

        private void resetTouch() {
            removeCallbacks(flushRunnable);
            flushScheduled = false;
            pressed = false;
            pendingX = 0;
            pendingY = 0;
            stepX = 0;
            stepY = 0;
            invalidate();
        }

        private void flushMouse() {
            flushScheduled = false;
            int moveX = (int) pendingX;
            int moveY = (int) pendingY;
            pendingX -= moveX;
            pendingY -= moveY;
            if (moveX != 0 || moveY != 0) {
                lastFlushAt = SystemClock.uptimeMillis();
                remoteScreen.sendMouseMove(moveX, moveY);
            }
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }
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
