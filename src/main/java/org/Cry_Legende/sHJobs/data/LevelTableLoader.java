package org.Cry_Legende.sHJobs.data;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Lecture en base de la table des niveaux, relancée seule tant qu'elle échoue (base injoignable au démarrage…) : sans
 * elle, tous les joueurs hors ligne resteraient « en chargement » jusqu'au prochain redémarrage. Chaque échec donne un
 * avertissement en console, la pile seulement au premier. Les relances s'arrêtent quand une lecture plus récente a
 * commencé (base changée au rechargement) ou quand plus rien ne peut être planifié (plugin arrêté).
 */
final class LevelTableLoader {

    /** Planifie une tâche dans {@code seconds} secondes (rien si le plugin est arrêté). */
    @FunctionalInterface
    interface Scheduler {
        void later(Runnable task, int seconds);
    }

    private final LevelTable table;
    private final Supplier<CompletableFuture<Map<UUID, int[]>>> read;
    private final IntSupplier retrySeconds;
    private final Scheduler scheduler;
    private final Logger logger;

    /**
     * @param read         lecture de tous les niveaux (base en cours au moment de chaque essai)
     * @param retrySeconds délai avant un nouvel essai, relu à chaque échec
     */
    LevelTableLoader(LevelTable table, Supplier<CompletableFuture<Map<UUID, int[]>>> read, IntSupplier retrySeconds,
                     Scheduler scheduler, Logger logger) {
        this.table = table;
        this.read = read;
        this.retrySeconds = retrySeconds;
        this.scheduler = scheduler;
        this.logger = logger;
    }

    /** Lance la lecture {@code generation} (rendue par {@link LevelTable#begin()}). */
    void start(long generation) {
        attempt(generation, 1);
    }

    private void attempt(long generation, int attempt) {
        long start = System.nanoTime();
        CompletableFuture<Map<UUID, int[]>> future;
        try {
            future = read.get();
        } catch (RuntimeException e) {
            // base fermée ou en cours de remplacement
            future = CompletableFuture.failedFuture(e);
        }
        future.whenComplete((stored, error) -> {
            if (error != null) {
                failed(generation, attempt, error);
            } else if (table.fill(generation, stored)) {
                logger.info("Job levels of " + stored.size() + " player(s) read in " + (System.nanoTime() - start) / 1_000_000
                    + " ms" + (attempt > 1 ? " (attempt " + attempt + ")" : "") + " (%shjobs_player_level_<job>% for offline players).");
            }
        });
    }

    private void failed(long generation, int attempt, Throwable error) {
        if (!table.isCurrent(generation)) {
            return;
        }
        int delay = Math.max(1, retrySeconds.getAsInt());
        String text = "Job levels of offline players not read (attempt " + attempt + "), next try in " + delay
            + " s; until then %shjobs_player_level_<job>% gives papi.job_not_loaded for them.";
        if (attempt == 1) {
            logger.log(Level.WARNING, text, error);
        } else {
            logger.warning(text + " Cause: " + cause(error));
        }
        scheduler.later(() -> {
            if (table.isCurrent(generation)) {
                attempt(generation, attempt + 1);
            }
        }, delay);
    }

    /** Cause lisible d'un échec, sans la pile. */
    private static String cause(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        return cause.getClass().getSimpleName() + (cause.getMessage() != null ? ": " + cause.getMessage() : "");
    }
}
