package com.nationssmp.listeners;

import com.nationssmp.NationsSMP;
import com.nationssmp.data.Nation;
import com.nationssmp.data.NationAnimal;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

public class PlayerJoinListener implements Listener {

    private final NationsSMP plugin;

    public PlayerJoinListener(NationsSMP plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Nation nation = plugin.getNationManager().getNation(player.getUniqueId());

        if (nation == null) {
            // Brand-new player — start setup
            Bukkit.getScheduler().runTaskLater(plugin, () ->
                plugin.getNationManager().beginSetup(player), 20L);
            return;
        }

        if (!nation.isSetupComplete()) {
            Bukkit.getScheduler().runTaskLater(plugin, () ->
                plugin.getNationManager().beginSetup(player), 20L);
            return;
        }

        // Restore returning player
        restorePlayer(player, nation);
    }

    private void restorePlayer(Player player, Nation nation) {
        // Name tag
        if (nation.isOathbreaker()) {
            player.setDisplayName(ChatColor.DARK_RED + "[OATHBREAKER] " + player.getName());
            player.setPlayerListName(ChatColor.DARK_RED + "OATHBREAKER " + player.getName());
        } else {
            player.setDisplayName(ChatColor.YELLOW + "[" + nation.getNationName() + "] "
                + player.getName());
        }

        // Spawn herd on a delay (world needs to be ready)
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            plugin.getAnimalHerdManager().spawnHerd(player, nation);
        }, 60L);

        // Enforce legendary item restrictions
        Bukkit.getScheduler().runTaskLater(plugin, () ->
            plugin.getLegendaryItemManager().enforceItemRestrictions(player), 40L);

        NationAnimal animal = NationAnimal.byKey(nation.getAnimalKey());
        player.sendMessage(ChatColor.GOLD + "Welcome back, "
            + animal.getEmoji() + " " + ChatColor.YELLOW + nation.getNationName() + "!");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        // Despawn herd cleanly so mobs don't roam the world
        plugin.getAnimalHerdManager().despawnHerd(player.getUniqueId());
        // Save nation
        Nation n = plugin.getNationManager().getNation(player.getUniqueId());
        if (n != null) plugin.getNationManager().saveNation(n);
    }
}
