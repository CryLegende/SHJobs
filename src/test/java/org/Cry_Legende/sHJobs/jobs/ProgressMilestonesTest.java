package org.Cry_Legende.sHJobs.jobs;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProgressMilestonesTest {

    private static final int[] DEFAULT = {25, 50, 75};
    private static final int MIN = 4;

    private static int crossed(int before, int after, int required) {
        return ProgressMilestones.crossed(before, after, required, DEFAULT, MIN);
    }

    @Test
    void quarantePoissonsUnParUn() {
        assertEquals(-1, crossed(8, 9, 40));
        assertEquals(25, crossed(9, 10, 40));
        assertEquals(-1, crossed(10, 11, 40));
        assertEquals(50, crossed(19, 20, 40));
        assertEquals(75, crossed(29, 30, 40));
        assertEquals(-1, crossed(30, 39, 40));
    }

    @Test
    void rienAuTotal() {
        assertEquals(-1, crossed(39, 40, 40));
        assertEquals(-1, crossed(0, 40, 40));
        assertEquals(-1, crossed(20, 40, 40));
    }

    @Test
    void unAjoutQuiSauteDesSeuilsNAnnonceQueLePlusHaut() {
        assertEquals(50, crossed(0, 25, 40));
        assertEquals(75, crossed(5, 35, 40));
        assertEquals(75, crossed(0, 30, 40));
    }

    @Test
    void petitObjectifSansBarre() {
        for (int required = 1; required < MIN; required++) {
            for (int before = 0; before < required; before++) {
                assertEquals(-1, crossed(before, before + 1, required), "total " + required);
            }
        }
    }

    @Test
    void objectifDeQuatre() {
        assertEquals(25, crossed(0, 1, 4));
        assertEquals(50, crossed(1, 2, 4));
        assertEquals(75, crossed(2, 3, 4));
        assertEquals(-1, crossed(3, 4, 4));
    }

    @Test
    void seuilArrondiAuDessus() {
        // 25 % de 5 = 1,25 : atteint à 2 ; 50 % = 2,5 : à 3 ; 75 % = 3,75 : à 4
        assertEquals(-1, crossed(0, 1, 5));
        assertEquals(25, crossed(1, 2, 5));
        assertEquals(50, crossed(2, 3, 5));
        assertEquals(75, crossed(3, 4, 5));
        assertEquals(-1, crossed(4, 5, 5));
    }

    @Test
    void sansProgressionRien() {
        assertEquals(-1, crossed(10, 10, 40));
        assertEquals(-1, crossed(12, 10, 40));
    }

    @Test
    void sansSeuilRien() {
        assertEquals(-1, ProgressMilestones.crossed(9, 10, 40, new int[0], MIN));
        assertEquals(-1, ProgressMilestones.crossed(9, 10, 40, null, MIN));
    }

    @Test
    void grandsTotauxSansDebordement() {
        int required = 2_000_000_000;
        assertEquals(50, crossed(999_999_999, 1_000_000_000, required));
        assertEquals(-1, crossed(1_000_000_000, 1_000_000_001, required));
    }

    /** Pas à pas, chaque seuil sort exactement une fois, dans l'ordre, et jamais au total. */
    @Test
    void chaqueSeuilUneFoisPasAPas() {
        for (int required = MIN; required <= 1_000; required++) {
            List<Integer> shown = new ArrayList<>();
            for (int progress = 0; progress < required; progress++) {
                int threshold = crossed(progress, progress + 1, required);
                if (threshold > 0) {
                    shown.add(threshold);
                }
            }
            assertEquals(List.of(25, 50, 75), shown, "total " + required);
        }
    }

    /** Ajouts de tailles au hasard (fabrication, récolte par lot) : chaque seuil au plus une fois, toujours croissant. */
    @Test
    void ajoutsAuHasardJamaisDeuxFoisLeMemeSeuil() {
        Random random = new Random(29112026L);
        for (int run = 0; run < 5_000; run++) {
            int required = MIN + random.nextInt(2_000);
            int progress = 0;
            int last = 0;
            while (progress < required) {
                int after = Math.min(required, progress + 1 + random.nextInt(Math.max(1, required / 5)));
                int threshold = crossed(progress, after, required);
                if (threshold > 0) {
                    assertTrue(threshold > last, "seuil " + threshold + " après " + last + " (total " + required + ")");
                    assertTrue(after < required);
                    last = threshold;
                }
                progress = after;
            }
        }
    }

    @Test
    void seuilsLusEnConfig() {
        assertArrayEquals(new int[]{25, 50, 75}, ProgressMilestones.sanitize(Arrays.asList(75, 25, 0, 100, 50, 25, -3, null)));
        assertArrayEquals(new int[0], ProgressMilestones.sanitize(List.of()));
        assertArrayEquals(new int[0], ProgressMilestones.sanitize(null));
        assertArrayEquals(new int[]{10, 90}, ProgressMilestones.sanitize(List.of(90, 10)));
    }

    @Test
    void autresSeuils() {
        int[] thresholds = {10, 90};
        assertEquals(10, ProgressMilestones.crossed(9, 10, 100, thresholds, MIN));
        assertEquals(-1, ProgressMilestones.crossed(10, 89, 100, thresholds, MIN));
        assertEquals(90, ProgressMilestones.crossed(89, 90, 100, thresholds, MIN));
        // min_amount réglé à 1 : un objectif de 2 a sa barre à 50 %
        assertEquals(50, ProgressMilestones.crossed(0, 1, 2, DEFAULT, 1));
    }
}
