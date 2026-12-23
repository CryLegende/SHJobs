package org.Cry_Legende.sHJobs.jobs;

import java.util.List;

/** Calculs de la ligne « niveau suivant » d'une fiche de métier. */
public final class NextLevel {

    private NextLevel() {
    }

    /**
     * Quêtes à finir pour gagner {@code missing} XP : d'abord celles du jour pas finies (XP déjà fixée), puis des
     * quêtes à {@code usualExp} XP. 0 s'il ne manque rien, -1 si le compte est impossible (quêtes sans XP).
     */
    public static long quests(long missing, List<Long> today, long usualExp) {
        if (missing <= 0) return 0;
        long count = 0;
        for (long exp : today) {
            if (exp <= 0) continue;
            missing -= exp;
            count++;
            if (missing <= 0) return count;
        }
        if (usualExp <= 0) return -1;
        return count + (missing + usualExp - 1) / usualExp;
    }
}
