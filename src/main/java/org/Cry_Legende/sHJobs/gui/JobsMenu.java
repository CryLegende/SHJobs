package org.Cry_Legende.sHJobs.gui;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.jobs.DailyJob;
import org.Cry_Legende.sHJobs.jobs.FeaturedJob;
import org.Cry_Legende.sHJobs.jobs.JobManager;
import org.Cry_Legende.sHJobs.jobs.JobObjective;
import org.Cry_Legende.sHJobs.jobs.JobTemplate;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.Cry_Legende.sHJobs.jobs.NextLevel;
import org.Cry_Legende.sHJobs.shop.ShopItem;
import org.Cry_Legende.sHJobs.utils.ItemBuilder;
import org.Cry_Legende.sHJobs.utils.TimeUtil;
import org.Cry_Legende.socle.NomsJeu;
import org.Cry_Legende.socle.Voile;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import java.util.stream.Collectors;

/** Menu des métiers (/jobs) : quêtes du jour, niveaux et classements. Tout est décrit dans main_jobs_menu de menus.yml. */
public class JobsMenu extends CustomMenuHolder {

    private static final String DAILY_JOB = "DAILY_JOB_";
    private static final String JOB_TYPE = "JOB_TYPE_";

    public JobsMenu(SHJobs plugin, int size) {
        super(plugin, size);
    }

    @Override
    void populateItems(Player player, PlayerData playerData, ConfigurationSection menuConfig) {
        ConfigurationSection itemsSection = menuConfig.getConfigurationSection("items");
        if (itemsSection == null) {
            plugin.getLogger().warning("menus.yml: no items in " + menuConfig.getCurrentPath() + ".");
            return;
        }
        Map<String, String> globalPlaceholders = infoPlaceholders(playerData);
        for (String key : itemsSection.getKeys(false)) {
            ConfigurationSection itemCfg = itemsSection.getConfigurationSection(key);
            if (itemCfg == null) {
                continue;
            }
            for (int slot : slotsOf(itemCfg)) {
                if (slot < 0 || slot >= size) {
                    plugin.getLogger().warning("menus.yml: slot " + slot + " of " + itemCfg.getCurrentPath() + " is outside the menu (0 to " + (size - 1) + ").");
                    continue;
                }
                try {
                    inventory.setItem(slot, createItem(player, playerData, itemCfg, globalPlaceholders));
                } catch (RuntimeException e) {
                    // Un objet en erreur ne prive pas le joueur du reste du menu
                    plugin.getLogger().log(Level.SEVERE, "menus.yml: " + itemCfg.getCurrentPath() + " could not be shown.", e);
                }
            }
        }
    }

    private Map<String, String> infoPlaceholders(PlayerData playerData) {
        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("%time_until_reset%", TimeUtil.formatDuration(plugin.getConfigManager().getDailyResetTime()));
        placeholders.put("%shjobs_player_points%", String.valueOf(playerData.getJobPoints()));
        return placeholders;
    }

    private static String typeOf(ConfigurationSection itemCfg) {
        return itemCfg.getString("type", "STATIC").toUpperCase(Locale.ROOT);
    }

    /** Case du menu (0 à 5) d'un objet DAILY_JOB_1 à DAILY_JOB_6, -1 pour les autres types. */
    private static int dailyJobIndex(String type) {
        return type.length() == DAILY_JOB.length() + 1 && type.startsWith(DAILY_JOB) && type.charAt(DAILY_JOB.length()) >= '1'
            && type.charAt(DAILY_JOB.length()) <= '6' ? type.charAt(DAILY_JOB.length()) - '1' : -1;
    }

    private ItemStack createItem(Player player, PlayerData playerData, ConfigurationSection itemCfg, Map<String, String> globalPlaceholders) {
        String type = typeOf(itemCfg);
        int jobIndex = dailyJobIndex(type);
        if (jobIndex >= 0) {
            return plugin.getJobManager().isPerPlayerDraw() ? createJobQuestsItem(player, playerData, jobIndex, itemCfg, globalPlaceholders)
                : createRotationItem(player, playerData, jobIndex, itemCfg, globalPlaceholders);
        }
        if (type.startsWith(JOB_TYPE)) {
            JobType jobType = JobType.fromString(type.substring(JOB_TYPE.length())).orElse(null);
            if (jobType == null) {
                plugin.getLogger().warning("menus.yml: unknown job in the type " + type + " of " + itemCfg.getCurrentPath() + ".");
                return createPlaceholderItem(player, itemCfg, "menu.placeholder_job_invalid", globalPlaceholders);
            }
            return createJobTypeItem(player, playerData, jobType, itemCfg, globalPlaceholders);
        }
        return plugin.getMenuManager().buildItemFromConfig(itemCfg, player, globalPlaceholders);
    }

