package gr.hellenic.client.common.events;

import java.util.ArrayList;
import java.util.List;

// Registration is rare. Publish a stable snapshot so dispatch needs no locks or iterators.
final class PrioritizedHandlers<H> {
    private final List<Integer> priorities = new ArrayList<>();
    private volatile List<H> handlers = List.of();

    synchronized void add(H handler, int priority) {
        int index = priorities.size();
        while (index > 0 && priorities.get(index - 1) > priority) {
            index--;
        }
        List<H> next = new ArrayList<>(handlers.size() + 1);
        next.addAll(handlers);
        next.add(index, handler);
        priorities.add(index, priority);
        handlers = next;
    }

    List<H> snapshot() {
        return handlers;
    }
}
