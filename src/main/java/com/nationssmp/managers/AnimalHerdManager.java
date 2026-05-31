package com.nationssmp.managers;

import com.nationssmp.NationsSMP;
import com.nationssmp.data.Nation;
import com.nationssmp.data.NationAnimal;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages each player's herd of 50 real vanilla mobs.
 *
 * Every player gets 50 of their chosen nation animal.
 * Key behaviours:
 *  - setAI(false) on every mob → stops ALL vanilla aggression toward player
 *  - Custom scheduler handles follow + combat manually
 *  - Herd members never attack the owner or allied members
 *  - Herd dies with the player (despawned on death)
 *  - Respawned on next login
 */
public class AnimalHerdManager {

    public static final String META_HERD      = "is_nations_herd";
    public static final String META_OWNER     = "herd_owner";
    public static final int    HERD_SIZE      = 50;
    public static final double HERD_HEALTH    = 30.0;
    public static final double HERD_DAMAGE    = 4.0;
    public static final double COMBAT_RANGE   = 10.0;
    public static final double FOLLOW_TELEPORT = 55.0;
    public static final double FOLLOW_CLOSE   = 3.5;

    private final NationsSMP plugin;
    private final NationManager nationManager;

    /** uuid → list of entity UUIDs in their herd */
    private final Map<String, List<UUID>> herds = new ConcurrentHashMap<>();

    /** uuid → running AI task */
    private final Map<String, BukkitTask> tasks = new ConcurrentHashMap<>();

    public AnimalHerdManager(NationsSMP plugin, NationManager nationManager) {
        this.plugin = plugin;
        this.nationManager = nationManager;
    }

    // ── Spawn ─────────────────────────────────────────────────────────────────

    public void spawnHerd(Player player, Nation nation) {
        despawnHerd(player.getUniqueId());

        NationAnimal animalType = NationAnimal.byKey(nation.getAnimalKey());
        EntityType entityType   = resolveEntityType(animalType);

        List<UUID> ids = new ArrayList<>();
        World world    = player.getWorld();
        Location base  = player.getLocation();
        Random rand    = new Random();

        for (int i = 0; i < HERD_SIZE; i++) {
            double ox = (rand.nextDouble() - 0.5) * 10;
            double oz = (rand.nextDouble() - 0.5) * 10;
            Location spawnLoc = base.clone().add(ox, 0, oz);

            // Ensure solid ground
            spawnLoc = findGround(spawnLoc);

            LivingEntity mob;
            try {
                Entity e = world.spawnEntity(spawnLoc, entityType);
                if (!(e instanceof LivingEntity)) { e.remove(); continue; }
                mob = (LivingEntity) e;
            } catch (Exception ex) {
                // Fallback to wolf if entity type has issues
                Entity e = world.spawnEntity(spawnLoc, EntityType.WOLF);
                if (!(e instanceof LivingEntity)) { e.remove(); continue; }
                mob = (LivingEntity) e;
            }

            setupMob(mob, player, nation, animalType);
            ids.add(mob.getUniqueId());
        }

        herds.put(player.getUniqueId().toString(), ids);
        startAI(player);

        player.sendMessage(ChatColor.GREEN + animalType.getEmoji()
            + " Your herd of 50 " + animalType.getDisplayName()
            + "s has arrived!");
    }

    private void setupMob(LivingEntity mob, Player owner, Nation nation, NationAnimal animal) {
        // CRITICAL: disable vanilla AI so mob never auto-attacks owner
        mob.setAI(false);
        mob.setAware(false);
        mob.setRemoveWhenFarAway(false);
        mob.setInvulnerable(false);
        mob.setSilent(true);

        // Stats
        try {
            var attr = mob.getAttribute(Attribute.GENERIC_MAX_HEALTH);
            if (attr != null) { attr.setBaseValue(HERD_HEALTH); mob.setHealth(HERD_HEALTH); }
        } catch (Exception ignored) {}

        // Custom name (hidden unless you look closely)
        mob.setCustomName(ChatColor.YELLOW + animal.getEmoji() + " "
            + nation.getNationName());
        mob.setCustomNameVisible(false);

        // Metadata for identification
        mob.setMetadata(META_HERD,  new FixedMetadataValue(plugin, true));
        mob.setMetadata(META_OWNER, new FixedMetadataValue(plugin, owner.getUniqueId().toString()));

        // If it's a wolf, tame it so it doesn't flee
        if (mob instanceof Wolf wolf) {
            wolf.setTamed(true);
            wolf.setOwner(owner);
            wolf.setAngry(false);
        }

        // Stop undead from burning
        if (mob instanceof Zombie z) z.setShouldBurnInDay(false);
    }

