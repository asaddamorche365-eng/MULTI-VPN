package hev.htproxy;

import android.app.*;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.widget.Toast;
import org.json.*;
import java.io.*;

/** Class name and native method names are fixed by the hev-socks5-tunnel JNI library. */
public class TProxyService extends VpnService {
    private static native boolean TProxyStartService(String configPath, int fd);
    private static native boolean TProxyStopService();
    private static native boolean TProxyIsRunning();
    private static native long[] TProxyGetStats();
    static { System.loadLibrary("hev-socks5-tunnel"); }

    static volatile String active; // name of the connected profile, or null
    private ParcelFileDescriptor tun;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "stop".equals(intent.getAction())) {
            shutdown();
            stopSelf();
            return START_NOT_STICKY;
        }
        shutdown();
        try {
            start(new JSONObject(intent.getStringExtra("profile")));
        } catch (Exception e) {
            Toast.makeText(this, "VPN error: " + e.getMessage(), Toast.LENGTH_LONG).show();
            shutdown();
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private static String q(String s) { return "'" + s.replace("'", "''") + "'"; }

    private void start(JSONObject p) throws Exception {
        notifyRunning(p.getString("name"));
        Builder b = new Builder()
                .setSession(p.getString("name"))
                .setMtu(8500)
                .addAddress("198.18.0.1", 32)
                .addRoute("0.0.0.0", 0)
                .addAddress("fc00::1", 128)
                .addRoute("::", 0)
                .addDnsServer("198.18.0.2");
        JSONArray apps = p.getJSONArray("apps");
        int added = 0;
        for (int i = 0; i < apps.length(); i++) {
            try { b.addAllowedApplication(apps.getString(i)); added++; }
            catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        }
        // An empty list would send the whole phone through the proxy.
        if (added == 0) throw new IllegalStateException("no installed app selected");
        tun = b.establish();
        if (tun == null) throw new IllegalStateException("VPN permission missing");

        String conf = "tunnel:\n  mtu: 8500\n"
                + "socks5:\n  address: " + q(p.getString("host"))
                + "\n  port: " + p.getInt("port") + "\n  udp: 'udp'\n";
        if (!p.optString("user").isEmpty())
            conf += "  username: " + q(p.getString("user"))
                    + "\n  password: " + q(p.optString("pass")) + "\n";
        conf += "mapdns:\n  address: 198.18.0.2\n  port: 53\n"
                + "  network: 100.64.0.0\n  netmask: 255.192.0.0\n  cache-size: 10000\n";
        File f = new File(getCacheDir(), "tunnel.yml");
        try (FileWriter w = new FileWriter(f)) { w.write(conf); }
        if (!TProxyStartService(f.getAbsolutePath(), tun.getFd()))
            throw new IllegalStateException("tunnel did not start");
        active = p.getString("name");
    }

    private void notifyRunning(String name) {
        if (Build.VERSION.SDK_INT >= 26)
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel("vpn", "VPN", NotificationManager.IMPORTANCE_LOW));
        Notification.Builder n = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, "vpn") : new Notification.Builder(this);
        n.setContentTitle("Multi VPN").setContentText(name)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        startForeground(1, n.build());
    }

    private void shutdown() {
        active = null;
        if (tun == null) return;
        TProxyStopService();
        try { tun.close(); } catch (IOException ignored) { }
        tun = null;
        new File(getCacheDir(), "tunnel.yml").delete();
    }

    @Override public void onDestroy() { shutdown(); super.onDestroy(); }
    @Override public void onRevoke() { shutdown(); stopSelf(); }
}
