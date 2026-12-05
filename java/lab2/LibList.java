import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class LibList implements Lab2List {
    private final ArrayList<String> raw = new ArrayList<>();
    private final List<String> list = Collections.synchronizedList(raw);
    final AtomicInteger steps = new AtomicInteger(0);

    public void addFirst(String s) {
        list.add(0, s);
    }

    public int sortStep(int cur) {
        synchronized (list) {
            int n = list.size();
            if (n < 2) {
                return 0;
            }
            int i = cur;
            if (i < 0 || i >= n - 1) {
                i = 0;
            }
            steps.incrementAndGet();
            String a = list.get(i);
            String b = list.get(i + 1);
            if (a.compareTo(b) > 0) {
                list.set(i, b);
                list.set(i + 1, a);
            }
            return (i + 1 >= n - 1) ? 0 : i + 1;
        }
    }

    public int getSteps() {
        return steps.get();
    }

    @Override
    public Iterator<String> iterator() {
        synchronized (list) {
            return new ArrayList<>(list).iterator();
        }
    }
}
