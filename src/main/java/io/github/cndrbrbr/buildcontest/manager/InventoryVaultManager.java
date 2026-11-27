package io.github.cndrbrbr.buildcontest.manager;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Sichert das mitgebrachte Inventar eines Spielers beim erstmaligen Eintritt
 * in einen Contest und leert es (siehe rules.md#welten-und-fortbewegung:
 * "jeder beginnt mit leerem Inventar"), damit niemand einen Vorteil durch
 * vorab gehortete Ressourcen hat. Beim Verlassen des Contests (Rueckkehr in
 * die Eingangswelt) wird das gesicherte Inventar wiederhergestellt - im
 * Contest gesammelte/getragene Gegenstaende gehen dabei bewusst verloren
 * (ersetzen statt zusammenfuehren, kein Ueberlauf-Risiko).
 *
 * Der Tresor wird in plugins/BuildContest/inventory-vault.yml persistiert,
 * damit Spieler, die bei Contest-Ende offline sind oder waehrenddessen ein
 * Serverneustart passiert, ihr altes Inventar beim naechsten Verlassen der
 * Contest-Welt trotzdem zurueckbekommen.
 */
public final class InventoryVaultManager {

    private record Snapshot(ItemStack[] contents, ItemStack[] armor, ItemStack offHand) {
    }

    private final Map<UUID, Snapshot> saved = new HashMap<>();
    private final File file;
    private final Logger logger;

    public InventoryVaultManager(File dataFolder, Logger logger) {
        this.file = new File(dataFolder, "inventory-vault.yml");
        this.logger = logger;
        load();
    }

    /** Sichert das aktuelle Inventar und leert es danach vollstaendig (inkl. Ruestung/Nebenhand). */
    public void saveAndClear(Player player) {
        PlayerInventory inventory = player.getInventory();
        // Ein noch nicht zurueckgegebenes Inventar aus einem frueheren Contest
        // hat Vorrang - sonst wuerden Contest-Items als "altes Inventar" gesichert.
        saved.putIfAbsent(player.getUniqueId(), new Snapshot(
                inventory.getContents().clone(), inventory.getArmorContents().clone(),
                inventory.getItemInOffHand().clone()));
        clear(inventory);
        persist();
    }

    /**
     * Beim Verlassen des Contests: stellt das gesicherte Inventar wieder her
     * und ERSETZT dabei das aktuelle. Ist nichts gesichert, wird das Inventar
     * nur geleert - Contest-Items duerfen die Contest-Welt nie verlassen.
     */
    public void restoreOrClear(Player player) {
        Snapshot snapshot = saved.remove(player.getUniqueId());
        PlayerInventory inventory = player.getInventory();
        clear(inventory);
        if (snapshot != null) {
            inventory.setContents(snapshot.contents());
            inventory.setArmorContents(snapshot.armor());
            inventory.setItemInOffHand(snapshot.offHand());
            persist();
        }
    }

    private static void clear(PlayerInventory inventory) {
        inventory.clear();
        inventory.setArmorContents(new ItemStack[4]);
        inventory.setItemInOffHand(null);
    }

    private void load() {
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String key : yaml.getKeys(false)) {
            ConfigurationSection section = yaml.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            try {
                saved.put(UUID.fromString(key), new Snapshot(
                        readArray(section.getConfigurationSection("contents"), section.getInt("contents-size")),
                        readArray(section.getConfigurationSection("armor"), 4),
                        section.getItemStack("offhand")));
            } catch (IllegalArgumentException e) {
                logger.warning("inventory-vault.yml: ungueltiger Eintrag '" + key + "' uebersprungen.");
            }
        }
    }

    private void persist() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, Snapshot> entry : saved.entrySet()) {
            ConfigurationSection section = yaml.createSection(entry.getKey().toString());
            Snapshot snapshot = entry.getValue();
            section.set("contents-size", snapshot.contents().length);
            writeArray(section.createSection("contents"), snapshot.contents());
            writeArray(section.createSection("armor"), snapshot.armor());
            section.set("offhand", snapshot.offHand());
        }
        try {
            file.getParentFile().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            logger.log(Level.WARNING, "inventory-vault.yml konnte nicht gespeichert werden", e);
        }
    }

    private static void writeArray(ConfigurationSection section, ItemStack[] items) {
        for (int i = 0; i < items.length; i++) {
            if (items[i] != null) {
                section.set(Integer.toString(i), items[i]);
            }
        }
    }

    private static ItemStack[] readArray(ConfigurationSection section, int size) {
        ItemStack[] items = new ItemStack[size];
        if (section == null) {
            return items;
        }
        for (String key : section.getKeys(false)) {
            int index = Integer.parseInt(key);
            if (index >= 0 && index < size) {
                items[index] = section.getItemStack(key);
            }
        }
        return items;
    }
}