    /** Rotation commune : la quête du joueur dans cette case, celle de la rotation ou sa quête de remplacement. */
    private ItemStack createRotationItem(Player player, PlayerData playerData, int jobIndex, ConfigurationSection itemCfg,
                                         Map<String, String> globalPlaceholders) {
        List<String> dailyJobIds = plugin.getJobManager().getCurrentDailyJobTemplateIds();
        if (jobIndex >= dailyJobIds.size() || dailyJobIds.get(jobIndex) == null) {
            return createPlaceholderItem(player, itemCfg.getConfigurationSection("placeholder_config"), "menu.placeholder_job_unavailable", globalPlaceholders);
        }
        Optional<DailyJob> job = plugin.getJobManager().dailyJobForSlot(playerData, jobIndex);
        return job.isPresent() ? createDailyJobItem(player, job.get(), itemCfg, globalPlaceholders)
            : createPlaceholderItem(player, itemCfg.getConfigurationSection("placeholder_config"), "menu.placeholder_job_empty", globalPlaceholders);
    }

    private ItemStack createPlaceholderItem(Player player, ConfigurationSection placeholderSpecificConfig, String defaultNameKey, Map<String, String> globalPlaceholders) {
        Material mat = Material.BARRIER;
        String name = plugin.getMessages().getMessage(defaultNameKey, false);
        List<String> lore = new ArrayList<>();

        if (placeholderSpecificConfig != null) {
            mat = Material.matchMaterial(placeholderSpecificConfig.getString("material", "BARRIER"));
            if (mat == null) mat = Material.BARRIER;
            name = placeholderSpecificConfig.getString("name", name);
            lore = placeholderSpecificConfig.getStringList("lore");
        }

        ItemBuilder builder = new ItemBuilder(mat);
        builder.setName(plugin.getMenuManager().applyPlaceholders(name, player, globalPlaceholders));
        if (!lore.isEmpty()) {
            builder.setLore(lore.stream()
                .map(l -> plugin.getMenuManager().applyPlaceholders(l, player, globalPlaceholders))
                .collect(Collectors.toList()));
        }
        if (placeholderSpecificConfig != null) {
            MenuManager.applySkull(builder, mat, placeholderSpecificConfig, player);
        }
        return builder.build();
    }

    private ItemStack createDailyJobItem(Player player, DailyJob dailyJob, ConfigurationSection itemConfig, Map<String, String> globalPlaceholders) {
        JobTemplate template = dailyJob.getTemplate();
        Map<String, String> placeholders = new HashMap<>(globalPlaceholders);
        placeholders.put("%job_name%", template.getDisplayName());
        placeholders.put("%job_type_name%", template.getJobType().getDisplayName());
        placeholders.put("%job_exp_reward%", String.valueOf(dailyJob.getRewardExp()));
        placeholders.put("%tier_multiplier%", formatMultiplier(dailyJob.getScale()));
        placeholders.put("%tier_level%", String.valueOf(plugin.getJobManager().tierLevel(dailyJob.getScale())));
        placeholders.put("%job_points_reward%", String.valueOf(template.getRewardJobPoints()));

        ItemBuilder itemBuilder = new ItemBuilder(plugin.getMenuManager().buildItemFromConfig(itemConfig, player, placeholders));

        List<String> finalLore = new ArrayList<>();
        addLines(finalLore, player, itemConfig.getStringList("lore"), placeholders);
        if (!finalLore.isEmpty() && !finalLore.getLast().trim().isEmpty()) {
            finalLore.add("");
        }

        String objectivesHeader = itemConfig.getString("objectives_lore_header");
        if (objectivesHeader != null && !objectivesHeader.isEmpty()) {
            addLine(finalLore, player, objectivesHeader, placeholders);
        }

        String objectiveLineFormat = itemConfig.getString("objective_line_format", "&7- %obj_display_name% &f(%obj_progress%/%obj_total%)");
        addObjectives(finalLore, player, dailyJob, objectiveLineFormat, placeholders);
        if (!finalLore.getLast().trim().isEmpty()) {
            finalLore.add("");
        }

        addLines(finalLore, player, itemConfig.getStringList("rewards_lore"), placeholders);

        // Palier (main_jobs_menu.daily_job_tier_lore), seulement quand la quête est multipliée
        if (dailyJob.getScale() != 1.0) {
            addLines(finalLore, player, menu().getStringList("daily_job_tier_lore"), placeholders);
        }

        itemBuilder.setLore(finalLore);

        if (dailyJob.isCompleted()) {
            String completedNameFormat = itemConfig.getString("completed_name_format", "&a✔ %job_name% (Terminé)");
            itemBuilder.setName(plugin.getMenuManager().applyPlaceholders(completedNameFormat, player, placeholders));
            for (String line : itemConfig.getStringList("completed_lore_add")) {
                itemBuilder.addLoreLine(plugin.getMenuManager().applyPlaceholders(line, player, globalPlaceholders));
            }
            return completed(player, itemBuilder.build(), itemConfig);
        }

        return itemBuilder.build();
    }

