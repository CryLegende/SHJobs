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

    /** Textes de main_jobs_menu.daily_quests (tirage par joueur), avec le texte du jar si la clé manque. */
    private String questText(String key, String fallback) {
        ConfigurationSection menuSection = plugin.getMenuConfig().getMenuConfiguration("main_jobs_menu");
        String value = menuSection != null ? menuSection.getString("daily_quests." + key) : null;
        return value != null ? value : fallback;
    }

    private List<String> questLines(String key, List<String> fallback) {
        ConfigurationSection menuSection = plugin.getMenuConfig().getMenuConfiguration("main_jobs_menu");
        if (menuSection != null && menuSection.isList("daily_quests." + key)) {
            return menuSection.getStringList("daily_quests." + key);
        }
        return fallback;
    }

    /** Clic qui change la quête n° position du métier (0 clic gauche, 1 clic droit, 2 Shift + clic). */
    static int positionOfClick(ClickType clickType) {
        if (clickType.isShiftClick()) return 2;
        if (clickType == ClickType.LEFT) return 0;
        if (clickType == ClickType.RIGHT) return 1;
        return -1;
    }

    /**
     * Tirage par joueur : un seul item par métier, ses quêtes du jour dans le lore (objectifs, gains, palier), puis
     * comment en changer une. Le matériau et les lignes du haut viennent de daily_job_N, les textes des quêtes de
     * main_jobs_menu.daily_quests.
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
        int done = (int) quests.stream().filter(DailyJob::isCompleted).count();
        Map<String, String> placeholders = new HashMap<>(globalPlaceholders);
        placeholders.put("%job_type_name%", type.getDisplayName());
        placeholders.put("%done%", String.valueOf(done));
        placeholders.put("%total%", String.valueOf(quests.size()));
        placeholders.put("%job_name%", type.getDisplayName());

        ItemBuilder itemBuilder = new ItemBuilder(plugin.getMenuManager().buildItemFromConfig(itemConfig, player, placeholders));
        boolean allDone = done == quests.size();
        itemBuilder.setName(plugin.getMenuManager().applyPlaceholders(allDone
            ? questText("name_all_done", "&a&l✔ %job_type_name% &8(&a%done%&7/&a%total%&8)")
            : questText("name", "&6&l%job_type_name% &8(&e%done%&7/&e%total%&8)"), player, placeholders));

        List<String> lore = new ArrayList<>();
        for (String line : questLines("header", List.of("", "&8&l« &7Quêtes du jour &8&l»", ""))) {
            lore.add(plugin.getMenuManager().applyPlaceholders(line, player, placeholders));
        }
        int changesAllowed = plugin.getJobManager().getQuestChangesPerJob();
        int changesLeft = Math.max(0, changesAllowed - org.Cry_Legende.sHJobs.jobs.JobManager.changesUsed(quests));
        List<String> clickNames = questLines("clicks", List.of("Clic gauche", "Clic droit", "Shift + clic"));
        String objectiveLine = questText("objective_line", "&8  • &7%obj_display_name%: %obj_progress%&7/&f%obj_total%");
        for (int i = 0; i < quests.size(); i++) {
            DailyJob quest = quests.get(i);
            JobTemplate template = quest.getTemplate();
            Map<String, String> q = new HashMap<>(placeholders);
            q.put("%number%", String.valueOf(i + 1));
            q.put("%job_name%", template.getDisplayName());
            q.put("%job_exp_reward%", String.valueOf(quest.getRewardExp()));
            q.put("%job_points_reward%", String.valueOf(template.getRewardJobPoints()));
            q.put("%tier_multiplier%", formatMultiplier(quest.getScale()));
            q.put("%tier_level%", String.valueOf(plugin.getJobManager().tierLevel(quest.getScale())));
            if (i > 0) {
                lore.add(plugin.getMenuManager().applyPlaceholders("", player, q));
            }
            lore.add(plugin.getMenuManager().applyPlaceholders(quest.isCompleted()
                ? questText("quest_title_done", "&a✔ &a%job_name% &8(terminée)")
                : questText("quest_title", "&f%number%. &e%job_name%"), player, q));
            if (!quest.isCompleted()) {
                for (org.Cry_Legende.sHJobs.jobs.JobObjective obj : template.getObjectives()) {
                    int progress = quest.getProgress(obj.getId());
                    int total = quest.getRequired(obj);
                    Map<String, String> o = new HashMap<>(q);
                    o.put("%obj_display_name%", obj.getObjectiveDisplayName());
                    o.put("%obj_progress%", plugin.getMessages().getRawMessage(progress >= total
                        ? "jobs.objective_color_done" : "jobs.objective_color_in_progress") + progress);
                    o.put("%obj_total%", String.valueOf(total));
                    lore.add(plugin.getMenuManager().applyPlaceholders(objectiveLine, player, o));
                }
                lore.add(plugin.getMenuManager().applyPlaceholders(
                    questText("reward_line", "&8  » &e+%job_exp_reward% XP &8· &6+%job_points_reward% JobsPoints"), player, q));
                if (quest.getScale() != 1.0) {
                    lore.add(plugin.getMenuManager().applyPlaceholders(
                        questText("tier_line", "&8  » &7Palier &e×%tier_multiplier% &7dès le niveau &e%tier_level%"), player, q));
                }
                if (changesLeft > 0 && quest.isUntouched() && i < clickNames.size() && i < 3) {
                    q.put("%click%", clickNames.get(i));
                    lore.add(plugin.getMenuManager().applyPlaceholders(
                        questText("change_hint", "&8  » &7%click% &8: &7en changer"), player, q));
                }
            }
        }
        if (changesAllowed > 0 && !allDone) {
            placeholders.put("%changes_left%", String.valueOf(changesLeft));
            lore.add(plugin.getMenuManager().applyPlaceholders("", player, placeholders));
            for (String line : changesLeft > 0
                ? questLines("footer_changes_left", List.of("&7Une quête pas commencée peut être changée", "&7une fois par jour dans ce métier."))
                : questLines("footer_no_change_left", List.of("&7Changement du jour déjà fait dans ce métier."))) {
                lore.add(plugin.getMenuManager().applyPlaceholders(line, player, placeholders));
            }
        }
        itemBuilder.setLore(lore);
        if (allDone && itemConfig.getBoolean("completed_glowing", true)) {
            itemBuilder.setGlowing(true);
        }
        return itemBuilder.build();
    }

    /** Clic sur l'item d'un métier (tirage par joueur) : change la quête désignée par le clic. */
    private void handleQuestChange(Player player, int jobIndex, ClickType clickType) {
        PlayerData playerData = plugin.getPlayerCache().getPlayerData(player.getUniqueId());
        JobType[] types = JobType.values();
        int position = positionOfClick(clickType);
        if (playerData == null || jobIndex < 0 || jobIndex >= types.length || position < 0) {
            return;
        }
        org.Cry_Legende.sHJobs.jobs.JobManager.Change change = plugin.getJobManager().changeQuest(playerData, types[jobIndex], position);
        String key = switch (change.result()) {
            case CHANGED -> "jobs.quest_changed";
            case STARTED -> "jobs.quest_change_started";
            case NO_CHANGE_LEFT -> "jobs.quest_change_none_left";
            case NOTHING_ELSE -> "jobs.quest_change_nothing_else";
            case DISABLED, NO_QUEST -> null;
        };
        if (key == null) {
            return;
        }
        if (change.result() == org.Cry_Legende.sHJobs.jobs.JobManager.ChangeResult.CHANGED) {
            playerData.markDirty();
            plugin.getPlayerCache().saveSoon(player.getUniqueId());
            plugin.getMessages().sendPlayerMessage(player, key,
                "%job_type%", plugin.getConfigManager().plainText(types[jobIndex].getDisplayName()),
                "%old%", plugin.getConfigManager().plainText(change.before().getTemplate().getDisplayName()),
                "%new%", plugin.getConfigManager().plainText(change.after().getTemplate().getDisplayName()));
            plugin.getConfigManager().playSound(player, "quest_change_sound", "ITEM_BOOK_PAGE_TURN:0.8:1.0");
            plugin.getMenuManager().openJobsMenu(player);
        } else {
            plugin.getMessages().sendPlayerMessage(player, key,
                "%job_type%", plugin.getConfigManager().plainText(types[jobIndex].getDisplayName()));
            plugin.getConfigManager().playSound(player, "shop_refused_sound", "ENTITY_VILLAGER_NO:0.6:1.0");
        }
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
                        handleQuestChange(player, Integer.parseInt(itemType.substring("DAILY_JOB_".length())) - 1, clickType);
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
