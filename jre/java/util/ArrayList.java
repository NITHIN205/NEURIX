package java.util;

public class ArrayList<T> implements Iterable<T> {
    private Object[] items = new Object[8];
    private int size;

    public int size() { return size; }
    public boolean isEmpty() { return size == 0; }
    private void check(int i) { if (i < 0 || i >= size) throw new IndexOutOfBoundsException("index " + i + ", size " + size); }
    @SuppressWarnings("unchecked") public T get(int i) { check(i); return (T) items[i]; }
    public T set(int i, T v) { T old = get(i); items[i] = v; return old; }
    public boolean add(T v) { add(size, v); return true; }
    public void add(int at, T v) {
        if (size == items.length) { Object[] x = new Object[size * 2]; System.arraycopy(items, 0, x, 0, size); items = x; }
        for (int i = size; i > at; i--) items[i] = items[i - 1];
        items[at] = v; size++;
    }
    public T remove(int i) {
        T old = get(i);
        for (size--; i < size; i++) items[i] = items[i + 1];
        items[size] = null; return old;
    }
    public boolean remove(Object o) { int i = indexOf(o); if (i >= 0) remove(i); return i >= 0; }
    public int indexOf(Object o) { for (int i = 0; i < size; i++) if (items[i] == o || (o != null && o.equals(items[i]))) return i; return -1; }
    public boolean contains(Object o) { return indexOf(o) >= 0; }
    /** Walks a snapshot, so the list may change during the loop. */
    public Iterator<T> iterator() {
        Object[] copy = new Object[size];
        System.arraycopy(items, 0, copy, 0, size);
        return new Walk<>(copy);
    }
    private static final class Walk<T> implements Iterator<T> {
        private final Object[] list; private int at;
        Walk(Object[] list) { this.list = list; }
        public boolean hasNext() { return at < list.length; }
        @SuppressWarnings("unchecked") public T next() { return (T) list[at++]; }
    }
}
