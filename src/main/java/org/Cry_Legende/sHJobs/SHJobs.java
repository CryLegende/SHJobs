package org.Cry_Legende.sHJobs;

import org.Cry_Legende.socle.FichierYaml;
import org.Cry_Legende.socle.Socle;
import org.Cry_Legende.sHJobs.commands.AdminJobsCommand;
import org.Cry_Legende.sHJobs.commands.JobsCommand;
import org.Cry_Legende.sHJobs.commands.JobsTabCompleter;
import org.Cry_Legende.sHJobs.config.ConfigManager;
import org.Cry_Legende.sHJobs.config.MenuConfig;
import org.Cry_Legende.sHJobs.config.Messages;
import org.Cry_Legende.sHJobs.config.QuestSources;
import org.Cry_Legende.sHJobs.data.PlayerCache;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.data.SqlStorage;
import org.Cry_Legende.sHJobs.data.StorageManager;
import org.Cry_Legende.sHJobs.gui.CustomMenuHolder;
import org.Cry_Legende.sHJobs.gui.InventoryListener;
import org.Cry_Legende.sHJobs.gui.MenuManager;
import org.Cry_Legende.sHJobs.gui.QuestChanges;
import org.Cry_Legende.sHJobs.items.CustomItemManager;
import org.Cry_Legende.sHJobs.jobs.JobManager;
import org.Cry_Legende.sHJobs.jobs.LeaderboardManager;
import org.Cry_Legende.sHJobs.listeners.JobProgressListener;
import org.Cry_Legende.sHJobs.listeners.PlacedBlockListener;
import org.Cry_Legende.sHJobs.listeners.PlayerConnectionListener;
import org.Cry_Legende.sHJobs.listeners.WorldEditBlockListener;
import org.Cry_Legende.sHJobs.placeholders.SHJobsExpansion;
import org.Cry_Legende.sHJobs.shop.DailyLimits;
import org.Cry_Legende.sHJobs.shop.ShopManager;
import org.Cry_Legende.sHJobs.tasks.DailyResetTask;
import org.Cry_Legende.sHJobs.tasks.RealTimeUpdateTask;
import org.Cry_Legende.sHJobs.utils.AtomicFiles;
import org.bukkit.Bukkit;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

public final class SHJobs extends JavaPlugin {

    /**
     * Fil principal du serveur, relevé à l'activation. Avec les ticks de mondes en parallèle (DivineMC), les fils des
     * mondes sont aussi des fils de tick : Bukkit.isPrimaryThread() y répond vrai, il ne sert donc pas à les distinguer.
     */
    private static volatile Thread serverThread;

    /** Vrai uniquement sur le fil principal du serveur (jamais sur le fil d'un monde ou d'une région). */
    public static boolean onServerThread() {
        return Thread.currentThread() == serverThread;
    }

    private static SHJobs instance;

    private ConfigManager configManager;
    private QuestSources questSources;
    private Messages messages;
    private MenuConfig menuConfig;
    private volatile StorageManager storageManager;
    // Réglages de base de données du stockage ouvert : un rechargement ne le rouvre que s'ils ont changé
    private String activeStorageSignature = "";
    private PlayerCache playerCache;
    private JobManager jobManager;
    private ShopManager shopManager;
    private DailyLimits dailyLimits;
    private MenuManager menuManager;
    private QuestChanges questChanges;
    private CustomItemManager customItemManager;
    private LeaderboardManager leaderboardManager;
    private SHJobsExpansion expansion;

    private BukkitTask dailyResetTask;
    private BukkitTask realTimeUpdateTask;

