package org.Cry_Legende.sHJobs.utils;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import org.bukkit.Bukkit;
import org.Cry_Legende.sHJobs.config.Messages;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Construction des objets des menus. Les noms et lignes de description passent par l'API texte « héritée » (codes §) :
 * la version Adventure met en italique les noms des objets qui n'ont pas de style, ce qui changerait l'aspect des
 * menus. Ces méthodes sont dépréciées sans date de retrait.
 */
@SuppressWarnings("deprecation")
public class ItemBuilder {

    private final ItemStack itemStack;

    public ItemBuilder(Material material) {
        this.itemStack = new ItemStack(material);
    }

    public ItemBuilder(ItemStack itemStack) {
        this.itemStack = itemStack.clone(); // Cloner pour éviter de modifier l'original
    }

    public ItemBuilder setName(String name) {
        if (name == null) return this;
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(Messages.translate(name));
            itemStack.setItemMeta(meta);
        }
        return this;
    }

    public ItemBuilder setLore(List<String> lore) {
        if (lore == null || lore.isEmpty()) return this;
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null) {
            meta.setLore(lore.stream()
                .map(Messages::translate)
                .collect(Collectors.toList()));
            itemStack.setItemMeta(meta);
        }
        return this;
    }

    public ItemBuilder addLoreLine(String line) {
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null) {
            List<String> currentLore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
            currentLore.add(Messages.translate(line));
            meta.setLore(currentLore);
            itemStack.setItemMeta(meta);
        }
        return this;
    }

    /** Reflet d'enchantement, sans ligne d'enchantement dans la description. */
    public ItemBuilder setGlowing(boolean glowing) {
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null && glowing) {
            meta.addEnchant(Enchantment.INFINITY, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
            itemStack.setItemMeta(meta);
        }
        return this;
    }

    public ItemBuilder setCustomModelData(int data) {
        if (data <= 0) return this; // 0 = pas de modèle
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null) {
            // Le nombre seul, comme l'ancien custom_model_data entier
            CustomModelDataComponent component = meta.getCustomModelDataComponent();
            component.setFloats(List.of((float) data));
            component.setFlags(List.of());
            component.setStrings(List.of());
            component.setColors(List.of());
            meta.setCustomModelDataComponent(component);
            itemStack.setItemMeta(meta);
        }
        return this;
    }

    public ItemBuilder setSkullOwner(String ownerName) {
        if (itemStack.getType() == Material.PLAYER_HEAD && ownerName != null) {
            SkullMeta skullMeta = (SkullMeta) itemStack.getItemMeta();
            if (skullMeta != null) {
                PlayerHeads.apply(skullMeta, null, ownerName); // Skin de SHSkins, sans recherche Mojang
                itemStack.setItemMeta(skullMeta);
            }
        }
        return this;
    }

    public ItemBuilder setSkullOwner(UUID ownerUUID) {
        if (itemStack.getType() == Material.PLAYER_HEAD && ownerUUID != null) {
            SkullMeta skullMeta = (SkullMeta) itemStack.getItemMeta();
            if (skullMeta != null) {
                PlayerHeads.apply(skullMeta, ownerUUID, null);
                itemStack.setItemMeta(skullMeta);
            }
        }
        return this;
    }

    public ItemBuilder setSkullTexture(String textureValue) {
        if (itemStack.getType() != Material.PLAYER_HEAD || textureValue == null || textureValue.isEmpty()) {
            return this;
        }
        SkullMeta skullMeta = (SkullMeta) itemStack.getItemMeta();
        if (skullMeta == null) return this;

        // API de profil de Paper : le champ privé "profile" de la méta n'a plus le même type depuis 1.20.5
        PlayerProfile profile = Bukkit.createProfile(UUID.randomUUID(), null);
        profile.setProperty(new ProfileProperty("textures", textureValue));
        skullMeta.setPlayerProfile(profile);
        itemStack.setItemMeta(skullMeta);
        return this;
    }


    public ItemStack build() {
        return itemStack;
    }
}
