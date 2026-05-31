package com.nationssmp.managers;

import com.nationssmp.NationsSMP;
import com.nationssmp.data.Nation;
import com.nationssmp.data.NationAnimal;
import org.bukkit.*;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.UUID;

/**
 * Perfected GLITCH system.
 *
 * The Obsidian Sword is placed in a Deep Dark chest.
 * The moment a player picks it up → 50-hour countdown begins.
 * GLITCH (unkillable Skeleton) spawns and tracks whoever holds the sword.
 * If the sword is passed, GLITCH follows the new holder.
 * Exactly at 50 hours → holder is killed, sword vanishes, GLITCH despawns.
 * If sword stays in a chest forever → timer never starts.
 *
 * Countdown broadcasts:
 *   45h, 48h, 49h remaining → warning
 *   Last 5 hours → every hour
 *   Last 30 min → every 5 min
 *   Last 5 min → every minute
 */
public class GlitchManager {

    public static final String META_GLITCH = "is_glitch";
    private static final long MS_50H       = 50L * 3_600_000L; // 50 hours in ms
    private static final long MS_HOUR      = 3_600_000L;
    private static final long MS_MIN       = 60_000L;

    private final NationsSMP plugin;
    private final NationManager nationManager;
    private final LegendaryItemManager legendaryItems;
    private final FileConfiguration cfg;

    // ── State ─────────────────────────────────────────────────────────────────
    private boolean  active           = false;
    private long     lootTimeMs       = 0;
    private String   currentHolderUID = null;
    private UUID     glitchEntityUUID = null;
    private boolean  obsidianInjected = false;

    // ── Scheduled tasks ───────────────────────────────────────────────────────
    private BukkitTask countdownTask = null;
    private BukkitTask chaseTask     = null;
    private BukkitTask scanTask      = null;

    public GlitchManager(NationsSMP plugin, NationManager nationManager,
                         LegendaryItemManager legendaryItems) {
        this.plugin        = plugin;
        this.nationManager = nationManager;
        this.legendaryItems = legendaryItems;
        this.cfg           = plugin.getDataManager().getGlitchConfig();
        load();
        startScanTask();
        if (active) {
            startCountdownTask();
            startChaseTask();
        }
    }

    // ── Persistence ───────────────────────────────────────────────────────────

    private void load() {
        active           = cfg.getBoolean("active",          false);
        lootTimeMs       = cfg.getLong("lootTime",           0);
        currentHolderUID = cfg.getString("holderUID");
        obsidianInjected = cfg.getBoolean("obsidianInjected", false);
        String gu = cfg.getString("glitchEntityUUID");
        if (gu != null) try { glitchEntityUUID = UUID.fromString(gu); } catch (Exception ignored) {}
        plugin.getLogger().info("[NationsSMP] Glitch state loaded. Active=" + active);
    }

    private void save() {
        cfg.set("active",            active);
        cfg.set("lootTime",          lootTimeMs);
        cfg.set("holderUID",         currentHolderUID);
        cfg.set("glitchEntityUUID",  glitchEntityUUID != null ? glitchEntityUUID.toString() : null);
        cfg.set("obsidianInjected",  obsidianInjected);
        plugin.getDataManager().saveGlitch();
    }

    // ── Trigger on first loot ─────────────────────────────────────────────────

    public void onSwordFirstLooted(Player player) {
        if (active) return; // already running
        active           = true;
        lootTimeMs       = System.currentTimeMillis();
        currentHolderUID = player.getUniqueId().toString();
        save();

        spawnGlitch(player.getLocation());
        startCountdownTask();
        startChaseTask();

        Bukkit.broadcastMessage("");
        Bukkit.broadcastMessage(ChatColor.DARK_GRAY + "▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓");
        Bukkit.broadcastMessage(ChatColor.GRAY + "  THE OBSIDIAN SWORD HAS BEEN LOOTED");
        Bukkit.broadcastMessage(ChatColor.DARK_RED + "  G̶L̶I̶T̶C̶H̶  A̶W̶A̶K̶E̶N̶S̶.");
        Bukkit.broadcastMessage(ChatColor.DARK_GRAY + "  50 hours. That is all you have.");
        Bukkit.broadcastMessage(ChatColor.DARK_GRAY + "▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓");
        Bukkit.broadcastMessage("");
    }

    public void onSwordTransferred(Player newHolder) {
        currentHolderUID = newHolder.getUniqueId().toString();
        save();
        teleportGlitchTo(newHolder);
        newHolder.sendMessage(ChatColor.DARK_GRAY
            + "Something cold follows you now...");
        Bukkit.broadcastMessage(ChatColor.DARK_GRAY
            + "☠ GLITCH shifts its gaze... The sword has changed hands.");
    }

    // ── Scan task — finds current sword holder every 2 seconds ───────────────

