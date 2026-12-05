package com.snesrecomp.supermetroid;

import android.content.Context;
import android.content.res.AssetManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The title's mod packages (mods/preloaded in the repository), shipped as APK
 * assets, and the player's selection in state.toml.
 *
 * The native host initializes the framework's mod runtime from
 * <data dir>/mods/preloaded and activates the enabled features once, before
 * the first frame (snesrecomp runner/src/mod_runtime.cpp). On desktop the
 * recomp-ui launcher edits state.toml; Android has no launcher, so
 * {@link ModsActivity} edits it with the same format and rules: enabling a
 * feature enables what it requires, disabling one disables its dependents, and
 * features claiming the same plugin are alternatives.
 */
final class ModCatalog {
    static final String ASSET_ROOT = "mods/preloaded/packages";

    static final class Choice {
        String value = "";
        String label = "";
    }

    static final class Option {
        String id = "";
        String label = "";
        String description = "";
        String type = "boolean";
        String defaultValue = "";
        int min, max = 1, step = 1;
        final List<Choice> choices = new ArrayList<>();
    }

    static final class Feature {
        Package pkg;
        String id = "";
        String name = "";
        String description = "";
        String group = "";
        boolean defaultEnabled;
        boolean experimental;
        final List<String> requires = new ArrayList<>();
        final List<String> distinctOptions = new ArrayList<>();
        final List<String> plugins = new ArrayList<>();
        final List<Option> options = new ArrayList<>();

        String key() { return pkg.id + "/" + id; }
    }

    static final class Package {
        String id = "";
        String version = "";
        String name = "";
        final List<Feature> features = new ArrayList<>();
    }

    final List<Package> packages = new ArrayList<>();
    final Map<String, Feature> byKey = new LinkedHashMap<>();
    /** "pkg/feature" -> enabled; and option values, "pkg/feature/option" -> value. */
    final Map<String, Boolean> enabled = new LinkedHashMap<>();
    final Map<String, String> values = new LinkedHashMap<>();

    private ModCatalog() {}

    static File catalogRoot(Context context) {
        return new File(context.getFilesDir(), "mods/preloaded");
    }

    /** Loads the packages from the APK and the player's state.toml, if any. */
    static ModCatalog load(Context context) throws IOException {
        ModCatalog catalog = new ModCatalog();
        AssetManager assets = context.getAssets();
        String[] ids = assets.list(ASSET_ROOT);
        if (ids != null) {
            java.util.Arrays.sort(ids);
            for (String id : ids) {
                String[] versions = assets.list(ASSET_ROOT + "/" + id);
                if (versions == null || versions.length == 0) continue;
                java.util.Arrays.sort(versions);
                String path = ASSET_ROOT + "/" + id + "/" + versions[versions.length - 1] + "/manifest.toml";
                try (InputStream in = assets.open(path)) {
                    catalog.parseManifest(in);
                }
            }
        }
        for (Feature f : catalog.byKey.values()) {
            catalog.enabled.put(f.key(), f.defaultEnabled);
            for (Option o : f.options) {
                catalog.values.put(f.key() + "/" + o.id, o.defaultValue);
            }
        }
        File state = new File(catalogRoot(context), "state.toml");
        if (state.isFile()) {
            try (InputStream in = new FileInputStream(state)) {
                catalog.parseState(in);
            }
        }
        return catalog;
    }

    /**
     * Copies the shipped packages into the data directory, where the native
     * mod runtime reads them. Packages are build output and are replaced;
     * state.toml is the player's and is kept.
     */
    static void installPackages(Context context) throws IOException {
        File root = new File(catalogRoot(context), "packages");
        deleteTree(root);
        copyAssetTree(context.getAssets(), ASSET_ROOT, root);
    }

