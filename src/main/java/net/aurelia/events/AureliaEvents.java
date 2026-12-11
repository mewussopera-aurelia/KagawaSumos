
package net.kagawavanilla.events;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class KagawaVanillaEvents extends JavaPlugin implements Listener, CommandExecutor {

    private final LinkedHashSet<UUID> queue = new LinkedHashSet<>();
    private final Set<UUID> participants = ConcurrentHashMap.newKeySet();
    private final Map<UUID, SavedInventory> saved = new ConcurrentHashMap<>();

    private volatile UUID champion;
    private volatile UUID challenger;

    private volatile boolean registration;
    private volatile boolean running;

    private int registrationLeft;
    private int minutesLeft;

    private Location arena;
    private Location spawn;

    private ScheduledTask ticker;
    private ScheduledTask registrationTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadLocations();

        getServer().getPluginManager().registerEvents(this, this);

        Objects.requireNonNull(getCommand("etkinlik"))
                .setExecutor(this);

        minutesLeft = Math.max(1,
                getConfig().getInt("settings.interval-minutes", 90));

        ticker = getServer().getGlobalRegionScheduler()
                .runAtFixedRate(this, task -> tick(), 20L, 1200L);

        getLogger().info("KagawaVanillaEvents enabled!");
    }

    @Override
    public void onDisable() {
        if (ticker != null) ticker.cancel();
        if (registrationTask != null) registrationTask.cancel();

        for (UUID id : new HashSet<>(participants)) {
            restoreAndReturn(id, false);
        }
    }

    // --------------------------------------------------
    // EVENT TIMER
    // --------------------------------------------------

    private void tick() {
        if (registration || running) return;

        if (--minutesLeft <= 0) {
            openRegistration();
        }
    }

    private void openRegistration() {
        if (registration || running) return;

        registration = true;

        registrationLeft = Math.max(10,
                getConfig().getInt("settings.registration-seconds", 60));

        synchronized (queue) {
            queue.clear();
        }

        broadcast(msg("registration"));

        if (registrationTask != null) {
            registrationTask.cancel();
        }

        registrationTask = getServer().getGlobalRegionScheduler()
                .runDelayed(this, task -> startTournament(), registrationLeft * 20L);
    }

    // --------------------------------------------------
    // TOURNAMENT
    // --------------------------------------------------

    private void startTournament() {
        if (!registration) return;

        registration = false;

        if (registrationTask != null) {
            registrationTask.cancel();
            registrationTask = null;
        }

        int queueSize;

        synchronized (queue) {
            queueSize = queue.size();
        }

        if (queueSize < 2) {
            broadcast(msg("not-enough"));
            resetTimer();
            return;
        }

        if (arena == null || spawn == null) {
            broadcast("&cᴋᴀɢᴀᴡᴀᴠᴀɴɪʟʟᴀ &8» &fᴀʀᴇɴᴀ ᴠᴇʏᴀ sᴘᴀᴡɴ ᴀʏᴀʀʟᴀɴᴍᴀᴍɪş!");

            resetTimer();
            return;
        }

        running = true;
        champion = null;
        challenger = null;

        broadcast("&b&lᴋᴀɢᴀᴡᴀᴠᴀɴɪʟʟᴀ &8» &fѕᴜᴍᴏ ᴛᴜʀɴᴜᴠᴀsɪ ʙᴀşʟɪʏᴏʀ!");

        nextDuel();
    }

    private void nextDuel() {
        if (!running) return;

        UUID next = pollOnline();

        if (next == null) {
            finish(champion);
            return;
        }

        if (champion == null || !isOnline(champion)) {
            champion = next;

            UUID second = pollOnline();

            if (second == null) {
                finish(champion);
                return;
            }

            challenger = second;

        } else {
            challenger = next;
        }

        teleportForDuel(champion, challenger);

        broadcast("&b&lѕᴜᴍᴏ &8» &f"
                + name(champion)
                + " &7ᴠs &f"
                + name(challenger)
                + " &8- &bʙᴀşʟᴀsɪɴ!");
    }

    private UUID pollOnline() {
        synchronized (queue) {
            while (!queue.isEmpty()) {
                UUID id = queue.iterator().next();
                queue.remove(id);

                if (isOnline(id)) return id;
            }
        }

        return null;
    }

    // --------------------------------------------------
    // PLAYER DUEL
    // --------------------------------------------------

    private void teleportForDuel(UUID a, UUID b) {
        Location center = arena.clone();

        double radius = Math.max(2,
                getConfig().getDouble("settings.arena-radius", 8) * 0.55);

        Location locA = center.clone().add(-radius, 1, 0);
        locA.setDirection(new Vector(1, 0, 0));

        Location locB = center.clone().add(radius, 1, 0);
        locB.setDirection(new Vector(-1, 0, 0));

        Player playerA = Bukkit.getPlayer(a);
        Player playerB = Bukkit.getPlayer(b);

        if (playerA != null) {
            playerA.getScheduler().run(this, task -> {
                saveInventory(playerA);
                giveStick(playerA);
                playerA.teleportAsync(locA);
            }, null);
        }

        if (playerB != null) {
            playerB.getScheduler().run(this, task -> {
                saveInventory(playerB);
                giveStick(playerB);
                playerB.teleportAsync(locB);
            }, null);
        }
    }

    private void saveInventory(Player player) {
        saved.computeIfAbsent(player.getUniqueId(),
                id -> new SavedInventory(
                        player.getInventory().getContents(),
                        player.getInventory().getArmorContents(),
                        player.getInventory().getItemInOffHand()
                ));

        player.getInventory().clear();
        player.getInventory().setArmorContents(new ItemStack[4]);
        player.getInventory().setItemInOffHand(null);

        participants.add(player.getUniqueId());
    }

    // --------------------------------------------------
    // SUMO STICK
    // --------------------------------------------------

    private void giveStick(Player player) {
        ItemStack stick = new ItemStack(Material.STICK);

        ItemMeta meta = stick.getItemMeta();

        meta.setDisplayName(color("&b&lѕᴜᴍᴏ sᴏᴘᴀsɪ"));

        meta.setLore(List.of(
                "§7ʜᴀsᴀʀ ᴠᴇʀᴍᴇᴢ.",
                "§7ʀᴀᴋɪʙɪɴɪ ɢᴇʀɪ ɪᴛᴇʀ."
        ));

        meta.addEnchant(Enchantment.KNOCKBACK, 2, true);
        meta.setUnbreakable(true);

        stick.setItemMeta(meta);

        player.getInventory().setItem(0, stick);
        player.updateInventory();
    }

    // --------------------------------------------------
    // DAMAGE AND KNOCKBACK
    // --------------------------------------------------

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player
                && participants.contains(player.getUniqueId())) {

            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (!(event.getEntity() instanceof Player target)) return;

        if (!isDuelPair(attacker.getUniqueId(), target.getUniqueId())) return;

        event.setCancelled(true);

        Vector direction = target.getLocation().toVector()
                .subtract(attacker.getLocation().toVector())
                .setY(0);

        if (direction.lengthSquared() < 0.001) {
            direction = attacker.getLocation()
                    .getDirection()
                    .multiply(-1)
                    .setY(0);
        }

        direction.normalize().multiply(
                getConfig().getDouble("settings.knockback-strength", 1.45));

        direction.setY(
                getConfig().getDouble("settings.knockback-y", 0.28));

        Vector finalDirection = direction;

        target.getScheduler().run(this, task -> {
            target.setVelocity(finalDirection);
        }, null);
    }

    private boolean isDuelPair(UUID a, UUID b) {
        return running && (
                (Objects.equals(a, champion) && Objects.equals(b, challenger))
                        || (Objects.equals(b, champion) && Objects.equals(a, challenger))
        );
    }

    // --------------------------------------------------
    // ELIMINATION
    // --------------------------------------------------

    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        if (!running || event.getTo() == null) return;

        Player player = event.getPlayer();

        UUID id = player.getUniqueId();

        if (!participants.contains(id)) return;

        if (!Objects.equals(id, champion)
                && !Objects.equals(id, challenger)) return;

        if (arena == null) return;

        Location to = event.getTo();

        double radius = getConfig().getDouble("settings.arena-radius", 8) + 0.75;

        boolean fell = to.getY() < arena.getY() - 2.5;

        boolean outside = to.getWorld() != arena.getWorld()
                || to.distanceSquared(arena) > radius * radius + 25;

        if (fell || outside) {
            eliminate(id);
        }
    }

    private void eliminate(UUID loser) {
        if (!running) return;

        if (!Objects.equals(loser, champion)
                && !Objects.equals(loser, challenger)) return;

        UUID winner = Objects.equals(loser, champion)
                ? challenger
                : champion;

        if (winner == null) {
            finish(null);
            return;
        }

        broadcast("&c&lѕᴜᴍᴏ &8» &f"
                + name(loser)
                + " &7ᴇʟᴇɴᴅɪ! &a"
                + name(winner)
                + " &7ᴅᴇᴠᴀᴍ ᴇᴅɪʏᴏʀ.");

        restoreAndReturn(loser, true);

        champion = winner;
        challenger = null;

        getServer().getGlobalRegionScheduler()
                .runDelayed(this, task -> nextDuel(), 40L);
    }

    // --------------------------------------------------
    // FINISH
    // --------------------------------------------------

    private void finish(UUID winner) {
        if (winner != null && isOnline(winner)) {
            broadcast(msg("winner").replace("{player}", name(winner)));
        } else {
            broadcast("&b&lѕᴜᴍᴏ &8» &fᴇᴛᴋɪɴʟɪᴋ sᴏɴᴀ ᴇʀᴅɪ.");
        }

        for (UUID id : new HashSet<>(participants)) {
            restoreAndReturn(id, true);
        }

        synchronized (queue) {
            queue.clear();
        }

        participants.clear();
        saved.clear();

        champion = null;
        challenger = null;

        running = false;
        registration = false;

        resetTimer();
    }

    private void resetTimer() {
        registration = false;
        running = false;

        minutesLeft = Math.max(1,
                getConfig().getInt("settings.interval-minutes", 90));
    }

    // --------------------------------------------------
    // INVENTORY RESTORE
    // --------------------------------------------------

    private void restoreAndReturn(UUID id, boolean toSpawn) {
        Player player = Bukkit.getPlayer(id);

        SavedInventory inventory = saved.remove(id);

        participants.remove(id);

        if (player == null) return;

        player.getScheduler().run(this, task -> {
            if (inventory != null) {
                player.getInventory().clear();

                player.getInventory().setContents(inventory.contents());
                player.getInventory().setArmorContents(inventory.armor());
                player.getInventory().setItemInOffHand(inventory.offhand());

                player.updateInventory();
            }

            if (toSpawn && spawn != null) {
                player.teleportAsync(spawn);
            }
        }, null);
    }

    private void restoreQuitter(Player player) {
        UUID id = player.getUniqueId();

        SavedInventory inventory = saved.remove(id);

        participants.remove(id);

        if (inventory == null) return;

        player.getInventory().clear();
        player.getInventory().setContents(inventory.contents());
        player.getInventory().setArmorContents(inventory.armor());
        player.getInventory().setItemInOffHand(inventory.offhand());
        player.updateInventory();
    }

    // --------------------------------------------------
    // QUIT
    // --------------------------------------------------

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();

        restoreQuitter(player);

        synchronized (queue) {
            queue.remove(id);
        }

        if (!running) return;

        if (Objects.equals(id, champion)) {
            champion = challenger;
            challenger = null;

            broadcast("&c&lѕᴜᴍᴏ &8» &f"
                    + player.getName()
                    + " &7ᴏʏᴜɴᴅᴀɴ ᴀʏʀɪʟᴅɪ.");

            getServer().getGlobalRegionScheduler()
                    .runDelayed(this, task -> nextDuel(), 20L);

        } else if (Objects.equals(id, challenger)) {
            challenger = null;

            broadcast("&c&lѕᴜᴍᴏ &8» &f"
                    + player.getName()
                    + " &7ᴏʏᴜɴᴅᴀɴ ᴀʏʀɪʟᴅɪ.");

            getServer().getGlobalRegionScheduler()
                    .runDelayed(this, task -> nextDuel(), 20L);
        }
    }

    // --------------------------------------------------
    // COMMANDS
    // --------------------------------------------------

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {

        if (args.length == 0) {
            sender.sendMessage(color(
                    "&b&lᴋᴀɢᴀᴡᴀᴠᴀɴɪʟʟᴀ &8- &fᴇᴛᴋɪɴʟɪᴋ ᴋᴏᴍᴜᴛʟᴀʀɪ"
            ));

            sender.sendMessage(color(
                    "&b/etkinlik katıl &8- &fᴋᴀʏɪᴛ ᴏʟ"
            ));

            sender.sendMessage(color(
                    "&b/etkinlik ayrıl &8- &fᴋᴀʏɪᴛᴛᴀɴ ᴀʏʀɪʟ"
            ));

            sender.sendMessage(color(
                    "&b/etkinlik durum &8- &fᴇᴛᴋɪɴʟɪᴋ ᴅᴜʀᴜᴍᴜ"
            ));

            if (sender.hasPermission("kagawavanillaevents.admin")) {
                sender.sendMessage(color(
                        "&7/etkinlik arenaayarla, spawnayarla, arenakur, başlat, bitir"
                ));
            }

            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);

        // JOIN

        if (sub.equals("katıl")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("Oyuncu olmalısın.");
                return true;
            }

            if (!registration) {
                player.sendMessage(color("&cᴋᴀʏɪᴛʟᴀʀ şᴜ ᴀɴᴅᴀ ᴋᴀᴘᴀʟɪ."));
                return true;
            }

            UUID id = player.getUniqueId();

            if (participants.contains(id)) {
                player.sendMessage(color("&cᴢᴀᴛᴇɴ ᴇᴛᴋɪɴʟɪᴋᴛᴇsɪɴ."));
                return true;
            }

            synchronized (queue) {
                if (queue.contains(id)) {
                    player.sendMessage(color("&cᴢᴀᴛᴇɴ ᴋᴀʏɪᴛʟɪsɪɴ."));
                    return true;
                }

                queue.add(id);

                player.sendMessage(color(
                        "&b&lᴋᴀɢᴀᴡᴀᴠᴀɴɪʟʟᴀ &8» &fᴇᴛᴋɪɴʟɪɢᴇ ᴋᴀʏɪᴛ ᴏʟᴅᴜɴ! &7sɪʀᴀ: &b"
                                + queue.size()
                ));
            }

            return true;
        }

        // LEAVE

        if (sub.equals("ayrıl")) {
            if (sender instanceof Player player) {
                synchronized (queue) {
                    if (queue.remove(player.getUniqueId())) {
                        player.sendMessage(color("&aᴇᴛᴋɪɴʟɪᴋ ᴋᴜʏʀᴜɢᴜɴᴅᴀɴ ᴀʏʀɪʟᴅɪɴ."));
                    } else {
                        player.sendMessage(color("&cᴋᴜʏʀᴜᴋᴛᴀ ᴅᴇɢɪʟsɪɴ."));
                    }
                }
            }

            return true;
        }

        // STATUS

        if (sub.equals("durum")) {
            int size;

            synchronized (queue) {
                size = queue.size();
            }

            sender.sendMessage(color(
                    "&b&lѕᴜᴍᴏ &8| &fᴋᴀʏɪᴛ: "
                            + (registration ? "&aᴀᴄɪᴋ" : "&cᴋᴀᴘᴀʟɪ")
                            + " &8| &fᴋᴜʏʀᴜᴋ: &b" + size
                            + " &8| &fᴇᴛᴋɪɴʟɪᴋ: "
                            + (running ? "&aᴅᴇᴠᴀᴍ ᴇᴅɪʏᴏʀ" : "&cᴋᴀᴘᴀʟɪ")
            ));

            return true;
        }

        // ADMIN PERMISSION

        if (!sender.hasPermission("kagawavanillaevents.admin")) {
            sender.sendMessage(color("&cʙᴜ ᴋᴏᴍᴜᴛ ɪᴄɪɴ ʏᴇᴛᴋɪɴ ʏᴏᴋ."));
            return true;
        }

        // SET ARENA

        if (sub.equals("arenaayarla") || sub.equals("spawnayarla")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("Oyuncu olmalısın.");
                return true;
            }

            if (sub.equals("arenaayarla")) {
                arena = player.getLocation().getBlock()
                        .getLocation().add(0.5, 0, 0.5);

                getConfig().set("locations.arena", serialize(arena));

                player.sendMessage(color("&aᴀʀᴇɴᴀ ᴍᴇʀᴋᴇᴢɪ ᴀʏᴀʀʟᴀɴᴅɪ."));
            } else {
                spawn = player.getLocation();

                getConfig().set("locations.spawn", serialize(spawn));

                player.sendMessage(color("&aᴇᴛᴋɪɴʟɪᴋ sᴘᴀᴡɴ ᴋᴏɴᴜᴍᴜ ᴀʏᴀʀʟᴀɴᴅɪ."));
            }

            saveConfig();
            return true;
        }

        // BUILD ARENA

        if (sub.equals("arenakur")) {
            buildArena(sender);
            return true;
        }

        // START REGISTRATION

        if (sub.equals("başlat") || sub.equals("baslat")) {
            getServer().getGlobalRegionScheduler().run(this, task -> {
                if (running) {
                    sender.sendMessage(color("&cᴇᴛᴋɪɴʟɪᴋ ᴢᴀᴛᴇɴ ᴅᴇᴠᴀᴍ ᴇᴅɪʏᴏʀ."));
                    return;
                }

                if (registration) {
                    sender.sendMessage(color("&cᴋᴀʏɪᴛʟᴀʀ ᴢᴀᴛᴇɴ ᴀᴄɪᴋ."));
                    return;
                }

                openRegistration();

                sender.sendMessage(color(
                        "&b&lᴋᴀɢᴀᴡᴀᴠᴀɴɪʟʟᴀ &8» &aᴋᴀʏɪᴛʟᴀʀ ʙᴀşʟᴀᴛɪʟᴅɪ!"
                ));
            });

            return true;
        }

        // STOP

        if (sub.equals("bitir")) {
            getServer().getGlobalRegionScheduler().run(this, task -> {
                finish(null);
                sender.sendMessage(color("&aᴇᴛᴋɪɴʟɪᴋ ʙɪᴛɪʀɪʟᴅɪ."));
            });

            return true;
        }

        sender.sendMessage(color("&cʙɪʟɪɴᴍᴇʏᴇɴ ᴋᴏᴍᴜᴛ."));
        return true;
    }

    // --------------------------------------------------
    // ARENA BUILDER
    // --------------------------------------------------

    private void buildArena(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Oyuncu olmalısın.");
            return;
        }

        Location center = player.getLocation().getBlock().getLocation();

        int radius = Math.max(3,
                getConfig().getInt("settings.arena-radius", 8));

        Material material = Material.matchMaterial(
                getConfig().getString("settings.platform-material", "PACKED_ICE")
        );

        if (material == null || !material.isBlock()) {
            material = Material.PACKED_ICE;
        }

        Material finalMaterial = material;

        int y = center.getBlockY() - 1;

        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {

                if (x * x + z * z > radius * radius) continue;

                Location blockLocation = new Location(
                        center.getWorld(),
                        center.getBlockX() + x,
                        y,
                        center.getBlockZ() + z
                );

                getServer().getRegionScheduler().run(
                        this,
                        blockLocation,
                        task -> blockLocation.getBlock().setType(finalMaterial, false)
                );
            }
        }

        arena = center.clone().add(0.5, 0, 0.5);

        getConfig().set("locations.arena", serialize(arena));
        saveConfig();

        player.sendMessage(color(
                "&b&lᴋᴀɢᴀᴡᴀᴠᴀɴɪʟʟᴀ &8» &fʙᴜᴢ ᴀʀᴇɴᴀ ᴏʟᴜşᴛᴜʀᴜʟᴅᴜ! &7ʏᴀʀɪᴄ̧ᴀᴘ: &b"
                        + radius
        ));
    }

    // --------------------------------------------------
    // LOCATION STORAGE
    // --------------------------------------------------

    private void loadLocations() {
        arena = deserialize(
                getConfig().getConfigurationSection("locations.arena")
        );

        spawn = deserialize(
                getConfig().getConfigurationSection("locations.spawn")
        );
    }

    private Map<String, Object> serialize(Location location) {
        Map<String, Object> data = new HashMap<>();

        data.put("world", location.getWorld().getName());
        data.put("x", location.getX());
        data.put("y", location.getY());
        data.put("z", location.getZ());
        data.put("yaw", location.getYaw());
        data.put("pitch", location.getPitch());

        return data;
    }

    private Location deserialize(
            org.bukkit.configuration.ConfigurationSection section
    ) {
        if (section == null) return null;

        World world = Bukkit.getWorld(section.getString("world", ""));

        if (world == null) return null;

        return new Location(
                world,
                section.getDouble("x"),
                section.getDouble("y"),
                section.getDouble("z"),
                (float) section.getDouble("yaw"),
                (float) section.getDouble("pitch")
        );
    }

    // --------------------------------------------------
    // MESSAGES
    // --------------------------------------------------

    private String msg(String key) {
        String prefix = getConfig().getString(
                "messages.prefix",
                "&b&lᴋᴀɢᴀᴡᴀᴠᴀɴɪʟʟᴀ &8» &f"
        );

        String message = getConfig().getString(
                "messages." + key,
                ""
        );

        return color(prefix + message);
    }

    private String color(String text) {
        return ChatColor.translateAlternateColorCodes(
                '&',
                text == null ? "" : text
        );
    }

    private void broadcast(String message) {
        getServer().getGlobalRegionScheduler().run(
                this,
                task -> Bukkit.broadcastMessage(color(message))
        );
    }

    private boolean isOnline(UUID id) {
        return id != null && Bukkit.getPlayer(id) != null;
    }

    private String name(UUID id) {
        Player player = id == null ? null : Bukkit.getPlayer(id);

        return player == null ? "Oyuncu" : player.getName();
    }

    // --------------------------------------------------
    // SAVED INVENTORY
    // --------------------------------------------------

    private record SavedInventory(
            ItemStack[] contents,
            ItemStack[] armor,
            ItemStack offhand
    ) {
        SavedInventory {
            contents = cloneItems(contents);
            armor = cloneItems(armor);
            offhand = offhand == null ? null : offhand.clone();
        }

        private static ItemStack[] cloneItems(ItemStack[] items) {
            return items == null
                    ? new ItemStack[0]
                    : Arrays.stream(items)
                    .map(item -> item == null ? null : item.clone())
                    .toArray(ItemStack[]::new);
        }
    }
}
