package fr.tangoman.freeremote;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.shape.MaterialShapeDrawable;
import com.google.android.material.shape.ShapeAppearanceModel;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

/**
 * Small bridge between the programmatic UI and the Material 3 design system.
 *
 * <p>All colors are resolved from the current theme, so every screen follows
 * the system light or dark setting without hard-coded values.</p>
 */
final class MaterialUi {

    static final int COLOR_PRIMARY = com.google.android.material.R.attr.colorPrimary;
    static final int COLOR_ON_PRIMARY = com.google.android.material.R.attr.colorOnPrimary;
    static final int COLOR_PRIMARY_CONTAINER =
            com.google.android.material.R.attr.colorPrimaryContainer;
    static final int COLOR_ON_PRIMARY_CONTAINER =
            com.google.android.material.R.attr.colorOnPrimaryContainer;
    static final int COLOR_SECONDARY_CONTAINER =
            com.google.android.material.R.attr.colorSecondaryContainer;
    static final int COLOR_ON_SECONDARY_CONTAINER =
            com.google.android.material.R.attr.colorOnSecondaryContainer;
    static final int COLOR_ERROR = com.google.android.material.R.attr.colorError;
    static final int COLOR_SURFACE = com.google.android.material.R.attr.colorSurface;
    static final int COLOR_ON_SURFACE = com.google.android.material.R.attr.colorOnSurface;
    static final int COLOR_ON_SURFACE_VARIANT =
            com.google.android.material.R.attr.colorOnSurfaceVariant;
    static final int COLOR_SURFACE_VARIANT =
            com.google.android.material.R.attr.colorSurfaceVariant;
    static final int COLOR_SURFACE_CONTAINER_LOW =
            com.google.android.material.R.attr.colorSurfaceContainerLow;
    static final int COLOR_SURFACE_CONTAINER =
            com.google.android.material.R.attr.colorSurfaceContainer;
    static final int COLOR_SURFACE_CONTAINER_HIGH =
            com.google.android.material.R.attr.colorSurfaceContainerHigh;
    static final int COLOR_SURFACE_CONTAINER_HIGHEST =
            com.google.android.material.R.attr.colorSurfaceContainerHighest;
    static final int COLOR_OUTLINE = com.google.android.material.R.attr.colorOutline;
    static final int COLOR_OUTLINE_VARIANT =
            com.google.android.material.R.attr.colorOutlineVariant;

    private MaterialUi() {
    }

    static int color(Context context, int attr) {
        return MaterialColors.getColor(context, attr, Color.GRAY);
    }

    static ColorStateList colorState(Context context, int attr) {
        return ColorStateList.valueOf(color(context, attr));
    }

    static int alpha(int color, float factor) {
        return Color.argb(Math.round(255f * factor),
                Color.red(color), Color.green(color), Color.blue(color));
    }

    static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    static MaterialButton filledButton(Context context, CharSequence text) {
        MaterialButton button = new MaterialButton(context);
        button.setAllCaps(false);
        if (text != null) {
            button.setText(text);
        }
        return button;
    }

    static MaterialButton tonalButton(Context context, CharSequence text) {
        MaterialButton button = filledButton(context, text);
        button.setBackgroundTintList(colorState(context, COLOR_SECONDARY_CONTAINER));
        button.setTextColor(color(context, COLOR_ON_SECONDARY_CONTAINER));
        button.setIconTint(colorState(context, COLOR_ON_SECONDARY_CONTAINER));
        return button;
    }

    static MaterialButton outlinedButton(Context context, CharSequence text) {
        MaterialButton button = new MaterialButton(context, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setAllCaps(false);
        if (text != null) {
            button.setText(text);
        }
        return button;
    }

    static MaterialButton textButton(Context context, CharSequence text) {
        MaterialButton button = outlinedButton(context, text);
        button.setStrokeWidth(0);
        button.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        button.setTextColor(color(context, COLOR_PRIMARY));
        button.setIconTint(colorState(context, COLOR_PRIMARY));
        return button;
    }

    static void compact(MaterialButton button, Context context) {
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
    }

    static MaterialShapeDrawable shape(Context context, int fillAttr, float radiusDp) {
        return shape(context, fillAttr, radiusDp, 0, COLOR_OUTLINE_VARIANT);
    }

    static MaterialShapeDrawable shape(Context context, int fillAttr, float radiusDp,
                                      float strokeDp, int strokeAttr) {
        ShapeAppearanceModel model = new ShapeAppearanceModel()
                .withCornerSize(dp(context, radiusDp));
        MaterialShapeDrawable drawable = new MaterialShapeDrawable(model);
        drawable.setFillColor(ColorStateList.valueOf(color(context, fillAttr)));
        if (strokeDp > 0) {
            drawable.setStroke(dp(context, strokeDp), color(context, strokeAttr));
        }
        return drawable;
    }

    static Drawable selectableSurface(Context context, int fillAttr, float radiusDp) {
        MaterialShapeDrawable base = shape(context, fillAttr, radiusDp, 1,
                COLOR_OUTLINE_VARIANT);
        return new RippleDrawable(
                ColorStateList.valueOf(alpha(color(context, COLOR_PRIMARY), 0.12f)),
                base, null);
    }

    static MaterialCardView card(Context context) {
        MaterialCardView card = new MaterialCardView(context);
        card.setCardBackgroundColor(color(context, COLOR_SURFACE_CONTAINER_LOW));
        card.setRadius(dp(context, 16));
        card.setCardElevation(0);
        card.setStrokeWidth(0);
        return card;
    }

    static TextInputLayout input(Context context, CharSequence hint) {
        TextInputLayout layout = new TextInputLayout(context);
        layout.setHint(hint);
        layout.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        layout.setBoxCornerRadii(dp(context, 8), dp(context, 8),
                dp(context, 8), dp(context, 8));
        TextInputEditText edit = new TextInputEditText(layout.getContext());
        edit.setSingleLine(true);
        layout.addView(edit);
        return layout;
    }

    static TextInputEditText editText(TextInputLayout layout) {
        return (TextInputEditText) layout.getEditText();
    }

    /**
     * Wraps a text field with the horizontal padding used by Material dialog
     * content, so custom views line up with the title and message.
     */
    static View dialogField(Context context, TextInputLayout field) {
        FrameLayout wrapper = new FrameLayout(context);
        wrapper.setPadding(dp(context, 24), dp(context, 8), dp(context, 24), 0);
        wrapper.addView(field, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrapper;
    }

    static MaterialAlertDialogBuilder dialog(Context context) {
        return new MaterialAlertDialogBuilder(context);
    }

    static void textAppearance(TextView view, int style) {
        view.setTextAppearance(style);
    }
}
