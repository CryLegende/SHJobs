package org.Cry_Legende.sHJobs.data;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.gui.CustomMenuHolder; // Import pour instanceof
import org.Cry_Legende.sHJobs.gui.JobsMenu;
import org.Cry_Legende.sHJobs.gui.ShopMenu;
import org.Cry_Legende.sHJobs.jobs.DailyJob;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.InventoryView;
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

public class PlayerCache {

    private final SHJobs plugin;
    private final Map<UUID, PlayerData> playerDataCache;
    private final Map<UUID, Boolean> fullyLoadedData; // Pour suivre si les données initiales sont chargées
    // Joueurs dont le chargement a échoué : leurs données temporaires ne sont jamais écrites (elles effaceraient les vraies)
    private final Set<UUID> failedLoads = ConcurrentHashMap.newKeySet();
    // Les rappels des futures reviennent sur le fil principal
    private final Executor mainThread;
    // Joueurs dont la lecture est en cours sur ce serveur (de la connexion à la mise en mémoire) : une modification
    // hors ligne ne doit pas écrire leur ligne, elle attend leurs données en mémoire (voir modify)
    private final Set<UUID> beingRead = ConcurrentHashMap.newKeySet();
    // Lectures en cours : une seconde demande (/jobs tapé pendant la lecture de la connexion) reçoit la même. Une
    // seconde lecture remplacerait en mémoire les données de la première, avec ce qui leur est arrivé entre-temps
    // (modification en attente, récompense)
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
        // Accédées aussi depuis les fils de la base de données (rappels d'erreur) : tables concurrentes
        this.playerDataCache = new ConcurrentHashMap<>();
        this.fullyLoadedData = new ConcurrentHashMap<>();
        this.mainThread = runnable -> Bukkit.getScheduler().runTask(plugin, runnable);
    }

    public CompletableFuture<PlayerData> loadPlayerData(UUID playerUUID) {
        plugin.getLogger().fine("[PlayerCache] Request to load PlayerData for " + playerUUID);
        if (playerDataCache.containsKey(playerUUID) && isPlayerDataFullyLoaded(playerUUID)) {
            plugin.getLogger().fine("[PlayerCache] PlayerData for " + playerUUID + " already in cache and marked as fully loaded.");
            return CompletableFuture.completedFuture(playerDataCache.get(playerUUID));
        }
        CompletableFuture<PlayerData> running = reads.get(playerUUID);
        if (running != null) {
            return running;
        }
        // Marquer comme non chargé (ou en cours de chargement) si on relance le chargement
        fullyLoadedData.put(playerUUID, false);

        CompletableFuture<PlayerData> read = readPlayerData(playerUUID);
        reads.put(playerUUID, read);
        read.whenComplete((data, error) -> reads.remove(playerUUID, read));
        return read;
    }

    private CompletableFuture<PlayerData> readPlayerData(UUID playerUUID) {
        return plugin.getStorageManager().loadPlayerData(playerUUID).thenApplyAsync(data -> {
                boolean isNewData = false;
                if (data == null) {
                    plugin.getLogger().fine("[PlayerCache] No existing data for " + playerUUID + ", creating new PlayerData.");
                    data = new PlayerData(playerUUID);
                    isNewData = true;
                }

                if (isNewData) {
                    plugin.getJobManager().assignDailyJobsToPlayer(data);
                    data.markDirty();
                } else {
                    // Niveaux d'abord : les conditions des quêtes peuvent dépendre du niveau de métier
                    plugin.getJobManager().catchUpLevels(data);
                    // Une quête par case de la rotation (ou sa quête de remplacement), sinon quêtes d'une autre rotation
                    boolean jobsOutOfSync = !plugin.getJobManager().isInSyncWithRotation(data);

                    if (jobsOutOfSync) {
                        plugin.getLogger().fine("[PlayerCache] Player " + playerUUID + " has jobs out of sync. Re-assigning.");
                        plugin.getJobManager().assignDailyJobsToPlayer(data);
                    } else {
                        plugin.getJobManager().reviewRequirements(data);
                    }
                }

                playerDataCache.put(playerUUID, data);
                markPlayerDataAsFullyLoaded(playerUUID); // Marquer comme chargé APRÈS l'avoir mis en cache
                levelTable.record(data); // niveaux rattrapés compris
                beingRead.remove(playerUUID);
                applyPendingChanges(playerUUID);
                plugin.getLogger().fine("[PlayerCache] Player data for " + playerUUID + " processed. isNew: " + isNewData + ". Cache size: " + playerDataCache.size());
                return data;
            }, mainThread) // Pour que la mise en cache soit sur le thread principal
            .exceptionallyAsync(ex -> {
                plugin.getLogger().log(Level.SEVERE, "[PlayerCache] EXCEPTION during loadPlayerData for " + playerUUID, ex);
                fullyLoadedData.put(playerUUID, false); // Marquer comme non chargé en cas d'erreur
                beingRead.remove(playerUUID);
                List<Runnable> dropped = pendingChanges.remove(playerUUID);
                if (dropped != null) {
                    plugin.getLogger().severe("[PlayerCache] " + dropped.size() + " change(s) for " + playerUUID + " not applied: the player data could not be read.");
                }
                PlayerData existing = playerDataCache.get(playerUUID);
                if (existing != null) {
                    return existing; // Données déjà en mémoire : on les garde plutôt que des données vides
                }
                failedLoads.add(playerUUID); // Données temporaires : jamais sauvegardées
                PlayerData tempData = new PlayerData(playerUUID); // Fournir des données temporaires pour éviter NPE
                plugin.getJobManager().assignDailyJobsToPlayer(tempData); // Attribuer quand même les jobs par défaut
                playerDataCache.put(playerUUID, tempData); // Mettre en cache les données temporaires
                // Ne pas marquer comme "fullyLoaded" si c'est une donnée temporaire suite à une erreur.
                // Ou alors, on le marque quand même pour éviter des boucles de chargement, mais on log l'erreur.
                return tempData; // Retourner des données temporaires pour que le plugin ne crashe pas plus loin
            }, mainThread);
    }

    public void markPlayerDataAsFullyLoaded(UUID uuid) {
        failedLoads.remove(uuid);
        fullyLoadedData.put(uuid, true);
        plugin.getLogger().fine("[PlayerCache] PlayerData for " + uuid + " marked as fully loaded.");
    }

    public boolean isPlayerDataFullyLoaded(UUID uuid) {
        return fullyLoadedData.getOrDefault(uuid, false);
    }


    public CompletableFuture<Void> savePlayerData(UUID playerUUID) {
        PlayerData data = playerDataCache.get(playerUUID);
        if (data == null) {
            plugin.getLogger().warning("[PlayerCache] Attempted to save null player data for " + playerUUID + ". Skipping.");
            return CompletableFuture.completedFuture(null);
        }
        if (failedLoads.contains(playerUUID)) {
            plugin.getLogger().warning("[PlayerCache] Data of " + playerUUID + " could not be loaded from the database: not saved, to keep the stored data intact.");
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> saved;
        synchronized (saveOrder) {
            saved = plugin.getStorageManager().savePlayerData(copyForSave(data));
        }
        return saved
            .exceptionally(ex -> {
                data.markDirty();
                plugin.getLogger().log(Level.SEVERE, "[PlayerCache] Failed to save player data for " + playerUUID, ex);
                return null;
            });
    }

    public PlayerData getPlayerData(UUID playerUUID) {
        return playerDataCache.get(playerUUID);
    }

    public void unloadPlayerData(UUID playerUUID) {
        playerDataCache.remove(playerUUID);
        beingRead.remove(playerUUID);
        fullyLoadedData.remove(playerUUID); // Nettoyer le statut de chargement
        failedLoads.remove(playerUUID);
        if (plugin.getLeaderboardManager() != null) {
            plugin.getLeaderboardManager().forgetPlayer(playerUUID); // Les rangs ne servent qu'aux joueurs chargés
        }
        plugin.getLogger().fine("[PlayerCache] Unloaded PlayerData for " + playerUUID + ". Cache size: " + playerDataCache.size());
    }

    public void assignNewDailyJobsToAll() {
        plugin.getLogger().fine("[PlayerCache] Assigning new daily jobs to all cached players...");
        for (PlayerData data : playerDataCache.values()) {
            renewDailyJobs(data);
        }
        plugin.getLogger().info("[PlayerCache] Finished assigning new daily jobs and clearing purchases.");
    }

    /**
     * Quêtes de la rotation en cours données à neuf à ce joueur et achats du jour oubliés, comme à la rotation de
     * minuit : message au joueur connecté et menu du plugin rouvert à jour. Thread principal.
     */
    public void renewDailyJobs(PlayerData data) {
        plugin.getJobManager().assignDailyJobsToPlayer(data);

        Player player = Bukkit.getPlayer(data.getPlayerUUID());
        if (player != null && player.isOnline()) {
            plugin.getMessages().sendPlayerMessage(player, "general.daily_jobs_reset");
            InventoryView openInv = player.getOpenInventory();
            if (openInv.getTopInventory().getHolder(false) instanceof CustomMenuHolder) {
                if (openInv.getTopInventory().getHolder(false) instanceof ShopMenu) {
                    plugin.getMenuManager().refreshShopMenu(player);
                } else if (openInv.getTopInventory().getHolder(false) instanceof JobsMenu) {
                    plugin.getMenuManager().openJobsMenu(player);
                }
            }
        }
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
            for (Map.Entry<UUID, PlayerData> entry : playerDataCache.entrySet()) {
                if (!failedLoads.contains(entry.getKey())) {
                    copies.add(copyForSave(entry.getValue()));
                }
            }
            if (copies.isEmpty()) {
                return;
            }
            saved = plugin.getStorageManager().savePlayersData(copies);
        }
        try {
            saved.get(15, TimeUnit.SECONDS);
            plugin.getLogger().fine("[PlayerCache] " + copies.size() + " player(s) saved at shutdown.");
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "[PlayerCache] Saving " + copies.size() + " player(s) at shutdown failed.", e);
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
        for (Map.Entry<UUID, PlayerData> entry : playerDataCache.entrySet()) {
            if (isPlayerDataFullyLoaded(entry.getKey()) && !failedLoads.contains(entry.getKey())) {
                levelTable.record(entry.getValue());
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
        PlayerData data = playerDataCache.get(playerUUID);
        if (data != null && isPlayerDataFullyLoaded(playerUUID)) {
            return data.getLevel(type);
        }
        int level = levelTable.level(playerUUID, type);
        if (level == LevelTable.UNKNOWN) {
            return level;
        }
        // Niveau maximal baissé depuis l'écriture : borné comme à la lecture du joueur
        return Math.max(LevelTable.STARTING_LEVEL, Math.min(level, plugin.getConfigManager().getMaxLevel(type)));
    }

    /**
     * Note dans la table les niveaux actuels d'un joueur en mémoire après un changement (quête finie, rechargement).
     * Jamais les données de secours d'une lecture ratée.
     */
    public void recordLevels(PlayerData data) {
        if (!failedLoads.contains(data.getPlayerUUID())) {
            levelTable.record(data);
        }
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
            for (Map.Entry<UUID, PlayerData> entry : playerDataCache.entrySet()) {
                PlayerData data = entry.getValue();
                if (!failedLoads.contains(entry.getKey()) && isPlayerDataFullyLoaded(entry.getKey()) && data.isDirty()) {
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
                plugin.getLogger().log(Level.SEVERE, "[PlayerCache] Periodic save of " + copies.size() + " player(s) failed, retried at the next one.", error);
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
        PlayerData data = playerDataCache.get(playerUUID);
        if (data != null && !failedLoads.contains(playerUUID) && isPlayerDataFullyLoaded(playerUUID)) {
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
                plugin.getLogger().log(Level.SEVERE, "[PlayerCache] Failed to save player data for " + playerUUID, error);
            } else if (data.isDirty() && playerDataCache.get(playerUUID) != data) {
                saveSoon(playerUUID, data);
            }
        });
    }

    // ------------------------------------------------------------------ modifications par commande

    /** Vrai si le joueur est en mémoire sur ce serveur ou en train d'y être lu. */
    public boolean isInMemory(UUID playerUUID) {
        return playerDataCache.containsKey(playerUUID) || beingRead.contains(playerUUID);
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
        if (failedLoads.contains(playerUUID)) {
            // Données de secours en mémoire (lecture ratée) : jamais écrites, la modification serait perdue
            plugin.getLogger().severe("[PlayerCache] Change for " + playerUUID + " refused: the player data could not be read.");
            done.accept(new StorageManager.OfflineChange(StorageManager.OfflineResult.NO_DATA, null));
            return;
        }
        PlayerData data = playerDataCache.get(playerUUID);
        if (data != null && isPlayerDataFullyLoaded(playerUUID)) {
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
                    plugin.getLogger().log(Level.SEVERE, "[PlayerCache] Change for offline player " + playerUUID + " failed.", error);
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

    private void applyPendingChanges(UUID playerUUID) {
        List<Runnable> changes = pendingChanges.remove(playerUUID);
        if (changes != null) {
            changes.forEach(Runnable::run);
        }
    }

    public void handlePlayerJoin(PlayerJoinEvent event) {
        loadOnJoin(event.getPlayer());
    }

    /** Charge un joueur qui se connecte, ou déjà connecté quand le plugin est chargé à chaud. */
    public void loadOnJoin(Player player) {
        UUID playerUUID = player.getUniqueId();
        plugin.getLogger().fine("[PlayerCache] Handling PlayerJoinEvent for " + player.getName() + " (" + playerUUID + ")");

        // Marquer que les données ne sont pas encore (ou plus) complètement chargées
        fullyLoadedData.put(playerUUID, false);
        beingRead.add(playerUUID);

        CompletableFuture<PlayerData> loading = loadPlayerData(playerUUID);
        loading.thenAcceptAsync(playerData -> {
                if (!player.isOnline()) { // Revérifier si le joueur est toujours en ligne
                    plugin.getLogger().fine("[PlayerCache] Player " + player.getName() + " disconnected during data load on join.");
                    unloadIfGone(playerUUID); // sauf s'il s'est reconnecté entre-temps
                    return;
                }
                if (playerData == null) { // Devrait être tempData en cas d'erreur de loadPlayerData
                    plugin.getLogger().severe("[PlayerCache] PlayerData is NULL for " + player.getName() + " after load on join. This indicates a critical load failure.");
                    player.sendMessage(plugin.getMessages().getMessage("common.player_data_load_error_critical", true));
                    // On pourrait kicker le joueur ici si les données sont absolument nécessaires
                    return;
                }
                // markPlayerDataAsFullyLoaded est déjà appelé dans loadPlayerData
                // Rangs calculés une fois les données en mémoire (à la connexion elles ne l'étaient pas encore)
                for (JobType jobType : JobType.values()) {
                    plugin.getLeaderboardManager().updatePlayerRank(playerUUID, jobType);
                }
                // Total baissé depuis sa dernière visite : la quête déjà au-dessus du nouveau total se termine ici
                if (isPlayerDataFullyLoaded(playerUUID)) {
                    plugin.getJobManager().rebindDailyJobs(playerData);
                    plugin.getJobManager().settleReachedGoals(player, playerData);
                }
                plugin.getLogger().fine("[PlayerCache] Player data processed for " + player.getName() + " on join. isPlayerDataFullyLoaded: " + isPlayerDataFullyLoaded(playerUUID));
            }, runnable -> Bukkit.getScheduler().runTask(plugin, runnable))
            .exceptionally(ex -> { // Intercepter les exceptions du CompletableFuture lui-même
                beingRead.remove(playerUUID);
                plugin.getLogger().log(Level.SEVERE, "[PlayerCache] EXCEPTION in loadPlayerData callback chain for " + player.getName() + " on join", ex);
                if (player.isOnline()) {
                    player.sendMessage(plugin.getMessages().getMessage("common.player_data_load_error_critical", true));
                }
                fullyLoadedData.put(playerUUID, false); // S'assurer que c'est marqué comme non chargé
                return null;
            });
    }

    public void handlePlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID playerUUID = player.getUniqueId();
        plugin.getLogger().fine("[PlayerCache] Handling PlayerQuitEvent for " + player.getName() + " (" + playerUUID + ")");

        savePlayerData(playerUUID) // Tenter de sauvegarder
            .whenCompleteAsync((result, throwable) -> { // S'exécute après savePlayerData, que ce soit un succès ou une erreur
                if (throwable != null) {
                    plugin.getLogger().log(Level.SEVERE, "[PlayerCache] EXCEPTION during save for " + player.getName() + " on quit.", throwable);
                } else {
                    plugin.getLogger().fine("[PlayerCache] Player data save completed for " + player.getName() + " on quit.");
                }
                // Décharger dans tous les cas (réussi ou échec de la sauvegarde), sauf si le joueur s'est reconnecté
                // entre-temps : les données en cache sont alors celles de sa nouvelle session
                unloadIfGone(playerUUID);
            }, mainThread); // Exécuter le whenComplete sur le thread principal
    }

    /**
     * Joueur parti : ses données sortent de la mémoire. Modifiées depuis la copie de son départ (commande de points
     * arrivée pendant l'écriture), elles sont d'abord réécrites. Rien s'il s'est reconnecté, ni pendant la lecture de
     * sa connexion : la fin de cette lecture s'en charge (sinon une modification hors ligne passerait avant, puis
     * serait écrasée par les données lues). Fil principal.
     */
    private void unloadIfGone(UUID playerUUID) {
        if (Bukkit.getPlayer(playerUUID) != null || beingRead.contains(playerUUID)) {
            return;
        }
        PlayerData data = playerDataCache.get(playerUUID);
        if (data != null && data.isDirty() && isPlayerDataFullyLoaded(playerUUID)) {
            savePlayerData(playerUUID);
        }
        unloadPlayerData(playerUUID);
    }
}
