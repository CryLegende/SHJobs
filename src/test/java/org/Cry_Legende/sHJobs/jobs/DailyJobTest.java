package org.Cry_Legende.sHJobs.jobs;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Une quête du jour n'est gardée que pour la rotation qui l'a donnée. */
class DailyJobTest {

    private static final LocalDate AUJOURDHUI = LocalDate.of(2026, 12, 24);

    private static DailyJob quete(LocalDate jour) {
        JobObjective marche = new JobObjective.Builder("marche", JobAction.WALK, 100).build();
        return new DailyJob(new JobTemplate.Builder("mineur_test", "Test", JobType.MINEUR).objectives(List.of(marche)).build(), 1.0, jour);
    }

    @Test
    void laMemeQueteDuLendemainEstUneNouvelleQuete() {
        assertTrue(quete(AUJOURDHUI).isOf(AUJOURDHUI));
        assertFalse(quete(AUJOURDHUI.minusDays(1)).isOf(AUJOURDHUI));
        assertFalse(quete(null).isOf(AUJOURDHUI), "ligne sans jour : rotation passée");
    }

    @Test
    void sansRotationRienAJuger() {
        assertTrue(quete(AUJOURDHUI).isOf(null));
    }
}
