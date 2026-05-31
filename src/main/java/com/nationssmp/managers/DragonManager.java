package com.nationssmp.managers;

import com.nationssmp.NationsSMP;
import com.nationssmp.data.Nation;
import com.nationssmp.data.NationAnimal;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

/**
 * Perfected Iron Throne + Dragon Allegiance system.
 *
 * The Castle:
 *   Auto-spawns in The End the first time any player enters.
 *   Made of Obsidian + Purpur. Permanently indestructible.
 *
 * The Iron Throne:
 *   A special block inside the castle. Right-click = claim.
 *   After being claimed it relocates to a new spot in the castle.
 *   The throne block is tracked and indestructible.
 *
 * The Dragon:
 *   Spawned when throne is first claimed.
 *   Fights for whoever last sat the throne.
 *   Actively targets enemy players in The End.
 *   Switches owner the moment a new player claims the throne.
 *   /summondragon reveals its coordinates.
 *   One-shot killed by the Obsidian Sword.
 */
public class DragonManager {

    private final NationsSMP plugin;
    private final NationManager nationManager;
    private final FileConfiguration cfg;

    private boolean castleBuilt      = false;
    private Location castleOrigin    = null;
    private Location throneLocation  = null;
    private String throneOwnerUUID   = null;   // player UUID
    private UUID dragonUUID          = null;   // entity UUID of active dragon

    private final Set<String> protectedBlocks = new HashSet<>(); // "w:x:y:z"
    private BukkitTask dragonAiTask = null;

    public DragonManager(NationsSMP plugin, NationManager nationManager) {
        this.plugin = plugin;
        this.nationManager = nationManager;
        this.cfg = plugin.getDataManager().getThroneConfig();
        load();
    }

    // ── Persistence ───────────────────────────────────────────────────────────

    private void load() {
        castleBuilt     = cfg.getBoolean("castleBuilt", false);
        throneOwnerUUID = cfg.getString("throneOwner");
        String du       = cfg.getString("dragonUUID");
        if (du != null) try { dragonUUID = UUID.fromString(du); } catch (Exception ignored) {}

        if (cfg.contains("throne.world")) {
            World w = Bukkit.getWorld(cfg.getString("throne.world", "world_the_end"));
            if (w != null)
                throneLocation = new Location(w,
                    cfg.getDouble("throne.x"), cfg.getDouble("throne.y"), cfg.getDouble("throne.z"));
        }
        if (cfg.contains("castle.world")) {
            World w = Bukkit.getWorld(cfg.getString("castle.world", "world_the_end"));
            if (w != null)
                castleOrigin = new Location(w,
                    cfg.getDouble("castle.x"), cfg.getDouble("castle.y"), cfg.getDouble("castle.z"));
        }
        protectedBlocks.addAll(cfg.getStringList("protected"));

        // Resume dragon AI if there's an owner
        if (throneOwnerUUID != null) {
            Bukkit.getScheduler().runTaskLater(plugin, this::resumeDragonAI, 100L);
        }
    }

    private void save() {
        cfg.set("castleBuilt",  castleBuilt);
        cfg.set("throneOwner",  throneOwnerUUID);
        cfg.set("dragonUUID",   dragonUUID != null ? dragonUUID.toString() : null);
        if (throneLocation != null) {
            cfg.set("throne.world", throneLocation.getWorld().getName());
            cfg.set("throne.x", throneLocation.getX());
            cfg.set("throne.y", throneLocation.getY());
            cfg.set("throne.z", throneLocation.getZ());
        }
        if (castleOrigin != null) {
            cfg.set("castle.world", castleOrigin.getWorld().getName());
            cfg.set("castle.x", castleOrigin.getX());
            cfg.set("castle.y", castleOrigin.getY());
            cfg.set("castle.z", castleOrigin.getZ());
        }
        cfg.set("protected", new ArrayList<>(protectedBlocks));
        plugin.getDataManager().saveThrone();
    }

    // ── Castle ────────────────────────────────────────────────────────────────

    public void ensureCastleBuilt(World endWorld) {
        if (castleBuilt) return;
        castleBuilt  = true;
        castleOrigin = new Location(endWorld, 200, 65, 200);

        Bukkit.getScheduler().runTask(plugin, () -> {
            buildCastle(castleOrigin);
            placeThroneAt(pickNewThroneSpot());
            save();
            plugin.getLogger().info("[NationsSMP] Iron Throne castle built in The End.");
        });
    }

