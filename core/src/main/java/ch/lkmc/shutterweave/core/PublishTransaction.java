package ch.lkmc.shutterweave.core;

import java.io.IOException;

/** Small transaction boundary for pending external objects. */
public final class PublishTransaction {
    private PublishTransaction() { }
    public interface Operations<T> {
        T create() throws IOException;
        void write(T item) throws IOException;
        void publish(T item) throws IOException;
        void rollback(T item);
    }
    public static <T> T run(Operations<T> operations) throws IOException {
        T item=operations.create();
        if (item==null) throw new IOException("Could not create pending item");
        boolean published=false;
        try {
            operations.write(item);
            operations.publish(item);
            published=true;
            return item;
        } finally {
            if (!published) try { operations.rollback(item); } catch (RuntimeException ignored) { /* Preserve the original failure. */ }
        }
    }
}
