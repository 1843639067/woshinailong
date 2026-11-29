package com.whoiswei.bushinailong.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import com.whoiswei.bushinailong.R;
import com.whoiswei.bushinailong.BuildConfig;
import com.whoiswei.bushinailong.config.Rule;
import com.whoiswei.bushinailong.config.RemoteRules;
import com.whoiswei.bushinailong.config.RuleMigration;
import com.whoiswei.bushinailong.config.RuleStore;
import com.whoiswei.bushinailong.config.RuntimeState;
import com.whoiswei.bushinailong.config.ScopeRequests;
import com.whoiswei.bushinailong.capture.SuperCaptureStatus;

public final class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<AppEntry> apps = new ArrayList<>();
    private final List<AppEntry> visible = new ArrayList<>();
    private RuleStore store;
    private AppAdapter adapter;
    private EditText search;
    private TextView count;
    private TextView state;
    private TextView empty;
    private boolean configuredOnly;
    private boolean showSystem;
    private int generation;
    private final Runnable remoteStateChanged = () -> runOnUiThread(() -> {
        if (!isDestroyed() && state != null) refreshState();
    });

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setDecorFitsSystemWindows(false);
        store = new RuleStore(this);
        store.restoreVisibility();
        LinearLayout page = column();
        page.setBackgroundColor(getColor(R.color.background));
        page.setPadding(dp(20), dp(12), dp(20), 0);
        // Keep all content clear of system bars on edge-to-edge Android versions.
        page.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                    android.view.WindowInsets.Type.systemBars()
                            | android.view.WindowInsets.Type.displayCutout()
                            | android.view.WindowInsets.Type.ime());
            view.setPadding(dp(20) + bars.left, dp(12) + bars.top,
                    dp(20) + bars.right, bars.bottom);
            return insets;
        });

        LinearLayout heading = row();
        TextView title = text(getString(R.string.app_name), 28, false);
        title.setTypeface(null, Typeface.BOLD);
        heading.addView(title, new LinearLayout.LayoutParams(0, dp(56), 1));
        heading.addView(icon(android.R.drawable.ic_menu_rotate, R.string.refresh, this::loadApps));
        heading.addView(icon(android.R.drawable.ic_menu_info_details, R.string.diagnostics, this::showState));
        page.addView(heading);
        state = text("", 13, true);
        state.setPadding(0, dp(3), 0, dp(8));
        page.addView(state);
        search = new EditText(this);
        search.setSingleLine(true);
        search.setTextSize(16);
        search.setHint(R.string.search);
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        search.setPadding(dp(12), 0, dp(12), 0);
        android.graphics.drawable.GradientDrawable searchBackground =
                new android.graphics.drawable.GradientDrawable();
        searchBackground.setColor(getColor(R.color.surface));
        searchBackground.setCornerRadius(dp(8));
        search.setBackground(searchBackground);
        page.addView(search, new LinearLayout.LayoutParams(-1, dp(52)));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                filter();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        RadioGroup filters = new RadioGroup(this);
        filters.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton all = radio(R.string.all_apps);
        RadioButton configured = radio(R.string.configured_apps);
        filters.addView(all, new RadioGroup.LayoutParams(0, dp(48), 1));
        filters.addView(configured, new RadioGroup.LayoutParams(0, dp(48), 1));
        all.setChecked(true);
        filters.setOnCheckedChangeListener((group, id) -> {
            configuredOnly = id == configured.getId();
            filter();
        });
        page.addView(filters);
        LinearLayout controls = row();
        count = text("", 12, true);
        controls.addView(count, new LinearLayout.LayoutParams(0, dp(44), 1));
        Switch systems = new Switch(this);
        systems.setText(R.string.show_system);
        systems.setTextSize(12);
        systems.setSwitchPadding(dp(8));
        systems.setOnCheckedChangeListener((button, checked) -> { showSystem = checked; filter(); });
        controls.addView(systems, new LinearLayout.LayoutParams(-2, dp(44)));
        page.addView(controls);
        page.addView(divider(), new LinearLayout.LayoutParams(-1, dp(1)));
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setClipToPadding(false);
        list.setPadding(0, dp(4), 0, dp(12));
        adapter = new AppAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> showRule(visible.get(position)));
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        empty = text(getString(R.string.loading), 15, true);
        empty.setGravity(Gravity.CENTER);
        page.addView(empty, new LinearLayout.LayoutParams(-1, dp(80)));
        list.setEmptyView(empty);
        setContentView(page);
        loadApps();
    }

    @Override protected void onResume() {
        super.onResume();
        RemoteRules.addListener(remoteStateChanged);
        if (state != null) refreshState();
    }

    @Override protected void onPause() {
        RemoteRules.removeListener(remoteStateChanged);
        super.onPause();
    }

    @Override protected void onDestroy() {
        generation++;
        worker.shutdownNow();
        super.onDestroy();
    }

    private void loadApps() {
        int current = ++generation;
        empty.setText(R.string.loading);
        worker.execute(() -> {
            List<AppEntry> loaded = new ArrayList<>();
            try {
                PackageManager pm = getPackageManager();
                for (ApplicationInfo info : pm.getInstalledApplications(0)) {
                    if (getPackageName().equals(info.packageName) || "android".equals(info.packageName)) continue;
                    loaded.add(new AppEntry(info, info.loadLabel(pm).toString()));
                }
                Collator collator = Collator.getInstance(Locale.getDefault());
                loaded.sort((a, b) -> collator.compare(a.label, b.label));
                runOnUiThread(() -> {
                    if (isDestroyed() || current != generation) return;
                    apps.clear();
                    apps.addAll(loaded);
                    empty.setText(R.string.empty);
                    filter();
                    refreshState();
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && current == generation) empty.setText(R.string.app_load_failed);
                });
            }
        });
    }

    private void filter() {
        if (adapter == null) return;
        String term = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        visible.clear();
        List<AppEntry> unconfigured = new ArrayList<>();
        for (AppEntry app : apps) {
            boolean enabled = store.get(app.info.packageName).enabled();
            if (configuredOnly && !enabled) continue;
            boolean system = (app.info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (!showSystem && system && !enabled) continue;
            if (!term.isEmpty() && !app.label.toLowerCase(Locale.ROOT).contains(term)
                    && !app.info.packageName.toLowerCase(Locale.ROOT).contains(term)) continue;
            if (enabled) visible.add(app);
            else unconfigured.add(app);
        }
        visible.addAll(unconfigured);
        count.setText(getString(R.string.configured_count, store.all().size()));
        adapter.notifyDataSetChanged();
    }

    private void refreshState() {
        boolean active = ModuleStatus.active();
        int code = currentReport("android") ? store.runtime().getInt("android.code", 0) : 0;
        boolean system = code == RuntimeState.SYSTEM_READY;
        int description = switch (code) {
            case RuntimeState.SYSTEM_READY -> R.string.system_ready;
            case RuntimeState.LAYER_FAILED -> R.string.system_failed;
            case RuntimeState.CAPTURE_UNAVAILABLE -> R.string.capture_unavailable;
            case RuntimeState.SKIP_UNAVAILABLE -> R.string.skip_unavailable;
            case RuntimeState.WINDOW_UNAVAILABLE -> R.string.window_unavailable;
            case RuntimeState.PREVIEW_UNAVAILABLE -> R.string.preview_unavailable;
            case RuntimeState.FOCUS_UNAVAILABLE -> R.string.focus_unavailable;
            default -> R.string.system_missing;
        };
        RemoteRules.State sync = RemoteRules.state();
        if (sync == RemoteRules.State.UNSUPPORTED) description = R.string.modern_api_required;
        else if (sync == RemoteRules.State.FAILED) description = R.string.rule_sync_failed;
        else if (sync != RemoteRules.State.SYNCED) description = R.string.rule_sync_pending;
        if (RuleMigration.failed()) description = R.string.rule_migration_failed;
        state.setText(getString(R.string.state_format, getString(active ? R.string.active : R.string.inactive),
                getString(description)));
        state.setTextColor(getColor(active && system && sync == RemoteRules.State.SYNCED ? R.color.accent : R.color.warning));
    }

    private void showState() {
        refreshState();
        new AlertDialog.Builder(this).setTitle(R.string.state_title)
                .setMessage(state.getText() + "\n\n" + getString(R.string.state_body))
                .setPositiveButton(R.string.close, null).show();
    }

    private void showRule(AppEntry app) {
        Rule rule = store.get(app.info.packageName);
        LinearLayout content = column();
        content.setPadding(dp(24), dp(12), dp(24), dp(12));
        TextView pkg = text(app.info.packageName, 12, true);
        pkg.setTextIsSelectable(true);
        content.addView(pkg);
        boolean loaded = currentReport(app.info.packageName);
        content.addView(text(getString(!loaded ? R.string.rule_not_loaded
                : store.runtime().getInt(app.info.packageName + ".code", 0) == 4
                ? R.string.rule_failed : R.string.rule_loaded), 12, true));
        TextView scopeState = text("", 12, true);
        scopeState.setVisibility(View.GONE);
        content.addView(scopeState);
        Switch privacy = setting(content, R.string.privacy, R.string.privacy_summary, rule.privacy);
        Switch security = setting(content, R.string.security, R.string.security_summary, rule.security);
        Switch disableSecure = setting(content, R.string.disable_secure, R.string.disable_secure_summary, rule.disableSecure);
        Switch superCapture = setting(content, R.string.super_capture, R.string.super_capture_summary, rule.superCapture);
        content.addView(text(superState(app.info.packageName), 12, true));
        TextView category = text(getString(R.string.dont_watch), 13, false);
        category.setTextColor(getColor(R.color.accent));
        category.setPadding(0, dp(20), 0, dp(4));
        content.addView(category);
        Switch hide = setting(content, R.string.hide_capture, R.string.hide_capture_summary, rule.hideCapture);
        Switch foreground = setting(content, R.string.foreground, R.string.foreground_summary, rule.foreground);
        Switch legacy = setting(content, R.string.legacy_observer, R.string.legacy_observer_summary, rule.legacyObserver);
        legacy.setEnabled(rule.hideCapture);
        TextView colorTitle = text(getString(R.string.blank_color), 14, false);
        colorTitle.setPadding(0, dp(16), 0, dp(4));
        content.addView(colorTitle);
        RadioGroup colors = new RadioGroup(this);
        colors.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton black = radio(R.string.black);
        RadioButton white = radio(R.string.white);
        colors.addView(black, new RadioGroup.LayoutParams(0, dp(48), 1));
        colors.addView(white, new RadioGroup.LayoutParams(0, dp(48), 1));
        (rule.white ? white : black).setChecked(true);
        colors.setEnabled(rule.security);
        black.setEnabled(rule.security);
        white.setEnabled(rule.security);
        content.addView(colors);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(app.label)
                .setView(scroll).setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null).setNeutralButton(R.string.reset, null).create();
        RuleScopePrompt scope = new RuleScopePrompt(app.info.packageName, dialog, scopeState,
                security, hide, foreground, legacy, disableSecure, superCapture, black, white);
        superCapture.setOnCheckedChangeListener((button, checked) -> {
            if (checked) scope.request(superCapture);
        });
        disableSecure.setOnCheckedChangeListener((button, checked) -> {
            if (checked) scope.request(disableSecure);
        });
        security.setOnCheckedChangeListener((button, checked) -> {
            scope.updateControls();
            if (checked) scope.request(security);
        });
        hide.setOnCheckedChangeListener((button, checked) -> {
            if (!checked) legacy.setChecked(false);
            scope.updateControls();
            if (checked) scope.request(hide);
        });
        foreground.setOnCheckedChangeListener((button, checked) -> {
            if (checked) scope.request(foreground);
        });
        legacy.setOnCheckedChangeListener((button, checked) -> {
            if (checked) scope.request(legacy);
        });
        dialog.setOnDismissListener(ignored -> scope.closed = true);
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                if (superCapture.isChecked() && disableSecure.isChecked()) {
                    Toast.makeText(this, R.string.super_incompatible, Toast.LENGTH_LONG).show(); return;
                }
                Rule next = new Rule(privacy.isChecked(), security.isChecked(), hide.isChecked(),
                        foreground.isChecked(), legacy.isChecked(), white.isChecked(), disableSecure.isChecked(), superCapture.isChecked());
                if (save(app.info.packageName, next)) dialog.dismiss();
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view ->
                    new AlertDialog.Builder(this).setMessage(R.string.reset_confirm)
                            .setPositiveButton(R.string.reset, (confirm, which) -> {
                                if (save(app.info.packageName, Rule.NONE)) dialog.dismiss();
                            }).setNegativeButton(R.string.cancel, null).show());
        });
        dialog.show();
    }

    private final class RuleScopePrompt {
        private final String pkg;
        private final AlertDialog dialog;
        private final TextView status;
        private final Switch security, hide, foreground, legacy, disableSecure, superCapture;
        private final RadioButton black, white;
        private Switch pending;
        private boolean closed;

        RuleScopePrompt(String pkg, AlertDialog dialog, TextView status, Switch security,
                Switch hide, Switch foreground, Switch legacy, Switch disableSecure, Switch superCapture, RadioButton black, RadioButton white) {
            this.pkg = pkg;
            this.dialog = dialog;
            this.status = status;
            this.security = security;
            this.hide = hide;
            this.foreground = foreground;
            this.legacy = legacy;
            this.disableSecure = disableSecure;
            this.superCapture = superCapture;
            this.black = black;
            this.white = white;
        }

        void request(Switch changed) {
            if (closed || pending != null) return;
            pending = changed;
            status.setVisibility(View.VISIBLE);
            status.setText(changed == superCapture ? R.string.super_scope_checking : R.string.scope_checking);
            updateControls();
            WeakReference<RuleScopePrompt> reference = new WeakReference<>(this);
            RemoteRules.requestScope(changed == superCapture ? "system" : pkg, result -> {
                RuleScopePrompt prompt = reference.get();
                if (prompt != null) prompt.complete(result);
            });
        }

        void updateControls() {
            boolean ready = pending == null;
            security.setEnabled(ready);
            hide.setEnabled(ready);
            foreground.setEnabled(ready);
            disableSecure.setEnabled(ready);
            superCapture.setEnabled(ready);
            legacy.setEnabled(ready && hide.isChecked());
            black.setEnabled(ready && security.isChecked());
            white.setEnabled(ready && security.isChecked());
            if (dialog.isShowing()) dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(ready);
        }

        void complete(ScopeRequests.Result result) {
            runOnUiThread(() -> {
                if (closed || isDestroyed() || !dialog.isShowing()) return;
                if (result == ScopeRequests.Result.PENDING) {
                    status.setText(R.string.scope_pending);
                    return;
                }
                Switch changed = pending;
                pending = null;
                boolean granted = result == ScopeRequests.Result.GRANTED
                        || result == ScopeRequests.Result.ALREADY_GRANTED;
                if (!granted && changed != null) changed.setChecked(false);
                int message = switch (result) {
                    case GRANTED, ALREADY_GRANTED -> R.string.scope_granted;
                    case UNAVAILABLE -> R.string.scope_unavailable;
                    case TIMED_OUT -> R.string.scope_timeout;
                    case NOT_GRANTED -> R.string.scope_not_granted;
                    default -> R.string.scope_failed;
                };
                boolean systemScope = changed == superCapture;
                status.setText(granted && systemScope ? R.string.super_scope_granted : message);
                updateControls();
                if (result != ScopeRequests.Result.ALREADY_GRANTED) {
                    Toast.makeText(MainActivity.this, result == ScopeRequests.Result.GRANTED
                            ? systemScope ? R.string.super_scope_restart : R.string.scope_restart : message, Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    private boolean save(String pkg, Rule rule) {
        boolean result = store.save(pkg, rule);
        Toast.makeText(this, result ? R.string.rule_saved : R.string.rule_save_failed, Toast.LENGTH_SHORT).show();
        filter();
        return result;
    }

    private String superState(String pkg) {
        String key = pkg + ".super";
        int boot = android.provider.Settings.Global.getInt(getContentResolver(),
                android.provider.Settings.Global.BOOT_COUNT, -1);
        if (store.runtime().getInt(key + ".version", 0) == BuildConfig.VERSION_CODE
                && store.runtime().getInt(key + ".boot", -2) == boot) {
            return getString(switch (store.runtime().getInt(key + ".code", 0)) {
                case SuperCaptureStatus.COPIED -> R.string.super_copied;
                case SuperCaptureStatus.STALE -> R.string.super_stale;
                case SuperCaptureStatus.UNCONFIRMED -> R.string.super_unconfirmed;
                default -> R.string.super_failed;
            });
        }
        key = "super.system";
        boolean current = store.runtime().getInt(key + ".version", 0) == BuildConfig.VERSION_CODE
                && store.runtime().getInt(key + ".boot", -2) == boot;
        return getString(current && store.runtime().getInt(key + ".code", 0) == SuperCaptureStatus.READY
                ? R.string.super_ready : R.string.super_unavailable);
    }

    private boolean currentReport(String pkg) {
        int boot = android.provider.Settings.Global.getInt(getContentResolver(),
                android.provider.Settings.Global.BOOT_COUNT, -1);
        return store.runtime().contains(pkg + ".time")
                && store.runtime().getInt(pkg + ".boot", -2) == boot
                && store.runtime().getInt(pkg + ".version", 0) == BuildConfig.VERSION_CODE;
    }

    private Switch setting(LinearLayout parent, int title, int summary, boolean checked) {
        LinearLayout line = row();
        line.setPadding(0, dp(12), 0, dp(12));
        LinearLayout labels = column();
        labels.setPadding(0, 0, dp(12), 0);
        labels.addView(text(getString(title), 16, false));
        TextView description = text(getString(summary), 12, true);
        description.setPadding(0, dp(4), 0, 0);
        labels.addView(description);
        line.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        Switch toggle = new Switch(this);
        toggle.setContentDescription(getString(title));
        toggle.setChecked(checked);
        line.addView(toggle, new LinearLayout.LayoutParams(dp(52), dp(48)));
        line.setOnClickListener(view -> { if (toggle.isEnabled()) toggle.toggle(); });
        parent.addView(line, new LinearLayout.LayoutParams(-1, -2));
        parent.addView(divider(), new LinearLayout.LayoutParams(-1, dp(1)));
        return toggle;
    }

    private RadioButton radio(int label) {
        RadioButton button = new RadioButton(this);
        button.setId(View.generateViewId());
        button.setText(label);
        button.setTextSize(14);
        return button;
    }

    private ImageView icon(int resource, int description, Runnable action) {
        ImageView view = new ImageView(this);
        view.setImageResource(resource);
        view.setImageTintList(ColorStateList.valueOf(getColor(R.color.secondary)));
        view.setContentDescription(getString(description));
        view.setTooltipText(getString(description));
        view.setPadding(dp(12), dp(12), dp(12), dp(12));
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        android.util.TypedValue value = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, value, true);
        view.setBackgroundResource(value.resourceId);
        view.setFocusable(true);
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private TextView text(String value, int size, boolean secondary) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(getColor(secondary ? R.color.secondary : R.color.text));
        text.setGravity(Gravity.CENTER_VERTICAL);
        return text;
    }

    private View divider() {
        View view = new View(this);
        view.setBackgroundColor(getColor(R.color.divider));
        return view;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private String summary(Rule rule) {
        List<String> parts = new ArrayList<>();
        if (rule.privacy) parts.add(getString(R.string.privacy));
        if (rule.security) parts.add(getString(R.string.security));
        if (rule.disableSecure) parts.add(getString(R.string.disable_secure));
        if (rule.superCapture) parts.add(getString(R.string.super_capture));
        if (rule.hideCapture) parts.add(getString(R.string.hide_capture));
        if (rule.foreground) parts.add(getString(R.string.foreground));
        return parts.isEmpty() ? getString(R.string.not_configured) : String.join(" / ", parts);
    }

    private final class AppAdapter extends BaseAdapter {
        @Override public int getCount() { return visible.size(); }
        @Override public AppEntry getItem(int position) { return visible.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View reused, ViewGroup parent) {
            Holder holder;
            if (reused == null) {
                LinearLayout line = row();
                line.setPadding(dp(2), dp(12), dp(2), dp(12));
                ImageView image = new ImageView(MainActivity.this);
                line.addView(image, new LinearLayout.LayoutParams(dp(40), dp(40)));
                LinearLayout labels = column();
                labels.setPadding(dp(14), 0, dp(2), 0);
                TextView label = text("", 16, false);
                TextView packageName = text("", 11, true);
                TextView rules = text("", 12, true);
                packageName.setSingleLine(true);
                packageName.setEllipsize(android.text.TextUtils.TruncateAt.END);
                labels.addView(label);
                labels.addView(packageName);
                labels.addView(rules);
                line.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
                holder = new Holder(image, label, packageName, rules);
                line.setTag(holder);
                reused = line;
            } else holder = (Holder) reused.getTag();
            AppEntry app = getItem(position);
            Rule rule = store.get(app.info.packageName);
            holder.label.setText(app.label);
            holder.pkg.setText(app.info.packageName);
            holder.rules.setText(summary(rule));
            holder.rules.setTextColor(getColor(rule.enabled() ? R.color.accent : R.color.secondary));
            if (app.icon == null) {
                try { app.icon = app.info.loadIcon(getPackageManager()); }
                catch (RuntimeException error) { app.icon = getPackageManager().getDefaultActivityIcon(); }
            }
            holder.icon.setImageDrawable(app.icon);
            return reused;
        }
    }

    private static final class AppEntry {
        final ApplicationInfo info;
        final String label;
        Drawable icon;
        AppEntry(ApplicationInfo info, String label) { this.info = info; this.label = label; }
    }

    private record Holder(ImageView icon, TextView label, TextView pkg, TextView rules) {}
}
