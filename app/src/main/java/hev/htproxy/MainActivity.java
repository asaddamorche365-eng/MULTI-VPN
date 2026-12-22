package hev.htproxy;

import android.app.*;
import android.content.*;
import android.content.pm.ResolveInfo;
import android.net.VpnService;
import android.os.*;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import org.json.*;
import java.util.*;

public class MainActivity extends Activity {
    private LinearLayout list;
    private TextView status;
    private JSONArray profiles;
    private JSONObject pending;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column();
        root.setFitsSystemWindows(true);
        status = new TextView(this);
        status.setTextSize(18);
        root.addView(status);
        root.addView(button("+ New profile", v -> edit(-1)));
        root.addView(button("Free proxy khujo (auto)", v -> findFree((Button) v)));
        root.addView(button("Stop VPN", v -> {
            startService(new Intent(this, TProxyService.class).setAction("stop"));
            later();
        }));
        list = column();
        root.addView(list);
        ScrollView s = new ScrollView(this);
        s.addView(root);
        setContentView(s);
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
        try { profiles = new JSONArray(prefs().getString("profiles", "[]")); }
        catch (JSONException e) { profiles = new JSONArray(); }
        render();
    }

    @Override protected void onResume() { super.onResume(); later(); }

    private SharedPreferences prefs() { return getSharedPreferences("app", MODE_PRIVATE); }
    private void later() { status.postDelayed(this::render, 500); }
    private void save() { prefs().edit().putString("profiles", profiles.toString()).apply(); render(); }

    private void render() {
        status.setText(TProxyService.active == null ? "Disconnected" : "Connected: " + TProxyService.active);
        list.removeAllViews();
        for (int i = 0; i < profiles.length(); i++) {
            final int n = i;
            JSONObject p = profiles.optJSONObject(i);
            TextView t = new TextView(this);
            t.setPadding(0, 32, 0, 0);
            t.setText(p.optString("name") + "\n" + p.optString("host") + ":" + p.optInt("port")
                    + "  |  " + p.optJSONArray("apps").length() + " app");
            list.addView(t);
            LinearLayout row = new LinearLayout(this);
            row.addView(button("Start", v -> connect(p)));
            row.addView(button("Apps", v -> pickApps(n)));
            row.addView(button("Edit", v -> edit(n)));
            row.addView(button("Delete", v -> { profiles.remove(n); save(); }));
            list.addView(row);
        }
    }

    private void edit(int index) {
        JSONObject p = index < 0 ? new JSONObject() : profiles.optJSONObject(index);
        LinearLayout form = column();
        EditText name = field(form, "Name", p.optString("name"), InputType.TYPE_CLASS_TEXT);
        EditText host = field(form, "SOCKS5 host", p.optString("host"), InputType.TYPE_TEXT_VARIATION_URI);
        EditText port = field(form, "Port", p.has("port") ? "" + p.optInt("port") : "", InputType.TYPE_CLASS_NUMBER);
        EditText user = field(form, "Username (optional)", p.optString("user"), InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        EditText pass = field(form, "Password (optional)", p.optString("pass"), InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle("Proxy").setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    try {
                        int pt = Integer.parseInt(port.getText().toString().trim());
                        String h = host.getText().toString().trim();
                        if (h.isEmpty() || pt < 1 || pt > 65535) throw new NumberFormatException();
                        String n = name.getText().toString().trim();
                        p.put("name", n.isEmpty() ? h : n).put("host", h).put("port", pt)
                                .put("user", user.getText().toString().trim())
                                .put("pass", pass.getText().toString());
                        if (!p.has("apps")) p.put("apps", new JSONArray());
                        if (index < 0) profiles.put(p);
                        save();
                    } catch (Exception e) { toast("Host/port thik nai"); }
                }).show();
    }

    private void pickApps(int index) {
        JSONObject p = profiles.optJSONObject(index);
        Map<String, String> apps = new HashMap<>();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : getPackageManager().queryIntentActivities(main, 0)) {
            String pkg = r.activityInfo.packageName;
            if (!pkg.equals(getPackageName())) apps.put(pkg, r.loadLabel(getPackageManager()).toString());
        }
        List<String> pkgs = new ArrayList<>(apps.keySet());
        pkgs.sort((a, b) -> apps.get(a).compareToIgnoreCase(apps.get(b)));
        Set<String> chosen = new HashSet<>();
        JSONArray old = p.optJSONArray("apps");
        for (int i = 0; i < old.length(); i++) chosen.add(old.optString(i));
        CharSequence[] labels = new CharSequence[pkgs.size()];
        boolean[] checked = new boolean[pkgs.size()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = apps.get(pkgs.get(i));
            checked[i] = chosen.contains(pkgs.get(i));
        }
        new AlertDialog.Builder(this).setTitle("Apps")
                .setMultiChoiceItems(labels, checked, (d, i, on) -> {
                    if (on) chosen.add(pkgs.get(i)); else chosen.remove(pkgs.get(i));
                })
                .setPositiveButton("OK", (d, w) -> {
                    try { p.put("apps", new JSONArray(chosen));
                        prefs().edit().putString("lastApps", new JSONArray(chosen).toString()).apply();
                        save(); }
                    catch (JSONException e) { toast(e.getMessage()); }
                }).show();
    }

    private void findFree(Button b) {
        b.setEnabled(false);
        b.setText("Khujchi... (2-3 min porjonto)");
        new Thread(() -> {
            List<String[]> good = new ArrayList<>();
            try { good = FreeProxies.find(); } catch (Exception ignored) { }
            final List<String[]> result = good;
            runOnUiThread(() -> {
                b.setEnabled(true);
                b.setText("Free proxy khujo (auto)");
                if (result.isEmpty()) { toast("Kono working proxy pawa jay nai, abar try koro"); return; }
                try {
                    // Replace the previous free batch, keep the user's own profiles.
                    for (int i = profiles.length() - 1; i >= 0; i--)
                        if (profiles.optJSONObject(i).optBoolean("free")) profiles.remove(i);
                    String apps = prefs().getString("lastApps", "[]");
                    for (String[] r : result)
                        profiles.put(new JSONObject().put("name", "Free - IP " + r[2])
                                .put("host", r[0]).put("port", Integer.parseInt(r[1]))
                                .put("free", true).put("apps", new JSONArray(apps)));
                    save();
                    toast(result.size() + " ta proxy add holo");
                } catch (JSONException e) { toast(e.getMessage()); }
            });
        }).start();
    }

    private void connect(JSONObject p) {
        if (p.optJSONArray("apps").length() == 0) { toast("Age Apps theke app select koro"); return; }
        pending = p;
        Intent ask = VpnService.prepare(this);
        if (ask != null) startActivityForResult(ask, 1);
        else onActivityResult(1, RESULT_OK, null);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != 1 || res != RESULT_OK || pending == null) return;
        Intent i = new Intent(this, TProxyService.class).putExtra("profile", pending.toString());
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        later();
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(32, 16, 32, 16);
        return l;
    }
    private Button button(String text, View.OnClickListener c) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(c);
        return b;
    }
    private EditText field(LinearLayout form, String hint, String value, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | type);
        if (type == InputType.TYPE_CLASS_NUMBER) e.setInputType(type);
        e.setText(value);
        form.addView(e);
        return e;
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
