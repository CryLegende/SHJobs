package org.Cry_Legende.sHJobs.data;

import org.Cry_Legende.sHJobs.jobs.DailyJob;
import org.Cry_Legende.sHJobs.jobs.JobAction;
import org.Cry_Legende.sHJobs.jobs.JobObjective;
import org.Cry_Legende.sHJobs.jobs.JobTemplate;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Les actions d'un joueur arrivent sur plusieurs fils de région à la fois, le fil principal paie la boutique et les
 * commandes, la base copie les données : aucune modification ne doit se perdre et une copie doit rester cohérente.
 */
class PlayerDataConcurrencyTest {

    private static final int THREADS = 8;
    private static final int PER_THREAD = 20_000;

    private static JobTemplate walkTemplate() {
        JobObjective walk = new JobObjective.Builder("marche", JobAction.WALK, 1_000_000_000).build();
        return new JobTemplate.Builder("zz_test", "Test", JobType.MINEUR).objectives(List.of(walk)).build();
    }

    private static void inParallel(Runnable work) throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            Thread thread = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                work.run();
            });
            thread.start();
            threads.add(thread);
        }
        start.countDown();
        for (Thread thread : threads) {
            thread.join();
        }
    }

    @Test
    void aucunPointPerdu() throws InterruptedException {
        PlayerData data = new PlayerData(UUID.randomUUID());
        inParallel(() -> {
            for (int i = 0; i < PER_THREAD; i++) {
                data.addJobPoints(3);
                data.removeJobPoints(1);
            }
        });
        assertEquals((long) THREADS * PER_THREAD * 2, data.getJobPoints());
        assertTrue(data.isDirty());
    }

    @Test
    void aucuneProgressionPerdue() throws InterruptedException {
        JobTemplate template = walkTemplate();
        DailyJob job = new DailyJob(template, 1.0, null);
        PlayerData data = new PlayerData(UUID.randomUUID());
        data.addOrUpdateDailyJob(job);
        inParallel(() -> {
            for (int i = 0; i < PER_THREAD; i++) {
                synchronized (data) {
                    job.addProgress("marche", 1);
                    data.markDirty();
                }
            }
        });
        assertEquals(THREADS * PER_THREAD, job.getProgress("marche"));
    }

    @Test
    void copieCoherentePendantLesModifications() throws InterruptedException {
        // Points et progression bougent ensemble sous le verrou : une copie voit toujours les deux au même point
        JobTemplate template = walkTemplate();
        DailyJob job = new DailyJob(template, 1.0, null);
        PlayerData data = new PlayerData(UUID.randomUUID());
        data.addOrUpdateDailyJob(job);
        AtomicBoolean torn = new AtomicBoolean();
        AtomicBoolean done = new AtomicBoolean();
        Thread copier = new Thread(() -> {
            while (!done.get()) {
                PlayerData copy = data.copyForSave();
                int progress = copy.getActiveDailyJobs().get("zz_test").getProgress("marche");
                if (copy.getJobPoints() != progress) {
                    torn.set(true);
                }
            }
        });
        copier.start();
        inParallel(() -> {
            for (int i = 0; i < PER_THREAD / 4; i++) {
                synchronized (data) {
                    job.addProgress("marche", 1);
                    data.addJobPoints(1);
                }
            }
        });
        done.set(true);
        copier.join();
        assertFalse(torn.get(), "une copie a vu les points et la progression à deux moments différents");
        assertEquals((long) THREADS * (PER_THREAD / 4), data.getJobPoints());
    }

    @Test
    void laCopieEstDetachee() {
        JobTemplate template = walkTemplate();
        DailyJob job = new DailyJob(template, 1.0, null);
        PlayerData data = new PlayerData(UUID.randomUUID());
        data.addOrUpdateDailyJob(job);
        data.setJobPoints(10);
        PlayerData copy = data.copyForSave();
        assertFalse(data.isDirty());
        job.addProgress("marche", 5);
        data.addJobPoints(1);
        assertEquals(10, copy.getJobPoints());
        assertEquals(0, copy.getActiveDailyJobs().get("zz_test").getProgress("marche"));
    }
}
