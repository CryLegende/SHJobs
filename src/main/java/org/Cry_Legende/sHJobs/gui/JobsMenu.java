package org.Cry_Legende.sHJobs.gui;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.jobs.DailyJob;
import org.Cry_Legende.sHJobs.jobs.JobTemplate;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.Cry_Legende.sHJobs.utils.ItemBuilder;
import org.Cry_Legende.sHJobs.utils.SoundUtil;
import org.Cry_Legende.sHJobs.utils.TimeUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Level; // Ajout pour le logging
import java.util.stream.Collectors;

public class JobsMenu extends CustomMenuHolder {

    public JobsMenu(SHJobs plugin, String title, int size) {
        super(plugin, title, size);
    }

    public void populateItems(Player player, ConfigurationSection menuConfig) {
        plugin.getLogger().fine("[JobsMenu] Populating items for " + player.getName() + ". Menu config path: " + menuConfig.getCurrentPath());
        if (inventory == null) {
            plugin.getLogger().severe("[JobsMenu] Inventory is null in populateItems for " + player.getName() + ". Aborting.");
            return;
        }
        inventory.clear();

        PlayerData playerData = plugin.getPlayerCache().getPlayerData(player.getUniqueId());
        if (playerData == null) {
            plugin.getLogger().warning("[JobsMenu] PlayerData is NULL for " + player.getName() + " when populating JobsMenu.");
            player.closeInventory();
            player.sendMessage(plugin.getMessages().getMessage("common.player_data_load_error_menu", true));
            return;
        }

        Map<String, String> globalPlaceholders = new HashMap<>();
        globalPlaceholders.put("%time_until_reset%", TimeUtil.formatDuration(plugin.getConfigManager().getDailyResetTime()));
        globalPlaceholders.put("%shjobs_player_points%", String.valueOf(playerData.getJobPoints()));

        ConfigurationSection itemsSection = menuConfig.getConfigurationSection("items");
        if (itemsSection == null) {
            plugin.getLogger().warning("[JobsMenu] 'items' section not found in menu configuration: " + menuConfig.getCurrentPath());
            return;
        }

        for (String key : itemsSection.getKeys(false)) {
            ConfigurationSection itemCfg = itemsSection.getConfigurationSection(key);
            if (itemCfg == null) {
                plugin.getLogger().warning("[JobsMenu] Item configuration for key '" + key + "' is null. Skipping.");
                continue;
            }

            plugin.getLogger().fine("[JobsMenu] Processing item config: " + key + " at path " + itemCfg.getCurrentPath());

            String itemType = itemCfg.getString("type", "STATIC");

            List<Integer> itemSlots = new ArrayList<>();
            if (itemCfg.isInt("slot")) {
                itemSlots.add(itemCfg.getInt("slot"));
            } else if (itemCfg.isList("slots")) {
                itemSlots.addAll(itemCfg.getIntegerList("slots"));
            }

            if (itemSlots.isEmpty()) {
                plugin.getLogger().warning("[JobsMenu] No slot(s) defined for item '" + key + "'. Skipping.");
                continue;
            }

            for (int slot : itemSlots) {
                if (slot < 0 || slot >= size) {
                    plugin.getLogger().warning("[JobsMenu] Invalid slot " + slot + " for item '" + key + "'. Max size: " + (size - 1) + ". Skipping this slot.");
                    continue;
                }
                plugin.getLogger().fine("[JobsMenu] Setting item for key '" + key + "' in slot " + slot + " with type " + itemType);

                try { // Try-catch autour de la création de chaque item
                    switch (itemType.toUpperCase()) {
                        case "DAILY_JOB_1":
                        case "DAILY_JOB_2":
                        case "DAILY_JOB_3":
                        case "DAILY_JOB_4":
                        case "DAILY_JOB_5":
                        case "DAILY_JOB_6":
                            int jobIndex = Integer.parseInt(itemType.substring(itemType.length() - 1)) - 1;
                            if (plugin.getJobManager().isPerPlayerDraw()) {
                                inventory.setItem(slot, createJobQuestsItem(player, playerData, jobIndex, itemCfg, globalPlaceholders));
                                break;
                            }
                            List<String> dailyJobIds = plugin.getJobManager().getCurrentDailyJobTemplateIds();
                            if (jobIndex < dailyJobIds.size() && dailyJobIds.get(jobIndex) != null) {
                                // La quête du joueur dans cette case : celle de la rotation ou sa quête de remplacement
                                Optional<DailyJob> dailyJobOpt = plugin.getJobManager().dailyJobForSlot(playerData, jobIndex);
                                Optional<JobTemplate> templateOpt = dailyJobOpt
                                    .flatMap(job -> plugin.getJobManager().getJobTemplate(job.getTemplate().getId()));

                                if (templateOpt.isPresent() && dailyJobOpt.isPresent()) {
                                    inventory.setItem(slot, createDailyJobItem(player, templateOpt.get(), dailyJobOpt.get(), itemCfg, globalPlaceholders));
                                } else {
                                    inventory.setItem(slot, createPlaceholderItem(player, itemCfg.getConfigurationSection("placeholder_config"), "menu.placeholder_job_empty", globalPlaceholders));
                                }
                            } else {
                                inventory.setItem(slot, createPlaceholderItem(player, itemCfg.getConfigurationSection("placeholder_config"), "menu.placeholder_job_unavailable", globalPlaceholders));
                            }
                            break;

                        case "JOB_TYPE_BUCHERON":
                        case "JOB_TYPE_MINEUR":
                        case "JOB_TYPE_AGRICULTEUR":
                        case "JOB_TYPE_CHASSEUR":
                        case "JOB_TYPE_ARTISAN":
                        case "JOB_TYPE_PECHEUR":
                            JobType jobTypeEnum = JobType.fromString(itemType.substring("JOB_TYPE_".length())).orElse(null);
                            if (jobTypeEnum != null) {
                                inventory.setItem(slot, createJobTypeItem(player, playerData, jobTypeEnum, itemCfg, globalPlaceholders));
                            } else {
                                plugin.getLogger().warning("[JobsMenu] Invalid JobType enum for item type: " + itemType);
                                inventory.setItem(slot, createPlaceholderItem(player, itemCfg, "menu.placeholder_job_invalid", globalPlaceholders));
                            }
                            break;

                        case "INFO_ITEM":
                            inventory.setItem(slot, plugin.getMenuManager().buildItemFromConfig(itemCfg, player, globalPlaceholders));
                            break;

                        case "FILLER": // Explicitement gérer FILLER comme STATIC
                        case "STATIC":
                        default:
                            inventory.setItem(slot, plugin.getMenuManager().buildItemFromConfig(itemCfg, player, globalPlaceholders));
                            break;
                    }
                } catch (Exception e) {
                    plugin.getLogger().log(Level.SEVERE, "[JobsMenu] EXCEPTION while creating/setting item for key '" + key + "' in slot " + slot, e);
                }
            }
        }
        plugin.getLogger().fine("[JobsMenu] Finished populating items for " + player.getName());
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
        if (mat == Material.PLAYER_HEAD && placeholderSpecificConfig != null) {
            if (Objects.equals(placeholderSpecificConfig.getString("skull_owner_name"), "%player_name%") && player != null) {
                builder.setSkullOwner(player.getUniqueId());
            } else if (placeholderSpecificConfig.contains("skull_texture")) {
                builder.setSkullTexture(placeholderSpecificConfig.getString("skull_texture"));
            }
        }
        return builder.build();
    }

