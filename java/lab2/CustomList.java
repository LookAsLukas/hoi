import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class CustomList implements Lab2List {
    volatile ListNode head, tail;
    final AtomicInteger steps = new AtomicInteger(0);

    public void addFirst(String s) {
        ListNode n = new ListNode(s);
        ListNode h = head;
        if (h != null) {
            synchronized (h) {
                n.next = h;
                h.prev = n;
                head = n;
                if (tail == null) {
                    tail = n;
                }
            }
        } else {
            head = n;
            tail = n;
        }
    }

    public ListNode peekHead() {
        return head;
    }

    void relinkSwap(ListNode left, ListNode right) {
        ListNode lPrev = left.prev;
        ListNode rNext = right.next;

        left.next = rNext;
        if (rNext != null) {
            rNext.prev = left;
        }
        right.prev = lPrev;
        if (lPrev != null) {
            lPrev.next = right;
        }
        right.next = left;
        left.prev = right;

        if (head == left) {
            head = right;
        }
        if (tail == right) {
            tail = left;
        }
    }

    public ListNode sortStep(ListNode cur) {
        if (cur == null) {
            cur = peekHead();
        }
        if (cur == null) {
            return null;
        }

        ListNode left;
        ListNode right;

        synchronized (cur) {
            left = cur;
            if (left.next == null) {
                return null;
            }
            synchronized (left.next) {
                right = left.next;
                steps.incrementAndGet();
                if (left.val.compareTo(right.val) > 0) {
                    relinkSwap(left, right);
                    return left;
                }
                return right;
            }
        }
    }

    public int getSteps() {
        return steps.get();
    }

    @Override
    public Iterator<String> iterator() {
        return new Iterator<String>() {
            ListNode cur = head;

            @Override
            public boolean hasNext() {
                return cur != null;
            }

            @Override
            public String next() {
                if (cur == null) {
                    throw new NoSuchElementException();
                }
                synchronized (cur) {
                    ListNode node = cur;
                    cur = node.next;
                    return node.val;
                }
            }
        };
    }
}
