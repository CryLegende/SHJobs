package org.Cry_Legende.sHJobs.config;

import org.Cry_Legende.socle.FichierConfig;
import org.Cry_Legende.socle.NomsJeu;
import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.Cry_Legende.sHJobs.jobs.ProgressMilestones;
import org.Cry_Legende.sHJobs.utils.ActionLog;
import org.Cry_Legende.sHJobs.utils.SoundUtil;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public class ConfigManager {

    /**
     * Sections de config.yml dont les clés sont des entrées du serveur : les exemples du jar n'y sont jamais ajoutés.
     */
    private static final String[] CONTENUS = {
        "job_templates", "shop_items", "experience.jobs", "experience.default_exp_per_level"
    };

    private final SHJobs plugin;
    // Remplacée d'un coup au rechargement : lue aussi par les fils de région (points d'une quête) et PlaceholderAPI
    private volatile YamlConfiguration config;

    // Config values
    private String storageType;
    private String mysqlHost;
    private int mysqlPort;
    private String mysqlDatabase;
    private String mysqlUsername;
    private String mysqlPassword;
    private boolean mysqlUseSSL;
    private volatile LocalTime dailyResetTime;

    private String defaultXpFormula;
    private String levelUpSound;
    private String levelUpMilestoneSound;
    private volatile int defaultMaxLevel;
    // general.progress_actionbar : barre d'action au passage des seuils d'un objectif de quête du jour
    private volatile boolean progressBarEnabled = true;
    private volatile int[] progressBarThresholds = {25, 50, 75};
    private volatile int progressBarMinAmount = 4;
    private int leaderboardUpdateMinutes = 5;
    private int shiftPurchaseQuantity = 64;
    private int saveIntervalSeconds = 60;
    private volatile int levelTableRetrySeconds = 30;
    // Remplacés d'un coup au rechargement, jamais modifiés sur place : lus depuis tous les fils
    private volatile Map<JobType, String> jobSpecificXpFormulas = Map.of();
    private volatile Map<JobType, Integer> jobSpecificMaxLevels = Map.of();
    private volatile Map<JobType, Map<Integer, Long>> jobSpecificFixedExp = Map.of();
    private volatile Map<Integer, Long> defaultFixedExp = Map.of(); // experience.default_exp_per_level, pour tous les métiers
    // XP de chaque étape et XP cumulée par métier, calculées une fois au chargement (indexées par ordinal du métier puis
    // par niveau) : un placeholder ou un gain d'XP ne refait aucun calcul. Remplacées d'un coup au rechargement.
    private volatile long[][] expSteps = new long[0][];
    private volatile long[][] expTotals = new long[0][];

    /** Niveau maximal accepté (au-delà, la table d'XP serait inutilement grande). */
    private static final int LEVEL_CAP = 100_000;

    /** Premier chargement : un fichier illisible laisse les réglages du jar, sans ses quêtes ni ses articles d'exemple. */
    public ConfigManager(SHJobs plugin) {
        this.plugin = plugin;
        YamlConfiguration first;
        try {
            first = read();
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe(e.getMessage() + ". No quest and no shop item until it is fixed (/shjobs reload).");
            first = new YamlConfiguration();
            first.setDefaults(plugin.jarFile("config.yml"));
        }
        apply(first);
    }

    /** config.yml, créé depuis le jar s'il manque et complété par ses options nouvelles. */
    public YamlConfiguration read() throws IOException, InvalidConfigurationException {
        return FichierConfig.charger(plugin, "config.yml", CONTENUS);
    }

    public void apply(YamlConfiguration read) {
        this.config = read;
        storageType = config.getString("database.type").toUpperCase(Locale.ROOT);
        mysqlHost = config.getString("database.mysql.host");
        mysqlPort = config.getInt("database.mysql.port");
        mysqlDatabase = config.getString("database.mysql.database");
        mysqlUsername = config.getString("database.mysql.username");
        mysqlPassword = config.getString("database.mysql.password");
        mysqlUseSSL = config.getBoolean("database.mysql.useSSL");

        String resetTimeStr = config.getString("general.daily_reset_time");
        try {
            dailyResetTime = LocalTime.parse(resetTimeStr);
        } catch (DateTimeParseException e) {
            plugin.getLogger().warning("Invalid daily_reset_time format in config.yml. Using default 00:00. Error: " + e.getMessage());
            dailyResetTime = LocalTime.MIDNIGHT;
        }

        defaultXpFormula = config.getString("experience.default_xp_formula");
        defaultMaxLevel = config.getInt("experience.default_max_level");
        levelUpSound = config.getString("general.level_up_sound");
        levelUpMilestoneSound = config.getString("general.level_up_milestone_sound");

        progressBarEnabled = config.getBoolean("general.progress_actionbar.enabled");
        progressBarThresholds = config.isList("general.progress_actionbar.thresholds")
            ? ProgressMilestones.sanitize(config.getIntegerList("general.progress_actionbar.thresholds"))
            : new int[]{25, 50, 75};
        progressBarMinAmount = Math.max(1, config.getInt("general.progress_actionbar.min_amount"));
        leaderboardUpdateMinutes = Math.max(1, config.getInt("general.leaderboard_update_minutes"));
        shiftPurchaseQuantity = Math.max(1, config.getInt("general.shift_purchase_quantity"));
        saveIntervalSeconds = Math.max(10, config.getInt("general.save_interval_seconds"));
        levelTableRetrySeconds = Math.max(5, config.getInt("general.level_table_retry_seconds"));

        Map<JobType, String> formulas = new EnumMap<>(JobType.class);
        Map<JobType, Integer> maxLevels = new EnumMap<>(JobType.class);
        Map<JobType, Map<Integer, Long>> fixedExp = new EnumMap<>(JobType.class);
        defaultFixedExp = readFixedExp(config.getConfigurationSection("experience.default_exp_per_level"), "experience.default_exp_per_level");

        ConfigurationSection jobsExpSection = config.getConfigurationSection("experience.jobs");
        if (jobsExpSection != null) {
            for (String jobKey : jobsExpSection.getKeys(false)) {
                Optional<JobType> jobTypeOpt = JobType.fromString(jobKey);
                if (jobTypeOpt.isEmpty()) {
                    plugin.getLogger().warning("Invalid job type key in experience.jobs: " + jobKey + ". Skipping this entry.");
                    continue;
                }
                JobType jobType = jobTypeOpt.get();

                formulas.put(jobType, jobsExpSection.getString(jobKey + ".xp_formula", defaultXpFormula));
                maxLevels.put(jobType, jobsExpSection.getInt(jobKey + ".max_level", defaultMaxLevel));

                Map<Integer, Long> fixedMap = readFixedExp(jobsExpSection.getConfigurationSection(jobKey + ".exp_per_level"), jobKey + ".exp_per_level");
                if (!fixedMap.isEmpty()) {
                    fixedExp.put(jobType, fixedMap);
                }
            }
        }
        jobSpecificXpFormulas = formulas;
        jobSpecificMaxLevels = maxLevels;
        jobSpecificFixedExp = fixedExp;
        buildExpTables();
    }

    /** Tables d'XP de chaque métier jusqu'à son niveau maximal. */
    private void buildExpTables() {
        long[][] steps = new long[JobType.values().length][];
        long[][] totals = new long[JobType.values().length][];
        for (JobType type : JobType.values()) {
            int max = getMaxLevel(type);
            if (max > LEVEL_CAP) {
                plugin.getLogger().warning("experience: max_level of " + type + " is above " + LEVEL_CAP + ", the XP table stops there.");
                max = LEVEL_CAP;
            }
            max = Math.max(1, max);
            long[] step = new long[max + 1];
            long[] total = new long[max + 1];
            boolean formulaError = false;
            for (int level = 2; level <= max; level++) {
                long value;
                try {
                    value = computeExpForLevel(type, level);
                } catch (IllegalArgumentException e) {
                    if (!formulaError) {
                        plugin.getLogger().severe("Error evaluating XP formula '" + jobSpecificXpFormulas.getOrDefault(type, defaultXpFormula)
                            + "' for " + type + ": " + e.getMessage() + ". Fallback 1000 + (level - 2) * 500.");
                        formulaError = true;
                    }
                    value = fallbackExp(level);
                }
                step[level] = value;
                long sum = total[level - 1] + value;
                total[level] = sum < total[level - 1] ? Long.MAX_VALUE : sum;
            }
            steps[type.ordinal()] = step;
            totals[type.ordinal()] = total;
        }
        this.expSteps = steps;
        this.expTotals = totals;
    }

    /** XP d'une étape quand la formule est illisible. */
    private static long fallbackExp(int level) {
        return (long) (1000 + Math.max(0, level - 2) * 500.0);
    }

    /** Niveau visé → XP de cette étape, lu depuis une section « 2: 50 ». Vide si la section manque. */
    private Map<Integer, Long> readFixedExp(ConfigurationSection section, String path) {
        if (section == null) {
            return Map.of();
        }
        Map<Integer, Long> fixedMap = new HashMap<>();
        for (String levelStr : section.getKeys(false)) {
            try {
                fixedMap.put(Integer.parseInt(levelStr), Math.max(0, section.getLong(levelStr)));
            } catch (NumberFormatException e) {
                plugin.getLogger().warning("Invalid level format in " + path + ": " + levelStr);
            }
        }
        return fixedMap;
    }

    /** XP de l'étape qui mène au niveau {@code targetLevel} (0 pour le niveau 1). */
    public long getExpForLevel(JobType jobType, int targetLevel) {
        if (targetLevel <= 1) return 0;
        long[] step = expSteps[jobType.ordinal()];
        if (targetLevel < step.length) {
            return step[targetLevel];
        }
        try {
            return computeExpForLevel(jobType, targetLevel);
        } catch (IllegalArgumentException e) {
            return fallbackExp(targetLevel);
        }
    }

    /** XP totale pour être au niveau {@code targetLevel} (borné entre 1 et le niveau maximal du métier). */
    public long getTotalExpForLevel(JobType jobType, int targetLevel) {
        long[] total = expTotals[jobType.ordinal()];
        return total[Math.max(1, Math.min(targetLevel, total.length - 1))];
    }

    /** Plus haut niveau que cette XP permet (1 au moins, le niveau maximal au plus). */
    public int getLevelForExp(JobType jobType, long exp) {
        long[] total = expTotals[jobType.ordinal()];
        int low = 1;
        int high = total.length - 1;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (total[mid] <= exp) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        return low;
    }

    /**
     * XP d'une étape : exp_per_level du métier, puis experience.default_exp_per_level, puis la formule du métier
     * (experience.default_xp_formula par défaut, lue par {@link Formula}).
     *
     * @throws IllegalArgumentException si la formule est mal écrite
     */
    private long computeExpForLevel(JobType jobType, int targetLevel) {
        Map<Integer, Long> fixed = jobSpecificFixedExp.get(jobType);
        if (fixed != null && fixed.containsKey(targetLevel)) {
            return fixed.get(targetLevel);
        }
        if (defaultFixedExp.containsKey(targetLevel)) {
            return defaultFixedExp.get(targetLevel);
        }
        String formula = jobSpecificXpFormulas.getOrDefault(jobType, defaultXpFormula);
        return Math.max(0, (long) Formula.evaluate(formula, targetLevel));
    }

    public int getMaxLevel(JobType jobType) {
        return jobSpecificMaxLevels.getOrDefault(jobType, defaultMaxLevel);
    }

    public String getStorageType() {
        return storageType;
    }

    public String getMysqlHost() {
        return mysqlHost;
    }

    public int getMysqlPort() {
        return mysqlPort;
    }

    public String getMysqlDatabase() {
        return mysqlDatabase;
    }

    public String getMysqlUsername() {
        return mysqlUsername;
    }

    public String getMysqlPassword() {
        return mysqlPassword;
    }

    public boolean mysqlUseSSL() {
        return mysqlUseSSL;
    }

    public String getLevelUpMilestoneSound() {
        return levelUpMilestoneSound;
    }

    /** Joue au joueur le son « general.<cle> » de config.yml (format SON[:volume[:hauteur]], vide = aucun son). */
    public void playSound(Player player, String key) {
        SoundUtil.play(player, config.getString("general." + key));
    }

    /** Barre d'action de progression active (general.progress_actionbar.enabled) et au moins un seuil. */
    public boolean isProgressBarEnabled() {
        return progressBarEnabled && progressBarThresholds.length > 0;
    }

    /** Seuils de la barre d'action, en %, triés (1 à 99). */
    public int[] getProgressBarThresholds() {
        return progressBarThresholds;
    }

    /** Minutes entre deux mises à jour des classements des métiers (general.leaderboard_update_minutes). */
    public int getLeaderboardUpdateMinutes() {
        return leaderboardUpdateMinutes;
    }

    /** Articles achetés au plus d'un coup avec Shift + clic gauche (general.shift_purchase_quantity). */
    public int getShiftPurchaseQuantity() {
        return shiftPurchaseQuantity;
    }

    /** Secondes entre deux écritures des joueurs modifiés (general.save_interval_seconds, 10 au moins). */
    public int getSaveIntervalSeconds() {
        return saveIntervalSeconds;
    }

    /**
     * Secondes avant de relancer la lecture des niveaux de tous les joueurs quand elle a échoué
     * (general.level_table_retry_seconds, 5 au moins).
     */
    public int getLevelTableRetrySeconds() {
        return levelTableRetrySeconds;
    }

    /** Total minimal d'un objectif pour avoir la barre d'action. */
    public int getProgressBarMinAmount() {
        return progressBarMinAmount;
    }

    public String getLevelUpSound() {
        return levelUpSound;
    }

    public LocalTime getDailyResetTime() {
        return dailyResetTime;
    }

    /** Configuration lue ; une option absente du fichier prend sa valeur du jar. */
    public YamlConfiguration getRawConfig() {
        return config;
    }

    public ConfigurationSection getJobTemplatesSection() {
        return config.getConfigurationSection("job_templates");
    }

    public ConfigurationSection getShopItemsSection() {
        return config.getConfigurationSection("shop_items");
    }

    /**
     * Écrit une ligne dans SHLogs à partir de l'entrée {@code logs.<key>} de config.yml ({@code file} et {@code format}).
     * Les paires de {@code replacements} remplacent les variables du format.
     */
    public void writeLog(String key, String... replacements) {
        String line = config.getString("logs." + key + ".format");
        if (line == null) {
            return;
        }
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            line = line.replace(replacements[i], replacements[i + 1]);
        }
        ActionLog.write(plugin, config.getString("logs." + key + ".file"), line);
    }

    /** Texte venant de la config (codes & ou §) sans les codes couleur, pour une ligne de log. */
    public String plainText(String text) {
        return Messages.plain(text);
    }

    public String getJobDisplayName(JobType jobType) {
        return config.getString("job_types." + jobType.name().toLowerCase(Locale.ROOT) + ".display_name", jobType.name());
    }

    /** Icône du métier (job_types.<métier>.icon), STONE si le nom est inconnu. */
    public Material getJobIcon(JobType jobType) {
        String path = "job_types." + jobType.name().toLowerCase(Locale.ROOT) + ".icon";
        Material material = NomsJeu.materiau(config.getString(path, "STONE"), plugin.getLogger(), "config.yml " + path);
        return material != null ? material : Material.STONE;
    }
}