    // ── AI Loop ───────────────────────────────────────────────────────────────

    private void startAI(Player player) {
        // Cancel old task if exists
        BukkitTask old = tasks.remove(player.getUniqueId().toString());
        if (old != null) old.cancel();

        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                if (!player.isOnline()) { cancel(); return; }

                List<UUID> ids = herds.get(player.getUniqueId().toString());
                if (ids == null || ids.isEmpty()) { cancel(); return; }

                Location playerLoc = player.getLocation();
                World world = player.getWorld();
                Random rand = new Random();

                Iterator<UUID> it = ids.iterator();
                while (it.hasNext()) {
                    UUID mobUUID = it.next();
                    Entity e = Bukkit.getEntity(mobUUID);

                    // Clean up dead/removed mobs
                    if (e == null || e.isDead() || !e.isValid()) {
                        it.remove();
                        continue;
                    }

                    if (!(e instanceof LivingEntity mob)) continue;

                    Location mobLoc = mob.getLocation();
                    double dist = mobLoc.distance(playerLoc);

                    // ── Follow logic ──────────────────────────────────────────
                    if (dist > FOLLOW_TELEPORT) {
                        // Too far — teleport close
                        double ox = (rand.nextDouble() - 0.5) * 8;
                        double oz = (rand.nextDouble() - 0.5) * 8;
                        mob.teleport(playerLoc.clone().add(ox, 0, oz));
                    } else if (dist > FOLLOW_CLOSE) {
                        // Move toward player using velocity
                        Vector dir = playerLoc.toVector()
                            .subtract(mobLoc.toVector())
                            .normalize()
                            .multiply(0.35);
                        dir.setY(0.1);
                        mob.setVelocity(dir);
                        mob.setAI(false); // keep resetting — Bukkit sometimes re-enables it
                    }

                    // ── Combat logic ──────────────────────────────────────────
                    LivingEntity target = findTarget(mob, player, world);
                    if (target != null) {
                        // Face target
                        mob.setRotation(
                            (float) Math.toDegrees(Math.atan2(
                                target.getLocation().getX() - mob.getLocation().getX(),
                                target.getLocation().getZ() - mob.getLocation().getZ())),
                            0);
                        target.damage(HERD_DAMAGE, mob);

                        // Move toward target
                        if (target.getLocation().distance(mob.getLocation()) > 2) {
                            Vector toTarget = target.getLocation().toVector()
                                .subtract(mob.getLocation().toVector())
                                .normalize().multiply(0.4);
                            toTarget.setY(0.1);
                            mob.setVelocity(toTarget);
                        }
                    }
                }
            }
        }.runTaskTimer(plugin, 10L, 10L); // every 0.5 seconds

        tasks.put(player.getUniqueId().toString(), task);
    }

    private LivingEntity findTarget(LivingEntity mob, Player owner, World world) {
        LivingEntity best = null;
        double closest = COMBAT_RANGE;

        for (Entity nearby : mob.getNearbyEntities(COMBAT_RANGE, COMBAT_RANGE, COMBAT_RANGE)) {
            if (!(nearby instanceof LivingEntity le)) continue;
            if (nearby.equals(owner)) continue;
            if (nearby instanceof Player p && isAlly(owner, p)) continue;
            if (nearby.hasMetadata(META_HERD)) continue; // never attack own herd
            if (nearby instanceof ArmorStand) continue;

            // Attack hostiles and enemy players
            boolean isHostile = nearby instanceof Monster || nearby instanceof Slime
                || nearby instanceof Phantom || nearby instanceof Ghast;
            boolean isEnemyPlayer = nearby instanceof Player;

            if (isHostile || isEnemyPlayer) {
                double d = nearby.getLocation().distance(mob.getLocation());
                if (d < closest) { closest = d; best = le; }
            }
        }
        return best;
    }

    private boolean isAlly(Player owner, Player other) {
        Nation ownerNation = nationManager.getNation(owner.getUniqueId());
        Nation otherNation = nationManager.getNation(other.getUniqueId());
        if (ownerNation == null || otherNation == null) return false;
        return ownerNation.getAllyNationName() != null
            && ownerNation.getAllyNationName().equalsIgnoreCase(otherNation.getNationName());
    }

    // ── Despawn ───────────────────────────────────────────────────────────────

    public void despawnHerd(UUID playerUUID) {
        String uid = playerUUID.toString();

        BukkitTask task = tasks.remove(uid);
        if (task != null) task.cancel();

        List<UUID> ids = herds.remove(uid);
        if (ids == null) return;

        for (UUID mobUUID : ids) {
            Entity e = Bukkit.getEntity(mobUUID);
            if (e != null && !e.isDead()) e.remove();
        }
    }

    public void killHerd(UUID playerUUID) {
        // Visual death effect before removing
        List<UUID> ids = herds.getOrDefault(playerUUID.toString(), Collections.emptyList());
        for (UUID mobUUID : ids) {
            Entity e = Bukkit.getEntity(mobUUID);
            if (e instanceof LivingEntity le) {
                le.getWorld().spawnParticle(Particle.CLOUD, le.getLocation(), 5);
                le.remove();
            }
        }
        despawnHerd(playerUUID);
    }

    // ── Getters ───────────────────────────────────────────────────────────────

    public int getLiveCount(UUID playerUUID) {
        List<UUID> ids = herds.get(playerUUID.toString());
        if (ids == null) return 0;
        return (int) ids.stream()
            .map(Bukkit::getEntity)
            .filter(e -> e != null && !e.isDead())
            .count();
    }

    public boolean isHerdMob(Entity e) {
        return e.hasMetadata(META_HERD);
    }

    public boolean isOwnedBy(Entity e, UUID playerUUID) {
        if (!e.hasMetadata(META_OWNER)) return false;
        var meta = e.getMetadata(META_OWNER);
        return !meta.isEmpty() && playerUUID.toString().equals(meta.get(0).asString());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Map the cosmetic animal choice to the best available EntityType. */
    private EntityType resolveEntityType(NationAnimal animal) {
        return switch (animal.getKey()) {
            case "lion", "tiger", "leopard" -> EntityType.CAT;
            case "wolf"                     -> EntityType.WOLF;
            case "eagle", "owl"             -> EntityType.PARROT;
            case "bear"                     -> EntityType.POLAR_BEAR;
            case "fox"                      -> EntityType.FOX;
            case "serpent"                  -> EntityType.GUARDIAN;
            case "scorpion", "butterfly"    -> EntityType.BEE;
            case "bull"                     -> EntityType.COW;
            case "horse"                    -> EntityType.HORSE;
            case "shark"                    -> EntityType.GUARDIAN;
            case "elephant", "rhino"        -> EntityType.IRON_GOLEM;
            case "stag"                     -> EntityType.GOAT;
            case "crocodile"                -> EntityType.TURTLE;
            case "bat"                      -> EntityType.BAT;
            case "dragon"                   -> EntityType.PHANTOM; // 50 full dragons = chaos
            default                         -> EntityType.WOLF;
        };
    }

    private Location findGround(Location loc) {
        World world = loc.getWorld();
        if (world == null) return loc;
        int x = loc.getBlockX(), z = loc.getBlockZ();
        for (int y = loc.getBlockY(); y > 0; y--) {
            if (world.getBlockAt(x, y, z).getType().isSolid()
                    && world.getBlockAt(x, y + 1, z).getType().isAir()) {
                return new Location(world, x + 0.5, y + 1, z + 0.5, loc.getYaw(), loc.getPitch());
            }
        }
        return loc;
    }

    public void shutdown() {
        tasks.values().forEach(BukkitTask::cancel);
        tasks.clear();
        herds.values().stream()
            .flatMap(List::stream)
            .map(Bukkit::getEntity)
            .filter(Objects::nonNull)
            .forEach(Entity::remove);
        herds.clear();
    }
}
