package org.Cry_Legende.sHJobs.config;

import org.Cry_Legende.sHJobs.FichierConfig;
import org.Cry_Legende.sHJobs.NomsJeu;
import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.Cry_Legende.sHJobs.jobs.ProgressMilestones;
import org.Cry_Legende.sHJobs.utils.ActionLog;
import org.Cry_Legende.sHJobs.utils.SoundUtil;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList; // Ajouté pour evaluateSimpleMathExpression
import java.util.Arrays;    // Ajouté pour evaluateSimpleMathExpression
import java.util.HashMap;
import java.util.List;      // Ajouté pour evaluateSimpleMathExpression
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.regex.Matcher;   // Ajouté pour evaluateSimpleMathExpression
import java.util.regex.Pattern;  // Ajouté pour evaluateSimpleMathExpression

public class ConfigManager {

    /**
     * Sections de config.yml dont les clés sont des entrées du serveur : les exemples du jar n'y sont jamais ajoutés.
     */
    private static final String[] CONTENUS = {
        "job_templates", "shop_items", "experience.jobs", "experience.default_exp_per_level"
    };

    private final SHJobs plugin;
    private FileConfiguration config;

    // Config values
    private String storageType;
    private String mysqlHost;
    private int mysqlPort;
    private String mysqlDatabase;
    private String mysqlUsername;
    private String mysqlPassword;
    private boolean mysqlUseSSL;
    private LocalTime dailyResetTime;

    private String defaultXpFormula;
    private String levelUpSound;
    private String levelUpMilestoneSound;
    private int defaultMaxLevel;
    // general.progress_actionbar : barre d'action au passage des seuils d'un objectif de quête du jour
    private volatile boolean progressBarEnabled = true;
    private volatile int[] progressBarThresholds = {25, 50, 75};
    private volatile int progressBarMinAmount = 4;
    private int leaderboardUpdateMinutes = 5;
    private int shiftPurchaseQuantity = 64;
    private Map<JobType, String> jobSpecificXpFormulas;
    private Map<JobType, Integer> jobSpecificMaxLevels;
    private Map<JobType, Map<Integer, Long>> jobSpecificFixedExp;
    private Map<Integer, Long> defaultFixedExp = Map.of(); // experience.default_exp_per_level, pour tous les métiers
    // XP par niveau déjà calculée (la formule passe par des regex, et PlayerData additionne tous les niveaux jusqu'au sien)
    private final Map<Long, Long> expForLevelCache = new ConcurrentHashMap<>();

    public ConfigManager(SHJobs plugin) {
        this.plugin = plugin;
        loadConfig();
    }

    /**
     * Premier chargement : config.yml est créé depuis le jar s'il manque et reçoit les options nouvelles du jar. Un
     * fichier illisible laisse les valeurs du jar.
     */
    private void loadConfig() {
        try {
            this.config = FichierConfig.charger(plugin, "config.yml", CONTENUS);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not load config.yml, the values of the jar apply.", e);
            this.config = valeursDuJar();
        }
        loadValues();
    }

    /** Relit config.yml (options nouvelles du jar ajoutées) ; un fichier illisible garde la configuration en cours. */
    public void reloadConfig() {
        try {
            this.config = FichierConfig.charger(plugin, "config.yml", CONTENUS);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not reload config.yml, the current configuration is kept.", e);
            return;
        }
        loadValues();
        plugin.getLogger().fine("config.yml reloaded.");
    }