    private ItemStack createDailyJobItem(Player player, JobTemplate template, DailyJob dailyJob,
                                         ConfigurationSection itemConfig, Map<String, String> globalPlaceholders) {
        Map<String, String> placeholders = new HashMap<>(globalPlaceholders);
        placeholders.put("%job_name%", template.getDisplayName());
        placeholders.put("%job_type_name%", template.getJobType().getDisplayName());
        placeholders.put("%job_exp_reward%", String.valueOf(dailyJob.getRewardExp()));
        placeholders.put("%tier_multiplier%", formatMultiplier(dailyJob.getScale()));
        placeholders.put("%tier_level%", String.valueOf(plugin.getJobManager().tierLevel(dailyJob.getScale())));
        placeholders.put("%job_points_reward%", String.valueOf(template.getRewardJobPoints()));

        ItemBuilder itemBuilder = new ItemBuilder(plugin.getMenuManager().buildItemFromConfig(itemConfig, player, placeholders));

        List<String> baseLoreFromConfig = itemConfig.getStringList("lore");
        List<String> finalLore = new ArrayList<>();

        for (String line : baseLoreFromConfig) {
            finalLore.add(plugin.getMenuManager().applyPlaceholders(line, player, placeholders));
        }

        if (!finalLore.isEmpty() && !finalLore.get(finalLore.size() - 1).trim().isEmpty()) {
            finalLore.add(plugin.getMenuManager().applyPlaceholders("", player, placeholders)); // Ligne vide via apply pour colorisation
        }

        String objectivesHeader = itemConfig.getString("objectives_lore_header"); // Pas de fallback ici, si null, pas d'header
        if (objectivesHeader != null && !objectivesHeader.isEmpty()) {
            finalLore.add(plugin.getMenuManager().applyPlaceholders(objectivesHeader, player, placeholders));
        }

        for (org.Cry_Legende.sHJobs.jobs.JobObjective obj : template.getObjectives()) {
            int progress = dailyJob.getProgress(obj.getId());
            int total = dailyJob.getRequired(obj);
            String statusColor = plugin.getMessages().getRawMessage(progress >= total ? "jobs.objective_color_done" : "jobs.objective_color_in_progress");

            String objectiveLineFormat = itemConfig.getString("objective_line_format", "&7- %obj_display_name% &f(%obj_progress%/%obj_total%)");

            Map<String, String> objectivePlaceholders = new HashMap<>(placeholders);
            objectivePlaceholders.put("%obj_display_name%", obj.getObjectiveDisplayName());
            objectivePlaceholders.put("%obj_progress%", statusColor + progress);
            objectivePlaceholders.put("%obj_total%", String.valueOf(total));

            finalLore.add(plugin.getMenuManager().applyPlaceholders(objectiveLineFormat, player, objectivePlaceholders));
        }

        if (!template.getObjectives().isEmpty() && (finalLore.isEmpty() || !finalLore.get(finalLore.size() - 1).trim().isEmpty())) {
            finalLore.add(plugin.getMenuManager().applyPlaceholders("", player, placeholders));
        }

        List<String> rewardsLore = itemConfig.getStringList("rewards_lore");
        if (!rewardsLore.isEmpty()) {
            for (String rewardLine : rewardsLore) {
                finalLore.add(plugin.getMenuManager().applyPlaceholders(rewardLine, player, placeholders));
            }
        }

        // Palier (main_jobs_menu.daily_job_tier_lore), seulement quand la quête est multipliée
        if (dailyJob.getScale() != 1.0) {
            ConfigurationSection menuSection = plugin.getMenuConfig().getMenuConfiguration("main_jobs_menu");
            List<String> tierLore = menuSection != null ? menuSection.getStringList("daily_job_tier_lore") : List.of();
            for (String tierLine : tierLore) {
                finalLore.add(plugin.getMenuManager().applyPlaceholders(tierLine, player, placeholders));
            }
        }

        itemBuilder.setLore(finalLore);

        if (dailyJob.isCompleted()) {
            String completedNameFormat = itemConfig.getString("completed_name_format", "&a✔ %job_name% (Terminé)");
            itemBuilder.setName(plugin.getMenuManager().applyPlaceholders(completedNameFormat.replace("%job_name%", template.getDisplayName()), player, globalPlaceholders));

            List<String> completedLoreAdd = itemConfig.getStringList("completed_lore_add");
            if (!completedLoreAdd.isEmpty()) {
                completedLoreAdd.forEach(line -> itemBuilder.addLoreLine(plugin.getMenuManager().applyPlaceholders(line, player, globalPlaceholders)));
            }
            if (itemConfig.getBoolean("completed_glowing", true)) {
                itemBuilder.setGlowing(true);
            }
        }

        return itemBuilder.build();
    }

