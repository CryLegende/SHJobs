package org.Cry_Legende.sHJobs.data;

import org.Cry_Legende.sHJobs.jobs.JobType;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La lecture de la table des niveaux est relancée seule tant qu'elle échoue, sans répéter la pile dans la console. */
class LevelTableLoaderTest {

    private static final UUID PLAYER = UUID.randomUUID();

    /** Console de test : garde chaque ligne. */
    private static Logger console(List<LogRecord> records) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    /** Lecture qui échoue {@code failures} fois (base injoignable), puis rend le joueur au niveau 12 en mineur. */
    private static Supplier<CompletableFuture<Map<UUID, int[]>>> failing(int failures, AtomicInteger calls) {
        return () -> {
            int call = calls.incrementAndGet();
            if (call == 1 && failures > 0) {
                // base fermée : l'appel lui-même échoue
                throw new IllegalStateException("closed");
            }
            if (call <= failures) {
                return CompletableFuture.failedFuture(new CompletionException(new SQLException("Connection refused")));
            }
            int[] levels = new int[JobType.values().length];
            java.util.Arrays.fill(levels, 1);
            levels[JobType.MINEUR.ordinal()] = 12;
            return CompletableFuture.completedFuture(Map.of(PLAYER, levels));
        };
    }

    @Test
    void relanceeJusquALaReussite() {
        LevelTable table = new LevelTable();
        List<LogRecord> records = new ArrayList<>();
        List<Integer> delays = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        LevelTableLoader loader = new LevelTableLoader(table, failing(3, calls), () -> 30,
            (task, seconds) -> {
                delays.add(seconds);
                task.run();
            }, console(records));

        long generation = table.begin();
        loader.start(generation);

        assertEquals(4, calls.get(), "3 échecs puis la lecture qui réussit");
        assertEquals(List.of(30, 30, 30), delays);
        assertTrue(table.isComplete());
        assertEquals(12, table.level(PLAYER, JobType.MINEUR));
        assertEquals(1, table.level(UUID.randomUUID(), JobType.MINEUR));

        List<LogRecord> warnings = records.stream().filter(r -> r.getLevel() == Level.WARNING).toList();
        assertEquals(3, warnings.size(), "un avertissement par échec");
        assertNotNull(warnings.get(0).getThrown(), "la pile au premier échec");
        assertNull(warnings.get(1).getThrown(), "pas de pile répétée");
        assertNull(warnings.get(2).getThrown());
        assertTrue(warnings.get(2).getMessage().contains("SQLException: Connection refused"), warnings.get(2).getMessage());
        assertTrue(records.get(records.size() - 1).getMessage().contains("attempt 4"));
    }

    @Test
    void pendantLesEchecsAncienComportement() {
        LevelTable table = new LevelTable();
        List<Runnable> planned = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        LevelTableLoader loader = new LevelTableLoader(table, failing(2, calls), () -> 30,
            (task, seconds) -> planned.add(task), console(new ArrayList<>()));

        loader.start(table.begin());
        assertEquals(1, planned.size());
        assertEquals(LevelTable.UNKNOWN, table.level(PLAYER, JobType.MINEUR), "« Chargement... » jusqu'à la relance");
        planned.remove(0).run();
        assertEquals(LevelTable.UNKNOWN, table.level(PLAYER, JobType.MINEUR));
        planned.remove(0).run();
        assertEquals(12, table.level(PLAYER, JobType.MINEUR));
        assertTrue(planned.isEmpty(), "plus de relance une fois lue");
    }

    @Test
    void lectureRemplaceeNeRelancePlus() {
        LevelTable table = new LevelTable();
        List<Runnable> planned = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        LevelTableLoader loader = new LevelTableLoader(table, failing(5, calls), () -> 30,
            (task, seconds) -> planned.add(task), console(new ArrayList<>()));

        loader.start(table.begin());
        assertEquals(1, planned.size());
        // base changée au rechargement : une nouvelle lecture commence, l'ancienne relance ne fait plus rien
        table.begin();
        planned.remove(0).run();
        assertEquals(1, calls.get());
        assertTrue(planned.isEmpty());
        assertFalse(table.isComplete());
    }
}