    /** Configuration vide dont les valeurs par défaut sont le config.yml du jar. */
    private YamlConfiguration valeursDuJar() {
        YamlConfiguration vide = new YamlConfiguration();
        try (InputStream in = plugin.getResource("config.yml")) {
            if (in != null) {
                vide.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read the default config.yml of the jar.", e);
        }
        return vide;
    }

    private void loadValues() {
        expForLevelCache.clear();
        storageType = config.getString("database.type", "SQLITE").toUpperCase();
        mysqlHost = config.getString("database.mysql.host", "localhost");
        mysqlPort = config.getInt("database.mysql.port", 3306);
        mysqlDatabase = config.getString("database.mysql.database", "shjobs");
        mysqlUsername = config.getString("database.mysql.username", "user");
        mysqlPassword = config.getString("database.mysql.password", "password");
        mysqlUseSSL = config.getBoolean("database.mysql.useSSL", false);

        String resetTimeStr = config.getString("general.daily_reset_time", "00:00");
        try {
            dailyResetTime = LocalTime.parse(resetTimeStr);
        } catch (DateTimeParseException e) {
            plugin.getLogger().warning("Invalid daily_reset_time format in config.yml. Using default 00:00. Error: " + e.getMessage());
            dailyResetTime = LocalTime.MIDNIGHT;
        }

        defaultXpFormula = config.getString("experience.default_xp_formula", "1000 + %level% * 100"); // Exemple simple
        defaultMaxLevel = config.getInt("experience.default_max_level", 50);
        levelUpSound = config.getString("general.level_up_sound", "ENTITY_PLAYER_LEVELUP:0.5:1.0");
        levelUpMilestoneSound = config.getString("general.level_up_milestone_sound", "UI_TOAST_CHALLENGE_COMPLETE:0.5:1.0");

        progressBarEnabled = config.getBoolean("general.progress_actionbar.enabled", true);
        progressBarThresholds = config.isList("general.progress_actionbar.thresholds")
            ? ProgressMilestones.sanitize(config.getIntegerList("general.progress_actionbar.thresholds"))
            : new int[]{25, 50, 75};
        progressBarMinAmount = Math.max(1, config.getInt("general.progress_actionbar.min_amount", 4));
        leaderboardUpdateMinutes = Math.max(1, config.getInt("general.leaderboard_update_minutes"));
        shiftPurchaseQuantity = Math.max(1, config.getInt("general.shift_purchase_quantity"));

        jobSpecificXpFormulas = new HashMap<>();
        jobSpecificMaxLevels = new HashMap<>();
        jobSpecificFixedExp = new HashMap<>();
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

                jobSpecificXpFormulas.put(jobType, jobsExpSection.getString(jobKey + ".xp_formula", defaultXpFormula));
                jobSpecificMaxLevels.put(jobType, jobsExpSection.getInt(jobKey + ".max_level", defaultMaxLevel));

                Map<Integer, Long> fixedMap = readFixedExp(jobsExpSection.getConfigurationSection(jobKey + ".exp_per_level"), jobKey + ".exp_per_level");
                if (!fixedMap.isEmpty()) {
                    jobSpecificFixedExp.put(jobType, fixedMap);
                }
            }
        }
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

    public long getExpForLevel(JobType jobType, int targetLevel) {
        if (targetLevel <= 1) return 0;
        return expForLevelCache.computeIfAbsent(((long) jobType.ordinal() << 32) | targetLevel, k -> computeExpForLevel(jobType, targetLevel));
    }

