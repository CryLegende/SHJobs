package org.Cry_Legende.sHJobs.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.sHJobs.FichierConfig;
import org.Cry_Legende.sHJobs.SHJobs;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.logging.Level;

public class Messages {

    // Codes couleur reconnus après « & » (comme les autres plugins SkyHand)
    private static final String CODES = "0123456789AaBbCcDdEeFfKkLlMmNnOoRrXx";
    // Texte à codes § en composant, couleurs hexadécimales comprises (§x§r§r§g§g§b§b), comme un message du chat
    private static final LegacyComponentSerializer SECTION = LegacyComponentSerializer.builder()
        .character(LegacyComponentSerializer.SECTION_CHAR).hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private final SHJobs plugin;
    private File messagesFile;
    private FileConfiguration messagesConfig;
    private boolean loaded = false;
    private String prefix = "";
    // Morceaux de la barre d'XP (jobs.exp_bar_*), mis en couleur une fois au chargement
    private volatile String[] progressBar = {"|", "§a", "§7", "§7§m--------------------"};

    public Messages(SHJobs plugin) {
        this.plugin = plugin;
        setupMessagesFile();
        loadMessages();
    }

    private void setupMessagesFile() {
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        messagesFile = new File(plugin.getDataFolder(), "messages.yml");
        if (!messagesFile.exists()) {
            plugin.getLogger().info("messages.yml not found, creating default...");
            plugin.saveResource("messages.yml", false);
        }
    }

    public void loadMessages() {
        try {
            // Les textes ajoutés au jar par une nouvelle version sont recopiés dans le fichier du serveur ; une clé
            // encore absente prend le texte du jar
            messagesConfig = FichierConfig.charger(plugin, "messages.yml");
            loaded = true;
            String filePrefix = messagesConfig.getString("plugin_prefix");
            prefix = filePrefix != null ? filePrefix : "";
            progressBar = new String[]{getRawMessage("jobs.exp_bar_symbol"), translate(getRawMessage("jobs.exp_bar_done")),
                translate(getRawMessage("jobs.exp_bar_todo")), translate(getRawMessage("jobs.exp_bar_none"))};
            plugin.getLogger().fine("messages.yml loaded successfully.");
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not load messages.yml!", e);
            messagesConfig = new YamlConfiguration();
            loaded = false;
            prefix = "";
        }
    }

    /** Texte brut d'un message : fichier du serveur, sinon texte du jar ; null si inconnu. */
    private String text(String path) {
        return messagesConfig == null ? null : messagesConfig.getString(path);
    }

    /**
     * Texte brut d'un message, codes &amp; laissés tels quels : pour un morceau inséré dans un autre texte (séparateur,
     * couleur) ou rendu tel quel à PlaceholderAPI. Vide si la clé est inconnue.
     */
    public String getRawMessage(String path) {
        String message = text(path);
        return message != null ? message : "";
    }

    public void reloadMessages() {
        if (messagesFile == null) {
            setupMessagesFile();
        }
        loadMessages();
    }

    public String getPrefix() {
        return colorize(prefix);
    }

    public String getMessage(String path, boolean usePrefix, String... replacements) {
        String message = text(path);
        if (message == null) {
            plugin.getLogger().warning("Missing message in messages.yml for path: " + path);
            return "§cMissing message: " + path;
        }

        for (int i = 0; i < replacements.length; i += 2) {
            if (i + 1 < replacements.length) {
                message = message.replace(replacements[i], replacements[i + 1]);
            }
        }

        message = plugin.getMenuManager().applyPlaceholders(message, null, null); // Appliquer les placeholders globaux et PAPI si pas de joueur

        return colorize((usePrefix ? prefix : "") + message);
    }

    public String getMessage(String path, String... replacements) {
        return getMessage(path, true, replacements); // Par défaut, utilise le préfixe
    }

    /** Message préfixé ; un texte vide dans messages.yml n'envoie rien. */
    public void sendMessage(CommandSender sender, String path, String... replacements) {
        if ("".equals(text(path))) {
            return;
        }
        sender.sendMessage(getMessage(path, replacements));
    }

    public void sendPlayerMessage(Player player, String path, String... replacements) {
        // Utiliser applyPlaceholders de MenuManager pour PAPI
        String rawMessage = text(path);
        if (rawMessage == null) {
            rawMessage = "§cMissing message: " + path;
        } else if (rawMessage.isEmpty()) {
            return; // texte vidé dans messages.yml : rien
        }
        sendRaw(player, rawMessage, replacements);
    }

