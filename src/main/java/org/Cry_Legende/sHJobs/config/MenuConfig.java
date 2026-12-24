package org.Cry_Legende.sHJobs.config;

import org.Cry_Legende.socle.FichierConfig;
import org.Cry_Legende.sHJobs.SHJobs;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;

/** menus.yml, complété au chargement par les options nouvelles du jar (jamais par ses objets d'exemple, menus.*.items). */
public class MenuConfig {

    private final SHJobs plugin;
    private volatile YamlConfiguration menus;

    /** Premier chargement : un fichier illisible laisse les menus du jar. */
    public MenuConfig(SHJobs plugin) {
        this.plugin = plugin;
        YamlConfiguration first;
        try {
            first = read();
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe(e.getMessage() + ". The menus of the jar apply until it is fixed (/shjobs reload).");
            first = plugin.jarFile("menus.yml");
        }
        menus = first;
    }

    public YamlConfiguration read() throws IOException, InvalidConfigurationException {
        YamlConfiguration read = FichierConfig.charger(plugin, "menus.yml", "menus.*.items");
        dropJarItems(read.getDefaults());
        return read;
    }

    public void apply(YamlConfiguration read) {
        menus = read;
    }

    /** Un texte absent du fichier prend celui du jar ; un objet, jamais : une case vidée par le staff reste vide. */
    private static void dropJarItems(Configuration jar) {
        ConfigurationSection menus = jar == null ? null : jar.getConfigurationSection("menus");
        if (menus != null) {
            for (String menu : menus.getKeys(false)) {
                menus.set(menu + ".items", null);
            }
        }
    }

    /** Section d'un menu de menus.yml (main_jobs_menu, shop_menu, shop_job_menu), null s'il n'y est pas. */
    public ConfigurationSection getMenuConfiguration(String menuKey) {
        return menus.getConfigurationSection("menus." + menuKey);
    }
}
