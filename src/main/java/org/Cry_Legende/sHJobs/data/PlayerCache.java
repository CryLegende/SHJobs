package org.Cry_Legende.sHJobs.data;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.jobs.JobManager;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * Données des joueurs connectés, lues à leur connexion et écrites au fil du jeu. Un joueur dont la lecture a échoué n'a
 * rien en mémoire : ses données en base restent intactes, et tout ce qui le concerne le traite comme un joueur hors ligne
 * jusqu'à une lecture réussie (/jobs ou sa prochaine connexion).
 */
public class PlayerCache {

    private final SHJobs plugin;
    private final Map<UUID, PlayerData> playerDataCache = new ConcurrentHashMap<>();
    // Joueurs dont les données en mémoire sont celles de leur session : absents pendant la lecture de leur connexion
    private final Set<UUID> loaded = ConcurrentHashMap.newKeySet();
    // Les rappels des futures reviennent sur le fil principal
    private final Executor mainThread;
    // Lectures en cours, de la demande à la mise en mémoire. Une seconde demande (/jobs tapé pendant la lecture de la
    // connexion) reçoit la même : une seconde lecture remplacerait en mémoire les données de la première, avec ce qui leur
    // est arrivé entre-temps. Une modification hors ligne ne doit pas écrire la ligne d'un joueur en cours de lecture, elle
    // attend ses données en mémoire (voir modify)
    private final Map<UUID, CompletableFuture<PlayerData>> reads = new ConcurrentHashMap<>();
    // Modifications arrivées pendant la lecture d'un joueur, appliquées dès qu'il est en mémoire (fil principal)
    private final Map<UUID, List<Runnable>> pendingChanges = new HashMap<>();
    // Joueurs dont une écriture rapide (achat, commande de points) est déjà demandée
    private final Set<UUID> quickSaves = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean periodicSaveRunning = new AtomicBoolean();
    // Niveaux de tous les joueurs, connectés ou non (%shjobs_player_level_<métier>%)
    private final LevelTable levelTable = new LevelTable();
    // Copie et demande d'écriture se font ensemble sous ce verrou : la base reçoit les copies dans l'ordre où elles
    // ont été prises, une copie ancienne n'écrase jamais une plus récente
    private final Object saveOrder = new Object();
    private BukkitTask periodicSave;

    public PlayerCache(SHJobs plugin) {
        this.plugin = plugin;
        this.mainThread = runnable -> Bukkit.getScheduler().runTask(plugin, runnable);
    }

    /** Données d'un joueur en mémoire, null s'il n'y est pas ou si la lecture de sa connexion n'est pas finie. */
    public PlayerData getLoadedData(UUID playerUUID) {
        return loaded.contains(playerUUID) ? playerDataCache.get(playerUUID) : null;
    }

    // ------------------------------------------------------------------ lecture

    /**
     * Données d'un joueur connecté, lues en base si elles ne sont pas en mémoire. Rend null si elles sont illisibles
     * (erreur dans la console). Fil principal, comme les rappels.
     */
    public CompletableFuture<PlayerData> loadPlayerData(UUID playerUUID) {
        PlayerData ready = getLoadedData(playerUUID);
        if (ready != null) {
            return CompletableFuture.completedFuture(ready);
        }
        CompletableFuture<PlayerData> running = reads.get(playerUUID);
        if (running != null) {
            return running;
        }
        CompletableFuture<PlayerData> read = plugin.getStorageManager().loadPlayerData(playerUUID)
            .thenApplyAsync(stored -> keep(playerUUID, stored == null ? newPlayer(playerUUID) : upToDate(stored)), mainThread)
            .exceptionallyAsync(error -> readFailed(playerUUID, error), mainThread);
        reads.put(playerUUID, read);
        return read;
    }

    private PlayerData newPlayer(UUID playerUUID) {
        PlayerData data = new PlayerData(playerUUID);
        plugin.getJobManager().assignDailyJobsToPlayer(data);
        return data;
    }

