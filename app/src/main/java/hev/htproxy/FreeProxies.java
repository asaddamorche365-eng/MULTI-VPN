package hev.htproxy;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Downloads public SOCKS5 lists and keeps only the proxies that can finish an HTTPS request. */
class FreeProxies {
    private static final String[] LISTS = {
        "https://raw.githubusercontent.com/TheSpeedX/SOCKS-List/master/socks5.txt",
        "https://raw.githubusercontent.com/monosans/proxy-list/main/proxies/socks5.txt",
        "https://raw.githubusercontent.com/hookzof/socks5_list/master/proxy.txt",
    };
    private static final int WANTED = 10, MAX_TESTED = 600;

    /** Returns {host, port, exitIp} entries. Blocks, so call it off the main thread. */
    static List<String[]> find() throws InterruptedException {
        Set<String> all = new HashSet<>();
        for (String url : LISTS) {
            try (BufferedReader r = open(url, Proxy.NO_PROXY)) {
                String line;
                while ((line = r.readLine()) != null)
                    if (line.trim().matches("\\d{1,3}(\\.\\d{1,3}){3}:\\d{1,5}")) all.add(line.trim());
            } catch (IOException ignored) { }
        }
        List<String> candidates = new ArrayList<>(all);
        Collections.shuffle(candidates);
        List<String[]> good = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger found = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(40);
        for (String c : candidates.subList(0, Math.min(MAX_TESTED, candidates.size()))) {
            pool.execute(() -> {
                if (found.get() >= WANTED) return;
                String[] hp = c.split(":");
                try {
                    Proxy proxy = new Proxy(Proxy.Type.SOCKS,
                            new InetSocketAddress(hp[0], Integer.parseInt(hp[1])));
                    try (BufferedReader r = open("https://api.ipify.org", proxy)) {
                        String ip = r.readLine();
                        if (ip != null && found.incrementAndGet() <= WANTED)
                            good.add(new String[]{hp[0], hp[1], ip.trim()});
                    }
                } catch (Exception ignored) { }
            });
        }
        pool.shutdown();
        if (!pool.awaitTermination(150, TimeUnit.SECONDS)) pool.shutdownNow();
        synchronized (good) { return new ArrayList<>(good); }
    }

    private static BufferedReader open(String url, Proxy proxy) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection(proxy);
        c.setConnectTimeout(6000);
        c.setReadTimeout(6000);
        if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
        return new BufferedReader(new InputStreamReader(c.getInputStream()));
    }
}
