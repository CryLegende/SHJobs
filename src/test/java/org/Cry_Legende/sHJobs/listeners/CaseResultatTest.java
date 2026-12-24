package org.Cry_Legende.sHJobs.listeners;

import org.bukkit.event.inventory.InventoryAction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaseResultatTest {

    @Test
    void prendreLObjetCompte() {
        for (InventoryAction action : new InventoryAction[]{InventoryAction.PICKUP_ALL, InventoryAction.PICKUP_HALF,
            InventoryAction.HOTBAR_SWAP, InventoryAction.MOVE_TO_OTHER_INVENTORY}) {
            assertTrue(CaseResultat.sort(action, true), action.name());
            assertTrue(CaseResultat.sort(action, false), action.name());
        }
    }

    @Test
    void jeterAvecUnObjetAuCurseurNeFabriqueRien() {
        for (InventoryAction action : new InventoryAction[]{InventoryAction.DROP_ONE_SLOT, InventoryAction.DROP_ALL_SLOT}) {
            assertTrue(CaseResultat.sort(action, true), action.name());
            assertFalse(CaseResultat.sort(action, false), action.name());
        }
    }

    @Test
    void lesClicsSansEffetNeComptentPas() {
        for (InventoryAction action : new InventoryAction[]{InventoryAction.NOTHING, InventoryAction.UNKNOWN,
            InventoryAction.COLLECT_TO_CURSOR, InventoryAction.CLONE_STACK, InventoryAction.PLACE_ALL}) {
            assertFalse(CaseResultat.sort(action, true), action.name());
            assertFalse(CaseResultat.sort(action, false), action.name());
        }
    }
}