    private PlayerData upToDate(PlayerData data) {
        JobManager jobs = plugin.getJobManager();
        // Niveaux d'abord : les conditions des quêtes peuvent dépendre du niveau de métier
        jobs.catchUpLevels(data);
        // Une quête par case de la rotation (ou sa quête de remplacement), sinon quêtes d'une autre rotation
        if (jobs.isInSyncWithRotation(data)) {
            jobs.reviewRequirements(data);
        } else {
            jobs.assignDailyJobsToPlayer(data);
        }
        return data;
    }

    /** Met en mémoire les données lues et leur applique ce qui les attendait ; le joueur a pu partir pendant la lecture. */
    private PlayerData keep(UUID playerUUID, PlayerData data) {
        playerDataCache.put(playerUUID, data);
        loaded.add(playerUUID);
        levelTable.record(data); // niveaux rattrapés compris
        readDone(playerUUID);
        unloadIfGone(playerUUID);
        return data;
    }

    private PlayerData readFailed(UUID playerUUID, Throwable error) {
        plugin.getLogger().log(Level.SEVERE, "Data of player " + playerUUID + " could not be read.", error);
        PlayerData previous = playerDataCache.get(playerUUID);
        if (previous != null) {
            // Revenu avant la fin de l'écriture de son départ : ses données d'avant sont encore là, et les plus récentes
            previous.markDirty();
            return keep(playerUUID, previous);
        }
        readDone(playerUUID);
        return null;
    }

    private void readDone(UUID playerUUID) {
        reads.remove(playerUUID);
        List<Runnable> changes = pendingChanges.remove(playerUUID);
        if (changes != null) {
            changes.forEach(Runnable::run);
        }
    }

    /** Charge un joueur qui se connecte, ou déjà connecté quand le plugin est chargé à chaud. */
    public void loadOnJoin(Player player) {
        UUID playerUUID = player.getUniqueId();
        // Revenu tout de suite : ce qui a changé depuis la copie de son départ est écrit avant la relecture, et sa session
        // d'avant ne compte plus jusque-là
        PlayerData previous = getLoadedData(playerUUID);
        if (previous != null && previous.isDirty()) {
            savePlayerData(playerUUID);
        }
        loaded.remove(playerUUID);
        loadPlayerData(playerUUID).thenAccept(data -> {
            if (Bukkit.getPlayer(playerUUID) != player) {
                return; // parti, ou reconnecté : sa nouvelle connexion a sa propre suite
            }
            if (data == null) {
                plugin.getMessages().sendPlayerMessage(player, "common.player_data_load_error_critical");
                return;
            }
            // Rangs calculés une fois les données en mémoire (à la connexion elles ne l'étaient pas encore)
            for (JobType jobType : JobType.values()) {
                plugin.getLeaderboardManager().updatePlayerRank(playerUUID, jobType);
            }
            // Total baissé depuis sa dernière visite : la quête déjà au-dessus du nouveau total se termine ici
            plugin.getJobManager().rebindDailyJobs(data);
            plugin.getJobManager().settleReachedGoals(player, data);
        }).exceptionally(error -> {
            plugin.getLogger().log(Level.SEVERE, "Data of " + player.getName() + " read, but not fully set up.", error);
            return null;
        });
    }

    // ------------------------------------------------------------------ départ

    /** Joueur qui part : écrit, puis sorti de la mémoire quand l'écriture est finie. */
    public void saveAndUnload(UUID playerUUID) {
        savePlayerData(playerUUID).whenCompleteAsync((done, error) -> unloadIfGone(playerUUID), mainThread);
    }

    private CompletableFuture<Void> savePlayerData(UUID playerUUID) {
        PlayerData data = playerDataCache.get(playerUUID);
        if (data == null) {
            return CompletableFuture.completedFuture(null); // jamais lu : rien à écrire
        }
        CompletableFuture<Void> saved;
        synchronized (saveOrder) {
            saved = plugin.getStorageManager().savePlayerData(copyForSave(data));
        }
        return saved.exceptionally(error -> {
            data.markDirty();
            plugin.getLogger().log(Level.SEVERE, "Failed to save player data for " + playerUUID, error);
            return null;
        });
    }

