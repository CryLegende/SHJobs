package org.Cry_Legende.sHJobs.data;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Points de métier : un nombre énorme ou négatif ne vide ni ne remplit un compte. */
class PlayerDataPointsTest {

    private static PlayerData avec(long points) {
        PlayerData data = new PlayerData(UUID.randomUUID());
        data.setJobPoints(points);
        return data;
    }

    @Test
    void unTotalTropGrandSArreteAuMaximum() {
        PlayerData data = avec(500);
        data.addJobPoints(Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, data.getJobPoints());
        data.addJobPoints(25);
        assertEquals(Long.MAX_VALUE, data.getJobPoints());
    }

    @Test
    void unNombreNegatifNeDonneNiNeRetireRien() {
        PlayerData data = avec(500);
        data.addJobPoints(-200);
        assertFalse(data.removeJobPoints(-200));
        assertEquals(500, data.getJobPoints());
    }

    @Test
    void pasDeRetraitAuDelaDuCompte() {
        PlayerData data = avec(500);
        assertFalse(data.removeJobPoints(501));
        assertEquals(500, data.getJobPoints());
        assertTrue(data.removeJobPoints(500));
        assertEquals(0, data.getJobPoints());
    }
}
