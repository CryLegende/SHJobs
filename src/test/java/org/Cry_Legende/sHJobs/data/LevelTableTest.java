package org.Cry_Legende.sHJobs.data;

import org.Cry_Legende.sHJobs.jobs.JobType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Table des niveaux de tous les joueurs : joueur hors ligne, joueur inconnu, lecture du démarrage et notes en jeu. */
class LevelTableTest {

    private static int[] levels(int bucheron, int mineur, int agriculteur, int chasseur, int artisan, int pecheur) {
        int[] out = new int[JobType.values().length];
        out[JobType.BUCHERON.ordinal()] = bucheron;
        out[JobType.MINEUR.ordinal()] = mineur;
        out[JobType.AGRICULTEUR.ordinal()] = agriculteur;
        out[JobType.CHASSEUR.ordinal()] = chasseur;
        out[JobType.ARTISAN.ordinal()] = artisan;
        out[JobType.PECHEUR.ordinal()] = pecheur;
        return out;
    }

    @Test
    void joueurHorsLigneLuEnBase() {
        LevelTable table = new LevelTable();
        UUID offline = UUID.randomUUID();
        long read = table.begin();
        assertEquals(LevelTable.UNKNOWN, table.level(offline, JobType.AGRICULTEUR), "pas encore lu : ancien comportement");
        assertTrue(table.fill(read, Map.of(offline, levels(3, 12, 27, 1, 1, 50))));
        assertTrue(table.isComplete());
        assertEquals(27, table.level(offline, JobType.AGRICULTEUR));
        assertEquals(12, table.level(offline, JobType.MINEUR));
        assertEquals(50, table.level(offline, JobType.PECHEUR));
    }

    @Test
    void joueurInconnuAuNiveauDeDepart() {
        LevelTable table = new LevelTable();
        long read = table.begin();
        table.fill(read, Map.of(UUID.randomUUID(), levels(9, 9, 9, 9, 9, 9)));
        UUID stranger = UUID.randomUUID();
        for (JobType type : JobType.values()) {
            assertEquals(LevelTable.STARTING_LEVEL, table.level(stranger, type));
        }
        assertEquals(1, LevelTable.STARTING_LEVEL);
    }

    @Test
    void uneNoteEnJeuPasseAvantLaBase() {
        LevelTable table = new LevelTable();
        UUID player = UUID.randomUUID();
        long read = table.begin();
        // montée de niveau pendant la lecture du démarrage : la base lue juste avant a encore l'ancien niveau
        table.record(player, levels(1, 1, 11, 1, 1, 1));
        table.fill(read, Map.of(player, levels(1, 1, 10, 1, 1, 1)));
        assertEquals(11, table.level(player, JobType.AGRICULTEUR));
        // puis une nouvelle montée
        table.record(player, levels(1, 1, 12, 1, 1, 1));
        assertEquals(12, table.level(player, JobType.AGRICULTEUR));
    }

    @Test
    void uneLectureRemplaceeNEstPasPrise() {
        LevelTable table = new LevelTable();
        UUID player = UUID.randomUUID();
        long old = table.begin();
        long fresh = table.begin();
        assertFalse(table.fill(old, Map.of(player, levels(40, 40, 40, 40, 40, 40))));
        assertFalse(table.isComplete());
        assertEquals(LevelTable.UNKNOWN, table.level(player, JobType.MINEUR));
        assertTrue(table.fill(fresh, Map.of(player, levels(2, 2, 2, 2, 2, 2))));
        assertEquals(2, table.level(player, JobType.MINEUR));
    }

    @Test
    void notesDonneesCopiees() {
        LevelTable table = new LevelTable();
        UUID player = UUID.randomUUID();
        int[] mine = levels(5, 5, 5, 5, 5, 5);
        table.record(player, mine);
        mine[JobType.MINEUR.ordinal()] = 99;
        assertEquals(5, table.level(player, JobType.MINEUR), "le tableau noté ne suit pas celui de l'appelant");
        // un joueur neuf : tous ses métiers au niveau 1
        PlayerData fresh = new PlayerData(UUID.randomUUID());
        table.record(fresh);
        for (JobType type : JobType.values()) {
            assertEquals(1, table.level(fresh.getPlayerUUID(), type));
        }
    }

    @Test
    void lectureSureDepuisPlusieursFils() throws InterruptedException {
        LevelTable table = new LevelTable();
        UUID player = UUID.randomUUID();
        long read = table.begin();
        table.fill(read, Map.of());
        AtomicBoolean incoherent = new AtomicBoolean();
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        // un fil monte le joueur niveau par niveau, les autres lisent en même temps : jamais un niveau qui recule
        threads.add(new Thread(() -> {
            await(start);
            for (int level = 1; level <= 20_000; level++) {
                table.record(player, levels(level, level, level, level, level, level));
            }
        }));
        for (int i = 0; i < 4; i++) {
            threads.add(new Thread(() -> {
                await(start);
                int seen = 1;
                for (int n = 0; n < 200_000; n++) {
                    int mineur = table.level(player, JobType.MINEUR);
                    if (mineur < seen) {
                        incoherent.set(true);
                    }
                    seen = mineur;
                }
            }));
        }
        threads.forEach(Thread::start);
        start.countDown();
        for (Thread thread : threads) {
            thread.join();
        }
        assertFalse(incoherent.get());
        assertEquals(20_000, table.level(player, JobType.PECHEUR));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