    /** Textes de main_jobs_menu.quest_item (tirage par joueur), avec le texte du jar si la clé manque. */
    private String questText(String key, String fallback) {
        ConfigurationSection menuSection = plugin.getMenuConfig().getMenuConfiguration("main_jobs_menu");
        String value = menuSection != null ? menuSection.getString("quest_item." + key) : null;
        return value != null ? value : fallback;
    }

    private List<String> questLines(String key, List<String> fallback) {
        ConfigurationSection menuSection = plugin.getMenuConfig().getMenuConfiguration("main_jobs_menu");
        if (menuSection != null && menuSection.isList("quest_item." + key)) {
            return menuSection.getStringList("quest_item." + key);
        }
        return fallback;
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
        JobType[] types = JobType.values();
        if (jobIndex < 0 || jobIndex >= types.length) {
            return createPlaceholderItem(player, itemConfig.getConfigurationSection("placeholder_config"), "menu.placeholder_job_unavailable", globalPlaceholders);
        }
        JobType type = types[jobIndex];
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
        addLines(lore, player, questLines("lore_top", List.of("", "&8&l« &8ᴍᴇᴛɪᴇʀ %job_type_name% &8&l»", "")), placeholders);
        // Les lignes de niveau suivent le nom du métier sans ligne vide : la fiche doit tenir à l'écran
        if (!lore.isEmpty() && lore.get(lore.size() - 1).replaceAll("§.", "").isBlank()) {
            lore.remove(lore.size() - 1);
        }
        addLevelLines(lore, player, playerData, type, quests, placeholders);
        // Métier de la semaine : étoile devant le nom, reflet sur l'icône, ligne et points multipliés
        org.Cry_Legende.sHJobs.jobs.FeaturedJob featured = plugin.getJobManager().getFeaturedJob();
        java.time.Instant now = java.time.Instant.now();
        boolean isFeatured = featured.at(now) == type;
        String prefix = isFeatured ? questText("featured_name_prefix", "&6★ ") : "";

        if (!allDone) {
            DailyJob quest = quests.get(currentIndex);
            JobTemplate template = quest.getTemplate();
            placeholders.put("%number%", String.valueOf(currentIndex + 1));
            placeholders.put("%job_name%", template.getDisplayName());
            placeholders.put("%job_exp_reward%", String.valueOf(quest.getRewardExp()));
            placeholders.put("%job_points_reward%", String.valueOf(featured.points(type, template.getRewardJobPoints(), now)));
            placeholders.put("%tier_multiplier%", formatMultiplier(quest.getScale()));
            placeholders.put("%tier_level%", String.valueOf(plugin.getJobManager().tierLevel(quest.getScale())));
            itemBuilder.setName(plugin.getMenuManager().applyPlaceholders(
                prefix + questText("name", "&6&l%job_name% &8(&e%number%&7/&e%total%&8)"), player, placeholders));

            addLine(lore, player, questText("objectives_header", "&7&l« &f&lObjectifs &8&l»"), placeholders);
            String objectiveLine = questText("objective_line", "&8&l ▪ &7%obj_display_name% &8&l» %obj_progress%&7/&f%obj_total%");
            for (org.Cry_Legende.sHJobs.jobs.JobObjective obj : template.getObjectives()) {
                int progress = quest.getProgress(obj.getId());
                int total = quest.getRequired(obj);
                Map<String, String> o = new HashMap<>(placeholders);
                o.put("%obj_display_name%", obj.getObjectiveDisplayName());
                o.put("%obj_progress%", plugin.getMessages().getRawMessage(progress >= total
                    ? "jobs.objective_color_done" : "jobs.objective_color_in_progress") + progress);
                o.put("%obj_total%", String.valueOf(total));
                addLine(lore, player, objectiveLine, o);
            }
            List<String> sources = plugin.getQuestSources().of(template.getObjectives());
            for (int i = 0; i < sources.size(); i++) {
                Map<String, String> s = new HashMap<>(placeholders);
                s.put("%source%", sources.get(i));
                addLine(lore, player, i == 0 ? questText("source_first", "&8&l ▪ &7Où &8&l» &f%source%")
                    : questText("source_next", "&8        &f%source%"), s);
            }
            addLine(lore, player, "", placeholders);
            addLine(lore, player, questText("rewards_header", "&7&l« &a&lRécompenses &8&l»"), placeholders);
            addLines(lore, player, questLines("reward_lines",
                List.of("&8&l ▪ &e+%job_exp_reward% XP de métier", "&8&l ▪ &6+%job_points_reward% JobsPoints")), placeholders);
            if (quest.getScale() != 1.0) {
                addLine(lore, player, questText("tier_line", "&8&l ▪ &7Bonus de palier &e×%tier_multiplier% &8(niveau %tier_level% et plus)"), placeholders);
            }
            if (isFeatured) {
                addFeaturedLine(lore, player, featured, placeholders);
            }
            addLine(lore, player, "", placeholders);
        } else {
            itemBuilder.setName(plugin.getMenuManager().applyPlaceholders(
                prefix + questText("name_all_done", "&a&l✔ %job_type_name% &2(Terminé)"), player, placeholders));
        }
        if (isFeatured && allDone) {
            addFeaturedLine(lore, player, featured, placeholders);
            addLine(lore, player, "", placeholders);
        }

        addLine(lore, player, questText("quests_header", "&7&l« &f&lQuêtes du jour &8&l»"), placeholders);
        for (int i = 0; i < quests.size(); i++) {
            Map<String, String> q = new HashMap<>(placeholders);
            q.put("%number%", String.valueOf(i + 1));
            String line;
            if (quests.get(i).isCompleted()) {
                line = questText("quest_done", "&8&l ▪ &7Quête %number% &8&l» &aTerminée &2✔");
            } else if (i == currentIndex) {
                q.put("%percent%", String.valueOf(percentOf(quests.get(i))));
                line = questText("quest_current", "&8&l ▪ &7Quête %number% &8&l» &eEn cours &8(%percent% %)");
            } else {
                line = questText("quest_locked", "&8&l ▪ &7Quête %number% &8&l» &cVerrouillée &4✘");
            }
            addLine(lore, player, line, q);
        }
        int changesAllowed = plugin.getJobManager().getQuestChangesPerJob();
        int changesLeft = Math.max(0, changesAllowed - org.Cry_Legende.sHJobs.jobs.JobManager.changesUsed(quests));
        if (changesAllowed > 0 && !allDone) {
            addLine(lore, player, changesLeft > 0
                ? questText("change_available", "&8&l ▪ &7Changement du jour &8&l» &aDisponible &2✔")
                : questText("change_used", "&8&l ▪ &7Changement du jour &8&l» &cUtilisé &4✘"), placeholders);
        }
        addLine(lore, player, "", placeholders);
        if (allDone) {
            addLines(lore, player, questLines("footer_all_done", List.of("&8&o(( Nouvelles quêtes demain. ))")), placeholders);
        } else if (changesAllowed > 0 && changesLeft > 0) {
            boolean started = !quests.get(currentIndex).isUntouched();
            addLines(lore, player, started
                ? questLines("footer_change_started", List.of("&7&o(( &e&oCliquez pour changer cette quête &7&o))", "&8&o(la progression faite sera perdue)"))
                : questLines("footer_change", List.of("&7&o(( &e&oCliquez pour changer cette quête &7&o))")), placeholders);
        } else {
            addLines(lore, player, questLines("footer_no_change", List.of("&8&o(( Une quête changée par jour et par métier. ))")), placeholders);
        }
        itemBuilder.setLore(lore);
        if (isFeatured || (allDone && itemConfig.getBoolean("completed_glowing", true))) {
            itemBuilder.setGlowing(true);
        }
        return itemBuilder.build();
    }