    /**
     * Quête ou métier finis pour aujourd'hui : l'icône se voile de blanc, plus rien à y faire. Le reflet d'enchantement, lui, ne dit
     * qu'une chose dans ce menu : le métier de la semaine.
     */
    private ItemStack completed(Player player, ItemStack icon, ConfigurationSection itemConfig) {
        if (!itemConfig.getBoolean("completed_veil", true)) {
            return icon;
        }
        String fallback = itemConfig.getString("completed_veil_fallback", "LIME_DYE");
        return Voile.poser(player, icon, NomsJeu.materiau(fallback, plugin.getLogger(),
            "menus.yml " + itemConfig.getCurrentPath() + ".completed_veil_fallback"));
    }

    private void addObjectives(List<String> lore, Player player, DailyJob quest, String lineFormat, Map<String, String> placeholders) {
        for (JobObjective objective : quest.getTemplate().getObjectives()) {
            int progress = quest.getProgress(objective.getId());
            int total = quest.getRequired(objective);
            Map<String, String> o = new HashMap<>(placeholders);
            o.put("%obj_display_name%", objective.getObjectiveDisplayName());
            o.put("%obj_progress%", plugin.getMessages().getRawMessage(progress >= total
                ? "jobs.objective_color_done" : "jobs.objective_color_in_progress") + progress);
            o.put("%obj_total%", String.valueOf(total));
            addLine(lore, player, lineFormat, o);
        }
    }

    /** Section main_jobs_menu de menus.yml ; un texte absent du fichier prend celui du jar. */
    private ConfigurationSection menu() {
        return plugin.getMenuConfig().getMenuConfiguration("main_jobs_menu");
    }

    /** Textes de main_jobs_menu.quest_item (tirage par joueur). */
    private String questText(String key) {
        String value = menu().getString("quest_item." + key);
        return value == null ? "" : value;
    }

    private List<String> questLines(String key) {
        return menu().getStringList("quest_item." + key);
    }

    private void addLine(List<String> lore, Player player, String line, Map<String, String> placeholders) {
        lore.add(plugin.getMenuManager().applyPlaceholders(line, player, placeholders));
    }

    private void addLines(List<String> lore, Player player, List<String> lines, Map<String, String> placeholders) {
        for (String line : lines) {
            addLine(lore, player, line, placeholders);
        }
    }