    private long computeExpForLevel(JobType jobType, int targetLevel) {

        if (jobSpecificFixedExp.containsKey(jobType) && jobSpecificFixedExp.get(jobType).containsKey(targetLevel)) {
            return jobSpecificFixedExp.get(jobType).get(targetLevel);
        }
        if (defaultFixedExp.containsKey(targetLevel)) {
            return defaultFixedExp.get(targetLevel);
        }

        String formula = jobSpecificXpFormulas.getOrDefault(jobType, defaultXpFormula);
        // Remplacer %level% par la valeur de targetLevel.
        // Si la formule contient des expressions entre parenthèses comme (%level% - 1),
        // ce remplacement simple ne suffira pas pour l'évaluateur actuel.
        // Il faudrait une logique de pré-évaluation des parenthèses autour de %level%.
        // Pour l'instant, on assume que %level% est un terme simple dans la formule.
        String processedFormula = formula.replace("%level%", String.valueOf(targetLevel));
        // Tentative de gérer (%level% - C) ou (%level% + C) avant la multiplication
        // Ceci est une rustine et ne couvre pas tous les cas.
        Pattern levelArithmeticPattern = Pattern.compile("\\((" + Pattern.quote(String.valueOf(targetLevel)) + ")([\\+\\-])([0-9]+)\\)");
        Matcher levelMatcher = levelArithmeticPattern.matcher(processedFormula);
        StringBuffer sb = new StringBuffer();
        while (levelMatcher.find()) {
            double val = targetLevel;
            char op = levelMatcher.group(2).charAt(0);
            double constant = Double.parseDouble(levelMatcher.group(3));
            double subResult = (op == '+') ? (val + constant) : (val - constant);
            levelMatcher.appendReplacement(sb, String.valueOf(subResult));
        }
        levelMatcher.appendTail(sb);
        processedFormula = sb.toString();


        try {
            double result = evaluateSimpleMathExpression(processedFormula);
            return Math.max(0, (long) result);
        } catch (UnsupportedOperationException | IllegalArgumentException e) {
            plugin.getLogger().log(Level.SEVERE, "Error evaluating XP formula '" + formula +
                "' (processed as '" + processedFormula + "') for " + jobType +
                " at target level " + targetLevel + ". Error: " + e.getMessage());
            // Fallback si l'évaluation échoue, en supposant que targetLevel est le niveau à atteindre
            // et que la formule donne l'XP pour l'étape vers ce niveau.
            return (long) (1000 + Math.max(0, targetLevel - 2) * 500.0);
        }
    }

