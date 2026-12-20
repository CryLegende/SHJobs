package org.Cry_Legende.sHJobs.data;

import org.Cry_Legende.sHJobs.jobs.JobType;
import org.Cry_Legende.sHJobs.jobs.LeaderboardEntry;

import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Base des joueurs. Toutes les opérations passent dans l'ordre où elles sont demandées : une lecture demandée après
 * une écriture voit toujours cette écriture.
 */
public interface StorageManager {

    /**
     * Initialise la connexion à la base de données et crée les tables si elles n'existent pas.
     *
     * @throws SQLException si une erreur SQL survient lors de l'initialisation.
     */
    void init() throws SQLException;

    /**
     * Attend la fin des opérations en cours puis ferme la base.
     *
     * @throws SQLException si une erreur SQL survient lors de la fermeture.
     */
    void close() throws SQLException;

    /**
     * Charge les données d'un joueur, hors du fil principal.
     *
     * @return null s'il n'a jamais été enregistré
     */
    CompletableFuture<PlayerData> loadPlayerData(UUID playerUUID);

    /** Écrit un joueur (passer une copie prise par {@link PlayerData#copyForSave()}). */
    CompletableFuture<Void> savePlayerData(PlayerData playerData);

    /** Écrit plusieurs joueurs en une seule transaction (copies prises par {@link PlayerData#copyForSave()}). */
    CompletableFuture<Void> savePlayersData(Collection<PlayerData> players);

    /** Résultat d'une modification hors ligne. */
    enum OfflineResult {
        /** Modifié et écrit. */
        SAVED,
        /** Lu, la modification n'a rien changé : rien d'écrit. */
        UNCHANGED,
        /** Joueur inconnu de la base (et pas de création demandée). */
        NO_DATA,
        /** Joueur en mémoire sur ce serveur (connecté ou en cours de chargement) : rien n'a été lu ni écrit. */
        IN_MEMORY
    }

    /** Résultat d'une modification hors ligne et les données d'après. */
    record OfflineChange(OfflineResult result, PlayerData data) {
    }

    /**
     * Lit, modifie et réécrit un joueur hors ligne en une seule opération de la base, si bien qu'aucune lecture ne
     * peut passer entre les deux. Si {@code inMemory} est vrai au moment de l'opération, rien n'est fait : la
     * modification doit alors porter sur les données en mémoire.
     *
     * @param create vrai pour créer le joueur s'il n'existe pas encore
     * @param change modification (sûre hors du fil principal) ; rend faux si elle n'a rien changé
     */
    CompletableFuture<OfflineChange> modifyOffline(UUID playerUUID, BooleanSupplier inMemory, boolean create, Predicate<PlayerData> change);

    /**
     * Résultat de {@link #purgeUndatedDailyJobs()}.
     *
     * @param deleted    lignes supprimées
     * @param sizeBefore taille du fichier SQLite avant, -1 pour une autre base
     * @param sizeAfter  taille du fichier SQLite après (compacté si des lignes sont parties), -1 pour une autre base
     */
    record Purge(int deleted, long sizeBefore, long sizeAfter) {
    }

    /**
     * Supprime les quêtes du jour enregistrées sans leur jour (versions d'avant la 1.7.1). À n'appeler qu'une fois la
     * rotation en cours postérieure au premier jour noté : ces lignes sont alors d'une rotation passée, remplacées à la
     * connexion du joueur. Rien à faire, et presque rien à lire, une fois passé. En SQLite, le fichier est compacté
     * (VACUUM) quand des lignes sont parties.
     */
    CompletableFuture<Purge> purgeUndatedDailyJobs();

    /**
     * Niveaux de tous les joueurs enregistrés, en une lecture de la table des métiers, hors du fil principal. Chaque
     * tableau est indexé par {@link JobType#ordinal()} ; un métier sans ligne vaut 1.
     */
    CompletableFuture<Map<UUID, int[]>> loadAllLevels();

    /**
     * Les meilleurs joueurs d'un métier, classés par niveau puis par expérience.
     */
    CompletableFuture<List<LeaderboardEntry>> getTopPlayersForJob(JobType jobType, int limit);

    /**
     * Rang d'un joueur de ce niveau et de cette expérience dans un métier (1 pour le premier).
     */
    CompletableFuture<Integer> getPlayerRankForJob(JobType jobType, int playerLevel, long playerExperience);
}