    private void buildCastle(Location o) {
        World w = o.getWorld();
        int ox = o.getBlockX(), oy = o.getBlockY(), oz = o.getBlockZ();
        int S  = 16; // side length

        // Floor
        for (int x = 0; x <= S; x++)
            for (int z = 0; z <= S; z++)
                w.getBlockAt(ox+x, oy, oz+z).setType(Material.OBSIDIAN);

        // Walls (4 sides, 9 high)
        for (int h = 1; h <= 9; h++) {
            for (int i = 0; i <= S; i++) {
                place(w, ox+i, oy+h, oz,   Material.PURPUR_BLOCK);
                place(w, ox+i, oy+h, oz+S, Material.PURPUR_BLOCK);
                place(w, ox,   oy+h, oz+i, Material.PURPUR_BLOCK);
                place(w, ox+S, oy+h, oz+i, Material.PURPUR_BLOCK);
            }
        }
        // Corner towers (3 extra high)
        for (int h = 10; h <= 12; h++)
            for (int[] c : new int[][]{{0,0},{0,S},{S,0},{S,S}})
                w.getBlockAt(ox+c[0], oy+h, oz+c[1]).setType(Material.PURPUR_PILLAR);

        // Entrance (south wall, centre)
        for (int h = 1; h <= 3; h++) {
            w.getBlockAt(ox+7, oy+h, oz).setType(Material.AIR);
            w.getBlockAt(ox+8, oy+h, oz).setType(Material.AIR);
            w.getBlockAt(ox+9, oy+h, oz).setType(Material.AIR);
        }

        // Ceiling torches
        for (int x = 3; x < S-2; x += 4)
            for (int z = 3; z < S-2; z += 4)
                w.getBlockAt(ox+x, oy+9, oz+z).setType(Material.SEA_LANTERN);
    }

    private void place(World w, int x, int y, int z, Material m) {
        Block b = w.getBlockAt(x, y, z);
        b.setType(m);
        protect(b);
    }

    // ── Throne ────────────────────────────────────────────────────────────────

    private void placeThroneAt(Location loc) {
        if (loc == null) return;
        World w = loc.getWorld();
        int x = loc.getBlockX(), y = loc.getBlockY(), z = loc.getBlockZ();

        // Base platform
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                Block b = w.getBlockAt(x+dx, y-1, z+dz);
                b.setType(Material.PURPUR_SLAB);
                protect(b);
            }

        // Throne seat
        Block seat = w.getBlockAt(x, y, z);
        seat.setType(Material.OBSIDIAN);
        protect(seat);

        // Back pillar
        Block back = w.getBlockAt(x, y+1, z+1);
        back.setType(Material.PURPUR_PILLAR);
        protect(back);
        Block top = w.getBlockAt(x, y+2, z+1);
        top.setType(Material.PURPUR_PILLAR);
        protect(top);

        // Armrests
        Block armL = w.getBlockAt(x-1, y, z);
        Block armR = w.getBlockAt(x+1, y, z);
        armL.setType(Material.PURPUR_SLAB);
        armR.setType(Material.PURPUR_SLAB);
        protect(armL); protect(armR);

        // Glowing crown ArmorStand above throne
        Location standLoc = new Location(w, x+0.5, y+2.5, z+0.5);
        w.spawn(standLoc, ArmorStand.class, stand -> {
            stand.setCustomName(ChatColor.GOLD + "" + ChatColor.BOLD + "✦ IRON THRONE ✦");
            stand.setCustomNameVisible(true);
            stand.setGravity(false);
            stand.setInvulnerable(true);
            stand.setVisible(false);
            ItemStack crown = new ItemStack(Material.GOLDEN_HELMET);
            ItemMeta m2 = crown.getItemMeta();
            if (m2 != null) { m2.setDisplayName(ChatColor.GOLD + "Iron Crown"); crown.setItemMeta(m2); }
            stand.getEquipment().setHelmet(crown);
        });

