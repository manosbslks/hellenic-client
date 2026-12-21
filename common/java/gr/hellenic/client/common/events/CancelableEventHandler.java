package gr.hellenic.client.common.events;

import java.util.List;
import java.util.function.Consumer;

public class CancelableEventHandler<T extends CancelableEvent> {

    private final PrioritizedHandlers<Consumer<T>> handlers = new PrioritizedHandlers<>();

    public void add(Consumer<T> handler) {
        add(handler, 0);
    }

    /**
     *
     * @param handler  Passed function that is added to the Event list
     * @param priority Defaults to 0 when not passed.
     *                 Events are executed in ascending order of their priority.
     *                 If multiple functions have the same priority, it follows the order it was added <br>
     *                 <br>
     *                 Example execution order:
     *                 {@code Priority 1 -> Priority 2}
     */
    public void add(Consumer<T> handler, int priority) {
        handlers.add(handler, priority);
    }

    public boolean trigger(T parameter) {
        List<Consumer<T>> snapshot = handlers.snapshot();
        for (int i = 0; i < snapshot.size(); i++) {
            snapshot.get(i).accept(parameter);
            if (parameter.isCanceled()) {
                return true;
            }
        }
        return false;
    }
}