    private double evaluateSimpleMathExpression(String expression) throws IllegalArgumentException {
        String cleanExpression = expression.replaceAll("\\s+", "");

        // Priorité 1: Multiplications
        Pattern multPattern = Pattern.compile("(-?[0-9]+\\.?[0-9]*)\\*(-?[0-9]+\\.?[0-9]*)");
        Matcher matcher = multPattern.matcher(cleanExpression);
        while (matcher.find()) {
            double lhs = Double.parseDouble(matcher.group(1));
            double rhs = Double.parseDouble(matcher.group(2));
            double result = lhs * rhs;
            cleanExpression = matcher.replaceFirst(String.valueOf(result));
            matcher = multPattern.matcher(cleanExpression);
        }

        // Priorité 2: Additions et Soustractions (de gauche à droite)
        List<Double> numbers = new ArrayList<>();
        List<Character> operations = new ArrayList<>();

        // Séparer nombres et opérateurs pour additions/soustractions
        // Cette regex est plus robuste pour capturer les nombres, y compris les négatifs après un opérateur
        Pattern termPattern = Pattern.compile("([+\\-])?([0-9]+\\.?[0-9]*)");
        Matcher termMatcher = termPattern.matcher(cleanExpression);
        int lastEnd = 0;

        // Gérer le premier nombre (peut être positif ou négatif sans opérateur devant)
        if (!cleanExpression.isEmpty() && (Character.isDigit(cleanExpression.charAt(0)) || cleanExpression.charAt(0) == '.' || (cleanExpression.charAt(0) == '-' && cleanExpression.length() > 1 && Character.isDigit(cleanExpression.charAt(1))))) {
            // Tenter de parser le premier segment comme un nombre
            Pattern firstNumPattern = Pattern.compile("^-?[0-9]+\\.?[0-9]*");
            Matcher firstNumMatcher = firstNumPattern.matcher(cleanExpression);
            if (firstNumMatcher.find()) {
                try {
                    numbers.add(Double.parseDouble(firstNumMatcher.group(0)));
                    lastEnd = firstNumMatcher.end();
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("Invalid starting number in expression: " + cleanExpression);
                }
            } else {
                throw new IllegalArgumentException("Expression does not start with a valid number: " + cleanExpression);
            }
        } else if (!cleanExpression.isEmpty()) {
            throw new IllegalArgumentException("Expression does not start with a valid number or is malformed: " + cleanExpression);
        } else {
            return 0; // Expression vide
        }


        // Continuer à parser le reste de l'expression
        termMatcher.region(lastEnd, cleanExpression.length());
        while (termMatcher.find()) {
            String opString = termMatcher.group(1); // Opérateur (+ ou -)
            String numString = termMatcher.group(2); // Nombre

            if (opString != null && !opString.isEmpty()) {
                operations.add(opString.charAt(0));
            } else if (!numbers.isEmpty() && lastEnd > 0) { // Si pas d'opérateur mais on s'attendait à un après le premier nombre
                throw new IllegalArgumentException("Missing operator in expression: " + cleanExpression);
            }

            try {
                numbers.add(Double.parseDouble(numString));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid number '" + numString + "' in expression: " + cleanExpression);
            }
            lastEnd = termMatcher.end();
        }

        if (lastEnd != cleanExpression.length() && !cleanExpression.substring(lastEnd).trim().isEmpty()) {
            throw new IllegalArgumentException("Malformed expression, unparsed tail: '" + cleanExpression.substring(lastEnd) + "' from '" + cleanExpression + "'");
        }


        double currentResult = numbers.get(0);
        if (operations.size() != numbers.size() - 1 && !(numbers.size() == 1 && operations.isEmpty())) {
            plugin.getLogger().warning("Ops/Nums mismatch. Exp: '" + expression + "' Cleaned: '" + cleanExpression + "' Nums: " + numbers + " Ops: " + operations);
            // Si numbers a une seule valeur et ops est vide, c'est le résultat final.
            // Sinon, c'est une erreur.
            if (!(numbers.size() == 1 && operations.isEmpty())) {
                throw new IllegalArgumentException("Number of operations does not match number of terms for addition/subtraction in: " + cleanExpression);
            }
        }

        for (int i = 0; i < operations.size(); i++) {
            char op = operations.get(i);
            double nextNumber = numbers.get(i + 1);
            if (op == '+') {
                currentResult += nextNumber;
            } else if (op == '-') {
                currentResult -= nextNumber;
            }
        }
        return currentResult;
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

    /**
     * Joue au joueur le son « general.<cle> » de config.yml (format SON[:volume[:hauteur]], vide = aucun son).
     * « fallback » sert si la clé manque du fichier.
     */
    public void playSound(Player player, String key, String fallback) {
        SoundUtil.play(player, config.getString("general." + key, fallback));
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

    public FileConfiguration getRawConfig() {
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
    public void writeLog(String key, String defaultFile, String defaultFormat, String... replacements) {
        String line = config.getString("logs." + key + ".format", defaultFormat);
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            line = line.replace(replacements[i], replacements[i + 1]);
        }
        ActionLog.write(plugin, config.getString("logs." + key + ".file", defaultFile), line);
    }

    /** Texte venant de la config (codes & ou §) sans les codes couleur, pour une ligne de log. */
    public String plainText(String text) {
        return ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&', text));
    }

    public String getJobDisplayName(String jobTypeKey) {
        return config.getString("job_types." + jobTypeKey.toLowerCase() + ".display_name", jobTypeKey);
    }

    public String getJobDisplayName(JobType jobType) {
        return config.getString("job_types." + jobType.name().toLowerCase() + ".display_name", jobType.name());
    }

    public Material getJobIcon(String jobTypeKey) {
        return jobIcon(jobTypeKey.toLowerCase());
    }

    public Material getJobIcon(JobType jobType) {
        return jobIcon(jobType.name().toLowerCase());
    }

    /** Icône du métier (job_types.<métier>.icon), STONE si le nom est inconnu. */
    private Material jobIcon(String key) {
        String path = "job_types." + key + ".icon";
        Material material = NomsJeu.materiau(config.getString(path, "STONE"), plugin.getLogger(), "config.yml " + path);
        return material != null ? material : Material.STONE;
    }
}
