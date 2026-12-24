package org.Cry_Legende.sHJobs.listeners;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SortiesFourTest {

    private final SortiesFour<String, String> sorties = new SortiesFour<>();

    @Test
    void unSeulClic() {
        assertNull(sorties.clic("four", "Alice", Material.IRON_INGOT, 64));
        assertEquals(new SortiesFour.Prise<>("Alice", Material.IRON_INGOT, 32), sorties.fin("four", Material.IRON_INGOT, 32));
        assertNull(sorties.fin("four", null, 0), "le relevé est rendu une seule fois");
    }

    @Test
    void unClicSansEffetNeCompteRien() {
        sorties.clic("four", "Alice", Material.IRON_INGOT, 12);
        assertEquals(0, sorties.fin("four", Material.IRON_INGOT, 12).nombre());
    }

    @Test
    void soixanteQuatreJetsDansLeMemeTickComptentSoixanteQuatre() {
        int total = 0;
        for (int reste = 64; reste > 0; reste--) {
            SortiesFour.Prise<String> prise = sorties.clic("four", "Alice", Material.CHARCOAL, reste);
            total += prise == null ? 0 : prise.nombre();
        }
        total += sorties.fin("four", null, 0).nombre();
        assertEquals(64, total);
    }

    @Test
    void deuxJoueursSePartagentCeQuiEstSorti() {
        assertNull(sorties.clic("four", "Alice", Material.CHARCOAL, 64));
        // Alice en a pris la moitié, Bob prend le reste dans le même tick
        assertEquals(new SortiesFour.Prise<>("Alice", Material.CHARCOAL, 32), sorties.clic("four", "Bob", Material.CHARCOAL, 32));
        assertEquals(new SortiesFour.Prise<>("Bob", Material.CHARCOAL, 32), sorties.fin("four", null, 0));
    }

    @Test
    void deuxFoursNeSeMelangentPas() {
        assertNull(sorties.clic("un", "Alice", Material.CHARCOAL, 10));
        assertNull(sorties.clic("deux", "Alice", Material.CHARCOAL, 5));
        assertEquals(10, sorties.fin("un", null, 0).nombre());
        assertEquals(5, sorties.fin("deux", null, 0).nombre());
    }

    @Test
    void unAutreObjetArriveDansLaCase() {
        sorties.clic("four", "Alice", Material.CHARCOAL, 3);
        assertEquals(3, sorties.fin("four", Material.IRON_INGOT, 1).nombre(), "les trois charbons sont partis");
    }
}
