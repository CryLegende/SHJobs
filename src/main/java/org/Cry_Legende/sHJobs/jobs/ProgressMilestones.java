package org.Cry_Legende.sHJobs.jobs;

import java.util.Collection;

/**
 * Seuils de progression d'un objectif de quête du jour (general.progress_actionbar) : la barre d'action ne part qu'au
 * passage d'un seuil, jamais à chaque action. Un seuil est atteint quand la progression vaut au moins ce pourcentage
 * du total. Calcul sans état : la progression d'avant et d'après suffit, elle ne fait que monter dans la journée.
 */
public final class ProgressMilestones {

    private ProgressMilestones() {
    }

    /**
     * Plus haut seuil (en %) franchi en passant de {@code before} à {@code after} sur un total de {@code required},
     * ou -1 si aucun. Rien à 100 % (la fin de l'objectif a son propre message) ni pour un total sous {@code minAmount}.
     * Un ajout qui saute plusieurs seuils d'un coup (fabrication par lot) n'en annonce qu'un, le plus haut.
     *
     * @param thresholds seuils triés par ordre croissant, chacun entre 1 et 99
     */
    public static int crossed(int before, int after, int required, int[] thresholds, int minAmount) {
        if (thresholds == null || thresholds.length == 0 || required <= 0 || required < minAmount
            || after <= before || after >= required) {
            return -1;
        }
        int crossed = -1;
        for (int threshold : thresholds) {
            if (reached(before, required, threshold)) {
                continue;
            }
            if (!reached(after, required, threshold)) {
                break;
            }
            crossed = threshold;
        }
        return crossed;
    }

    /** Vrai si {@code progress} vaut au moins {@code percent} % de {@code required}. */
    static boolean reached(int progress, int required, int percent) {
        return (long) progress * 100L >= (long) percent * required;
    }

    /** Seuils lus en config : entre 1 et 99, sans doublon, triés. Les autres valeurs sont ignorées. */
    public static int[] sanitize(Collection<Integer> raw) {
        if (raw == null) {
            return new int[0];
        }
        return raw.stream()
            .filter(value -> value != null && value > 0 && value < 100)
            .mapToInt(Integer::intValue)
            .distinct()
            .sorted()
            .toArray();
    }
}