    private void startScanTask() {
        scanTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (!active) return;
                Player holder = findSwordHolder();
                String newUID = holder != null ? holder.getUniqueId().toString() : null;
                if (newUID != null && !newUID.equals(currentHolderUID)) {
                    // Sword passed to someone else
                    currentHolderUID = newUID;
                    save();
                    teleportGlitchTo(holder);
                    Bukkit.broadcastMessage(ChatColor.DARK_GRAY
                        + "☠ GLITCH turns its hollow eyes... the sword has changed hands.");
                }
            }
        }.runTaskTimer(plugin, 40L, 40L);
    }

    // ── Countdown task — tracks time, broadcasts warnings, triggers kill ──────

    private void startCountdownTask() {
        if (countdownTask != null) countdownTask.cancel();

        // Warning thresholds (remaining ms → message shown)
        final long[] hourWarnings = {
            49 * MS_HOUR, 48 * MS_HOUR, 45 * MS_HOUR,
            5 * MS_HOUR, 4 * MS_HOUR, 3 * MS_HOUR, 2 * MS_HOUR, 1 * MS_HOUR
        };
        final long[] minuteWarnings = {
            30 * MS_MIN, 25 * MS_MIN, 20 * MS_MIN, 15 * MS_MIN,
            10 * MS_MIN, 5 * MS_MIN, 4 * MS_MIN, 3 * MS_MIN, 2 * MS_MIN, 1 * MS_MIN
        };

        final boolean[] hourFired   = new boolean[hourWarnings.length];
        final boolean[] minuteFired = new boolean[minuteWarnings.length];

        countdownTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (!active) { cancel(); return; }

                long elapsed   = System.currentTimeMillis() - lootTimeMs;
                long remaining = MS_50H - elapsed;

                if (remaining <= 0) {
                    triggerKill();
                    cancel();
                    return;
                }

                // Hour warnings
                for (int i = 0; i < hourWarnings.length; i++) {
                    if (!hourFired[i] && remaining <= hourWarnings[i]) {
                        hourFired[i] = true;
                        broadcastWarning(remaining);
                    }
                }
                // Minute warnings (last 30 min)
                if (remaining <= 30 * MS_MIN) {
                    for (int i = 0; i < minuteWarnings.length; i++) {
                        if (!minuteFired[i] && remaining <= minuteWarnings[i]) {
                            minuteFired[i] = true;
                            broadcastWarning(remaining);
                        }
                    }
                }
            }
        }.runTaskTimer(plugin, 20L, 200L); // check every 10 seconds
    }

    private void broadcastWarning(long remainingMs) {
        long hours   = remainingMs / MS_HOUR;
        long minutes = (remainingMs % MS_HOUR) / MS_MIN;
        String time;
        if (hours > 0)     time = hours + "h " + minutes + "m";
        else               time = minutes + " minute" + (minutes == 1 ? "" : "s");

        String name  = getHolderName();
        String urgency = remainingMs < 5 * MS_MIN
            ? ChatColor.DARK_RED + "" + ChatColor.BOLD
            : ChatColor.DARK_GRAY.toString();

        Bukkit.broadcastMessage(urgency + "☠ GLITCH: " + ChatColor.GRAY
            + time + " remain. " + (name != null ? name + " holds the sword." : ""));
    }

    // ── Chase task — GLITCH follows holder every second ───────────────────────

    private void startChaseTask() {
        if (chaseTask != null) chaseTask.cancel();

        chaseTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (!active) { cancel(); return; }
                if (currentHolderUID == null) return;

                Player holder;
                try { holder = Bukkit.getPlayer(UUID.fromString(currentHolderUID)); }
                catch (Exception e) { return; }
                if (holder == null || !holder.isOnline()) return;

                Entity glitch = getGlitchEntity();
                if (glitch == null || glitch.isDead()) {
                    spawnGlitch(holder.getLocation());
                    return;
                }
                if (!(glitch instanceof LivingEntity le)) return;

                // Make GLITCH completely invulnerable every tick
                le.setInvulnerable(true);
                le.setHealth(le.getMaxHealth()); // keep at full health

                double dist = glitch.getLocation().distance(holder.getLocation());
                if (dist > 60) {
                    // Teleport close
                    glitch.teleport(holder.getLocation().clone().add(2, 0, 2));
                } else if (dist > 4) {
                    // Float toward holder
                    var dir = holder.getLocation().toVector()
                        .subtract(glitch.getLocation().toVector())
                        .normalize().multiply(0.5);
                    dir.setY(0.15);
                    glitch.setVelocity(dir);
                }

                // Eerie particles
                holder.getWorld().spawnParticle(
                    Particle.SPELL_WITCH, glitch.getLocation().add(0, 1, 0), 4, 0.3, 0.3, 0.3, 0);

                // Ambient sound near holder
                if (dist < 15) {
                    holder.playSound(holder.getLocation(),
                        Sound.AMBIENT_CAVE, 0.3f, 0.5f);
                }
            }
        }.runTaskTimer(plugin, 20L, 20L);
    }

    // ── Kill at hour 50 ───────────────────────────────────────────────────────

    private void triggerKill() {
        Player victim = findSwordHolder();
        if (victim == null && currentHolderUID != null) {
            try { victim = Bukkit.getPlayer(UUID.fromString(currentHolderUID)); }
            catch (Exception ignored) {}
        }

        Bukkit.broadcastMessage("");
        Bukkit.broadcastMessage(ChatColor.DARK_GRAY + "▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓");
        if (victim != null && victim.isOnline()) {
            Nation n = nationManager.getNation(victim.getUniqueId());
            String nation = n != null ? n.getNationName().toUpperCase() : victim.getName();
            String animal = n != null && n.getAnimalKey() != null
                ? NationAnimal.byKey(n.getAnimalKey()).getEmoji() : "☠";

            Bukkit.broadcastMessage(ChatColor.DARK_RED + "  GLITCH HAS CLAIMED "
                + animal + " " + victim.getName().toUpperCase() + " OF " + nation);

            // Strip sword from inventory
            var inv = victim.getInventory();
            for (int i = 0; i < inv.getSize(); i++) {
                if (legendaryItems.isObsidianSword(inv.getItem(i))) inv.setItem(i, null);
            }
            victim.setHealth(0);
            victim.playSound(victim.getLocation(), Sound.ENTITY_WITHER_DEATH, 1f, 0.6f);
        } else {
            Bukkit.broadcastMessage(ChatColor.DARK_GRAY
                + "  GLITCH finds no living host. The sword dissolves into shadow.");
        }
        Bukkit.broadcastMessage(ChatColor.DARK_GRAY + "  Silence.");
        Bukkit.broadcastMessage(ChatColor.DARK_GRAY + "▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓");
        Bukkit.broadcastMessage("");

        reset();
    }

    // ── GLITCH entity ─────────────────────────────────────────────────────────

    private void spawnGlitch(Location loc) {
        despawnGlitch();
        Skeleton glitch = (Skeleton) loc.getWorld().spawnEntity(loc, EntityType.SKELETON);
        glitch.setCustomName(ChatColor.DARK_GRAY + "" + ChatColor.BOLD + "G̶L̶I̶T̶C̶H̶");
        glitch.setCustomNameVisible(true);
        glitch.setInvulnerable(true);
        glitch.setAI(false);
        glitch.setAware(false);
        glitch.setSilent(false);
        glitch.setRemoveWhenFarAway(false);
        glitch.setMetadata(META_GLITCH, new FixedMetadataValue(plugin, true));
        glitchEntityUUID = glitch.getUniqueId();
        save();
    }

    private void despawnGlitch() {
        Entity e = getGlitchEntity();
        if (e != null) e.remove();
        glitchEntityUUID = null;
    }

    private Entity getGlitchEntity() {
        if (glitchEntityUUID == null) return null;
        return Bukkit.getEntity(glitchEntityUUID);
    }

    private void teleportGlitchTo(Player player) {
        Entity e = getGlitchEntity();
        if (e != null) e.teleport(player.getLocation().clone().add(3, 0, 3));
        else spawnGlitch(player.getLocation().clone().add(3, 0, 3));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private Player findSwordHolder() {
        for (Player p : Bukkit.getOnlinePlayers())
            for (ItemStack item : p.getInventory().getContents())
                if (legendaryItems.isObsidianSword(item)) return p;
        return null;
    }

    private String getHolderName() {
        if (currentHolderUID == null) return null;
        try {
            Player p = Bukkit.getPlayer(UUID.fromString(currentHolderUID));
            return p != null ? p.getName() : null;
        } catch (Exception e) { return null; }
    }

    private void reset() {
        stopTasks();
        despawnGlitch();
        active           = false;
        lootTimeMs       = 0;
        currentHolderUID = null;
        glitchEntityUUID = null;
        obsidianInjected = false; // allow sword to reappear
        save();
    }

    private void stopTasks() {
        if (countdownTask != null) { countdownTask.cancel(); countdownTask = null; }
        if (chaseTask     != null) { chaseTask.cancel();     chaseTask     = null; }
    }

    // ── Public API ────────────────────────────────────────────────────────────

    public boolean isGlitch(Entity e) {
        return e.hasMetadata(META_GLITCH);
    }

    public boolean isActive() { return active; }

    public long getRemainingMs() {
        if (!active) return -1;
        return MS_50H - (System.currentTimeMillis() - lootTimeMs);
    }

    public boolean isSwordInjected()         { return obsidianInjected; }
    public void markSwordInjected()          { obsidianInjected = true; save(); }

    public void resetForAdmin() { reset(); }

    public void shutdown() {
        stopTasks();
        if (scanTask != null) scanTask.cancel();
    }
}
