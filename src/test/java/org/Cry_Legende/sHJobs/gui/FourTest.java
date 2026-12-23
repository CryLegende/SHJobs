package org.Cry_Legende.sHJobs.gui;

import org.bukkit.event.inventory.InventoryAction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FourTest {

    @Test
    void lesTouchesEtLeJetComptent() {
        for (InventoryAction action : new InventoryAction[]{InventoryAction.PICKUP_ALL, InventoryAction.MOVE_TO_OTHER_INVENTORY,
            InventoryAction.HOTBAR_SWAP, InventoryAction.DROP_ONE_SLOT, InventoryAction.DROP_ALL_SLOT}) {
            assertTrue(InventoryListener.sortDuFour(action), action.name());
        }
    }

    @Test
    void poserOuNeRienFaireNeComptePas() {
        assertFalse(InventoryListener.sortDuFour(InventoryAction.PLACE_ALL));
        assertFalse(InventoryListener.sortDuFour(InventoryAction.NOTHING));
    }
}
