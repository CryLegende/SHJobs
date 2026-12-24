package org.Cry_Legende.sHJobs.gui;

import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.jobs.DailyJob;
import org.Cry_Legende.sHJobs.jobs.JobManager;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.Cry_Legende.socle.DialogBlindness;
import org.Cry_Legende.socle.ViaSupport;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Changement de la quête en cours d'un métier, depuis /jobs (clic sur l'item du métier).
 * <p>
 * Une quête avancée au-delà de general.quest_change_warning_percent n'est changée qu'après confirmation : fenêtre
 * native (clients 1.21.6 et plus, joueur aveuglé pendant qu'elle est affichée), sinon avertissement dans le chat et
 * second clic dans les {@value #CHAT_CONFIRM_SECONDS} secondes. Un client peut envoyer n'importe quel clic
 * personnalisé : chaque fenêtre reçoit un jeton aléatoire (<code>shjobs:changer/&lt;jeton&gt;/&lt;oui|non&gt;</code>),
 * valable une fois, et la quête est revérifiée au moment de changer (toujours la quête en cours).
 */
public final class QuestChanges implements Listener {

    static final String NAMESPACE = "shjobs";
    private static final String KIND = "changer";
    private static final int WIDTH = 300;
    private static final long CHAT_CONFIRM_SECONDS = 15;
    private static final long DIALOG_SECONDS = 300;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
        .character('&').hexColors().build();

    /** Changement en attente de confirmation (fenêtre : token non nul ; chat : token nul). */
    private record Pending(String token, JobType type, String questId, long expiresAt) {
    }

    private final SHJobs plugin;
    private final DialogBlindness blindness;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

    private QuestChanges(SHJobs plugin, DialogBlindness blindness) {
        this.plugin = plugin;
        this.blindness = blindness;
    }

    /** Écoute les réponses des fenêtres ; sans l'API des dialogues (serveur trop ancien), seul le chat confirme. */
    public static QuestChanges create(SHJobs plugin) {
        DialogBlindness blindness = null;
        try {
            Class.forName("io.papermc.paper.event.player.PlayerCustomClickEvent");
            blindness = new DialogBlindness(plugin, plugin.getConfigManager().getRawConfig().getBoolean("general.blind_during_dialogs", true));
        } catch (ClassNotFoundException | LinkageError e) {
            plugin.getLogger().info("Dialogs unavailable on this server: quest changes are confirmed in the chat.");
        }
        QuestChanges changes = new QuestChanges(plugin, blindness);
        plugin.getServer().getPluginManager().registerEvents(changes, plugin);
        return changes;
    }

    /** Relecture de config.yml : aveuglement pendant la fenêtre. */
    public void reload() {
        if (blindness != null) {
            blindness.setEnabled(plugin.getConfigManager().getRawConfig().getBoolean("general.blind_during_dialogs", true));
        }
    }

    public void shutdown() {
        HandlerList.unregisterAll(this);
        pending.clear();
        if (blindness != null) {
            blindness.shutdown();
        }
    }

    // ------------------------------------------------------------------ clic dans /jobs

    /** Clic sur l'item d'un métier : change sa quête en cours, ou demande d'abord confirmation. Thread principal. */
    public void click(Player player, JobType type) {
        PlayerData playerData = plugin.getPlayerCache().getPlayerData(player.getUniqueId());
        if (playerData == null) {
            return;
        }
        String expected = plugin.getJobManager().currentQuest(playerData, type)
            .map(job -> job.getTemplate().getId()).orElse(null);
        if (expected == null) {
            return; // toutes les quêtes du métier sont finies
        }
        Pending chat = pending.get(player.getUniqueId());
        boolean confirmed = chat != null && chat.token() == null && chat.type() == type
            && chat.questId().equals(expected) && System.nanoTime() - chat.expiresAt() < 0;
        if (confirmed) {
            pending.remove(player.getUniqueId(), chat);
        }
        apply(player, playerData, type, expected, confirmed);
    }

    private void apply(Player player, PlayerData playerData, JobType type, String expected, boolean confirmed) {
        JobManager.Change change = plugin.getJobManager().changeQuest(playerData, type, expected, confirmed);
        String jobType = plugin.getConfigManager().plainText(type.getDisplayName());
        switch (change.result()) {
            case CHANGED -> {
                playerData.markDirty();
                plugin.getPlayerCache().saveSoon(player.getUniqueId());
                plugin.getMessages().sendPlayerMessage(player, "jobs.quest_changed",
                    "%job_type%", jobType,
                    "%old%", plugin.getConfigManager().plainText(change.before().getTemplate().getDisplayName()),
                    "%new%", plugin.getConfigManager().plainText(change.after().getTemplate().getDisplayName()));
                plugin.getConfigManager().playSound(player, "quest_change_sound", "ITEM_BOOK_PAGE_TURN:0.8:1.0");
                plugin.getMenuManager().openJobsMenu(player);
            }
            case NEEDS_CONFIRMATION -> ask(player, type, change.before());
            case NO_CHANGE_LEFT -> refuse(player, "jobs.quest_change_none_left", jobType);
            case NOTHING_ELSE -> refuse(player, "jobs.quest_change_nothing_else", jobType);
            case DISABLED, NO_QUEST -> {
                // changements coupés, ou la quête a changé entre-temps : rien à faire
            }
        }
    }

    private void refuse(Player player, String key, String jobType) {
        plugin.getMessages().sendPlayerMessage(player, key, "%job_type%", jobType);
        plugin.getConfigManager().playSound(player, "shop_refused_sound", "ENTITY_VILLAGER_NO:0.6:1.0");
    }

    // ------------------------------------------------------------------ confirmation

    private void ask(Player player, JobType type, DailyJob quest) {
        String percent = String.valueOf(JobsMenu.percentOf(quest));
        String questName = plugin.getConfigManager().plainText(quest.getTemplate().getDisplayName());
        String jobType = plugin.getConfigManager().plainText(type.getDisplayName());
        String[] replacements = {"%percent%", percent, "%job_name%", questName, "%job_type%", jobType};
        if (!dialogSupported(player)) {
            pending.put(player.getUniqueId(), new Pending(null, type, quest.getTemplate().getId(),
                System.nanoTime() + CHAT_CONFIRM_SECONDS * 1_000_000_000L));
            plugin.getMessages().sendPlayerMessage(player, "jobs.quest_change_confirm_chat", replacements);
            plugin.getConfigManager().playSound(player, "quest_change_warning_sound", "BLOCK_NOTE_BLOCK_BASS:0.7:0.8");
            return;
        }
        byte[] bytes = new byte[12];
        RANDOM.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        Pending ticket = new Pending(token, type, quest.getTemplate().getId(), System.nanoTime() + DIALOG_SECONDS * 1_000_000_000L);
        Dialog dialog;
        try {
            dialog = build(token, replacements);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Quest change dialog impossible for " + player.getName() + ": " + e, e);
            return;
        }
        pending.put(player.getUniqueId(), ticket);
        player.closeInventory();
        plugin.getConfigManager().playSound(player, "quest_change_warning_sound", "BLOCK_NOTE_BLOCK_BASS:0.7:0.8");
        UUID id = player.getUniqueId();
        // au tick suivant, le temps que le menu se ferme
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (pending.get(id) != ticket || !player.isOnline()) {
                return;
            }
            try {
                blindness.show(player, dialog);
            } catch (RuntimeException e) {
                pending.remove(id, ticket);
                plugin.getLogger().log(Level.WARNING, "Quest change dialog not shown to " + player.getName() + ": " + e, e);
            }
        });
    }

    private boolean dialogSupported(Player player) {
        if (blindness == null || !plugin.getConfigManager().getRawConfig().getBoolean("general.quest_change_dialog", true)) {
            return false;
        }
        try {
            if (!plugin.getServer().getPluginManager().isPluginEnabled("ViaVersion")) {
                return true;
            }
            return ViaSupport.protocol(player) >= plugin.getConfigManager().getRawConfig().getInt("general.dialog_min_protocol", 771);
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    private Dialog build(String token, String... replacements) {
        List<DialogBody> body = new ArrayList<>();
        for (String key : List.of("jobs.quest_change_dialog.title", "jobs.quest_change_dialog.text")) {
            for (String line : text(key, replacements).split("\n")) {
                body.add(DialogBody.plainMessage(LEGACY.deserialize(line), WIDTH));
            }
        }
        // titre vide : l'icône d'avertissement du client reste seule sur sa ligne, le titre est la première ligne du corps
        DialogBase base = DialogBase.builder(Component.empty())
            .canCloseWithEscape(true)
            .body(body)
            .build();
        ActionButton yes = ActionButton.builder(LEGACY.deserialize(text("jobs.quest_change_dialog.confirm", replacements)))
            .action(DialogAction.customClick(Key.key(NAMESPACE, KIND + "/" + token + "/oui"), null)).build();
        // « non » et Échap : simple fermeture, la vue revient tout de suite
        ActionButton no = ActionButton.builder(LEGACY.deserialize(text("jobs.quest_change_dialog.cancel", replacements)))
            .action(DialogBlindness.closeAction()).build();
        return Dialog.create(factory -> factory.empty().base(base).type(DialogType.confirmation(yes, no)));
    }

    private String text(String key, String... replacements) {
        String raw = plugin.getMessages().getRawMessage(key);
        if (raw == null) {
            raw = "";
        }
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            raw = raw.replace(replacements[i], replacements[i + 1]);
        }
        return raw;
    }

    // ------------------------------------------------------------------ réponses

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pending.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onCustomClick(PlayerCustomClickEvent event) {
        Key id = event.getIdentifier();
        if (!NAMESPACE.equals(id.namespace()) || !(event.getCommonConnection() instanceof PlayerGameConnection game)) {
            return;
        }
        Player player = game.getPlayer();
        String value = id.value();
        if (plugin.getServer().isPrimaryThread()) {
            reply(player, value);
        } else {
            plugin.getServer().getScheduler().runTask(plugin, () -> reply(player, value));
        }
    }

    private void reply(Player player, String value) {
        String[] parts = value.split("/");
        if (parts.length != 3 || !KIND.equals(parts[0]) || !player.isOnline()) {
            return;
        }
        Pending ticket = pending.get(player.getUniqueId());
        if (ticket == null || ticket.token() == null || !ticket.token().equals(parts[1])
            || !pending.remove(player.getUniqueId(), ticket)) {
            return; // pas de fenêtre attendue, ou une ancienne : clic ignoré
        }
        if (blindness != null) {
            blindness.close(player);
        }
        if (System.nanoTime() - ticket.expiresAt() >= 0 || !"oui".equals(parts[2])) {
            plugin.getMenuManager().openJobsMenu(player);
            return;
        }
        PlayerData playerData = plugin.getPlayerCache().getPlayerData(player.getUniqueId());
        if (playerData == null) {
            return;
        }
        apply(player, playerData, ticket.type(), ticket.questId(), true);
    }
}