    private void sendRaw(Player player, String rawMessage, String... replacements) {
        for (int i = 0; i < replacements.length; i += 2) {
            if (i + 1 < replacements.length) {
                rawMessage = rawMessage.replace(replacements[i], replacements[i + 1]);
            }
        }
        String processedMessage = plugin.getMenuManager().applyPlaceholders(rawMessage, player, null);
        player.sendMessage(colorize(prefix + processedMessage));
    }

    /**
     * Lignes de texte venues de la config (codes &amp;, placeholders), comme les autres messages du plugin. Si
     * {@code clickCommand} n'est pas vide, un clic sur n'importe quelle ligne fait lancer cette commande au joueur ; si
     * {@code hoverText} n'est pas vide, il s'affiche au survol des lignes. Les paires de {@code replacements} valent
     * dans les lignes et le survol.
     */
    public void sendLines(Player player, List<String> lines, String clickCommand, String hoverText, String... replacements) {
        ClickEvent<?> click = clickCommand == null || clickCommand.isBlank() ? null : ClickEvent.runCommand(clickCommand);
        HoverEvent<Component> hover = hoverText == null || hoverText.isBlank() ? null
            : HoverEvent.showText(component(player, hoverText, replacements));
        boolean first = true;
        for (String line : lines) {
            Component text = component(player, (first ? prefix : "") + line, replacements);
            first = false;
            if (click != null) {
                text = text.clickEvent(click);
            }
            if (hover != null) {
                text = text.hoverEvent(hover);
            }
            player.sendMessage(text);
        }
    }

    /** Texte de la config en composant : variables, placeholders, codes &amp; (couleurs hexadécimales comprises). */
    private Component component(Player player, String raw, String... replacements) {
        String text = raw;
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            text = text.replace(replacements[i], replacements[i + 1]);
        }
        text = plugin.getMenuManager().applyPlaceholders(text, player, null);
        return SECTION.deserialize(colorize(text));
    }

    /** Barre d'action (au-dessus de la barre d'objets). Un texte vide dans messages.yml n'envoie rien. */
    public void sendActionBar(Player player, String path, String... replacements) {
        String rawMessage = text(path);
        if (rawMessage == null || rawMessage.isEmpty()) {
            return;
        }
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            rawMessage = rawMessage.replace(replacements[i], replacements[i + 1]);
        }
        String processed = plugin.getMenuManager().applyPlaceholders(rawMessage, player, null);
        player.sendActionBar(LegacyComponentSerializer.legacySection().deserialize(colorize(processed)));
    }

    /** Codes « &x » en codes de couleur du jeu. */
    public String colorize(String text) {
        return translate(text);
    }

    /** Codes « &x » en codes de couleur du jeu (sans passer par l'API ChatColor, dépréciée). */
    public static String translate(String text) {
        if (text == null || text.indexOf('&') < 0) {
            return text;
        }
        char[] chars = text.toCharArray();
        for (int i = 0; i < chars.length - 1; i++) {
            if (chars[i] == '&' && CODES.indexOf(chars[i + 1]) > -1) {
                chars[i] = '§';
                chars[i + 1] = Character.toLowerCase(chars[i + 1]);
            }
        }
        return new String(chars);
    }

    /** Texte (codes & ou §) sans aucun code couleur, pour une ligne de log. */
    public static String plain(String text) {
        if (text == null) {
            return "";
        }
        String colored = translate(text);
        StringBuilder out = new StringBuilder(colored.length());
        for (int i = 0; i < colored.length(); i++) {
            char c = colored.charAt(i);
            if (c == '§' && i + 1 < colored.length() && CODES.indexOf(colored.charAt(i + 1)) > -1) {
                i++;
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    /**
     * Barre de progression de {@code barLength} traits, couleurs et trait de messages.yml (jobs.exp_bar_*).
     */
    public String generateProgressBar(long currentValue, long maxValue, int barLength) {
        String[] bar = progressBar;
        if (maxValue <= 0) {
            return bar[3];
        }
        if (currentValue >= maxValue) {
            return bar[1] + bar[0].repeat(barLength);
        }
        int done = (int) (barLength * ((float) Math.max(0, currentValue) / maxValue));
        return bar[1] + bar[0].repeat(done) + bar[2] + bar[0].repeat(barLength - done);
    }
}