    /**
     * Tirage par joueur : un item par métier. Quêtes l'une après l'autre : l'item montre la quête en cours (objectifs,
     * gains, palier), puis l'état des quêtes du jour (terminée, en cours, verrouillée : le contenu des suivantes reste
     * caché) et le changement du jour. Le matériau vient de daily_job_N, les textes de main_jobs_menu.quest_item.
     */
    private ItemStack createJobQuestsItem(Player player, PlayerData playerData, int jobIndex,
                                          ConfigurationSection itemConfig, Map<String, String> globalPlaceholders) {
        JobType type = JobType.values()[jobIndex];
        List<DailyJob> quests = plugin.getJobManager().jobQuests(playerData, type);
        if (quests.isEmpty()) {
            return createPlaceholderItem(player, itemConfig.getConfigurationSection("placeholder_config"), "menu.placeholder_job_empty", globalPlaceholders);
        }
        int currentIndex = -1;
        for (int i = 0; i < quests.size(); i++) {
            if (!quests.get(i).isCompleted()) {
                currentIndex = i;
                break;
            }
        }
        boolean allDone = currentIndex < 0;
        int done = (int) quests.stream().filter(DailyJob::isCompleted).count();
        Map<String, String> placeholders = new HashMap<>(globalPlaceholders);
        placeholders.put("%job_type_name%", type.getDisplayName());
        placeholders.put("%done%", String.valueOf(done));
        placeholders.put("%total%", String.valueOf(quests.size()));
        placeholders.put("%job_name%", type.getDisplayName());

        ItemBuilder itemBuilder = new ItemBuilder(plugin.getMenuManager().buildItemFromConfig(itemConfig, player, placeholders));
        List<String> lore = new ArrayList<>();
        addLines(lore, player, questLines("lore_top"), placeholders);
        // Les lignes de niveau suivent le nom du métier sans ligne vide : la fiche doit tenir à l'écran
        if (!lore.isEmpty() && lore.getLast().replaceAll("§.", "").isBlank()) {
            lore.removeLast();
        }
        addLevelLines(lore, player, playerData, type, quests, placeholders);
        // Métier de la semaine : étoile devant le nom, reflet sur l'icône tant qu'il reste une quête, ligne et points multipliés
        FeaturedJob featured = plugin.getJobManager().getFeaturedJob();
        Instant now = Instant.now();
        boolean isFeatured = featured.at(now) == type;
        String prefix = isFeatured ? questText("featured_name_prefix") : "";

        if (!allDone) {
            DailyJob quest = quests.get(currentIndex);
            JobTemplate template = quest.getTemplate();
            placeholders.put("%number%", String.valueOf(currentIndex + 1));
            placeholders.put("%job_name%", template.getDisplayName());
            placeholders.put("%job_exp_reward%", String.valueOf(quest.getRewardExp()));
            placeholders.put("%job_points_reward%", String.valueOf(featured.points(type, template.getRewardJobPoints(), now)));
            placeholders.put("%tier_multiplier%", formatMultiplier(quest.getScale()));
            placeholders.put("%tier_level%", String.valueOf(plugin.getJobManager().tierLevel(quest.getScale())));
            itemBuilder.setName(plugin.getMenuManager().applyPlaceholders(prefix + questText("name"), player, placeholders));

            addLine(lore, player, questText("objectives_header"), placeholders);
            addObjectives(lore, player, quest, questText("objective_line"), placeholders);
            List<String> sources = plugin.getQuestSources().of(template.getObjectives());
            for (int i = 0; i < sources.size(); i++) {
                Map<String, String> s = new HashMap<>(placeholders);
                s.put("%source%", sources.get(i));
                addLine(lore, player, questText(i == 0 ? "source_first" : "source_next"), s);
            }
            addLine(lore, player, "", placeholders);
            addLine(lore, player, questText("rewards_header"), placeholders);
            addLines(lore, player, questLines("reward_lines"), placeholders);
            if (quest.getScale() != 1.0) {
                addLine(lore, player, questText("tier_line"), placeholders);
            }
            if (isFeatured) {
                addFeaturedLine(lore, player, featured, placeholders);
            }
            addLine(lore, player, "", placeholders);
        } else {
            itemBuilder.setName(plugin.getMenuManager().applyPlaceholders(prefix + questText("name_all_done"), player, placeholders));
        }
        if (isFeatured && allDone) {
            addFeaturedLine(lore, player, featured, placeholders);
            addLine(lore, player, "", placeholders);
        }

        addLine(lore, player, questText("quests_header"), placeholders);
        for (int i = 0; i < quests.size(); i++) {
            Map<String, String> q = new HashMap<>(placeholders);
            q.put("%number%", String.valueOf(i + 1));
            String line;
            if (quests.get(i).isCompleted()) {
                line = questText("quest_done");
            } else if (i == currentIndex) {
                q.put("%percent%", String.valueOf(percentOf(quests.get(i))));
                line = questText("quest_current");
            } else {
                line = questText("quest_locked");
            }
            addLine(lore, player, line, q);
        }
        int changesAllowed = plugin.getJobManager().getQuestChangesPerJob();
        int changesLeft = Math.max(0, changesAllowed - JobManager.changesUsed(quests));
        if (changesAllowed > 0 && !allDone) {
            addLine(lore, player, questText(changesLeft > 0 ? "change_available" : "change_used"), placeholders);
        }
        addLine(lore, player, "", placeholders);
        if (allDone) {
            addLines(lore, player, questLines("footer_all_done"), placeholders);
        } else if (changesAllowed > 0 && changesLeft > 0) {
            boolean started = !quests.get(currentIndex).isUntouched();
            addLines(lore, player, questLines(started ? "footer_change_started" : "footer_change"), placeholders);
        } else {
            addLines(lore, player, questLines("footer_no_change"), placeholders);
        }
        itemBuilder.setLore(lore);
        if (allDone) {
            return completed(player, itemBuilder.build(), itemConfig);
        }
        itemBuilder.setGlowing(isFeatured);
        return itemBuilder.build();
    }

