package fr.tangoman.freeremote;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import com.google.android.material.radiobutton.MaterialRadioButton;

import java.util.Locale;

/**
 * Options tab. Currently exposes the application language. AppCompat stores
 * the choice and recreates the activity so every screen picks up the new
 * resources.
 */
final class OptionsScreen {

    private final Activity activity;
    private final SecurePrefs preferences;
    private final FrameLayout root;

    OptionsScreen(Activity activity, SecurePrefs preferences) {
        this.activity = activity;
        this.preferences = preferences;
        this.root = buildUi();
    }

    View getView() {
        return root;
    }

    void close() {
    }

    private FrameLayout buildUi() {
        FrameLayout window = new FrameLayout(activity);
        window.setBackgroundColor(MaterialUi.color(activity, MaterialUi.COLOR_SURFACE));

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        window.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(10), dp(16), dp(6));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(activity);
        title.setText(R.string.options_title);
        MaterialUi.textAppearance(title,
                com.google.android.material.R.style.TextAppearance_Material3_TitleLarge);
        title.setTextColor(MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE));
        content.addView(title);

        TextView caption = new TextView(activity);
        caption.setText(R.string.options_caption);
        MaterialUi.textAppearance(caption,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        caption.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        caption.setPadding(0, dp(2), 0, dp(16));
        content.addView(caption);

        TextView languageLabel = new TextView(activity);
        languageLabel.setText(R.string.options_language);
        MaterialUi.textAppearance(languageLabel,
                com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
        languageLabel.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        content.addView(languageLabel);

        TextView languageHint = new TextView(activity);
        languageHint.setText(R.string.options_language_hint);
        MaterialUi.textAppearance(languageHint,
                com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        languageHint.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        languageHint.setPadding(0, dp(2), 0, dp(6));
        content.addView(languageHint);

        RadioGroup languages = new RadioGroup(activity);
        languages.setOrientation(RadioGroup.VERTICAL);
        MaterialRadioButton english = languageOption(R.string.language_english, "en");
        MaterialRadioButton french = languageOption(R.string.language_french, "fr");
        MaterialRadioButton spanish = languageOption(R.string.language_spanish, "es");
        languages.addView(english);
        languages.addView(french);
        languages.addView(spanish);

        String current = currentLanguage();
        if ("fr".equals(current)) {
            french.setChecked(true);
        } else if ("es".equals(current)) {
            spanish.setChecked(true);
        } else {
            english.setChecked(true);
        }
        // Use click listeners rather than checked-state changes so tapping the
        // already selected language still pins it instead of leaving the app on
        // the system locale.
        english.setOnClickListener(view -> applyLanguage("en"));
        french.setOnClickListener(view -> applyLanguage("fr"));
        spanish.setOnClickListener(view -> applyLanguage("es"));

        LinearLayout.LayoutParams groupParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        groupParams.topMargin = dp(4);
        content.addView(languages, groupParams);

        TextView themeLabel = new TextView(activity);
        themeLabel.setText(R.string.options_theme);
        MaterialUi.textAppearance(themeLabel,
                com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
        themeLabel.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        themeLabel.setPadding(0, dp(18), 0, 0);
        content.addView(themeLabel);

        TextView themeHint = new TextView(activity);
        themeHint.setText(R.string.options_theme_hint);
        MaterialUi.textAppearance(themeHint,
                com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        themeHint.setTextColor(
                MaterialUi.color(activity, MaterialUi.COLOR_ON_SURFACE_VARIANT));
        themeHint.setPadding(0, dp(2), 0, dp(6));
        content.addView(themeHint);

        RadioGroup themes = new RadioGroup(activity);
        themes.setOrientation(RadioGroup.VERTICAL);
        MaterialRadioButton deviceTheme = themeOption(R.string.theme_device, "system");
        MaterialRadioButton lightTheme = themeOption(R.string.theme_light, "light");
        MaterialRadioButton darkTheme = themeOption(R.string.theme_dark, "dark");
        themes.addView(deviceTheme);
        themes.addView(lightTheme);
        themes.addView(darkTheme);

        String theme = preferences.getString(MainActivity.PREF_THEME, "system");
        if ("light".equals(theme)) {
            lightTheme.setChecked(true);
        } else if ("dark".equals(theme)) {
            darkTheme.setChecked(true);
        } else {
            deviceTheme.setChecked(true);
        }
        themes.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == lightTheme.getId()) {
                applyTheme("light");
            } else if (checkedId == darkTheme.getId()) {
                applyTheme("dark");
            } else if (checkedId == deviceTheme.getId()) {
                applyTheme("system");
            }
        });
        content.addView(themes, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return window;
    }

    private MaterialRadioButton languageOption(int label, String tag) {
        MaterialRadioButton button = new MaterialRadioButton(activity);
        button.setId(View.generateViewId());
        button.setText(label);
        button.setTag(tag);
        return button;
    }

    private MaterialRadioButton themeOption(int label, String tag) {
        MaterialRadioButton button = new MaterialRadioButton(activity);
        button.setId(View.generateViewId());
        button.setText(label);
        button.setTag(tag);
        return button;
    }

    private void applyTheme(String mode) {
        if (mode.equals(preferences.getString(MainActivity.PREF_THEME, "system"))) {
            return;
        }
        preferences.putString(MainActivity.PREF_THEME, mode);
        int nightMode;
        if ("light".equals(mode)) {
            nightMode = AppCompatDelegate.MODE_NIGHT_NO;
        } else if ("dark".equals(mode)) {
            nightMode = AppCompatDelegate.MODE_NIGHT_YES;
        } else {
            nightMode = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
        if (AppCompatDelegate.getDefaultNightMode() != nightMode) {
            AppCompatDelegate.setDefaultNightMode(nightMode);
        }
    }

    private void applyLanguage(String tag) {
        LocaleListCompat locales = AppCompatDelegate.getApplicationLocales();
        if (!locales.isEmpty() && locales.get(0) != null
                && tag.equals(locales.get(0).getLanguage())) {
            return;
        }
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag));
    }

    private static String currentLanguage() {
        LocaleListCompat locales = AppCompatDelegate.getApplicationLocales();
        if (!locales.isEmpty() && locales.get(0) != null) {
            return locales.get(0).getLanguage();
        }
        return Locale.getDefault().getLanguage();
    }

    private int dp(int value) {
        return MaterialUi.dp(activity, value);
    }
}