    private static void copyAssetTree(AssetManager assets, String path, File target) throws IOException {
        String[] children = assets.list(path);
        if (children == null || children.length == 0) {
            File parent = target.getParentFile();
            if (parent != null) parent.mkdirs();
            try (InputStream in = assets.open(path); OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[16 * 1024];
                int n;
                while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            }
            return;
        }
        target.mkdirs();
        for (String child : children) {
            copyAssetTree(assets, path + "/" + child, new File(target, child));
        }
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteTree(child);
        }
        file.delete();
    }

    // ── selection rules (mirror mod_runtime.cpp) ─────────────────────────

    boolean isEnabled(Feature f) {
        Boolean on = enabled.get(f.key());
        return on != null && on;
    }

    void setEnabled(Feature f, boolean on) {
        if (on) enableWithRequirements(f);
        else disableWithDependents(f);
    }

    private void enableWithRequirements(Feature f) {
        if (isEnabled(f)) return;
        enabled.put(f.key(), true);
        // A rival claims one of the same plugins: selecting this one is a choice.
        for (Feature other : byKey.values()) {
            if (other == f || !isEnabled(other)) continue;
            for (String plugin : f.plugins) {
                if (other.plugins.contains(plugin)) {
                    disableWithDependents(other);
                    break;
                }
            }
        }
        for (String req : f.requires) {
            Feature r = byKey.get(req);
            if (r != null) enableWithRequirements(r);
        }
    }

    private void disableWithDependents(Feature f) {
        if (!isEnabled(f)) return;
        enabled.put(f.key(), false);
        for (Feature other : byKey.values()) {
            if (other.requires.contains(f.key())) disableWithDependents(other);
        }
    }

    String value(Feature f, Option o) {
        String v = values.get(f.key() + "/" + o.id);
        return v != null ? v : o.defaultValue;
    }

    void setValue(Feature f, Option o, String v) {
        values.put(f.key() + "/" + o.id, v);
    }

    /** Labels of an enabled feature's options that must differ but do not, or null. */
    String distinctConflict(Feature f) {
        if (!isEnabled(f) || f.distinctOptions.isEmpty()) return null;
        Map<String, String> seen = new LinkedHashMap<>();
        for (String id : f.distinctOptions) {
            for (Option o : f.options) {
                if (!o.id.equals(id)) continue;
                String v = value(f, o);
                if (seen.containsKey(v)) return seen.get(v) + " / " + o.label;
                seen.put(v, o.label);
            }
        }
        return null;
    }

    /** Writes state.toml atomically, in the runtime's own format. */
    void save(Context context) throws IOException {
        File root = catalogRoot(context);
        root.mkdirs();
        StringBuilder out = new StringBuilder("format_version = 1\n");
        for (Package p : packages) {
            out.append("\n[[package]]\nid = ").append(quote(p.id))
               .append("\nversion = ").append(quote(p.version)).append('\n');
        }
        for (Package p : packages) {
            for (Feature f : p.features) {
                out.append("\n[[feature]]\npackage_id = ").append(quote(p.id))
                   .append("\nid = ").append(quote(f.id))
                   .append("\nenabled = ").append(isEnabled(f) ? "true" : "false").append('\n');
                if (!f.options.isEmpty()) {
                    out.append("\n[feature.values]\n");
                    for (Option o : f.options) {
                        out.append(o.id).append(" = ").append(quote(value(f, o))).append('\n');
                    }
                }
            }
        }
        File temp = new File(root, "state.toml.tmp");
        try (OutputStream os = new FileOutputStream(temp)) {
            os.write(out.toString().getBytes(StandardCharsets.UTF_8));
        }
        File target = new File(root, "state.toml");
        if (!temp.renameTo(target)) {
            temp.delete();
            throw new IOException("could not write state.toml");
        }
    }

    // ── a TOML subset: what manifest.toml and state.toml use ─────────────

    private void parseManifest(InputStream in) throws IOException {
        Package pkg = new Package();
        Feature feature = null;
        Option option = null;
        Choice choice = null;
        String table = "";
        String pluginFeature = null;
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String raw;
        while ((raw = reader.readLine()) != null) {
            String line = stripComment(raw).trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("[")) {
                table = line;
                if (line.equals("[[feature]]")) {
                    feature = new Feature();
                    feature.pkg = pkg;
                    pkg.features.add(feature);
                } else if (line.equals("[[option]]")) {
                    option = new Option();
                    choice = null;
                } else if (line.equals("[[option.choice]]") && option != null) {
                    choice = new Choice();
                    option.choices.add(choice);
                } else if (line.equals("[[plugin]]")) {
                    pluginFeature = null;
                }
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String key = line.substring(0, eq).trim();
            String value = parseValue(line.substring(eq + 1).trim());
            switch (table) {
                case "":
                    if (key.equals("id")) pkg.id = value;
                    else if (key.equals("version")) pkg.version = value;
                    else if (key.equals("name")) pkg.name = value;
                    break;
                case "[[feature]]":
                    if (feature == null) break;
                    if (key.equals("id")) feature.id = value;
                    else if (key.equals("name")) feature.name = value;
                    else if (key.equals("description")) feature.description = value;
                    else if (key.equals("group")) feature.group = value;
                    else if (key.equals("default_enabled")) feature.defaultEnabled = value.equals("true");
                    else if (key.equals("experimental")) feature.experimental = value.equals("true");
                    else if (key.equals("requires")) splitInto(value, feature.requires);
                    else if (key.equals("distinct_options")) splitInto(value, feature.distinctOptions);
                    break;
                case "[[option]]":
                    if (option == null) break;
                    if (key.equals("feature")) {
                        Feature owner = findFeature(pkg, value);
                        if (owner != null) owner.options.add(option);
                    } else if (key.equals("id")) option.id = value;
                    else if (key.equals("label")) option.label = value;
                    else if (key.equals("description")) option.description = value;
                    else if (key.equals("type")) option.type = value;
                    else if (key.equals("default")) option.defaultValue = value;
                    else if (key.equals("min")) option.min = parseInt(value, 0);
                    else if (key.equals("max")) option.max = parseInt(value, 1);
                    else if (key.equals("step")) option.step = Math.max(1, parseInt(value, 1));
                    break;
                case "[[option.choice]]":
                    if (choice == null) break;
                    if (key.equals("value")) choice.value = value;
                    else if (key.equals("label")) choice.label = value;
                    break;
                case "[[plugin]]":
                    if (key.equals("feature")) pluginFeature = value;
                    else if (key.equals("id") && pluginFeature != null) {
                        Feature owner = findFeature(pkg, pluginFeature);
                        if (owner != null) owner.plugins.add(value);
                    }
                    break;
                default:
                    break;
            }
        }
        if (pkg.id.isEmpty()) return;
        packages.add(pkg);
        for (Feature f : pkg.features) {
            byKey.put(f.key(), f);
        }
    }

    private void parseState(InputStream in) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String table = "";
        String pkg = null, feature = null;
        String raw;
        while ((raw = reader.readLine()) != null) {
            String line = stripComment(raw).trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("[")) {
                if (line.equals("[[feature]]")) {
                    pkg = null;
                    feature = null;
                }
                if (!line.equals("[feature.values]")) {
                    table = line;
                } else {
                    table = "values";
                }
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String key = line.substring(0, eq).trim();
            String value = parseValue(line.substring(eq + 1).trim());
            if (table.equals("[[feature]]")) {
                if (key.equals("package_id")) pkg = value;
                else if (key.equals("id")) feature = value;
                else if (key.equals("enabled") && pkg != null && feature != null
                        && byKey.containsKey(pkg + "/" + feature)) {
                    enabled.put(pkg + "/" + feature, value.equals("true"));
                }
            } else if (table.equals("values") && pkg != null && feature != null
                    && byKey.containsKey(pkg + "/" + feature)) {
                values.put(pkg + "/" + feature + "/" + key, value);
            }
        }
    }

    private static Feature findFeature(Package pkg, String id) {
        for (Feature f : pkg.features) {
            if (f.id.equals(id)) return f;
        }
        return null;
    }

    private static void splitInto(String list, List<String> out) {
        for (String part : list.split(",")) {
            String t = part.trim();
            if (!t.isEmpty()) out.add(t);
        }
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** A '#' outside a string starts a comment. */
    private static String stripComment(String line) {
        boolean inString = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && inString) {
                i++;
            } else if (c == '"') {
                inString = !inString;
            } else if (c == '#' && !inString) {
                return line.substring(0, i);
            }
        }
        return line;
    }

    /** Basic strings lose their quotes and escapes; numbers and booleans stay as text. */
    private static String parseValue(String v) {
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i < v.length() - 1; i++) {
                char c = v.charAt(i);
                if (c == '\\' && i + 1 < v.length() - 1) {
                    char n = v.charAt(++i);
                    switch (n) {
                        case 'n': sb.append('\n'); break;
                        case 't': sb.append('\t'); break;
                        case 'r': sb.append('\r'); break;
                        default: sb.append(n); break;
                    }
                } else {
                    sb.append(c);
                }
            }
            return sb.toString();
        }
        return v;
    }

    private static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            if (c == '\\' || c == '"') out.append('\\').append(c);
            else if (c == '\n') out.append("\\n");
            else if (c == '\r') out.append("\\r");
            else if (c == '\t') out.append("\\t");
            else out.append(c);
        }
        return out.append('"').toString();
    }
}