    private void addFeaturedLine(List<String> lore, Player player, FeaturedJob featured, Map<String, String> placeholders) {
        Map<String, String> f = new HashMap<>(placeholders);
        f.put("%multiplier%", formatMultiplier(featured.multiplier()));
        addLine(lore, player, questText("featured_line"), f);
    }

    /** Niveau dans le métier, quêtes à finir avant le suivant et ce que débloque le prochain niveau utile. */
    private void addLevelLines(List<String> lore, Player player, PlayerData playerData, JobType type,
                               List<DailyJob> quests, Map<String, String> placeholders) {
        int level = playerData.getLevel(type);
        Map<String, String> p = new HashMap<>(placeholders);
        p.put("%level%", String.valueOf(level));
        if (level >= type.getMaxLevel()) {
            addLine(lore, player, questText("level_max"), p);
            addLine(lore, player, "", placeholders);
            return;
        }
        List<Long> today = new ArrayList<>();
        for (DailyJob job : quests) {
            if (!job.isCompleted()) today.add(job.getRewardExp());
        }
        // XP d'une quête de plus : celle d'une quête d'aujourd'hui sans son palier, au palier du niveau actuel
        long usual = Math.round(quests.getLast().getTemplate().getRewardJobExp()
            * plugin.getJobManager().tierMultiplier(type, level));
        long missing = type.getExpForLevel(level + 1) - playerData.getCurrentLevelProgressExp(type);
        long count = NextLevel.quests(missing, today, usual);
        if (count >= 0) {
            count = Math.max(1, count);
            p.put("%next%", String.valueOf(level + 1));
            p.put("%quests%", String.valueOf(count));
            addLine(lore, player, questText(count == 1 ? "level_line_one" : "level_line"), p);
        }
        int shown = Math.max(0, menu().getInt("quest_item.unlocks_shown"));
        for (int next = level + 1; next <= Math.min(type.getMaxLevel(), level + 200) && shown > 0; next++) {
            List<String> unlocks = unlocksAt(type, next);
            if (unlocks.isEmpty()) continue;
            for (int i = 0; i < Math.min(shown, unlocks.size()); i++) {
                Map<String, String> u = new HashMap<>(p);
                u.put("%unlock_level%", String.valueOf(next));
                u.put("%unlock%", unlocks.get(i));
                String line = questText(i == 0 ? "unlock_first" : "unlock_next");
                // Le reste est compté au bout de la dernière ligne nommée, sans ligne de plus
                if (i == shown - 1 && unlocks.size() > shown) {
                    u.put("%count%", String.valueOf(unlocks.size() - shown));
                    line += questText("unlock_more");
                }
                addLine(lore, player, line, u);
            }
            break;
        }
        addLine(lore, player, "", placeholders);
    }

    /** Ce qu'un niveau de métier débloque : quêtes, palier, articles de la boutique, récompense de palier. */
    private List<String> unlocksAt(JobType type, int level) {
        List<String> unlocks = new ArrayList<>();
        String own = "%shjobs_player_level_" + type.name().toLowerCase(Locale.ROOT) + "% >= " + level;
        List<JobTemplate> opened = plugin.getJobManager().getAllJobTemplates().stream()
            .filter(t -> t.getJobType() == type && t.getRequirement().map(r -> r.getCondition().equals(own)).orElse(false))
            .toList();
        if (opened.size() == 1) {
            unlocks.add(questText("unlock_quest").replace("%quest%", plugin.getConfigManager().plainText(opened.getFirst().getDisplayName())));
        } else if (opened.size() > 1) {
            unlocks.add(questText("unlock_full_quests"));
        }
        double multiplier = plugin.getJobManager().tierMultiplier(type, level);
        if (multiplier != plugin.getJobManager().tierMultiplier(type, level - 1)) {
            unlocks.add(questText("unlock_tier").replace("%multiplier%", formatMultiplier(multiplier)));
        }
        Map<String, Integer> articles = new LinkedHashMap<>();
        plugin.getShopManager().getAllShopItemTemplates().stream()
            .filter(item -> item.getRequiredJobType().orElse(null) == type && item.getRequiredJobLevel() == level)
            .sorted(Comparator.comparing(ShopItem::getId))
            .forEach(item -> articles.merge(plugin.getConfigManager().plainText(item.getDisplayName()), 1, Integer::sum));
        articles.forEach((name, count) -> unlocks.add(count > 1 ? name + " (" + count + ")" : name));
        if (!plugin.getJobManager().levelRewardsCrossed(type, level - 1, level).isEmpty()) {
            unlocks.add(questText("unlock_reward"));
        }
        return unlocks;
    }

