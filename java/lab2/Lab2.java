import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class Lab2 {
    static long DELAY_MS = 1000;
    static final long START = System.currentTimeMillis();

    static volatile boolean running = true;
    static final AtomicBoolean stopped = new AtomicBoolean(false);
    static final Object printLock = new Object();
    static final AtomicInteger signalled = new AtomicInteger(0);

    static Lab2List list;
    static int threadCount;

    public static void main(String[] args) {
        String impl = "custom";
        threadCount = 2;
        long delay = 1000;

        int i = 0;
        while (i < args.length) {
            switch (args[i]) {
                case "--delay":
                    delay = parseLong(args, i + 1, 1000);
                    i += 2;
                    break;
                case "custom":
                case "lib":
                    impl = args[i];
                    i++;
                    break;
                default:
                    try {
                        threadCount = Integer.parseInt(args[i]);
                    } catch (NumberFormatException e) {
                        System.err.println("Usage: java Lab2 [custom|lib] [threadCount] [--delay N]");
                        System.exit(1);
                        return;
                    }
                    i++;
                    break;
            }
        }
        DELAY_MS = delay;

        if ("lib".equals(impl)) {
            list = new LibList();
        } else if ("custom".equals(impl)) {
            list = new CustomList();
        } else {
            System.err.println("Usage: java Lab2 [custom|lib] [threadCount] [--delay N]");
            System.exit(1);
            return;
        }

        Runtime.getRuntime().addShutdownHook(new Thread(Lab2::shutdown));

        Thread printer = new Thread(Lab2::printerLoop, "printer");
        printer.start();

        Thread[] workers = new Thread[threadCount];
        for (int t = 0; t < threadCount; t++) {
            workers[t] = new Thread(Lab2::sortLoop, "sort-" + t);
            workers[t].start();
        }

        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
        try {
            String line;
            while (running && (line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    printState();
                } else {
                    addInput(line);
                }
            }
        } catch (IOException e) {
        } finally {
            shutdown();
        }

        for (Thread w : workers) {
            try {
                w.join(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        running = false;
        printer.interrupt();
        try {
            printer.join(3000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        printFinalState();
    }

    static long parseLong(String[] args, int index, long def) {
        if (args.length <= index) {
            return def;
        }
        try {
            return Long.parseLong(args[index]);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    static void shutdown() {
        if (stopped.compareAndSet(false, true)) {
            running = false;
            try {
                System.in.close();
            } catch (Exception ignored) {
            }
        }
    }

    static void addInput(String s) {
        List<String> chunks = new ArrayList<>();
        for (int i = 0; i < s.length(); i += 80) {
            chunks.add(s.substring(i, Math.min(s.length(), i + 80)));
        }
        for (int i = chunks.size() - 1; i >= 0; i--) {
            list.addFirst(chunks.get(i));
        }
    }

    static void printState() {
        synchronized (printLock) {
            System.out.println("--- LIST ---");
            for (String s : list) {
                System.out.println(s);
            }
            System.out.println("--- END ---");
            System.out.flush();
        }
    }

    static void printerLoop() {
        while (running) {
            while (running && signalled.get() < threadCount) {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    return;
                }
            }
            if (!running) {
                return;
            }
            printState();
            signalled.set(0);
        }
    }

    static void sortLoop() {
        if (list instanceof LibList) {
            LibList ll = (LibList) list;
            int cur = 0;
            while (running) {
                cur = ll.sortStep(cur);
                signalled.incrementAndGet();
                try {
                    Thread.sleep(DELAY_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        } else {
            CustomList cl = (CustomList) list;
            ListNode cur = null;
            while (running) {
                cur = cl.sortStep(cur);
                signalled.incrementAndGet();
                try {
                    Thread.sleep(DELAY_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    static void printFinalState() {
        synchronized (printLock) {
            System.out.println("=== FINAL STATE ===");
            for (String s : list) {
                System.out.println(s);
            }
            System.out.println("--- END ---");
            long elapsed = (System.currentTimeMillis() - START) / 1000;
            int actual = list.getSteps();
            long stepsPerThread = elapsed * 1000 / DELAY_MS;
            long theoretical = (long) threadCount * stepsPerThread;
            System.out.println("Total sort steps (actual):   " + actual);
            System.out.println("Theoretical estimate (~1 step per " + DELAY_MS + "ms x " + threadCount
                    + " threads x " + elapsed + "s): " + theoretical);
            System.out.println("Explanation: actual is close to, and typically <=, theoretical. Each sort thread");
            System.out.println("performs one adjacent compare+swap step per delay (" + DELAY_MS + "ms). The shortfall comes");
            System.out.println("from lock contention between sort threads, from stdin inserts taking the list");
            System.out.println("lock, and from steps observed on an empty/singleton list (no swap attempted).");
            System.out.println("Both implementations traverse the whole list per bubble pass; the lib variant");
            System.out.println("delegates synchronization to Collections.synchronizedList (ArrayList) instead");
            System.out.println("of per-node locks.");
            System.out.flush();
        }
    }
}
