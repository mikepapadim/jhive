package io.github.mikepapadim.jhive;

import jakarta.inject.Singleton;
import java.util.concurrent.locks.ReentrantLock;

/** Lets the swarm and the learner take turns on the GPU, first come first served. */
@Singleton
public class GpuTurn {

    private final ReentrantLock lock = new ReentrantLock(true);

    public <T> T take(java.util.function.Supplier<T> work) {
        lock.lock();
        try {
            return work.get();
        } finally {
            lock.unlock();
        }
    }
}
