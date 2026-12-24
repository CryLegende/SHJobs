package org.Cry_Legende.sHJobs.shop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Nombre d'exemplaires achetés avec Shift : ce que les points paient, jamais plus que ce que permettent les limites. */
class AchatTest {

    @Test
    void ceQueLesPointsPaient() {
        assertEquals(3, ShopManager.affordable(950, 300, 64));
        assertEquals(0, ShopManager.affordable(299, 300, 64));
        assertEquals(2, ShopManager.affordable(5_000, 300, 2));
    }

    @Test
    void articleGratuitLimiteAuNombrePermis() {
        assertEquals(6, ShopManager.affordable(0, 0, 6));
    }

    @Test
    void unCompteEnormeNeDebordePas() {
        assertEquals(64, ShopManager.affordable(Long.MAX_VALUE, 1, 64));
    }
}
