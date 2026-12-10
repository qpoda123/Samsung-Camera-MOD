package dev.qp.zoom;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.text.Editable;
import android.text.TextWatcher;
import android.os.Handler;
import android.os.Looper;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.Toast;
import android.widget.EditText;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

public class SettingsActivity extends Activity {
    static final String PREFS = "zoom";
    /** Ready-made camera settings: preference name, camera request key. Value -1 = leave stock. */
    static final String[][] PRESETS = {
            {"ov_adaptivePixel", "samsung.android.control.adaptivePixelMode"},
            {"ov_liveHdr", "samsung.android.control.liveHdrMode"},
            {"ov_edge", "samsung.android.edge.mode"},
            {"ov_quality", "samsung.android.control.specialImageQualityPolicy"},
            {"ov_night", "samsung.android.control.superNightShotMode"},
            {"ov_lens", "samsung.android.control.lensDistortionCorrectionMode"},
    };
    private static final float[] FACTORS = {1f, 1.5f, 2f, 3f};
    private static final String[] LABELS = {"Stock", "1.5x stock", "2x stock", "3x stock"};

    private SharedPreferences prefs;
    private LinearLayout root;

    @SuppressWarnings("deprecation")
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        setContentView(scroll);

        try {
            // LSPosed makes this readable from the Camera process.
            prefs = getSharedPreferences(PREFS, Context.MODE_WORLD_READABLE);
        } catch (SecurityException e) {
            text("Enable this module in LSPosed, then reopen this screen.");
            return;
        }
        text("Force stop Camera after changing anything.");
        factor("Limits of 100x or more (Photo)", "factorHigh");
        factor("Lower limits (Video and others)", "factorLow");
        toggle("Extra button in the top row", "topButton", true);
        toggle("Extra button in the bottom row", "bottomButton", true);
        text("Photos above 100x (experimental, can break photos)");
        toggle("Super-resolution up to 100x, then upscale", "srFix", false);
        choice("Upscaling method", "upscaler", 1, "Bilinear (soft)", "Bicubic", "Lanczos (crisp)");
        choice("Extra sharpening", "sharpening", 1, "Off", "Low", "Medium", "High");
        text("Camera settings to try (experimental). Stock leaves the app's own choice. "
                + "Force stop Camera after each change and change one at a time.");
        preset("Adaptive pixel mode (app uses 0 = on)", "ov_adaptivePixel", "Stock", "0 (on)", "1 (off)");
        preset("Live HDR mode (app uses 2)", "ov_liveHdr", "Stock", "0", "1", "2");
        preset("Edge / sharpening mode (app uses 0)", "ov_edge", "Stock", "0", "1", "2");
        preset("Special image quality policy (app uses 2)", "ov_quality", "Stock", "0", "1", "2");
        preset("Super night shot mode (app uses 1)", "ov_night", "Stock", "0", "1", "2");
        preset("Lens distortion correction (app uses 0)", "ov_lens", "Stock", "0", "1");
        preset("Horizon level control (HAL, video, very experimental)", "ov_horizon", "Stock", "0 (off)", "1 (on)");
        text("Other camera settings, one per line as key=value. This overrides the choices above. "
                + "Empty means none.\n"
                + "Example: samsung.android.control.adaptivePixelMode=1\n"
                + "Applies to every camera setting that uses that key, so a wrong value can break photos. "
                + "Remove the line to undo.");
        EditText box = new EditText(this);
        box.setText(prefs.getString("overrides", ""));
        box.setMinLines(3);
        box.setHint("samsung.android.control.adaptivePixelMode=1");
        box.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                prefs.edit().putString("overrides", s.toString()).apply();
            }
        });
        root.addView(box);
        toggle("Debug logging", "debug", false);
        logButtons();
    }

    private void text(String s) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setPadding(0, 24, 0, 8);
        root.addView(v);
    }

    private void factor(String title, String key) {
        text(title);
        Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, LABELS));
        float current = prefs.getFloat(key, 2f);
        for (int i = 0; i < FACTORS.length; i++) {
            if (FACTORS[i] == current) spinner.setSelection(i);
        }
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                prefs.edit().putFloat(key, FACTORS[pos]).apply();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        root.addView(spinner);
    }

    /** Records a root logcat while you take photos, then saves a .txt file to Downloads. */
    private void logButtons() {
        text("Debug log file for sending to the developer. Needs root: allow it when asked.\n"
                + "1. Turn on Debug logging above and force stop Camera.\n"
                + "2. Press Start, open Camera, take the photos you want checked (zoomed or not).\n"
                + "3. Come back here and press Stop and save. The file goes to Downloads.");
        TextView status = new TextView(this);
        Button button = new Button(this);
        root.addView(button);
        root.addView(status);
        Handler ui = new Handler(Looper.getMainLooper());
        Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (LogCollector.isRunning()) {
                status.setText("Recording... " + LogCollector.keptLines() + " lines kept");
                ui.postDelayed(tick[0], 1000);
            }
        };
        Runnable refresh = () -> button.setText(LogCollector.isRunning() ? "Stop and save log" : "Start log capture");
        refresh.run();
        if (LogCollector.isRunning()) tick[0].run();
        button.setOnClickListener(v -> {
            if (!LogCollector.isRunning()) {
                button.setEnabled(false);
                status.setText("Asking for root... tap Allow if your root manager asks.");
                new Thread(() -> {
                    String error = LogCollector.start();
                    ui.post(() -> {
                        button.setEnabled(true);
                        status.setText(error == null ? "Recording..." : error);
                        refresh.run();
                        if (error == null) tick[0].run();
                    });
                }).start();
            } else {
                button.setEnabled(false);
                status.setText("Saving...");
                new Thread(() -> {
                    String result = LogCollector.stopAndSave(this);
                    ui.post(() -> {
                        button.setEnabled(true);
                        boolean failed = result.startsWith("Failed");
                        status.setText(failed ? result : "Saved to Downloads: " + result);
                        Toast.makeText(this, failed ? result : "Saved " + result, Toast.LENGTH_LONG).show();
                        refresh.run();
                    });
                }).start();
            }
        });
    }

    /** First entry is Stock (saved as -1); the others save 0, 1, 2... */
    private void preset(String title, String key, String... labels) {
        text(title);
        Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, labels));
        spinner.setSelection(Math.max(0, Math.min(labels.length - 1, prefs.getInt(key, -1) + 1)));
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                prefs.edit().putInt(key, pos - 1).apply();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        root.addView(spinner);
    }

    private void choice(String title, String key, int def, String... labels) {
        text(title);
        Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, labels));
        spinner.setSelection(prefs.getInt(key, def));
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                prefs.edit().putInt(key, pos).apply();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        root.addView(spinner);
    }

    private void toggle(String title, String key, boolean def) {
        Switch s = new Switch(this);
        s.setText(title);
        s.setPadding(0, 24, 0, 8);
        s.setChecked(prefs.getBoolean(key, def));
        s.setOnCheckedChangeListener((button, on) -> prefs.edit().putBoolean(key, on).apply());
        root.addView(s);
    }
}
