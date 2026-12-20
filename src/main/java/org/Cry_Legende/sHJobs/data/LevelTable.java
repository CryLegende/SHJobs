package org.Cry_Legende.sHJobs.data;

import org.Cry_Legende.sHJobs.jobs.JobType;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Niveaux de métier de tous les joueurs, connectés ou non : %shjobs_player_level_&lt;métier&gt;% répond ainsi pour un
 * joueur hors ligne ou pas encore chargé. Lue en base une fois au démarrage, hors du fil principal, puis tenue à jour à
 * chaque changement de niveau d'un joueur (quête, commande d'administration, rechargement qui rend des niveaux) et à
 * chaque écriture d'un joueur.
 * <p>
 * Lisible depuis n'importe quel fil : table concurrente dont chaque valeur est un tableau jamais modifié sur place
 * (remplacé en entier), indexé par {@link JobType#ordinal()}. Une fois la lecture du démarrage finie, un joueur absent
 * n'a jamais été enregistré : il a le niveau de départ.
 */
public final class LevelTable {

    /** Niveau d'un joueur jamais enregistré (celui d'un joueur neuf). */
    public static final int STARTING_LEVEL = 1;
    /** Réponse de {@link #level} pour un joueur que la lecture du démarrage n'a pas encore rendu. */
    public static final int UNKNOWN = -1;

    private final Map<UUID, int[]> levels = new ConcurrentHashMap<>();
    // Lecture de la base en cours : son numéro, et vrai une fois ses lignes en table
    private volatile long generation;
    private volatile boolean complete;

    /**
     * Niveau d'un joueur dans un métier : sa valeur notée, sinon le niveau de départ une fois la lecture de la base
     * finie, sinon {@link #UNKNOWN}.
     */
    public int level(UUID playerUUID, JobType type) {
        int[] known = levels.get(playerUUID);
        if (known != null) {
            return known[type.ordinal()];
        }
        return complete ? STARTING_LEVEL : UNKNOWN;
    }

    /** Vrai une fois la lecture de la base finie : un joueur absent a alors le niveau de départ. */
    public boolean isComplete() {
        return complete;
    }

    /** Joueurs notés. */
    public int size() {
        return levels.size();
    }

    /**
     * Note les niveaux actuels d'un joueur. Pris sous son verrou, comme toute modification de ses niveaux : deux notes
     * du même joueur ne peuvent pas se croiser, la dernière est toujours la plus récente.
     */
    public void record(PlayerData data) {
        synchronized (data) {
            record(data.getPlayerUUID(), data.levelArray());
        }
    }

    /** Note les niveaux d'un joueur (tableau indexé par {@link JobType#ordinal()}, copié). */
    public void record(UUID playerUUID, int[] jobLevels) {
        int[] known = levels.get(playerUUID);
        if (!Arrays.equals(known, jobLevels)) {
            levels.put(playerUUID, jobLevels.clone());
        }
    }

    /**
     * Commence une lecture de la base : la table est vidée et attend ses lignes ({@link #fill}). Rend le numéro de
     * cette lecture ; une lecture plus ancienne qui finirait après ne sera pas prise.
     */
    public synchronized long begin() {
        complete = false;
        levels.clear();
        return ++generation;
    }

    /** Vrai tant que la lecture {@code readGeneration} est la dernière commencée et n'a pas encore rempli la table. */
    public boolean isCurrent(long readGeneration) {
        return readGeneration == generation && !complete;
    }

    /**
     * Lignes lues en base par la lecture {@code readGeneration}. Un joueur noté entre-temps garde sa valeur : elle vient
     * de ses données en mémoire, toujours au moins aussi récentes que la base.
     *
     * @return faux si une lecture plus récente a commencé depuis (rien n'est pris)
     */
    public synchronized boolean fill(long readGeneration, Map<UUID, int[]> stored) {
        if (readGeneration != generation) {
            return false;
        }
        stored.forEach(levels::putIfAbsent);
        complete = true;
        return true;
    }
}
