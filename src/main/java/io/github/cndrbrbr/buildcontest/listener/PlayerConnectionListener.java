package io.github.cndrbrbr.buildcontest.listener;

import io.github.cndrbrbr.buildcontest.config.MainConfig;
import io.github.cndrbrbr.buildcontest.manager.EntryTeleportManager;
import io.github.cndrbrbr.buildcontest.manager.GameStateManager;
import io.github.cndrbrbr.buildcontest.manager.GroupManager;
import io.github.cndrbrbr.buildcontest.manager.InventoryVaultManager;
import io.github.cndrbrbr.buildcontest.manager.ScoreboardManager;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.Optional;

/** Scoreboard-Setup und Configfile-Zuweisung beim Beitreten (siehe rules.md#gruppen). */
public final class PlayerConnectionListener implements Listener {

    private final MainConfig mainConfig;
    private final GroupManager groupManager;
    private final ScoreboardManager scoreboardManager;
    private final EntryTeleportManager entryTeleportManager;
    private final GameStateManager gameStateManager;
    private final InventoryVaultManager inventoryVaultManager;

    public PlayerConnectionListener(MainConfig mainConfig, GroupManager groupManager,
                                     ScoreboardManager scoreboardManager, EntryTeleportManager entryTeleportManager,
                                     GameStateManager gameStateManager, InventoryVaultManager inventoryVaultManager) {
        this.mainConfig = mainConfig;
        this.groupManager = groupManager;
        this.scoreboardManager = scoreboardManager;
        this.entryTeleportManager = entryTeleportManager;
        this.gameStateManager = gameStateManager;
        this.inventoryVaultManager = inventoryVaultManager;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        if (mainConfig.getAssignmentMode() == MainConfig.AssignmentMode.CONFIG
                && groupManager.getGroupOf(player.getUniqueId()).isEmpty()) {
            groupManager.resolvePresetGroup(player.getName())
                    .ifPresent(groupId -> groupManager.assign(player.getUniqueId(), groupId));
        }

        // In der Eingangswelt (siehe rules.md#setup-admin) startet jeder Spieler
        // immer am (vom Admin gestalteten, von WorldManager auf festen Boden
        // korrigierten) Weltspawn, statt an seiner zuletzt gespeicherten
        // Position - die kann z. B. nach Admin-Umbauten nicht mehr sicher
        // sein. War der Spieler zuletzt in der Bauplatz-Welt (laufender
        // Contest), bleibt das unangetastet.
        World primaryWorld = Bukkit.getWorlds().get(0);
        // Wer noch in der Contest-Welt steht, obwohl er dort nicht (mehr)
        // mitspielt - offline bei Contest-Ende, oder der Contest seither neu
        // gestartet -, wird in die Eingangswelt zurueckgeholt. Der
        // Weltwechsel loest onWorldChange aus und nimmt ihm so die
        // Contest-Items ab bzw. gibt sein altes Inventar zurueck.
        if (player.getWorld().getName().equals(mainConfig.getWorldName())
                && !player.getWorld().equals(primaryWorld)
                && (!gameStateManager.isRunning()
                    || !gameStateManager.hasReceivedInitialTeleport(player.getUniqueId()))) {
            player.teleport(primaryWorld.getSpawnLocation());
        }
        if (player.getWorld().equals(primaryWorld)) {
            player.teleport(primaryWorld.getSpawnLocation());
            // Die Eingangswelt laeuft nicht im Ueberlebensmodus (siehe
            // rules.md#welten-und-fortbewegung) - Spieler koennen dort nichts
            // bauen/abbauen, aber mit Schildern/Start-Steinen interagieren.
            player.setGameMode(GameMode.ADVENTURE);
        }

        // Wer waehrend eines laufenden Contests ohne Gruppe dazukommt, wird
        // dem kleineren Team zugeteilt, damit die Teams gleich gross bleiben.
        if (gameStateManager.isRunning()
                && mainConfig.getAssignmentMode() == MainConfig.AssignmentMode.FREE) {
            groupManager.assignBalanced(player.getUniqueId());
        }

        // Erstmaliger Eintritt in einen laufenden Contest (z. B. per
        // CONFIG-Zuweisung gerade oben aufgeloest) - danach keine
        // Teleport-Abkuerzungen mehr, siehe EntryTeleportManager.
        entryTeleportManager.teleportIfFirstEntry(player);

        if (gameStateManager.isRunning()) {
            groupManager.getGroupOf(player.getUniqueId()).ifPresent(group -> player.sendMessage(
                    "§aDu bist in Team " + group.getColor() + "§l" + group.getName() + "§a."));
        }
        scoreboardManager.refreshAll();
    }

    /**
     * Ohne eigenes Bett/Anker faellt Bukkit beim Respawn in einer
     * zusaetzlichen (nicht-primaeren) Welt wie der Contest-Welt auf den
     * Weltspawn der SERVER-Hauptwelt zurueck, statt in der Welt zu bleiben,
     * in der der Spieler gestorben ist - das reisst ihn ungewollt aus dem
     * laufenden Contest heraus. Teammitglieder respawnen deshalb am Beacon
     * ihres eigenen Bauplatzes (siehe PlotManager#beaconSpawnLocation,
     * rules.md#welten-und-fortbewegung); nur falls der nicht ermittelbar ist,
     * am Weltspawn der Contest-Welt. Ein eigenes Bett/Anker wird weiterhin
     * ganz normal respektiert.
     */
    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        if (event.isBedSpawn() || event.isAnchorSpawn() || !gameStateManager.isRunning()) {
            return;
        }
        if (groupManager.getGroupOf(event.getPlayer().getUniqueId()).isEmpty()) {
            return;
        }
        Optional<Location> teamSpawn = entryTeleportManager.teamSpawnLocation(event.getPlayer().getUniqueId());
        if (teamSpawn.isPresent()) {
            event.setRespawnLocation(teamSpawn.get());
            return;
        }
        World contestWorld = Bukkit.getWorld(mainConfig.getWorldName());
        if (contestWorld == null || contestWorld.equals(event.getRespawnLocation().getWorld())) {
            return;
        }
        event.setRespawnLocation(contestWorld.getSpawnLocation());
    }

    /**
     * Jedes Verlassen der Contest-Welt (Rueckteleport bei Contest-Ende,
     * Rejoin nach dem Contest, Respawn in der Eingangswelt, Admin-Teleport)
     * nimmt die Contest-Items ab und stellt das vor dem Contest gesicherte
     * Inventar wieder her (siehe rules.md#welten-und-fortbewegung).
     */
    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        if (!event.getFrom().getName().equals(mainConfig.getWorldName())
                || player.getWorld().getName().equals(mainConfig.getWorldName())) {
            return;
        }
        inventoryVaultManager.restoreOrClear(player);
        if (player.getWorld().equals(Bukkit.getWorlds().get(0))) {
            player.setGameMode(GameMode.ADVENTURE);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        scoreboardManager.clear(event.getPlayer());
    }
}
