package org.Cry_Legende.sHJobs.jobs;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RotationDayTest {

    private static final LocalDate HIER = LocalDate.of(2026, 12, 1);
    private static final LocalDate AUJOURDHUI = LocalDate.of(2026, 12, 2);
    private static final LocalDate DEMAIN = LocalDate.of(2026, 12, 3);

    @Test
    void queteDuJourMemeIdentifiantQueLaVeille() {
        // Le cas du 2/12 : même quête que la veille, absent à minuit, déjà finie hier
        assertFalse(RotationDay.isCurrent(HIER, AUJOURDHUI, HIER));
        assertTrue(RotationDay.isCurrent(AUJOURDHUI, AUJOURDHUI, HIER));
    }

    @Test
    void queteSansJourLeJourDuPassage() {
        // Enregistrée avant la 1.7.1 : impossible de savoir, on garde la comparaison des identifiants ce jour-là
        assertTrue(RotationDay.isCurrent(null, AUJOURDHUI, AUJOURDHUI));
    }

    @Test
    void queteSansJourEnsuite() {
        // Le lendemain du passage, une quête sans jour date forcément d'une rotation passée
        assertFalse(RotationDay.isCurrent(null, DEMAIN, AUJOURDHUI));
        assertFalse(RotationDay.isCurrent(null, DEMAIN, null));
    }

    @Test
    void rotationPasEncoreChargee() {
        assertTrue(RotationDay.isCurrent(HIER, null, null));
    }
}