    /**
     * Joueur parti : ses données sortent de la mémoire. Modifiées depuis la copie de son départ (commande de points
     * arrivée pendant l'écriture), elles sont d'abord réécrites. Rien s'il s'est reconnecté, ni pendant la lecture de
     * sa connexion : la fin de cette lecture s'en charge (sinon une modification hors ligne passerait avant, puis
     * serait écrasée par les données lues). Fil principal.
     */
    private void unloadIfGone(UUID playerUUID) {
        if (Bukkit.getPlayer(playerUUID) != null || reads.containsKey(playerUUID)) {
            return;
        }
        PlayerData data = getLoadedData(playerUUID);
        if (data != null && data.isDirty()) {
            savePlayerData(playerUUID);
        }
        loaded.remove(playerUUID);
        playerDataCache.remove(playerUUID);
        plugin.getLeaderboardManager().forgetPlayer(playerUUID); // Les rangs ne servent qu'aux joueurs chargés
    }

    // ------------------------------------------------------------------ rotation du jour

    /** Quêtes de la nouvelle rotation données à tous les joueurs en mémoire. Fil principal. */
    public void assignNewDailyJobsToAll() {
        for (UUID playerUUID : loaded) {
            PlayerData data = playerDataCache.get(playerUUID);
            if (data == null) {
                continue;
            }
            try {
                renewDailyJobs(data);
            } catch (RuntimeException e) {
                // Un joueur en erreur ne prive pas les suivants de leurs quêtes
                plugin.getLogger().log(Level.SEVERE, "New daily jobs of " + playerUUID + " not fully given.", e);
            }
        }
    }

    /**
     * Quêtes de la rotation en cours données à neuf à ce joueur, comme à la rotation de minuit : message au joueur
     * connecté et menu du plugin rouvert à jour. Fil principal.
     */
    public void renewDailyJobs(PlayerData data) {
        plugin.getJobManager().assignDailyJobsToPlayer(data);
        Player player = Bukkit.getPlayer(data.getPlayerUUID());
        if (player != null) {
            plugin.getMessages().sendPlayerMessage(player, "general.daily_jobs_reset");
            plugin.getMenuManager().refreshJobsMenu(player);
            plugin.getMenuManager().refreshShopMenu(player);
        }
    }

    // ------------------------------------------------------------------ table des niveaux

    /**
     * Lit en base les niveaux de tous les joueurs, hors du fil principal (démarrage, base changée au rechargement).
     * Les joueurs en mémoire sont notés tout de suite ; pendant la lecture, un joueur hors ligne pas encore rendu reste
     * « en chargement ». Une lecture qui échoue est relancée seule toutes les general.level_table_retry_seconds.
     */
    public void loadLevelTable() {
        long generation = levelTable.begin();
        for (UUID playerUUID : loaded) {
            PlayerData data = playerDataCache.get(playerUUID);
            if (data != null) {
                levelTable.record(data);
            }
        }
        new LevelTableLoader(levelTable, () -> plugin.getStorageManager().loadAllLevels(),
            () -> plugin.getConfigManager().getLevelTableRetrySeconds(), this::later, plugin.getLogger()).start(generation);
    }

    /** Tâche sur le fil principal dans {@code seconds} secondes ; rien si le plugin est arrêté. */
    private void later(Runnable task, int seconds) {
        if (!plugin.isEnabled()) {
            return;
        }
        try {
            Bukkit.getScheduler().runTaskLater(plugin, task, 20L * seconds);
        } catch (IllegalPluginAccessException e) {
            // arrêt du plugin pendant l'échec : la prochaine activation relit la table
        }
    }

    /**
     * Niveau d'un joueur dans un métier, connecté ou non, sûr depuis n'importe quel fil : ses données s'il est chargé,
     * sinon la table des niveaux (1 s'il n'a jamais été enregistré). {@link LevelTable#UNKNOWN} tant que la lecture du
     * démarrage ne l'a pas rendu.
     */
    public int levelOf(UUID playerUUID, JobType type) {
        PlayerData data = getLoadedData(playerUUID);
        if (data != null) {
            return data.getLevel(type);
        }
        int level = levelTable.level(playerUUID, type);
        if (level == LevelTable.UNKNOWN) {
            return level;
        }
        // Niveau maximal baissé depuis l'écriture : borné comme à la lecture du joueur
        return Math.max(LevelTable.STARTING_LEVEL, Math.min(level, plugin.getConfigManager().getMaxLevel(type)));
    }

