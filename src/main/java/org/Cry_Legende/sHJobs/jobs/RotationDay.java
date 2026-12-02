package org.Cry_Legende.sHJobs.jobs;

import java.time.LocalDate;

/**
 * Une quête du jour appartient-elle à la rotation en cours ? Les identifiants seuls ne suffisent pas : une quête
 * peut ressortir le lendemain, et le joueur absent à minuit garderait alors celle de la veille, déjà finie.
 */
public final class RotationDay {

    private RotationDay() {
    }

    /**
     * @param questDay       jour noté dans la quête, null pour une quête enregistrée avant la 1.7.1
     * @param rotationDay    jour de la rotation en cours, null tant qu'aucune rotation n'est chargée
     * @param daysNotedSince premier jour de rotation où les quêtes notent leur jour
     * @return vrai si la quête est de la rotation en cours. Une quête sans jour ne se juge que sur son identifiant
     * le jour même où les jours ont commencé à être notés (on ne peut pas savoir de quand elle date), puis elle est
     * forcément d'une rotation passée.
     */
    public static boolean isCurrent(LocalDate questDay, LocalDate rotationDay, LocalDate daysNotedSince) {
        if (rotationDay == null) {
            return true;
        }
        if (questDay != null) {
            return questDay.equals(rotationDay);
        }
        return daysNotedSince != null && !rotationDay.isAfter(daysNotedSince);
    }
}
