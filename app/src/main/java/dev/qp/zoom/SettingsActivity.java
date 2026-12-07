package dev.qp.zoom;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

public class SettingsActivity extends Activity {
    static final String PREFS = "zoom";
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
        text("Experimental: change camera settings (one per line, key=value). Empty means stock.\n"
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