        throneLocation = loc;
    }

    private Location pickNewThroneSpot() {
        if (castleOrigin == null) return null;
        Random r = new Random();
        int ox = castleOrigin.getBlockX(), oy = castleOrigin.getBlockY(), oz = castleOrigin.getBlockZ();
        // Pick a random interior spot (3..13 on both axes, avoiding walls)
        int x = ox + 3 + r.nextInt(10);
        int z = oz + 3 + r.nextInt(10);
        return new Location(castleOrigin.getWorld(), x, oy + 1, z);
    }

    // ── Throne Interaction ────────────────────────────────────────────────────

    public void onThroneInteract(Player player) {
        Nation nation = nationManager.getNation(player.getUniqueId());
        if (nation == null || !nation.isSetupComplete()) {
            player.sendMessage(ChatColor.RED + "You have no nation. The throne ignores you.");
            return;
        }

        boolean hadOwner = throneOwnerUUID != null;
        String prev = throneOwnerUUID;
        throneOwnerUUID = player.getUniqueId().toString();

        // Give coordinates of dragon
        Location dLoc = ensureDragonExists(player.getWorld());
        player.sendMessage(ChatColor.GOLD + "✦ THE IRON THRONE ACCEPTS YOU ✦");
        player.sendMessage(ChatColor.YELLOW + "The Dragon awaits at: "
            + ChatColor.WHITE + dLoc.getBlockX() + ", " + dLoc.getBlockY()
            + ", " + dLoc.getBlockZ());
        player.sendMessage(ChatColor.GRAY + "Use " + ChatColor.WHITE + "/summondragon"
            + ChatColor.GRAY + " to command it.");

        String emoji = nation.getAnimalKey() != null
            ? NationAnimal.byKey(nation.getAnimalKey()).getEmoji() : "⚔";

        Bukkit.broadcastMessage(emoji + " " + ChatColor.GOLD
            + player.getName() + " OF " + nation.getNationName().toUpperCase()
            + ChatColor.YELLOW + " HAS CLAIMED THE IRON THRONE!");
        if (hadOwner)
            Bukkit.broadcastMessage(ChatColor.GRAY + "🐉 The Dragon has switched allegiance!");

        // Switch dragon AI to new owner
        stopDragonAI();
        startDragonAI(player);

        // Relocate throne after a short delay (the player stepped off)
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            // Clear old throne structure (just the seat block)
            if (throneLocation != null) {
                throneLocation.getBlock().setType(Material.AIR);
            }
            Location newSpot = pickNewThroneSpot();
            placeThroneAt(newSpot);
            Bukkit.broadcastMessage(ChatColor.DARK_PURPLE
                + "The Iron Throne has vanished to a new hiding place within the castle...");
            save();
        }, 80L);

        save();
    }

    // ── Dragon ────────────────────────────────────────────────────────────────

    private Location ensureDragonExists(World preferredWorld) {
        // Try to find existing dragon by UUID
        if (dragonUUID != null) {
            for (World w : Bukkit.getWorlds()) {
                if (w.getEnvironment() != World.Environment.THE_END) continue;
                for (Entity e : w.getEntities()) {
                    if (e instanceof EnderDragon d && d.getUniqueId().equals(dragonUUID)) {
                        return d.getLocation();
                    }
                }
            }
        }

        // Spawn fresh dragon in The End
        World endWorld = null;
        for (World w : Bukkit.getWorlds())
            if (w.getEnvironment() == World.Environment.THE_END) { endWorld = w; break; }
        if (endWorld == null) endWorld = preferredWorld;

        Location spawnLoc = new Location(endWorld, 0, 80, 0);
        EnderDragon dragon = (EnderDragon) endWorld.spawnEntity(spawnLoc, EntityType.ENDER_DRAGON);
        dragonUUID = dragon.getUniqueId();
        save();
        return spawnLoc;
    }

    private EnderDragon findDragon() {
        if (dragonUUID == null) return null;
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() != World.Environment.THE_END) continue;
            for (Entity e : w.getEntities())
                if (e instanceof EnderDragon d && d.getUniqueId().equals(dragonUUID)) return d;
        }
        return null;
    }

    public void summonDragonForPlayer(Player player) {
        if (!isThroneOwner(player)) {
            player.sendMessage(ChatColor.RED
                + "You do not sit the Iron Throne. The Dragon ignores you.");
            return;
        }
        Location loc = ensureDragonExists(player.getWorld());
        player.sendMessage(ChatColor.GOLD + "🐉 The Dragon stirs at: "
            + ChatColor.WHITE + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ());
        player.sendMessage(ChatColor.GRAY + "Enter The End to see it fight for you.");
        startDragonAI(player);
    }

    // ── Dragon AI ─────────────────────────────────────────────────────────────

    private void startDragonAI(Player owner) {
        stopDragonAI();
        Nation ownerNation = nationManager.getNation(owner.getUniqueId());

        dragonAiTask = new BukkitRunnable() {
            @Override
            public void run() {
                EnderDragon dragon = findDragon();
                if (dragon == null || dragon.isDead()) {
                    // Dragon was killed — respawn it
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        ensureDragonExists(Bukkit.getWorlds().stream()
                            .filter(w -> w.getEnvironment() == World.Environment.THE_END)
                            .findFirst().orElse(Bukkit.getWorlds().get(0)));
                        plugin.getLogger().info("[NationsSMP] Dragon respawned.");
                    }, 200L);
                    cancel();
                    return;
                }

                World endWorld = dragon.getWorld();

                // Find nearest enemy of the throne owner who is in The End
                Player target = null;
                double closest = 150;
                for (Player p : endWorld.getPlayers()) {
                    if (p.getUniqueId().toString().equals(throneOwnerUUID)) continue;
                    Nation pNation = nationManager.getNation(p.getUniqueId());
                    // Skip allies
                    if (ownerNation != null && pNation != null
                            && ownerNation.getAllyNationName() != null
                            && ownerNation.getAllyNationName().equalsIgnoreCase(pNation.getNationName()))
                        continue;

                    double d = p.getLocation().distance(dragon.getLocation());
                    if (d < closest) { closest = d; target = p; }
                }

                if (target != null) {
                    // Dragon flies toward target and damages them
                    target.damage(8, dragon);
                    dragon.teleport(target.getLocation().clone().add(0, 12, 0));
                    if (Math.random() < 0.3) {
                        target.getWorld().spawnParticle(
                            Particle.DRAGON_BREATH, target.getLocation(), 20, 1, 1, 1);
                    }
                }
            }
        }.runTaskTimer(plugin, 40L, 40L); // every 2 seconds
    }

    private void stopDragonAI() {
        if (dragonAiTask != null) {
            dragonAiTask.cancel();
            dragonAiTask = null;
        }
    }

    private void resumeDragonAI() {
        if (throneOwnerUUID == null) return;
        Player owner = Bukkit.getPlayer(UUID.fromString(throneOwnerUUID));
        // Owner may be offline — that's fine, AI will start when they use /summondragon
        if (owner != null && owner.isOnline()) startDragonAI(owner);
    }

    public void onObsidianSwordHitDragon(Player wielder, EnderDragon dragon) {
        dragon.setHealth(0);
        dragonUUID = null;

        Nation n = nationManager.getNation(wielder.getUniqueId());
        String nation = n != null ? n.getNationName() : wielder.getName();

        Bukkit.broadcastMessage("");
        Bukkit.broadcastMessage(ChatColor.DARK_PURPLE + "🐉 THE DRAGON HAS FALLEN!");
        Bukkit.broadcastMessage(ChatColor.YELLOW + wielder.getName()
            + " OF " + nation.toUpperCase()
            + " slew the Dragon with the Obsidian Sword!");
        Bukkit.broadcastMessage(ChatColor.GRAY
            + "The Dragon will respawn... and the Iron Throne waits for a new ruler.");
        Bukkit.broadcastMessage("");

        save();
    }

    // ── Block protection ──────────────────────────────────────────────────────

    private void protect(Block b) {
        protectedBlocks.add(b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ());
    }

    public boolean isProtected(Block b) {
        return protectedBlocks.contains(b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ());
    }

    public boolean isThroneBlock(Block b) {
        if (throneLocation == null) return false;
        return b.getX() == throneLocation.getBlockX()
            && b.getY() == throneLocation.getBlockY()
            && b.getZ() == throneLocation.getBlockZ()
            && b.getWorld().equals(throneLocation.getWorld());
    }

    // ── Getters ───────────────────────────────────────────────────────────────

    public boolean isThroneOwner(Player p) {
        return p.getUniqueId().toString().equals(throneOwnerUUID);
    }

    public boolean isCastleBuilt() { return castleBuilt; }
    public Location getThroneLocation() { return throneLocation; }

    public void shutdown() { stopDragonAI(); }
}