    /** Note dans la table les niveaux actuels d'un joueur en mémoire après un changement (quête finie, rechargement). */
    public void recordLevels(PlayerData data) {
        levelTable.record(data);
    }

    // ------------------------------------------------------------------ écritures en cours de partie

    /** Lance l'écriture périodique des joueurs modifiés (general.save_interval_seconds). */
    public void startPeriodicSave() {
        stopPeriodicSave();
        long ticks = 20L * plugin.getConfigManager().getSaveIntervalSeconds();
        periodicSave = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::saveModified, ticks, ticks);
    }

    public void stopPeriodicSave() {
        if (periodicSave != null) {
            periodicSave.cancel();
            periodicSave = null;
        }
    }

    /**
     * Écrit en une transaction les joueurs modifiés depuis leur dernière écriture : un arrêt brutal du serveur ne fait
     * plus perdre que les dernières secondes, et les classements voient les gains des joueurs connectés.
     */
    private void saveModified() {
        if (!periodicSaveRunning.compareAndSet(false, true)) {
            return; // l'écriture précédente n'est pas finie
        }
        List<PlayerData> live = new ArrayList<>();
        List<PlayerData> copies = new ArrayList<>();
        CompletableFuture<Void> saved;
        synchronized (saveOrder) {
            for (UUID playerUUID : loaded) {
                PlayerData data = playerDataCache.get(playerUUID);
                if (data != null && data.isDirty()) {
                    live.add(data);
                    copies.add(copyForSave(data));
                }
            }
            if (copies.isEmpty()) {
                periodicSaveRunning.set(false);
                return;
            }
            saved = plugin.getStorageManager().savePlayersData(copies);
        }
        saved.whenComplete((ok, error) -> {
            periodicSaveRunning.set(false);
            if (error != null) {
                live.forEach(PlayerData::markDirty);
                plugin.getLogger().log(Level.SEVERE, "Periodic save of " + copies.size() + " player(s) failed, retried at the next one.", error);
            }
        });
    }

    /**
     * Copie d'un joueur pour la base (voir {@link PlayerData#copyForSave()}) ; les niveaux qu'elle porte sont notés en
     * même temps dans la table des niveaux, sous le verrou du joueur.
     */
    private PlayerData copyForSave(PlayerData data) {
        synchronized (data) {
            PlayerData copy = data.copyForSave();
            levelTable.record(data);
            return copy;
        }
    }

    /**
     * Écrit tout de suite (hors du fil principal) un joueur en mémoire : après un achat, une revente ou une commande de
     * points, pour qu'un arrêt brutal ne rende jamais des points déjà dépensés.
     */
    public void saveSoon(UUID playerUUID) {
        PlayerData data = getLoadedData(playerUUID);
        if (data != null) {
            saveSoon(playerUUID, data);
        }
    }

    // Une seule écriture rapide à la fois par joueur. S'il a encore changé pendant qu'elle passait : joueur toujours en
    // mémoire, l'écriture périodique s'en charge ; données sorties de la mémoire (départ), elle repart tout de suite
    private void saveSoon(UUID playerUUID, PlayerData data) {
        if (!quickSaves.add(playerUUID)) {
            return;
        }
        CompletableFuture<Void> saved;
        synchronized (saveOrder) {
            saved = plugin.getStorageManager().savePlayerData(copyForSave(data));
        }
        saved.whenComplete((ok, error) -> {
            quickSaves.remove(playerUUID);
            if (error != null) {
                data.markDirty();
                plugin.getLogger().log(Level.SEVERE, "Failed to save player data for " + playerUUID, error);
            } else if (data.isDirty() && playerDataCache.get(playerUUID) != data) {
                saveSoon(playerUUID, data);
            }
        });
    }

    /**
     * Arrêt du plugin : tous les joueurs en mémoire écrits en une seule transaction, attendue au plus 15 s (le reste
     * de l'arrêt du serveur ne doit pas attendre la base indéfiniment).
     */
    public void saveAllOnlinePlayersSync() {
        stopPeriodicSave();
        List<PlayerData> copies = new ArrayList<>();
        CompletableFuture<Void> saved;
        synchronized (saveOrder) {
            playerDataCache.values().forEach(data -> copies.add(copyForSave(data)));
            if (copies.isEmpty()) {
                return;
            }
            saved = plugin.getStorageManager().savePlayersData(copies);
        }
        try {
            saved.get(15, TimeUnit.SECONDS);
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Saving " + copies.size() + " player(s) at shutdown failed.", e);
        }
    }

    // ------------------------------------------------------------------ modifications par commande

    /** Vrai si le joueur est en mémoire sur ce serveur ou en train d'y être lu. */
    public boolean isInMemory(UUID playerUUID) {
        return playerDataCache.containsKey(playerUUID) || reads.containsKey(playerUUID);
    }

    /**
     * Modifie un joueur, connecté ou non, sans jamais mettre ses données en mémoire pour rien. Fil principal.
     * <ul>
     *   <li>en mémoire : la modification porte sur ses données, écrites aussitôt ;</li>
     *   <li>en cours de lecture : elle attend ses données ;</li>
     *   <li>hors ligne : lecture, modification et écriture en une seule opération de la base, qui passe avant toute
     *   lecture demandée ensuite (un joueur qui se connecte à ce moment lit la ligne modifiée).</li>
     * </ul>
     *
     * @param create vrai pour créer le joueur s'il n'a jamais été enregistré
     * @param change la modification ; rend faux si elle n'a rien changé (points insuffisants…)
     * @param done   résultat, sur le fil principal (avec les données d'après la modification, nulles si NO_DATA)
     */
    public void modify(UUID playerUUID, boolean create, Predicate<PlayerData> change, Consumer<StorageManager.OfflineChange> done) {
        if (!SHJobs.onServerThread()) {
            // Commande lancée depuis le fil d'un monde ou d'une région (récompense d'un autre plugin à la mort d'un
            // mob, bloc de commande) : les modifications en attente ne se rangent que sur le fil principal
            Bukkit.getScheduler().runTask(plugin, () -> modify(playerUUID, create, change, done));
            return;
        }
        PlayerData data = getLoadedData(playerUUID);
        if (data != null) {
            boolean changed = change.test(data);
            if (changed) {
                levelTable.record(data);
                saveSoon(playerUUID);
            }
            done.accept(new StorageManager.OfflineChange(changed ? StorageManager.OfflineResult.SAVED : StorageManager.OfflineResult.UNCHANGED, data));
            return;
        }
        if (isInMemory(playerUUID)) {
            pendingChanges.computeIfAbsent(playerUUID, id -> new ArrayList<>()).add(() -> modify(playerUUID, create, change, done));
            return;
        }
        plugin.getStorageManager().modifyOffline(playerUUID, () -> isInMemory(playerUUID), create, change)
            .whenCompleteAsync((result, error) -> {
                if (error != null) {
                    plugin.getLogger().log(Level.SEVERE, "Change for offline player " + playerUUID + " failed.", error);
                    done.accept(new StorageManager.OfflineChange(StorageManager.OfflineResult.NO_DATA, null));
                } else if (result.result() == StorageManager.OfflineResult.IN_MEMORY) {
                    modify(playerUUID, create, change, done); // arrivé entre-temps : ses données en mémoire
                } else {
                    // Joueur arrivé depuis l'écriture : ses données, lues après elle, sont déjà notées (et peut-être
                    // plus récentes)
                    if (result.result() == StorageManager.OfflineResult.SAVED && result.data() != null && !isInMemory(playerUUID)) {
                        levelTable.record(result.data());
                    }
                    done.accept(result);
                }
            }, mainThread);
    }
}
