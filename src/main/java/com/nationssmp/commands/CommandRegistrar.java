package com.nationssmp.commands;

import com.nationssmp.NationsSMP;
import com.nationssmp.data.Nation;
import com.nationssmp.data.NationAnimal;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

// ══════════════════════════════════════════════════════════════════════════════
// /herd — manage the animal herd (replaces /army)
// ══════════════════════════════════════════════════════════════════════════════
class HerdCommand implements CommandExecutor {
    private final NationsSMP plugin;
    HerdCommand(NationsSMP p) { this.plugin = p; }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player player)) return true;
        Nation nation = plugin.getNationManager().getNation(player.getUniqueId());
        if (nation == null || !nation.isSetupComplete()) {
            player.sendMessage(ChatColor.RED + "You have not established your nation yet."); return true;
        }

        String sub = args.length > 0 ? args[0].toLowerCase() : "status";
        NationAnimal animal = NationAnimal.byKey(nation.getAnimalKey());

        switch (sub) {
            case "status" -> {
                int count = plugin.getAnimalHerdManager().getLiveCount(player.getUniqueId());
                player.sendMessage(ChatColor.GOLD + "── Herd Status ──────────────────");
                player.sendMessage(ChatColor.YELLOW + "Animal: " + animal.getEmoji()
                    + " " + animal.getDisplayName());
                player.sendMessage(ChatColor.YELLOW + "Alive: " + ChatColor.WHITE
                    + count + "/" + plugin.getAnimalHerdManager().HERD_SIZE);
            }
            case "call" -> {
                plugin.getAnimalHerdManager().spawnHerd(player, nation);
                player.sendMessage(ChatColor.GREEN + animal.getEmoji()
                    + " Your herd has been called back!");
            }
            case "dismiss" -> {
                plugin.getAnimalHerdManager().despawnHerd(player.getUniqueId());
                player.sendMessage(ChatColor.YELLOW + animal.getEmoji()
                    + " Your herd has been dismissed.");
            }
            default -> {
                player.sendMessage(ChatColor.GOLD + "── Herd Commands ────────────────");
                player.sendMessage(ChatColor.YELLOW + "/herd status" + ChatColor.WHITE + " — show herd info");
                player.sendMessage(ChatColor.YELLOW + "/herd call"   + ChatColor.WHITE + " — respawn your herd");
                player.sendMessage(ChatColor.YELLOW + "/herd dismiss" + ChatColor.WHITE + " — dismiss your herd");
            }
        }
        return true;
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// /nation
// ══════════════════════════════════════════════════════════════════════════════
class NationCommand implements CommandExecutor {
    private final NationsSMP plugin;
    NationCommand(NationsSMP p) { this.plugin = p; }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player player)) return true;
        Nation nation = plugin.getNationManager().getNation(player.getUniqueId());
        if (nation == null || !nation.isSetupComplete()) {
            player.sendMessage(ChatColor.RED + "Your nation is not yet established."); return true;
        }
        String sub = args.length > 0 ? args[0].toLowerCase() : "info";
        switch (sub) {
            case "info" -> {
                NationAnimal animal = NationAnimal.byKey(nation.getAnimalKey());
                player.sendMessage(ChatColor.GOLD + "── " + nation.getNationName() + " ──");
                player.sendMessage(ChatColor.YELLOW + "Title:  " + ChatColor.WHITE + nation.getTitle());
                player.sendMessage(ChatColor.YELLOW + "Motto:  " + ChatColor.GRAY + "\"" + nation.getMotto() + "\"");
                player.sendMessage(ChatColor.YELLOW + "Animal: " + animal.getEmoji() + " " + animal.getDisplayName());
                player.sendMessage(ChatColor.YELLOW + "Herd:   " + ChatColor.WHITE
                    + plugin.getAnimalHerdManager().getLiveCount(player.getUniqueId()) + "/50");
                if (nation.getAllyNationName() != null)
                    player.sendMessage(ChatColor.YELLOW + "Ally:   " + ChatColor.GREEN + nation.getAllyNationName());
                if (nation.isOathbreaker())
                    player.sendMessage(ChatColor.DARK_RED + "⚠ OATHBREAKER ⚠");
                if (nation.isMartyr())
                    player.sendMessage(ChatColor.GOLD + "✦ MARTYR ✦");
                player.sendMessage(ChatColor.YELLOW + "Land:   " + ChatColor.WHITE
                    + nation.getClaimedChunks().size() + " chunk(s)");
            }
            case "animals" -> {
                player.sendMessage(ChatColor.GOLD + "── Animals ──────────────────────");
                for (NationAnimal a : NationAnimal.values()) {
                    boolean taken = plugin.getNationManager().animalTaken(a.getKey())
                        && !a.getKey().equalsIgnoreCase(nation.getAnimalKey());
                    player.sendMessage(a.getEmoji() + " " + a.getDisplayName()
                        + (taken ? ChatColor.RED + " (taken)" : ChatColor.GREEN + " (free)"));
                }
            }
            default -> player.sendMessage(ChatColor.RED + "Usage: /nation info | animals");
        }
        return true;
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// /givebots <nationName>  — stage inheritance before death
// ══════════════════════════════════════════════════════════════════════════════
class GivebotsCommand implements CommandExecutor {
    private final NationsSMP plugin;
    GivebotsCommand(NationsSMP p) { this.plugin = p; }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player player)) return true;
        if (args.length == 0) { player.sendMessage(ChatColor.RED + "Usage: /givebots <nationName>"); return true; }
        Nation target = plugin.getNationManager().getNationByName(args[0]);
        if (target == null) { player.sendMessage(ChatColor.RED + "Nation '" + args[0] + "' not found."); return true; }
        plugin.getDeathListener().stageInheritance(player, args[0]);
        return true;
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// /I BEAR OATH TO <player> <title> OF <nation>
// ══════════════════════════════════════════════════════════════════════════════
class OathCommand implements CommandExecutor {
    private final NationsSMP plugin;
    OathCommand(NationsSMP p) { this.plugin = p; }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player player)) return true;
        if (args.length < 4) {
            player.sendMessage(ChatColor.RED + "Usage: /I BEAR OATH TO <player> <title> OF <nation>");
            return true;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 3; i < args.length; i++) { if (i > 3) sb.append(" "); sb.append(args[i]); }
        plugin.getOathManager().processOathCommand(player, sb.toString());
        return true;
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// /bookcommand <playerName>
// ══════════════════════════════════════════════════════════════════════════════
class BookCommand implements CommandExecutor {
    private final NationsSMP plugin;
    BookCommand(NationsSMP p) { this.plugin = p; }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player player)) return true;
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (!plugin.getLegendaryItemManager().isBookOfCommand(hand)) {
            player.sendMessage(ChatColor.RED + "You must hold the Book of Command."); return true;
        }
        if (args.length == 0) { player.sendMessage(ChatColor.DARK_PURPLE + "Usage: /bookcommand <playerName>"); return true; }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null || !target.isOnline()) { player.sendMessage(ChatColor.RED + "Player not found."); return true; }
        if (target.equals(player)) { player.sendMessage(ChatColor.RED + "Cannot target yourself."); return true; }

        for (ItemStack item : target.getInventory().getContents())
            if (item != null) player.getInventory().addItem(item);
        target.getInventory().clear();
        target.setHealth(0);
        hand.setAmount(0);

        Nation cn = plugin.getNationManager().getNation(player.getUniqueId());
        Nation tn = plugin.getNationManager().getNation(target.getUniqueId());
        Bukkit.broadcastMessage(ChatColor.DARK_PURPLE + "📖 THE BOOK OF COMMAND HAS SPOKEN!");
        Bukkit.broadcastMessage(ChatColor.YELLOW + player.getName()
            + " OF " + (cn != null ? cn.getNationName() : player.getName()).toUpperCase()
            + ChatColor.WHITE + " condemned "
            + ChatColor.RED + target.getName()
            + " OF " + (tn != null ? tn.getNationName() : target.getName()).toUpperCase());
        Bukkit.broadcastMessage(ChatColor.GRAY + "The Book vanishes into ash.");
        return true;
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// /summondragon
// ══════════════════════════════════════════════════════════════════════════════
class SummonDragonCommand implements CommandExecutor {
    private final NationsSMP plugin;
    SummonDragonCommand(NationsSMP p) { this.plugin = p; }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player player)) return true;
        plugin.getDragonManager().summonDragonForPlayer(player);
        return true;
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// /nsadmin
// ══════════════════════════════════════════════════════════════════════════════
class AdminCommand implements CommandExecutor {
    private final NationsSMP plugin;
    AdminCommand(NationsSMP p) { this.plugin = p; }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("nationssmp.admin")) { sender.sendMessage(ChatColor.RED + "No permission."); return true; }
        if (args.length == 0) {
            sender.sendMessage("/nsadmin spawnitems | resetglitch | resetthrone | listlands | spawnherd | killherd");
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "spawnitems" -> {
                plugin.getDataManager().getLegendaryConfig().set("spawned", false);
                plugin.getDataManager().saveLegendary();
                sender.sendMessage(ChatColor.GREEN + "Items reset. Restart server to respawn them.");
            }
            case "resetglitch" -> {
                plugin.getGlitchManager().resetForAdmin();
                sender.sendMessage(ChatColor.GREEN + "Glitch and Obsidian Sword fully reset.");
            }
            case "resetthrone" -> {
                plugin.getDataManager().getThroneConfig().set("castleBuilt", false);
                plugin.getDataManager().saveThrone();
                sender.sendMessage(ChatColor.GREEN + "Throne reset. Will rebuild on next End entry.");
            }
            case "listlands" -> {
                for (Nation n : plugin.getNationManager().getAllNations())
                    sender.sendMessage(ChatColor.YELLOW + n.getNationName()
                        + ": " + n.getClaimedChunks().size() + " chunks");
            }
            case "spawnherd" -> {
                if (!(sender instanceof Player p)) return true;
                Nation n = plugin.getNationManager().getNation(p.getUniqueId());
                if (n != null) plugin.getAnimalHerdManager().spawnHerd(p, n);
            }
            case "killherd" -> {
                if (!(sender instanceof Player p)) return true;
                plugin.getAnimalHerdManager().despawnHerd(p.getUniqueId());
                sender.sendMessage(ChatColor.GREEN + "Herd despawned.");
            }
            case "givesword" -> {
                if (!(sender instanceof Player p)) return true;
                p.getInventory().addItem(plugin.getLegendaryItemManager().buildObsidianSword());
                sender.sendMessage(ChatColor.GREEN + "Obsidian Sword given.");
            }
            default -> sender.sendMessage(ChatColor.RED + "Unknown subcommand.");
        }
        return true;
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// Registrar
// ══════════════════════════════════════════════════════════════════════════════
public class CommandRegistrar {
    public static void registerAll(NationsSMP plugin) {
        plugin.getCommand("herd")        .setExecutor(new HerdCommand(plugin));
        plugin.getCommand("nation")      .setExecutor(new NationCommand(plugin));
        plugin.getCommand("givebots")    .setExecutor(new GivebotsCommand(plugin));
        plugin.getCommand("I")           .setExecutor(new OathCommand(plugin));
        plugin.getCommand("bookcommand") .setExecutor(new BookCommand(plugin));
        plugin.getCommand("summondragon").setExecutor(new SummonDragonCommand(plugin));
        plugin.getCommand("nsadmin")     .setExecutor(new AdminCommand(plugin));
    }
}
