import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

public class Lab3 {
    static final HttpClient CLIENT = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    static String baseUrl;
    static ExecutorService VT;
    static Semaphore CAP;
    static final Set<String> VISITED = ConcurrentHashMap.newKeySet();
    static final ConcurrentHashMap<String, String> MESSAGES = new ConcurrentHashMap<>();
    static final AtomicInteger PENDING = new AtomicInteger(0);

    public static void main(String[] args) {
        int port = 8080;
        int cap = 32;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--port":
                    port = Integer.parseInt(args[++i]);
                    break;
                case "--cap":
                    cap = Integer.parseInt(args[++i]);
                    break;
                default:
                    System.err.println("Usage: java Lab3 [--port N] [--cap N]");
                    System.exit(1);
                    return;
            }
        }
        CAP = new Semaphore(cap);
        baseUrl = "http://localhost:" + port;

        try (var vt = Executors.newVirtualThreadPerTaskExecutor()) {
            VT = vt;
            VISITED.add("/");
            PENDING.incrementAndGet();
            vt.submit(() -> crawl("/"));

            try {
                while (PENDING.get() > 0) {
                    Thread.sleep(200);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            vt.shutdown();
            vt.awaitTermination(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        List<String> msgs = new ArrayList<>(MESSAGES.values());
        Collections.sort(msgs);
        for (String m : msgs) {
            System.out.println(m);
        }
    }

    static void crawl(String path) {
        System.err.println("Fetching " + path);
        Page page = null;
        try {
            CAP.acquire();
            try {
                page = fetch(path);
            } finally {
                CAP.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        if (page == null) {
            doneOne();
            return;
        }

        MESSAGES.put(path, page.message);
        for (String succ : page.successors) {
            String norm = normalize(succ);
            if (VISITED.add(norm)) {
                PENDING.incrementAndGet();
                VT.submit(() -> crawl(norm));
            }
        }
        doneOne();
    }

    static void doneOne() {
        PENDING.decrementAndGet();
    }

    static Page fetch(String path) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(15))
                    .GET()
                    .build();

            HttpResponse<String> resp = CLIENT.send(req, BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                return null;
            }

            return parse(resp.body());
        } catch (Exception e) {
            return null;
        }
    }

    static Page parse(String json) {
        String message = extractString(json, "message");
        List<String> successors = extractArray(json, "successors");
        return new Page(message, successors);
    }

    static String extractString(String json, String key) {
        String k = "\"" + key + "\"";
        int p = json.indexOf(k);
        if (p < 0) {
            return "";
        }

        int c = json.indexOf(':', p + k.length());
        if (c < 0) {
            return "";
        }

        c++;
        while (c < json.length() && isWs(json.charAt(c))) {
            c++;
        }
        if (c >= json.length() || json.charAt(c) != '"') {
            return "";
        }

        int start = c + 1;
        int end = start;
        while (end < json.length()) {
            char ch = json.charAt(end);
            if (ch == '\\') {
                end += 2;
                continue;
            }
            if (ch == '"') {
                break;
            }

            end++;
        }
        return unescape(json.substring(start, end));
    }

    static List<String> extractArray(String json, String key) {
        List<String> out = new ArrayList<>();
        String k = "\"" + key + "\"";
        int p = json.indexOf(k);
        if (p < 0) {
            return out;
        }

        int b = json.indexOf('[', p + k.length());
        if (b < 0) {
            return out;
        }

        int end = json.indexOf(']', b);
        if (end < 0) {
            return out;
        }

        String content = json.substring(b + 1, end);
        int i = 0;
        while (i < content.length()) {
            while (i < content.length() && isWs(content.charAt(i))) {
                i++;
            }

            if (i >= content.length()) {
                break;
            }

            if (content.charAt(i) == '"') {
                int start = i + 1;
                int j = start;
                while (j < content.length()) {
                    char ch = content.charAt(j);
                    if (ch == '\\') {
                        j += 2;
                        continue;
                    }
                    if (ch == '"') {
                        break;
                    }
                    j++;
                }
                out.add(unescape(content.substring(start, j)));
                i = j + 1;
            } else {
                i++;
            }

            while (i < content.length() && content.charAt(i) != '"') {
                if (content.charAt(i) == ',') {
                    i++;
                    break;
                }
                i++;
            }
        }
        return out;
    }

    static boolean isWs(char ch) {
        return ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r';
    }

    static String unescape(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                switch (n) {
                    case '"': b.append('"'); break;
                    case '\\': b.append('\\'); break;
                    case '/': b.append('/'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    default: b.append(n); break;
                }
            } else {
                b.append(ch);
            }
        }
        return b.toString();
    }

    static String normalize(String p) {
        if (p == null || p.isEmpty()) {
            return "/";
        }
        return p.startsWith("/") ? p : "/" + p;
    }

    record Page(String message, List<String> successors) {
    }
}
