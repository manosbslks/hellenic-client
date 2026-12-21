package gr.hellenic.client.controllers;

import gr.hellenic.client.common.Events;
import net.minecraft.client.Minecraft;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

public class ClientTickController {

    public static final ClientTickController instance = new ClientTickController();

    private final Minecraft mc = Minecraft.getInstance();
    private final Queue<Runnable> queue = new ConcurrentLinkedQueue<>();

    private ClientTickController() {
        Events.ClientTickEnd.add(this::onClientTickEnd);
    }

    public <T> T getResult(Supplier<T> supplier, int timeout) {
        if (mc.level == null) {
            return null;
        }
        if (timeout < 0) {
            throw new IllegalArgumentException("Negative timeout");
        }
        if (mc.isSameThread()) {
            return supplier.get();
        }

        FutureTask<T> task = new FutureTask<>(supplier::get);
        queue.add(task);
        try {
            return timeout == 0 ? task.get() : task.get(timeout, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (TimeoutException e) {
            return null;
        } catch (ExecutionException e) {
            throw new java.util.concurrent.CompletionException(e.getCause());
        } finally {
            // Never interrupt the game thread if it has already started the read.
            if (task.cancel(false)) {
                queue.remove(task);
            }
        }
    }

    public void run(Runnable runnable) {
        queue.add(runnable);
    }

    private void onClientTickEnd() {
        Runnable item;
        while ((item = queue.poll()) != null) {
            item.run();
        }
    }
}