    // Écritures de shjobs_server_state.yml et daily_limits.yml, hors du fil principal et dans l'ordre demandé
    private final ExecutorService stateWriter = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "SHJobs-Fichiers");
        thread.setDaemon(true);
        return thread;
    });
    // Jour de la dernière rotation (last_reset_date de shjobs_server_state.yml)
    private volatile LocalDate lastResetDate;

    @Override
    public void onEnable() {
        Socle.demarrer(this);
        serverThread = Thread.currentThread();
        instance = this;

        this.configManager = new ConfigManager(this);
        this.messages = new Messages(this);
        this.menuConfig = new MenuConfig(this);
        this.questSources = new QuestSources(this);
        this.customItemManager = new CustomItemManager(this);

        StorageManager opened = openStorage();
        if (opened == null) {
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        this.storageManager = opened;
        this.activeStorageSignature = storageSignature();

        this.playerCache = new PlayerCache(this);
        // Niveaux de tous les joueurs (hors ligne compris), lus sur le fil de la base avant toute autre lecture
        this.playerCache.loadLevelTable();
        this.jobManager = new JobManager(this);
        this.shopManager = new ShopManager(this);
        this.dailyLimits = new DailyLimits(this);
        this.menuManager = new MenuManager(this);
        this.questChanges = new QuestChanges(this);
        this.leaderboardManager = new LeaderboardManager(this);

        this.jobManager.loadJobTemplates();
        this.shopManager.loadShopItems();
        loadServerState();

        JobsCommand jobsCommand = new JobsCommand(this);
        JobsTabCompleter tabCompleter = new JobsTabCompleter(this);
        getCommand("jobs").setExecutor(jobsCommand);
        getCommand("jobs").setTabCompleter(tabCompleter);
        getCommand("shjobs").setExecutor(new AdminJobsCommand(this, jobsCommand));
        getCommand("shjobs").setTabCompleter(tabCompleter);

        getServer().getPluginManager().registerEvents(new PlayerConnectionListener(this), this);
        getServer().getPluginManager().registerEvents(new JobProgressListener(this), this);
        getServer().getPluginManager().registerEvents(new PlacedBlockListener(this), this);
        new WorldEditBlockListener(this).register();
        getServer().getPluginManager().registerEvents(new InventoryListener(), this);

        this.expansion = new SHJobsExpansion(this);
        this.expansion.register();

        startTasks();

        // Chargement à chaud : les joueurs déjà connectés n'auront pas d'événement de connexion
        for (Player online : getServer().getOnlinePlayers()) {
            closeOwnMenu(online);
            this.playerCache.loadOnJoin(online);
        }
    }

    @Override
    public void onDisable() {
        // Déchargement à chaud : menus fermés. Arrêt lancé par le chien de garde (autre fil, fil principal bloqué) :
        // on n'y touche pas, le serveur s'arrête de toute façon
        if (onServerThread()) {
            for (Player online : getServer().getOnlinePlayers()) {
                closeOwnMenu(online);
            }
        }
        if (this.expansion != null) {
            this.expansion.unregister();
        }
        if (this.questChanges != null) {
            this.questChanges.shutdown();
        }
        stopTasks();

        // Écritures de fichiers déjà demandées, puis la rotation et les limites du jour
        stateWriter.shutdown();
        try {
            stateWriter.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (this.lastResetDate != null) {
            writeStateFile(serverStateText());
        }
        if (this.dailyLimits != null) {
            this.dailyLimits.saveNow();
        }

        if (this.playerCache != null) {
            this.playerCache.saveAllOnlinePlayersSync();
        }
        if (this.storageManager != null) {
            try {
                this.storageManager.close();
            } catch (SQLException e) {
                this.getLogger().log(Level.SEVERE, "Error closing database connection.", e);
            }
        }
    }

    /** Rotation quotidienne, menus ouverts, classements et écriture périodique ; les tâches déjà lancées sont remplacées. */
    private void startTasks() {
        stopTasks();
        // DailyResetTask compare toutes les 10 s le jour de rotation à celui du dernier tirage
        this.dailyResetTask = new DailyResetTask(this).runTaskTimer(this, 200L, 200L);
        this.realTimeUpdateTask = new RealTimeUpdateTask().runTaskTimer(this, 20L, 20L);
        this.leaderboardManager.startUpdateTask();
        this.playerCache.startPeriodicSave();
        getLogger().info("Next daily reset: "
            + currentResetDay().plusDays(1).atStartOfDay().plusSeconds(configManager.getDailyResetTime().toSecondOfDay()));
    }

    private void stopTasks() {
        if (dailyResetTask != null) {
            dailyResetTask.cancel();
        }
        if (realTimeUpdateTask != null) {
            realTimeUpdateTask.cancel();
        }
        if (leaderboardManager != null) {
            leaderboardManager.stopUpdateTask();
        }
        if (playerCache != null) {
            playerCache.stopPeriodicSave();
        }
    }

    /**
     * Ferme le menu du plugin ouvert par ce joueur : sans le plugin, il laisserait prendre ses objets. Comparé par
     * paquet : après un chargement à chaud, le menu vient des classes de la version déchargée.
     */
    private static void closeOwnMenu(Player player) {
        InventoryHolder holder = player.getOpenInventory().getTopInventory().getHolder(false);
        if (holder != null && holder.getClass().getPackageName().equals(CustomMenuHolder.class.getPackageName())) {
            player.closeInventory();
        }
    }

    // ------------------------------------------------------------------ base de données

    /** Ouvre et initialise le stockage configuré. Null (erreur dans la console) si c'est impossible. */
    private StorageManager openStorage() {
        String storageType = configManager.getStorageType();
        StorageManager storage;
        try {
            if (storageType.equals("MYSQL")) {
                storage = SqlStorage.mysql(this);
            } else if (storageType.equals("SQLITE")) {
                storage = SqlStorage.sqlite(this, new File(new File(getDataFolder(), "database"), "shjobs_data.db"));
            } else {
                getLogger().severe("config.yml: unknown database.type \"" + storageType + "\" (SQLITE or MYSQL).");
                return null;
            }
        } catch (RuntimeException e) {
            // pool impossible à créer (adresse, identifiants)
            getLogger().log(Level.SEVERE, "Failed to open the database.", e);
            return null;
        }
        try {
            storage.init();
            getLogger().info("Database initialized successfully using " + storageType + ".");
            return storage;
        } catch (SQLException | RuntimeException e) {
            getLogger().log(Level.SEVERE, "Failed to open the database.", e);
            try {
                storage.close();
            } catch (SQLException | RuntimeException ignored) {
                // la connexion n'a jamais été ouverte
            }
            return null;
        }
    }

    private String storageSignature() {
        return String.join("|", configManager.getStorageType(), configManager.getMysqlHost(),
            String.valueOf(configManager.getMysqlPort()), configManager.getMysqlDatabase(), configManager.getMysqlUsername(),
            configManager.getMysqlPassword(), String.valueOf(configManager.mysqlUseSSL()));
    }

    // ------------------------------------------------------------------ rotation du jour (shjobs_server_state.yml)

    private File stateFile() {
        return new File(getDataFolder(), "shjobs_server_state.yml");
    }

    /** Rotation du jour relue au démarrage ; tirée à neuf si elle manque ou date d'un autre jour. */
    private void loadServerState() {
        YamlConfiguration state = YamlConfiguration.loadConfiguration(stateFile());
        String storedText = state.getString("last_reset_date");
        LocalDate stored = null;
        try {
            stored = storedText == null ? null : LocalDate.parse(storedText);
        } catch (DateTimeParseException e) {
            getLogger().warning("Invalid last_reset_date in shjobs_server_state.yml, a new rotation is drawn.");
        }
        LocalDate today = currentResetDay();
        boolean newDay = stored == null || today.isAfter(stored);
        this.lastResetDate = newDay ? today : stored;

        List<String> jobs = state.getStringList("current_daily_job_ids");
        if (newDay || jobs.size() != 6) {
            jobManager.selectNewDailyJobs(this.lastResetDate);
        } else {
            jobManager.setCurrentDailyJobIds(jobs, this.lastResetDate);
            getLogger().info("Daily jobs of " + this.lastResetDate + " kept: " + String.join(", ", jobs));
        }
        List<String> articles = state.getStringList("current_daily_shop_item_ids");
        if (newDay || articles.size() != 6) {
            shopManager.selectNewDailyShopItems();
        } else {
            shopManager.setCurrentDailyShopItemIds(articles);
            getLogger().info("Daily shop items of " + this.lastResetDate + " kept: " + String.join(", ", articles));
        }
        saveServerState();
    }

    /** Le texte est pris maintenant (fil principal), le fichier s'écrit hors du fil principal, dans l'ordre. */
    public void saveServerState() {
        String text = serverStateText();
        stateWriter.execute(() -> writeStateFile(text));
    }

    private String serverStateText() {
        YamlConfiguration state = new YamlConfiguration();
        state.set("last_reset_date", lastResetDate.toString());
        state.set("current_daily_job_ids", jobManager.getCurrentDailyJobTemplateIds());
        state.set("current_daily_shop_item_ids", shopManager.getCurrentDailyShopItemIds());
        return state.saveToString();
    }

    private void writeStateFile(String text) {
        try {
            AtomicFiles.write(stateFile(), text);
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Could not save shjobs_server_state.yml!", e);
        }
    }

    /** Jour de la dernière rotation : celui des quêtes données et des limites de la boutique. */
    public LocalDate getLastResetDate() {
        return lastResetDate;
    }

    /**
     * Jour de rotation en cours : la date du jour, ou celle de la veille tant que l'heure de rotation
     * (general.daily_reset_time) n'est pas passée.
     */
    public LocalDate currentResetDay() {
        return LocalDateTime.now().minusSeconds(configManager.getDailyResetTime().toSecondOfDay()).toLocalDate();
    }

    /**
     * Tire une rotation neuve pour le jour {@code day}. La boutique d'abord : donner les quêtes rouvre les menus ouverts,
     * qui montrent alors déjà les articles et les limites du nouveau jour. Fil principal.
     */
    public void rotate(LocalDate day) {
        this.lastResetDate = day;
        shopManager.selectNewDailyShopItems();
        jobManager.selectNewDailyJobs(day);
        saveServerState();
    }

    // ------------------------------------------------------------------ rechargement

    /**
     * Résultat d'un rechargement.
     *
     * @param file           fichier illisible : rien n'a été appliqué (null si tout s'est bien passé)
     * @param error          ce qui ne va pas dans ce fichier
     * @param databaseFailed la nouvelle base n'a pas pu être ouverte : l'ancienne reste utilisée
     */
    public record ReloadResult(String file, String error, boolean databaseFailed) {
        public boolean failed() {
            return file != null;
        }
    }

    /** Fichier du jar, tel que livré (vide s'il manque). */
    public YamlConfiguration jarFile(String name) {
        try (InputStream in = getResource(name)) {
            return in == null ? new YamlConfiguration()
                : YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            getLogger().log(Level.WARNING, "Could not read " + name + " of the jar.", e);
            return new YamlConfiguration();
        }
    }

    /** « ligne 12 : un guillemet ouvert et jamais refermé », sans le nom du fichier, que le message donne déjà. */
    private static String problemOf(Exception e) {
        if (e instanceof FichierYaml.Illisible unreadable) {
            return (unreadable.ligne() > 0 ? "ligne " + unreadable.ligne() + " : " : "") + unreadable.probleme();
        }
        Throwable cause = e.getCause() instanceof InvalidConfigurationException ? e.getCause() : e;
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    /**
     * Relit config.yml, messages.yml, menus.yml, sources.yml et custom_items.yml. Si l'un d'eux est illisible, rien n'est
     * appliqué. La base n'est rouverte que si database.* a changé, et l'ancienne est gardée si la nouvelle ne s'ouvre
     * pas. La rotation du jour (shjobs_server_state.yml) et les données des joueurs ne sont pas touchées.
     */
    public ReloadResult reloadPluginLogic() {
        String reading = "config.yml";
        try {
            YamlConfiguration newConfig = configManager.read();
            reading = "messages.yml";
            YamlConfiguration newMessages = messages.read();
            reading = "menus.yml";
            YamlConfiguration newMenus = menuConfig.read();
            reading = "sources.yml";
            YamlConfiguration newSources = questSources.read();
            reading = "custom_items.yml";
            customItemManager.reload();
            configManager.apply(newConfig);
            messages.apply(newMessages);
            menuConfig.apply(newMenus);
            questSources.apply(newSources);
        } catch (IOException | InvalidConfigurationException e) {
            return new ReloadResult(reading, problemOf(e), false);
        }

        boolean databaseFailed = false;
        if (!storageSignature().equals(activeStorageSignature)) {
            StorageManager fresh = openStorage();
            if (fresh == null) {
                databaseFailed = true;
                getLogger().severe("New database settings unusable during reload: the previous connection is kept.");
            } else {
                StorageManager previous = this.storageManager;
                this.storageManager = fresh;
                this.activeStorageSignature = storageSignature();
                try {
                    previous.close();
                } catch (SQLException e) {
                    getLogger().log(Level.WARNING, "Error closing the previous storage during reload.", e);
                }
                // Autre base, autres joueurs : la table des niveaux est relue
                this.playerCache.loadLevelTable();
            }
        }

        this.jobManager.loadJobTemplates();
        this.shopManager.loadShopItems();
        this.questChanges.reload();

        // Joueurs connectés : leurs quêtes du jour prennent les totaux relus, une quête déjà au-dessus se termine
        for (Player online : Bukkit.getOnlinePlayers()) {
            PlayerData data = playerCache.getLoadedData(online.getUniqueId());
            if (data != null) {
                jobManager.rebindDailyJobs(data);
                jobManager.catchUpLevels(data);
                playerCache.recordLevels(data);
                jobManager.reviewRequirements(data);
                jobManager.settleReachedGoals(online, data);
            }
        }

        startTasks();
        getLogger().info("SHJobs reloaded successfully.");
        return new ReloadResult(null, null, databaseFailed);
    }

    // --- Getters ---
    public static SHJobs getInstance() {
        return instance;
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public Messages getMessages() {
        return messages;
    }

    public QuestSources getQuestSources() {
        return questSources;
    }

    public MenuConfig getMenuConfig() {
        return menuConfig;
    }

    public StorageManager getStorageManager() {
        return storageManager;
    }

    public PlayerCache getPlayerCache() {
        return playerCache;
    }

    public JobManager getJobManager() {
        return jobManager;
    }

    /** Fil des écritures de fichiers de données (état du serveur, limites de la boutique). */
    public Executor fileWriter() {
        return stateWriter;
    }

    /** Limites quotidiennes d'achat et de revente de la boutique. */
    public DailyLimits getDailyLimits() {
        return dailyLimits;
    }

    public ShopManager getShopManager() {
        return shopManager;
    }

    public QuestChanges getQuestChanges() {
        return questChanges;
    }

    public MenuManager getMenuManager() {
        return menuManager;
    }

    public CustomItemManager getCustomItemManager() {
        return customItemManager;
    }

    public LeaderboardManager getLeaderboardManager() {
        return leaderboardManager;
    }
}