    /** Avancement d'une quête en % entier, arrondi en dessous ; 1 % dès le premier pas, 99 % tant qu'elle n'est pas finie. */
    static int percentOf(DailyJob quest) {
        double fraction = quest.progressFraction();
        if (fraction <= 0) return 0;
        if (quest.isCompleted()) return 100;
        return Math.max(1, Math.min(99, (int) Math.floor(fraction * 100)));
    }

    /** 1.5 -> « 1,5 », 2.0 -> « 2 ». */
    private static String formatMultiplier(double multiplier) {
        if (multiplier == Math.rint(multiplier)) {
            return String.valueOf((long) multiplier);
        }
        return String.valueOf(multiplier).replace('.', ',');
    }

    private ItemStack createJobTypeItem(Player player, PlayerData playerData, JobType jobType, ConfigurationSection itemConfig, Map<String, String> globalPlaceholders) {
        Map<String, String> placeholders = new HashMap<>(globalPlaceholders);

        ItemBuilder itemBuilder = new ItemBuilder(jobType.getIcon());
        // Nom : celui de l'objet du menu, sinon celui du métier
        itemBuilder.setName(plugin.getMenuManager().applyPlaceholders(itemConfig.getString("name", jobType.getDisplayName()), player, placeholders));

        int level = playerData.getLevel(jobType);
        placeholders.put("%job_type_name%", jobType.getDisplayName());
        placeholders.put("%job_level%", String.valueOf(level));
        placeholders.put("%job_exp%", String.valueOf(playerData.getExperience(jobType)));

        if (level >= jobType.getMaxLevel()) {
            placeholders.put("%job_exp_progress%", plugin.getMessages().getMessage("jobs.exp_max_level", false));
            placeholders.put("%job_exp_bar%", plugin.getMessages().getMessage("jobs.exp_bar_full", false));
            placeholders.put("%job_exp_percentage%", "100");
        } else {
            long currentExpInLevel = playerData.getCurrentLevelProgressExp(jobType);
            long expForNextLevel = jobType.getExpForLevel(level + 1);
            double percentage = (expForNextLevel > 0 && currentExpInLevel >= 0) ? ((double) currentExpInLevel / expForNextLevel) * 100 : 0;
            placeholders.put("%job_exp_progress%", currentExpInLevel + "/" + expForNextLevel);
            placeholders.put("%job_exp_percentage%", String.format("%.1f", percentage));
            placeholders.put("%job_exp_bar%", plugin.getMessages().generateProgressBar(currentExpInLevel, expForNextLevel, 20));
        }

        List<String> lore = new ArrayList<>();
        addLines(lore, player, itemConfig.getStringList("lore"), placeholders);
        itemBuilder.setLore(lore);
        if (itemConfig.contains("custom_model_data")) {
            itemBuilder.setCustomModelData(itemConfig.getInt("custom_model_data"));
        }
        if (itemConfig.getBoolean("glowing", false)) {
            itemBuilder.setGlowing(true);
        }
        return itemBuilder.build();
    }

    @Override
    void handleClick(Player player, int slot, ClickType clickType) {
        ConfigurationSection item = itemAt(menu(), slot);
        if (item == null) {
            return;
        }
        int jobIndex = dailyJobIndex(typeOf(item));
        if (jobIndex >= 0 && plugin.getJobManager().isPerPlayerDraw()) {
            // Tirage par joueur : le clic change la quête en cours du métier
            if (clickType.isLeftClick() || clickType.isRightClick()) {
                plugin.getQuestChanges().click(player, JobType.values()[jobIndex]);
            }
            return;
        }
        runActions(player, item, clickType);
    }

    @Override
    public void updateCountdownItem(Player player) {
        PlayerData playerData = plugin.getPlayerCache().getLoadedData(player.getUniqueId());
        if (playerData != null) {
            refreshInfoItems(player, menu(), infoPlaceholders(playerData));
        }
    }
}
