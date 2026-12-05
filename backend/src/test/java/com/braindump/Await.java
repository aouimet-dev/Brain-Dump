package com.braindump;

import com.braindump.service.DumpService;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import org.springframework.web.server.ResponseStatusException;

/** Attend qu'une condition devienne vraie (le pipeline travaille sur son propre thread). */
public final class Await {

    private Await() {}

    public static void until(BooleanSupplier condition) {
        var deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Condition jamais atteinte");
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    /** Exécute {@code action} pipeline à l'arrêt, en attendant la fin d'un traitement en cours (409). */
    public static void exclusive(DumpService dumps, Runnable action) {
        var deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (true) {
            try {
                dumps.exclusive(action);
                return;
            } catch (ResponseStatusException busy) {
                if (System.nanoTime() > deadline) {
                    throw busy;
                }
                until(() -> !dumps.reflecting() && dumps.processing() == 0);
            }
        }
    }
}
