package com.snesrecomp.supermetroid;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Gameplay and QoL mods: the same packages and state.toml the desktop
 * launcher's Mods page edits. Changes apply the next time the game starts,
 * because the host activates mod plugins once, before the first frame.
 * Built only from standard views, so a controller's D-pad and A button work.
 */
public class ModsActivity extends Activity {
    private ModCatalog catalog;
    private final List<Runnable> refreshers = new ArrayList<>();
    private boolean refreshing;
    private TextView warning;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            catalog = ModCatalog.load(this);
        } catch (IOException e) {
            Toast.makeText(this, getString(R.string.rom_error, e.getMessage()), Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        list.setPadding(pad, pad, pad, pad);

        TextView title = text(getString(R.string.mods_title), 22, true);
        list.addView(title);
        TextView hint = text(getString(R.string.mods_hint), 14, false);
        hint.setPadding(0, dp(4), 0, dp(8));
        list.addView(hint);
        warning = text("", 14, true);
        warning.setTextColor(Color.rgb(255, 170, 60));
        warning.setVisibility(View.GONE);
        list.addView(warning);

        // Group features the way the launcher does.
        Map<String, List<ModCatalog.Feature>> groups = new LinkedHashMap<>();
        for (ModCatalog.Package p : catalog.packages) {
            for (ModCatalog.Feature f : p.features) {
                String group = f.group.isEmpty() ? p.name : f.group;
                List<ModCatalog.Feature> g = groups.get(group);
                if (g == null) {
                    g = new ArrayList<>();
                    groups.put(group, g);
                }
                g.add(f);
            }
        }
        for (Map.Entry<String, List<ModCatalog.Feature>> group : groups.entrySet()) {
            TextView header = text(group.getKey(), 18, true);
            header.setPadding(0, dp(20), 0, dp(4));
            header.setTextColor(Color.rgb(120, 200, 255));
            list.addView(header);
            for (ModCatalog.Feature f : group.getValue()) {
                addFeature(list, f);
            }
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        Button done = new Button(this);
        done.setText(R.string.mods_done);
        done.setOnClickListener(v -> {
            if (save()) finish();
        });
        root.addView(done, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        refreshAll();
    }

    @Override
    public void onBackPressed() {
        if (save()) super.onBackPressed();
    }

    private boolean save() {
        for (ModCatalog.Feature f : catalog.byKey.values()) {
            String conflict = catalog.distinctConflict(f);
            if (conflict != null) {
                showWarning(getString(R.string.mods_conflict, f.name, conflict));
                return false;
            }
        }
        try {
            catalog.save(this);
            return true;
        } catch (IOException e) {
            showWarning(e.getMessage());
            return false;
        }
    }

    private void showWarning(String message) {
        warning.setText(message);
        warning.setVisibility(View.VISIBLE);
        warning.requestFocus();
    }

    private void addFeature(LinearLayout list, ModCatalog.Feature f) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(8), 0, dp(8));

        Switch toggle = new Switch(this);
        String name = f.experimental ? f.name + " " + getString(R.string.mods_experimental) : f.name;
        toggle.setText(name);
        toggle.setTextColor(Color.WHITE);
        toggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        toggle.setOnCheckedChangeListener((CompoundButton b, boolean on) -> {
            if (refreshing) return;
            catalog.setEnabled(f, on);
            refreshAll();  // requirements, dependents and rivals may change
        });
        box.addView(toggle);
        if (!f.description.isEmpty()) {
            TextView desc = text(f.description, 13, false);
            desc.setTextColor(Color.rgb(170, 170, 170));
            box.addView(desc);
        }

        List<View> optionViews = new ArrayList<>();
        for (ModCatalog.Option o : f.options) {
            View v = optionView(f, o);
            if (v != null) {
                box.addView(v);
                optionViews.add(v);
            }
        }
        refreshers.add(() -> {
            boolean on = catalog.isEnabled(f);
            toggle.setChecked(on);
            for (View v : optionViews) setEnabledDeep(v, on);
        });
        list.addView(box);
    }

    private View optionView(ModCatalog.Feature f, ModCatalog.Option o) {
        switch (o.type) {
            case "boolean": {
                CheckBox box = new CheckBox(this);
                box.setText(o.label);
                box.setTextColor(Color.WHITE);
                box.setPadding(dp(8), 0, 0, 0);
                box.setOnCheckedChangeListener((b, on) -> {
                    if (!refreshing) catalog.setValue(f, o, on ? "true" : "false");
                });
                refreshers.add(() -> box.setChecked("true".equals(catalog.value(f, o))));
                return indent(box);
            }
            case "choice":
            case "integer": {
                final List<String> values = new ArrayList<>();
                final List<String> labels = new ArrayList<>();
                if (o.type.equals("choice")) {
                    for (ModCatalog.Choice c : o.choices) {
                        values.add(c.value);
                        labels.add(c.label.isEmpty() ? c.value : c.label);
                    }
                } else {
                    for (int v = o.min; v <= o.max; v += o.step) {
                        values.add(Integer.toString(v));
                        labels.add(Integer.toString(v));
                    }
                }
                if (values.isEmpty()) return null;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                TextView label = text(o.label, 14, false);
                label.setPadding(dp(8), 0, dp(8), 0);
                row.addView(label);
                Spinner spinner = new Spinner(this, Spinner.MODE_DIALOG);
                ArrayAdapter<String> adapter = new ArrayAdapter<>(
                    this, android.R.layout.simple_spinner_item, labels);
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                spinner.setAdapter(adapter);
                spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                        if (!refreshing) catalog.setValue(f, o, values.get(pos));
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) {}
                });
                row.addView(spinner);
                refreshers.add(() -> {
                    int i = values.indexOf(catalog.value(f, o));
                    spinner.setSelection(Math.max(i, 0));
                });
                return indent(row);
            }
            default:
                return null;
        }
    }

    private static void setEnabledDeep(View v, boolean on) {
        v.setEnabled(on);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) setEnabledDeep(g.getChildAt(i), on);
        }
    }

    private View indent(View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(24));
        v.setLayoutParams(lp);
        return v;
    }

    private void refreshAll() {
        refreshing = true;
        for (Runnable r : refreshers) r.run();
        refreshing = false;
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
