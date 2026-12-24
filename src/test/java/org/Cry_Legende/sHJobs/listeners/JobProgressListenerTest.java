package org.Cry_Legende.sHJobs.listeners;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobProgressListenerTest {

    @Test
    void toutBoisDuJeuEstReconnu() {
        int woods = 0;
        for (Material stripped : Material.values()) {
            if (!stripped.name().startsWith("STRIPPED_")) continue;
            String wood = stripped.name().substring("STRIPPED_".length());
            assertTrue(Material.getMaterial(wood) != null, wood + " n'existe pas : le jeu a changé sa façon de nommer les bois écorcés");
            assertTrue(JobProgressListener.isStripped(wood, stripped.name()));
            woods++;
        }
        assertTrue(woods >= 25, woods + " bois écorcés");
    }

    @Test
    void unAutreChangementDeBlocNEstPasUnEcorcage() {
        assertFalse(JobProgressListener.isStripped("OAK_LOG", "STRIPPED_SPRUCE_LOG"));
        assertFalse(JobProgressListener.isStripped("LOG", "STRIPPED_OAK_LOG"));
        assertFalse(JobProgressListener.isStripped("STRIPPED_OAK_LOG", "OAK_LOG"));
        assertFalse(JobProgressListener.isStripped("GRASS_BLOCK", "DIRT_PATH"));
        assertFalse(JobProgressListener.isStripped("OAK_LOG", "OAK_LOG"));
    }

    @Test
    void laMarcheCompteLesBlocsFranchis() {
        assertEquals(0, JobProgressListener.crossed(10, -4, 10, -4));
        assertEquals(1, JobProgressListener.crossed(10, -4, 11, -4));
        assertEquals(1, JobProgressListener.crossed(10, -4, 9, -5));
        assertEquals(3, JobProgressListener.crossed(0, 0, 1, -3), "vol rapide : plusieurs blocs par mouvement");
    }
}
