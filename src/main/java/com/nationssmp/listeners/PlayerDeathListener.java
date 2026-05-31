package com.nationssmp.listeners;

import com.nationssmp.NationsSMP;
import com.nationssmp.data.Nation;
import com.nationssmp.data.NationAnimal;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// ══════════════════════════════════════════════════════════════════════════════
// PlayerDeathListener
// ══════════════════════════════════════════════════════════════════════════════
public class PlayerDeathListener implements Listener {

    private final NationsSMP plugin;
    private final Map<String, String> pendingInheritance = new ConcurrentHashMap<>();

    public PlayerDeathListener(NationsSMP plugin) {
        this.plugin = plugin;
    }

    public void stageInheritance(Player player, String targetNationName) {
        pendingInheritance.put(player.getUniqueId().toString(), targetNationName);
        player.sendMessage(ChatColor.YELLOW + "📜 Inheritance staged → "
            + ChatColor.GOLD + targetNationName);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player dead = event.getEntity();
        Nation deadNation = plugin.getNationManager().getNation(dead.getUniqueId());
        if (deadNation == null || !deadNation.isSetupComplete()) return;

        // 1. Kill the entire herd
        plugin.getAnimalHerdManager().killHerd(dead.getUniqueId());

        Player killer = getKiller(dead);

        // 2. Inheritance
        String inheritTarget = pendingInheritance.remove(dead.getUniqueId().toString());
        if (inheritTarget != null) {
            Nation targetNation = plugin.getNationManager().getNationByName(inheritTarget);
            if (targetNation != null) {
                Player targetPlayer;
                try { targetPlayer = Bukkit.getPlayer(UUID.fromString(targetNation.getPlayerUUID())); }
                catch (Exception e) { targetPlayer = null; }
                if (targetPlayer != null) {
                    plugin.getNationManager().transferEverything(deadNation, targetNation, targetPlayer);
                    for (ItemStack item : dead.getInventory().getContents())
                        if (item != null) targetPlayer.getInventory().addItem(item);
                    event.getDrops().clear();
                }
            }
        }

        if (killer != null) {
            // 3. Martyr check
            if (plugin.getOathManager().isMartyrDeath(dead, killer)) {
                deadNation.applyMartyrTitle();
                plugin.getNationManager().saveNation(deadNation);
                plugin.getMartyrManager().buildMartyrGrave(dead, killer, deadNation);
            }

            // 4. Land transfer
            plugin.getLandManager().transferLandOnKill(dead, killer);

            // 5. Trophy head
            plugin.getTrophyManager().awardTrophyHead(killer, deadNation);

            // 6. Betrayal check
            plugin.getOathManager().checkForBetrayal(killer, dead);

            // 7. Broadcast
            broadcastDeath(dead, killer, deadNation);
        }

        plugin.getNationManager().saveNation(deadNation);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Nation n = plugin.getNationManager().getNation(player.getUniqueId());
            if (n == null || !n.isSetupComplete()) return;
            // Herd does NOT automatically respawn — players lost it on death
            player.sendMessage(ChatColor.YELLOW
                + "Your herd has fallen. Your nation lives on — rebuild your strength.");
        }, 60L);
    }

    @EventHandler
    public void onEntityDamage(EntityDamageByEntityEvent event) {
        // GLITCH is invulnerable
        if (plugin.getGlitchManager().isGlitch(event.getEntity())) {
            event.setCancelled(true);
            return;
        }

        // Herd members should never hurt their owner or allied players
        Entity damager = event.getDamager();
        if (plugin.getAnimalHerdManager().isHerdMob(damager)) {
            if (event.getEntity() instanceof Player victim) {
                // Find the herd owner
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (plugin.getAnimalHerdManager().isOwnedBy(damager, p.getUniqueId())) {
                        // Cancel if victim is the owner or allied
                        if (p.equals(victim)) { event.setCancelled(true); return; }
                        Nation pNation = plugin.getNationManager().getNation(p.getUniqueId());
                        Nation vNation = plugin.getNationManager().getNation(victim.getUniqueId());
                        if (pNation != null && vNation != null
                                && pNation.getAllyNationName() != null
                                && pNation.getAllyNationName().equalsIgnoreCase(vNation.getNationName())) {
                            event.setCancelled(true);
                            return;
                        }
                    }
                }
            }
        }

        // Oath betrayal
        if (event.getEntity() instanceof Player victim && damager instanceof Player attacker)
            plugin.getOathManager().checkForBetrayal(attacker, victim);

        // Obsidian Sword vs Dragon
        if (event.getEntity() instanceof EnderDragon dragon && damager instanceof Player sw) {
            ItemStack hand = sw.getInventory().getItemInMainHand();
            if (plugin.getLegendaryItemManager().isObsidianSword(hand)) {
                event.setCancelled(true);
                plugin.getDragonManager().onObsidianSwordHitDragon(sw, dragon);
            }
        }
    }

    private Player getKiller(Player dead) {
        var cause = dead.getLastDamageCause();
        if (cause instanceof EntityDamageByEntityEvent edbe) {
            if (edbe.getDamager() instanceof Player p) return p;
            if (edbe.getDamager() instanceof Projectile proj
                    && proj.getShooter() instanceof Player p) return p;
        }
        return null;
    }

    private void broadcastDeath(Player dead, Player killer, Nation deadNation) {
        NationAnimal deadAnimal = NationAnimal.byKey(deadNation.getAnimalKey());
        Nation killerNation = plugin.getNationManager().getNation(killer.getUniqueId());
        String killerStr = killerNation != null
            ? NationAnimal.byKey(killerNation.getAnimalKey()).getEmoji()
              + " " + killer.getName() + " OF " + killerNation.getNationName().toUpperCase()
            : killer.getName();
        Bukkit.broadcastMessage(ChatColor.DARK_RED + "☠ " + deadAnimal.getEmoji()
            + " " + dead.getName() + " OF " + deadNation.getNationName().toUpperCase()
            + " has fallen to " + killerStr + "!");
    }
}
