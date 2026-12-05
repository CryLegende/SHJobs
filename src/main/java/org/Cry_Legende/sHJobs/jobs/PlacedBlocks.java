package org.Cry_Legende.sHJobs.jobs;

import org.Cry_Legende.sHJobs.SHJobs;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Blocs posés par un joueur, pour qu'une casse d'objectif BREAK ne compte que les blocs venus du jeu (arbre poussé,
 * générateur, culture, pierre de lave et d'eau) : poser une bûche et la recasser ne fait plus avancer une quête.
 * <p>
 * Seuls les matériaux des objectifs BREAK sans âge requis sont suivis (les cultures avec âge ne se posent pas
 * mûres). Les positions sont rangées dans le conteneur de données du chunk, triées (tableau d'entiers : y depuis le
 * bas du monde, x et z dans le chunk), donc elles survivent aux redémarrages.
 * <p>
 * Lire ce tableau dans le chunk le copie en entier (jusqu'à 32 768 marques) : la réponse la plus fréquente, « bloc
 * venu du jeu » (générateur, arbre), se lit dans une copie gardée par chunk chargé, sans rien recopier. Une marque
 * trouvée, une pose ou un retrait relisent et réécrivent toujours le chunk, qui reste la seule référence ; la copie
 * est oubliée quand le chunk ou son monde est déchargé. Un chunk n'est touché que par le fil de sa région : tables
 * concurrentes, aucun verrou.
 */
public final class PlacedBlocks {

    /** Au-delà, un chunk ne retient plus de nouveaux blocs posés (construction géante, tableau trop lourd). */
    private static final int MAX_PER_CHUNK = 32768;

    private static final int[] NONE = new int[0];

    private final NamespacedKey key;
    // Monde -> clé du chunk -> marques triées (NONE pour un chunk sans marque)
    private final Map<UUID, Map<Long, int[]>> known = new ConcurrentHashMap<>();
    private volatile Set<Material> tracked = Set.of();
    private volatile boolean enabled = true;

    public PlacedBlocks(SHJobs plugin) {
        this.key = new NamespacedKey(plugin, "placed");
    }

    /** Recalculé à chaque chargement des quêtes ({@code general.placed_blocks_count: false} active le suivi). */
    void refresh(Collection<JobTemplate> templates, boolean enabled) {
        Set<Material> set = EnumSet.noneOf(Material.class);
        for (JobTemplate template : templates) {
            for (JobObjective objective : template.getObjectives()) {
                if (objective.getAction() == JobAction.BREAK && objective.getRequiredAge() == -1) {
                    set.addAll(objective.getMaterials());
                }
            }
        }
        this.tracked = set;
        this.enabled = enabled;
    }

    public boolean isTracked(Material material) {
        return enabled && tracked.contains(material);
    }

    public int trackedCount() {
        return tracked.size();
    }

    private static int pack(Block block) {
        int y = block.getY() - block.getWorld().getMinHeight();
        return (y << 8) | ((block.getX() & 15) << 4) | (block.getZ() & 15);
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) ^ (chunkZ & 0xFFFFFFFFL);
    }

    private Map<Long, int[]> chunksOf(World world) {
        return known.computeIfAbsent(world.getUID(), id -> new ConcurrentHashMap<>());
    }

    /** Marques du chunk telles que le chunk les garde (copie lue dans son conteneur de données). */
    private int[] stored(PersistentDataContainer pdc) {
        int[] marks = pdc.get(key, PersistentDataType.INTEGER_ARRAY);
        return marks == null ? NONE : marks;
    }

    /** Écrit les marques dans le chunk et dans la copie. */
    private void store(Block block, PersistentDataContainer pdc, int[] marks) {
        if (marks.length == 0) {
            pdc.remove(key);
        } else {
            pdc.set(key, PersistentDataType.INTEGER_ARRAY, marks);
        }
        chunksOf(block.getWorld()).put(chunkKey(block.getX() >> 4, block.getZ() >> 4), marks);
    }

    /** Retient le bloc comme posé par un joueur. */
    public void mark(Block block) {
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        int packed = pack(block);
        int[] marks = stored(pdc);
        int index = Arrays.binarySearch(marks, packed);
        if (index >= 0 || marks.length >= MAX_PER_CHUNK) {
            return;
        }
        int insert = -index - 1;
        int[] grown = new int[marks.length + 1];
        System.arraycopy(marks, 0, grown, 0, insert);
        grown[insert] = packed;
        System.arraycopy(marks, insert, grown, insert + 1, marks.length - insert);
        store(block, pdc, grown);
    }

    /**
     * Oublie le bloc.
     *
     * @return vrai s'il avait été posé par un joueur
     */
    public boolean consume(Block block) {
        Map<Long, int[]> chunks = chunksOf(block.getWorld());
        long chunk = chunkKey(block.getX() >> 4, block.getZ() >> 4);
        int packed = pack(block);
        int[] marks = chunks.get(chunk);
        if (marks == null) {
            marks = stored(block.getChunk().getPersistentDataContainer());
            chunks.put(chunk, marks);
        }
        if (Arrays.binarySearch(marks, packed) < 0) {
            return false;
        }
        // Marque trouvée : le chunk fait foi (il a pu être régénéré depuis la copie)
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        int[] current = stored(pdc);
        int index = Arrays.binarySearch(current, packed);
        if (index < 0) {
            chunks.put(chunk, current);
            return false;
        }
        int[] shrunk = new int[current.length - 1];
        System.arraycopy(current, 0, shrunk, 0, index);
        System.arraycopy(current, index + 1, shrunk, index, current.length - index - 1);
        store(block, pdc, shrunk);
        return true;
    }

    /** Chunk déchargé : sa copie est oubliée (relue dans le chunk à son retour). */
    public void forget(Chunk chunk) {
        Map<Long, int[]> chunks = known.get(chunk.getWorld().getUID());
        if (chunks != null) {
            chunks.remove(chunkKey(chunk.getX(), chunk.getZ()));
        }
    }

    /** Monde déchargé : toutes ses copies sont oubliées. */
    public void forget(World world) {
        known.remove(world.getUID());
    }
}
