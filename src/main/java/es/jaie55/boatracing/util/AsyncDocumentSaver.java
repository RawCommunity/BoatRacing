package es.jaie55.boatracing.util;

import org.bukkit.plugin.Plugin;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Writes a document through a {@link DocumentStore} in the background during runtime (skipping
 * stale snapshots) and synchronously during shutdown/reload, with a dirty flag for periodic flushes.
 */
public final class AsyncDocumentSaver {

    private final Plugin plugin;
    private final DocumentStore store;
    private final String documentName;
    private final String label;
    private final AtomicLong scheduled = new AtomicLong();
    private final AtomicLong written = new AtomicLong();
    private final java.util.concurrent.atomic.AtomicInteger executing = new java.util.concurrent.atomic.AtomicInteger();
    private volatile boolean dirty;
    private volatile boolean sync;
    private volatile boolean closed;
    private final Object writeLock = new Object();

    public AsyncDocumentSaver(Plugin plugin, DocumentStore store, String documentName, String label) {
        this.plugin = plugin;
        this.store = store;
        this.documentName = documentName;
        this.label = label;
    }

    public void setSync(boolean sync) {
        this.sync = sync;
    }

    public boolean isDirty() {
        return dirty;
    }

    /** Writes the serialized content; asynchronous unless shutdown/reload requested sync mode. */
    public void write(String content) {
        if (store == null || content == null) {
            dirty = false;
            return;
        }
        synchronized (writeLock) {
            if (closed) {
                dirty = false;
                return;
            }
            if (sync) {
                // Invalidate any older queued async snapshot before writing the newest state.
                long sequence = scheduled.incrementAndGet();
                if (writeNowLocked(content)) {
                    written.set(sequence);
                } else {
                    dirty = true;
                }
                return;
            }
            dirty = true;
            long sequence = scheduled.incrementAndGet();
            SchedulerCompat.runAsync(plugin, () -> {
                synchronized (writeLock) {
                    if (closed) return;
                    if (sequence < written.get()) return;
                    executing.incrementAndGet();
                    try {
                        store.write(documentName, content);
                        written.set(sequence);
                        if (sequence >= scheduled.get()) dirty = false;
                    } catch (Exception exception) {
                        if (!closed) plugin.getLogger().warning("Failed to save " + label + ": " + exception.getMessage());
                    } finally {
                        executing.decrementAndGet();
                    }
                }
            });
        }
    }

    /**
     * Stops accepting writes and waits (briefly) for the write that may be executing right now,
     * so the document store can be closed safely during shutdown.
     */
    public void close() {
        closed = true;
        long deadline = System.currentTimeMillis() + 2000L;
        while (executing.get() > 0 && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(10L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private boolean writeNowLocked(String content) {
        try {
            store.write(documentName, content);
            dirty = false;
            return true;
        } catch (Exception exception) {
            plugin.getLogger().warning("Failed to save " + label + ": " + exception.getMessage());
            return false;
        }
    }
}
