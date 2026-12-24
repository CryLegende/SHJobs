package org.Cry_Legende.sHJobs.listeners;

import org.bukkit.Material;

import java.util.HashMap;
import java.util.Map;

/**
 * Objets sortis à la main de la case de résultat des fours. Un clic ne dit pas combien d'objets il prend : la case est
 * comparée avant le clic et au tick suivant. Plusieurs clics du même tick sur un four (touche Q maintenue, deux joueurs)
 * se suivent : chacun reçoit ce qui manque au clic d'après, le dernier ce qui manque au tick suivant. Un objet sorti
 * n'est ainsi compté qu'une fois. Logique pure : le four et le joueur sont ceux que donne l'appelant.
 */
final class SortiesFour<F, J> {

    /** Ce qu'un joueur a pris. */
    record Prise<J>(J joueur, Material objet, int nombre) {
    }

    /** Un clic dont le résultat n'est pas encore connu : la case contenait {@code avant} exemplaires de l'objet. */
    private record Clic<J>(J joueur, Material objet, int avant) {
        Prise<J> prise(Material contenu, int nombre) {
            return new Prise<>(joueur, objet, Math.max(0, avant - (contenu == objet ? nombre : 0)));
        }
    }

    private final Map<F, Clic<J>> clics = new HashMap<>();

    /**
     * Clic sur la case, qui contient {@code avant} exemplaires de l'objet.
     *
     * @return ce qu'a pris le clic précédent du même tick, null si celui-ci est le premier : l'appelant prévoit alors
     * {@link #fin} au tick suivant
     */
    synchronized Prise<J> clic(F four, J joueur, Material objet, int avant) {
        Clic<J> precedent = clics.put(four, new Clic<>(joueur, objet, avant));
        return precedent == null ? null : precedent.prise(objet, avant);
    }

    /** Au tick suivant : ce qu'a pris le dernier clic, d'après ce que la case contient encore. */
    synchronized Prise<J> fin(F four, Material contenu, int nombre) {
        Clic<J> dernier = clics.remove(four);
        return dernier == null ? null : dernier.prise(contenu, nombre);
    }
}
