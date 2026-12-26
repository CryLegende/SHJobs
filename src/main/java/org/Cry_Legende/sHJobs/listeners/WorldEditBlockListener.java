package org.Cry_Legende.sHJobs.listeners;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.jobs.PlacedBlocks;
import org.Cry_Legende.sHJobs.jobs.PlacedBlocks.Position;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/**
 * Blocs que SHWorldEditJoueur pose et retire d'un coup, sans événement du jeu : ceux qu'un BuildStick pose sont retenus par
 * {@link PlacedBlocks} comme des blocs posés à la main, ceux qu'il enlève, remplace ou défait sont oubliés.
 * <p>
 * SHWorldEditJoueur est facultatif et ses événements sont lus par leur nom : sans lui, ou avec une version qui ne les a
 * pas, rien n'est écouté. Il n'annonce les blocs posés que si {@code settings.annoncer-blocs-poses} vaut true chez lui.
 */
public class WorldEditBlockListener implements Listener {

    private static final String PLUGIN = "SHWorldEditJoueur";
    private static final String EVENTS = "org.Cry_Legende.sHWorldEditJoueur.api.";

    private final SHJobs plugin;

    public WorldEditBlockListener(SHJobs plugin) {
        this.plugin = plugin;
    }

    public void register() {
        HandlerList.unregisterAll(this);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        Plugin worldEdit = plugin.getServer().getPluginManager().getPlugin(PLUGIN);
        if (worldEdit != null && worldEdit.isEnabled()) {
            PlacedBlocks placed = plugin.getJobManager().getPlacedBlocks();
            listen(worldEdit, "PlayerPlaceBlocksEvent", "PlacedBlock", placed::marking);
            listen(worldEdit, "PlayerCutBlocksEvent", "CutBlock", placed::forgetting);
        }
    }

    /** SHWorldEditJoueur rechargé à chaud : ses événements sont de nouvelles classes. */
    @EventHandler
    public void onPluginEnable(PluginEnableEvent event) {
        if (event.getPlugin().getName().equals(PLUGIN)) {
            register();
        }
    }

    /**
     * Transmet à {@code change} les blocs suivis de chaque événement {@code name}. Une zone s'annonce hors du fil du serveur : on y trie ses blocs, et
     * seule l'écriture dans les chunks attend le tick suivant.
     */
    private void listen(Plugin worldEdit, String name, String block, BiFunction<World, List<Position>, Runnable> change) {
        PlacedBlocks placed = plugin.getJobManager().getPlacedBlocks();
        ClassLoader loader = worldEdit.getClass().getClassLoader();
        try {
            Class<? extends Event> type = Class.forName(EVENTS + name, true, loader).asSubclass(Event.class);
            Class<?> blockType = Class.forName(EVENTS + name + "$" + block, true, loader);
            // Accès directs : cinq fois plus rapides que Method.invoke sur les milliers de blocs d'un même tick
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            MethodHandle getWorld = lookup.findVirtual(type, "getWorld", MethodType.methodType(World.class));
            MethodHandle getBlocks = lookup.findVirtual(type, "getBlocks", MethodType.methodType(List.class));
            MethodHandle x = lookup.findVirtual(blockType, "x", MethodType.methodType(int.class));
            MethodHandle y = lookup.findVirtual(blockType, "y", MethodType.methodType(int.class));
            MethodHandle z = lookup.findVirtual(blockType, "z", MethodType.methodType(int.class));
            MethodHandle material = lookup.findVirtual(blockType, "material", MethodType.methodType(Material.class));
            plugin.getServer().getPluginManager().registerEvent(type, this, EventPriority.MONITOR, (listener, event) -> {
                try {
                    List<Position> tracked = new ArrayList<>();
                    for (Object changed : (List<?>) getBlocks.invoke(event)) {
                        if (placed.isTracked((Material) material.invoke(changed))) {
                            tracked.add(new Position((int) x.invoke(changed), (int) y.invoke(changed), (int) z.invoke(changed)));
                        }
                    }
                    if (tracked.isEmpty()) {
                        return;
                    }
                    Runnable write = change.apply((World) getWorld.invoke(event), tracked);
                    if (!event.isAsynchronous()) {
                        write.run();
                    } else if (plugin.isEnabled()) {
                        plugin.getServer().getScheduler().runTask(plugin, write);
                    }
                } catch (Throwable e) {
                    throw new EventException(e);
                }
            }, plugin);
        } catch (ClassNotFoundException e) {
            // Version de SHWorldEditJoueur sans cet événement
        } catch (ReflectiveOperationException | LinkageError | ClassCastException | IllegalPluginAccessException e) {
            plugin.getLogger().warning("Cannot read " + name + " of " + PLUGIN + ", its blocks are not tracked: " + e);
        }
    }
}