    private void addFeaturedLine(List<String> lore, Player player, org.Cry_Legende.sHJobs.jobs.FeaturedJob featured,
                                 Map<String, String> placeholders) {
        Map<String, String> f = new HashMap<>(placeholders);
        f.put("%multiplier%", formatMultiplier(featured.multiplier()));
        addLine(lore, player, questText("featured_line", "&8&l ▪ &6★ Cette semaine &8&l» &6JobsPoints ×%multiplier%"), f);
    }

    /** Niveau dans le métier, quêtes à finir avant le suivant et ce que débloque le prochain niveau utile. */
    private void addLevelLines(List<String> lore, Player player, PlayerData playerData, JobType type,
                               List<DailyJob> quests, Map<String, String> placeholders) {
        int level = playerData.getLevel(type);
        Map<String, String> p = new HashMap<>(placeholders);
        p.put("%level%", String.valueOf(level));
        if (level >= type.getMaxLevel()) {
            addLine(lore, player, questText("level_max", "&8&l ▪ &7Niveau &e%level% &8&l» &aMaximum atteint"), p);
            addLine(lore, player, "", placeholders);
            return;
        }
        List<Long> today = new ArrayList<>();
        for (DailyJob job : quests) {
            if (!job.isCompleted()) today.add(job.getRewardExp());
        }
        // XP d'une quête de plus : celle d'une quête d'aujourd'hui sans son palier, au palier du niveau actuel
        long usual = Math.round(quests.get(quests.size() - 1).getTemplate().getRewardJobExp()
            * plugin.getJobManager().tierMultiplier(type, level));
        long missing = type.getExpForLevel(level + 1) - playerData.getCurrentLevelProgressExp(type);
        long count = org.Cry_Legende.sHJobs.jobs.NextLevel.quests(missing, today, usual);
        if (count >= 0) {
            count = Math.max(1, count);
            p.put("%next%", String.valueOf(level + 1));
            p.put("%quests%", String.valueOf(count));
            addLine(lore, player, count == 1
                ? questText("level_line_one", "&8&l ▪ &7Niveau &e%level% &8&l» &7niveau &e%next% &7dans &e1 quête")
                : questText("level_line", "&8&l ▪ &7Niveau &e%level% &8&l» &7niveau &e%next% &7dans &e%quests% quêtes"), p);
        }
        ConfigurationSection menuSection = plugin.getMenuConfig().getMenuConfiguration("main_jobs_menu");
        int shown = Math.max(0, menuSection == null ? 1 : menuSection.getInt("quest_item.unlocks_shown", 1));
        for (int next = level + 1; next <= Math.min(type.getMaxLevel(), level + 200) && shown > 0; next++) {
            List<String> unlocks = unlocksAt(type, next);
            if (unlocks.isEmpty()) continue;
            for (int i = 0; i < Math.min(shown, unlocks.size()); i++) {
                Map<String, String> u = new HashMap<>(p);
                u.put("%unlock_level%", String.valueOf(next));
                u.put("%unlock%", unlocks.get(i));
                String line = i == 0 ? questText("unlock_first", "&8&l ▪ &7Au niveau &e%unlock_level% &8&l» &f%unlock%")
                    : questText("unlock_next", "&8        &f%unlock%");
                // Le reste est compté au bout de la dernière ligne nommée, sans ligne de plus
                if (i == shown - 1 && unlocks.size() > shown) {
                    u.put("%count%", String.valueOf(unlocks.size() - shown));
                    line += questText("unlock_more", " &8(+%count%)");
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
        String own = "%shjobs_player_level_" + type.name().toLowerCase(java.util.Locale.ROOT) + "% >= " + level;
        List<JobTemplate> opened = plugin.getJobManager().getAllJobTemplates().stream()
            .filter(t -> t.getJobType() == type && t.getRequirement().map(r -> r.getCondition().equals(own)).orElse(false))
            .toList();
        if (opened.size() == 1) {
            unlocks.add(questText("unlock_quest", "Quête %quest%")
                .replace("%quest%", plugin.getConfigManager().plainText(opened.get(0).getDisplayName())));
        } else if (opened.size() > 1) {
            unlocks.add(questText("unlock_full_quests", "Quêtes complètes"));
        }
        double multiplier = plugin.getJobManager().tierMultiplier(type, level);
        if (multiplier != plugin.getJobManager().tierMultiplier(type, level - 1)) {
            unlocks.add(questText("unlock_tier", "Quêtes ×%multiplier%, plus d'XP").replace("%multiplier%", formatMultiplier(multiplier)));
        }
        Map<String, Integer> articles = new java.util.LinkedHashMap<>();
        plugin.getShopManager().getAllShopItemTemplates().stream()
            .filter(item -> item.getRequiredJobType().orElse(null) == type && item.getRequiredJobLevel() == level)
            .sorted(java.util.Comparator.comparing(org.Cry_Legende.sHJobs.shop.ShopItem::getId))
            .forEach(item -> articles.merge(plugin.getConfigManager().plainText(item.getDisplayName()), 1, Integer::sum));
        articles.forEach((name, count) -> unlocks.add(count > 1 ? name + " (" + count + ")" : name));
        if (!plugin.getJobManager().levelRewardsCrossed(type, level - 1, level).isEmpty()) {
            unlocks.add(questText("unlock_reward", "Un bonus d'île de Jake"));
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

    /** Clic sur l'item d'un métier (tirage par joueur) : change sa quête en cours. */
    private void handleQuestChange(Player player, int jobIndex) {
        JobType[] types = JobType.values();
        if (jobIndex < 0 || jobIndex >= types.length || plugin.getQuestChanges() == null) {
            return;
        }
        plugin.getQuestChanges().click(player, types[jobIndex]);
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

        ItemBuilder itemBuilder = new ItemBuilder(jobType.getIcon()); // Icône du JobType
        // Nom : celui de itemConfig, sinon celui de JobType
        itemBuilder.setName(plugin.getMenuManager().applyPlaceholders(itemConfig.getString("name", jobType.getDisplayName()), player, placeholders));

        placeholders.put("%job_type_name%", jobType.getDisplayName());
        placeholders.put("%job_level%", String.valueOf(playerData.getLevel(jobType)));
        placeholders.put("%job_exp%", String.valueOf(playerData.getExperience(jobType)));

        long currentExpInLevel = playerData.getCurrentLevelProgressExp(jobType);
        long expForNextLevel = jobType.getExpForLevel(playerData.getLevel(jobType) + 1);

        if (playerData.getLevel(jobType) >= jobType.getMaxLevel()) {
            placeholders.put("%job_exp_progress%", plugin.getMessages().getMessage("jobs.exp_max_level", false));
            placeholders.put("%job_exp_bar%", plugin.getMessages().getMessage("jobs.exp_bar_full", false));
            placeholders.put("%job_exp_percentage%", "100");
        } else {
            placeholders.put("%job_exp_progress%", currentExpInLevel + "/" + expForNextLevel);
            double percentage = (expForNextLevel > 0 && currentExpInLevel >= 0) ? ((double) currentExpInLevel / expForNextLevel) * 100 : 0;
            placeholders.put("%job_exp_percentage%", String.format("%.1f", percentage));
            placeholders.put("%job_exp_bar%", plugin.getMessages().generateProgressBar(currentExpInLevel, expForNextLevel, 20));
        }

        List<String> lore = itemConfig.getStringList("lore");
        if (!lore.isEmpty()) {
            itemBuilder.setLore(lore.stream()
                .map(line -> plugin.getMenuManager().applyPlaceholders(line, player, placeholders))
                .collect(Collectors.toList()));
        }
        if (itemConfig.contains("custom_model_data")) {
            itemBuilder.setCustomModelData(itemConfig.getInt("custom_model_data"));
        }
        if (itemConfig.getBoolean("glowing", false)) {
            itemBuilder.setGlowing(true);
        }
        return itemBuilder.build();
    }

    public void handleClick(Player player, int slot, ItemStack clickedItem, ClickType clickType) {
        plugin.getLogger().fine("[JobsMenu] handleClick for " + player.getName() + ", slot: " + slot + ", item: " + (clickedItem != null ? clickedItem.getType() : "null"));
        ConfigurationSection menuConfig = plugin.getMenuConfig().getMenuConfiguration("main_jobs_menu");
        if (menuConfig == null) return;
        ConfigurationSection itemsSection = menuConfig.getConfigurationSection("items");
        if (itemsSection == null) return;

        for (String key : itemsSection.getKeys(false)) {
            ConfigurationSection itemCfg = itemsSection.getConfigurationSection(key);
            if (itemCfg == null) continue;

            boolean slotMatch = false;
            if (itemCfg.isInt("slot") && itemCfg.getInt("slot") == slot) {
                slotMatch = true;
            } else if (itemCfg.isList("slots") && itemCfg.getIntegerList("slots").contains(slot)) {
                slotMatch = true;
            }

            if (slotMatch) {
                plugin.getLogger().fine("[JobsMenu] Matched item config key: " + key + " for slot " + slot);
                String itemType = itemCfg.getString("type", "STATIC").toUpperCase(java.util.Locale.ROOT);
                if (itemType.startsWith("DAILY_JOB_") && plugin.getJobManager().isPerPlayerDraw()) {
                    try {
                        if (clickType.isLeftClick() || clickType.isRightClick()) {
                            handleQuestChange(player, Integer.parseInt(itemType.substring("DAILY_JOB_".length())) - 1);
                        }
                    } catch (NumberFormatException ignored) {
                        // type mal écrit : rien à faire
                    }
                    return;
                }
                List<String> actions = itemCfg.getStringList("actions." + clickType.name().toLowerCase());
                if (actions.isEmpty() && (clickType.isLeftClick() || clickType.isRightClick())) {
                    actions = itemCfg.getStringList("actions.any_click");
                }
                if (actions.isEmpty()) { // Fallback pour "click" si les autres sont vides
                    actions = itemCfg.getStringList("actions.click");
                }

                if (!actions.isEmpty()) {
                    plugin.getLogger().fine("[JobsMenu] Executing actions for key " + key + ": " + String.join(", ", actions));
                    for (String actionString : actions) {
                        executeAction(player, actionString);
                    }
                } else {
                    plugin.getLogger().fine("[JobsMenu] No actions defined for key " + key + " and click type " + clickType.name());
                }
                return;
            }
        }
        plugin.getLogger().fine("[JobsMenu] No item configuration matched slot " + slot + " for click handling.");
    }

    private void executeAction(Player player, String actionString) {
        if (actionString == null || actionString.isEmpty()) return;
        plugin.getLogger().fine("[JobsMenu] executeAction: " + actionString);
        String action = plugin.getMenuManager().applyPlaceholders(actionString, player, null); // Appliquer PAPI ici aussi

        if (action.startsWith("[close]")) {
            player.closeInventory();
        } else if (action.startsWith("[command]")) {
            String cmd = action.substring("[command]".length()).trim();
            plugin.getLogger().fine("[JobsMenu] Player " + player.getName() + " executing command from menu: " + cmd);
            player.performCommand(cmd);
        } else if (action.startsWith("[consolecommand]")) {
            String cmd = action.substring("[consolecommand]".length()).trim();
            plugin.getLogger().fine("[JobsMenu] Console executing command from menu (triggered by " + player.getName() + "): " + cmd);
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
        } else if (action.startsWith("[message]")) {
            String msg = action.substring("[message]".length()).trim();
            player.sendMessage(msg); // Déjà colorisé et processé par applyPlaceholders
        } else if (action.startsWith("[openmenu]")) {
            String menuToOpen = action.substring("[openmenu]".length()).trim();
            plugin.getLogger().fine("[JobsMenu] Player " + player.getName() + " opening menu from menu: " + menuToOpen);
            if (menuToOpen.equalsIgnoreCase("shop_menu")) {
                plugin.getMenuManager().openShopMenu(player);
            } else if (menuToOpen.equalsIgnoreCase("main_jobs_menu")) { // Pourrait être un bouton refresh/home
                plugin.getMenuManager().openJobsMenu(player);
            } else {
                plugin.getLogger().warning("[JobsMenu] Unknown menu to open: " + menuToOpen);
            }
        } else if (action.startsWith("[sound]")) {
            try {
                // ancien nom ou clé du son, puis volume et hauteur éventuels
                SoundUtil.Spec spec = SoundUtil.parse(action.substring("[sound]".length()));
                if (spec == null) {
                    plugin.getLogger().warning("[JobsMenu] Invalid sound action format: " + action + " Error: unknown sound");
                } else {
                    player.playSound(player.getLocation(), spec.sound(), spec.volume(), spec.pitch());
                }
            } catch (Exception e) {
                plugin.getLogger().warning("[JobsMenu] Invalid sound action format: " + action + " Error: " + e.getMessage());
            }
        } else {
            plugin.getLogger().warning("[JobsMenu] Unknown action string: " + action);
        }
    }

    public void updateCountdownItem(Player player) {
        if (inventory == null) return; // Sécurité
        ConfigurationSection menuConfig = plugin.getMenuConfig().getMenuConfiguration("main_jobs_menu");
        if (menuConfig == null) return;
        ConfigurationSection itemsSection = menuConfig.getConfigurationSection("items");
        if (itemsSection == null) return;

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("%time_until_reset%", TimeUtil.formatDuration(plugin.getConfigManager().getDailyResetTime()));
        PlayerData pData = plugin.getPlayerCache().getPlayerData(player.getUniqueId());
        if (pData != null) {
            placeholders.put("%shjobs_player_points%", String.valueOf(pData.getJobPoints()));
        } else {
            placeholders.put("%shjobs_player_points%", plugin.getMessages().getRawMessage("menu.points_unavailable"));
        }

        for (String key : itemsSection.getKeys(false)) {
            ConfigurationSection itemCfg = itemsSection.getConfigurationSection(key);
            if (itemCfg != null && "INFO_ITEM".equalsIgnoreCase(itemCfg.getString("type")) && itemCfg.isInt("slot")) {
                int slot = itemCfg.getInt("slot");
                if (slot >= 0 && slot < inventory.getSize()) {
                    ItemStack currentItem = inventory.getItem(slot);
                    ItemStack updatedItem = plugin.getMenuManager().buildItemFromConfig(itemCfg, player, placeholders);
                    if (currentItem == null ||
                        !Objects.equals(currentItem.getType(), updatedItem.getType()) ||
                        (currentItem.hasItemMeta() != updatedItem.hasItemMeta()) || // Vérifier si l'un a meta et pas l'autre
                        (currentItem.hasItemMeta() && updatedItem.hasItemMeta() && (
                            !Objects.equals(currentItem.getItemMeta().getDisplayName(), updatedItem.getItemMeta().getDisplayName()) ||
                                !Objects.equals(currentItem.getItemMeta().getLore(), updatedItem.getItemMeta().getLore())
                        ))
                    ) {
                        inventory.setItem(slot, updatedItem);
                    }
                    return; // Supposons un seul INFO_ITEM
                }
            }
        }
    }
}
