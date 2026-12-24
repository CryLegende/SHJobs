package org.Cry_Legende.sHJobs.listeners;

import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.inventory.ItemStack;

/**
 * Clics sur la case de résultat d'une table de fabrication, d'un inventaire ou d'une table de forgeron. Le serveur lance
 * l'événement de fabrication pour chaque clic sur cette case, même quand rien n'en sort : jeter (Q) avec un objet au
 * curseur, double clic, touche inconnue d'un client modifié. Seul un objet vraiment sorti fait avancer une quête.
 */
final class CaseResultat {

    private CaseResultat() {
    }

    /** Vrai si ce clic sort l'objet de la case. Pour Maj + clic, il faut en plus de la place (voir {@link #place}). */
    static boolean sort(InventoryAction action, boolean curseurVide) {
        return switch (action) {
            case PICKUP_ALL, PICKUP_HALF, HOTBAR_SWAP, MOVE_TO_OTHER_INVENTORY -> true;
            // Le jeu ne jette rien tant que le curseur tient un objet
            case DROP_ONE_SLOT, DROP_ALL_SLOT -> curseurVide;
            default -> false;
        };
    }

    /** Nombre d'exemplaires de l'objet que ces cases peuvent encore recevoir (cases vides et piles à compléter). */
    static int place(ItemStack[] cases, ItemStack objet) {
        int place = 0;
        for (ItemStack contenu : cases) {
            if (contenu == null || contenu.getType().isAir()) {
                place += objet.getMaxStackSize();
            } else if (contenu.isSimilar(objet)) {
                place += Math.max(0, objet.getMaxStackSize() - contenu.getAmount());
            }
        }
        return place;
    }
}
