package org.Cry_Legende.sHJobs.jobs;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public enum JobAction {
    BREAK,    // Casser un bloc
    PLACE,    // Placer un bloc
    WALK,     // Marcher une certaine distance (plus complexe, peut-être simplifié ou pour plus tard)
    CRAFT,    // Fabriquer un item
    FISH,     // Pêcher un type d'item spécifique
    KILL,     // Tuer une entité spécifique
    SMELT,    // Faire fondre un item dans un four
    BREW,     // Préparer une potion spécifique
    STRIP,    // "Stripper" un tronc d'arbre avec une hache
    SMITH,    // Table de forgeron : garniture d'armure (smith: TRIM), amélioration en netherite (UPGRADE) ou les deux
    HARVEST;  // Cueillette au clic droit (baies sucrées, baies lumineuses) : compte les objets cueillis

    public static Optional<JobAction> fromString(String text) {
        if (text == null || text.isEmpty()) {
            return Optional.empty();
        }
        JobAction found = BY_NAME.get(text);
        return Optional.ofNullable(found != null ? found : BY_NAME.get(text.toUpperCase(Locale.ROOT)));
    }

    // Noms des constantes : appelé par chaque placeholder et chaque ligne lue en base, sans flux ni allocation
    private static final Map<String, JobAction> BY_NAME = new HashMap<>();

    static {
        for (JobAction value : values()) {
            BY_NAME.put(value.name(), value);
        }
    }
}
