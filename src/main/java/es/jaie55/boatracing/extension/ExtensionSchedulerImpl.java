package es.jaie55.boatracing.extension;

import es.jaie55.boatracing.BoatRacingPlugin;
import es.jaie55.boatracing.api.extension.ExtensionScheduler;
import es.jaie55.boatracing.util.SchedulerCompat;

import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Folia-aware scheduler exposed to extensions. Tracks its tasks so they can be cancelled on disable. */
public final class ExtensionSchedulerImpl implements ExtensionScheduler {

    private final BoatRacingPlugin plugin;
    private final Set<TaskHandle> handles = ConcurrentHashMap.newKeySet();

    ExtensionSchedulerImpl(BoatRacingPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public TaskHandle runNow(Runnable task) {
        return trackOneShot(r -> SchedulerCompat.runNow(plugin, r), task);
    }

    @Override
    public TaskHandle runLater(Runnable task, long delayTicks) {
        return trackOneShot(r -> SchedulerCompat.runLater(plugin, r, delayTicks), task);
    }

    @Override
    public TaskHandle runTimer(Runnable task, long delayTicks, long periodTicks) {
        return track(SchedulerCompat.runTimer(plugin, task, delayTicks, periodTicks));
    }

    @Override
    public TaskHandle runAsync(Runnable task) {
        return trackOneShot(r -> SchedulerCompat.runAsync(plugin, r), task);
    }

    @Override
    public TaskHandle runAsyncTimer(Runnable task, long delayTicks, long periodTicks) {
        return track(SchedulerCompat.runAsyncTimer(plugin, task, delayTicks, periodTicks));
    }

    @Override
    public TaskHandle runAtLocation(Runnable task, org.bukkit.Location location) {
        return trackOneShot(r -> SchedulerCompat.runAtLocation(plugin, location, r), task);
    }

    /** Cancels every task the extension scheduled. Called when the extension is disabled. */
    public void cancelAll() {
        for (TaskHandle handle : new ArrayList<>(handles)) {
            try {
                handle.cancel();
            } catch (Throwable ignored) {
            }
        }
        handles.clear();
    }

    private TaskHandle track(SchedulerCompat.TaskHandle raw) {
        final TaskHandle[] holder = new TaskHandle[1];
        TaskHandle handle = () -> {
            try {
                raw.cancel();
            } catch (Throwable ignored) {
            } finally {
                handles.remove(holder[0]);
            }
        };
        holder[0] = handle;
        handles.add(handle);
        return handle;
    }

    private TaskHandle trackOneShot(java.util.function.Function<Runnable, SchedulerCompat.TaskHandle> scheduler,
                                    Runnable task) {
        OneShot oneShot = new OneShot(task);
        SchedulerCompat.TaskHandle raw = scheduler.apply(oneShot);
        TaskHandle handle = track(raw);
        oneShot.attach(handle);
        return handle;
    }

    private final class OneShot implements Runnable {
        private final Runnable task;
        private TaskHandle handle;
        private boolean done;

        private OneShot(Runnable task) {
            this.task = task;
        }

        @Override
        public void run() {
            try {
                task.run();
            } finally {
                TaskHandle toRemove;
                synchronized (this) {
                    done = true;
                    toRemove = handle;
                }
                if (toRemove != null) handles.remove(toRemove);
            }
        }

        private void attach(TaskHandle handle) {
            boolean alreadyDone;
            synchronized (this) {
                this.handle = handle;
                alreadyDone = done;
            }
            if (alreadyDone) {
                handles.remove(handle);
                try {
                    handle.cancel();
                } catch (Throwable ignored) {
                }
            }
        }
    }

}
