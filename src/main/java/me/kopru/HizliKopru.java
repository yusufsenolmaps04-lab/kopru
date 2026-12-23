package me.kopru;

import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.trait.SkinTrait;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scoreboard.*;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.*;

public class HizliKopru extends JavaPlugin implements Listener, CommandExecutor {

    private final Map<UUID, Double> lastScores = new HashMap<>();
    private final Map<UUID, Double> bestScores = new HashMap<>();
    private final Map<UUID, Material> selectedBlocks = new HashMap<>();
    private final Map<UUID, Long> pearlCooldown = new HashMap<>();
    private final Map<UUID, Long> runStartTimes = new HashMap<>();
    private final Map<UUID, List<Frame>> activeRecordings = new HashMap<>();
    private final List<ReplayRecord> completedReplays = new ArrayList<>();
    private final Set<UUID> activeReplayTasks = new HashSet<>();

    private File replaysFile;
    private FileConfiguration replaysConfig;
    private boolean hasCitizens = false;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        setupReplaysFile();
        loadReplaysFromDisk();

        hasCitizens = Bukkit.getPluginManager().isPluginEnabled("Citizens");
        Bukkit.getPluginManager().registerEvents(this, this);

        if (getCommand("kopru") != null) getCommand("kopru").setExecutor(this);
        if (getCommand("setlobby") != null) getCommand("setlobby").setExecutor(this);

        startWorldControlTask();
        startScoreboardTask();
    }

    @Override
    public void onDisable() {
        saveReplaysToDisk();
    }

    private void startWorldControlTask() {
        new BukkitRunnable() {
            @Override
            public void run() {
                FileConfiguration cfg = getConfig();
                String lobbyWorldName = cfg.getString("dunya-ayarlari.lobi-dunyasi", "world");
                boolean lobbySnow = cfg.getBoolean("dunya-ayarlari.lobi-kar-yagisi", true);
                boolean alwaysDay = cfg.getBoolean("dunya-ayarlari.sabit-gunduz", true);
                boolean noIslandWeather = cfg.getBoolean("dunya-ayarlari.ada-hava-durumu-kapali", true);

                for (World world : Bukkit.getWorlds()) {
                    if (alwaysDay) {
                        world.setTime(6000L);
                    }
                    if (world.getName().equalsIgnoreCase(lobbyWorldName)) {
                        if (lobbySnow) {
                            if (!world.hasStorm()) {
                                world.setStorm(true);
                                world.setThundering(false);
                            }
                            for (Player p : world.getPlayers()) {
                                p.spawnParticle(Particle.SNOWFLAKE, p.getLocation().add(0, 4, 0), 18, 6, 3, 6, 0.01);
                            }
                        }
                    } else if (noIslandWeather) {
                        if (world.hasStorm() || world.isThundering()) {
                            world.setStorm(false);
                            world.setThundering(false);
                        }
                    }
                }
            }
        }.runTaskTimer(this, 20L, 40L);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onWeatherChange(WeatherChangeEvent e) {
        String lobbyWorldName = getConfig().getString("dunya-ayarlari.lobi-dunyasi", "world");
        boolean lobbySnow = getConfig().getBoolean("dunya-ayarlari.lobi-kar-yagisi", true);
        boolean noIslandWeather = getConfig().getBoolean("dunya-ayarlari.ada-hava-durumu-kapali", true);

        if (e.getWorld().getName().equalsIgnoreCase(lobbyWorldName)) {
            if (lobbySnow && !e.toWeatherState()) {
                e.setCancelled(true);
            }
        } else if (noIslandWeather && e.toWeatherState()) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCreatureSpawn(CreatureSpawnEvent e) {
        if (!getConfig().getBoolean("dunya-ayarlari.canli-dogmasini-engelle", true)) return;
        if (e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.CUSTOM) return;
        if (e.getEntity() instanceof Player) return;
        e.setCancelled(true);
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        e.setJoinMessage(null);

        if (getConfig().getBoolean("giris-ayarlari.sohbeti-temizle", true)) {
            for (int i = 0; i < 100; i++) {
                p.sendMessage(" ");
            }
        }

        for (String line : getConfig().getStringList("giris-ayarlari.giris-mesaji")) {
            p.sendMessage(color(line.replace("%oyuncu%", p.getName())));
        }

        giveLobbyItems(p);
        teleportToLobby(p);
    }

    private void giveLobbyItems(Player p) {
        p.getInventory().clear();

        if (getConfig().getBoolean("ender-incisi-ucus.aktif", true)) {
            int slot = getConfig().getInt("ender-incisi-ucus.slot", 4);
            String name = color(getConfig().getString("ender-incisi-ucus.isim", "&d&lUcan Ender Incisi"));
            List<String> lore = new ArrayList<>();
            for (String l : getConfig().getStringList("ender-incisi-ucus.aciklama")) {
                lore.add(color(l));
            }
            ItemStack pearl = createGuiItem(Material.ENDER_PEARL, name, lore);
            p.getInventory().setItem(slot, pearl);
        }

        ItemStack menuOpener = createGuiItem(Material.COMPASS, color("&b&lHizli Kopru Menusu &7(Sag Tikla)"),
                Arrays.asList(color("&7Adalara gitmek veya replay"), color("&7izlemek icin sag tikla!")));
        p.getInventory().setItem(0, menuOpener);
    }

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = e.getItem();
        if (item == null || item.getType() == Material.AIR) return;

        if (item.getType() == Material.COMPASS) {
            e.setCancelled(true);
            openMainMenu(p);
            return;
        }

        if (item.getType() == Material.ENDER_PEARL && getConfig().getBoolean("ender-incisi-ucus.aktif", true)) {
            e.setCancelled(true);
            int cdSec = getConfig().getInt("ender-incisi-ucus.bekleme-suresi-saniye", 2);
            long now = System.currentTimeMillis();
            if (pearlCooldown.containsKey(p.getUniqueId())) {
                long left = (pearlCooldown.get(p.getUniqueId()) - now) / 1000L;
                if (left > 0) {
                    p.sendMessage(color(getConfig().getString("genel.prefix") + "&cTekrar ucmak icin " + left + " sn bekle!"));
                    return;
                }
            }
            pearlCooldown.put(p.getUniqueId(), now + (cdSec * 1000L));

            EnderPearl pearl = p.launchProjectile(EnderPearl.class);
            pearl.setVelocity(p.getLocation().getDirection().multiply(1.65));
            if (getConfig().getBoolean("ender-incisi-ucus.incinin-uzerine-bindir", true)) {
                pearl.addPassenger(p);
            }
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_PEARL_THROW, 1.0f, 1.2f);
        }
    }

    @EventHandler
    public void onPearlHit(ProjectileHitEvent e) {
        if (e.getEntity() instanceof EnderPearl pearl && pearl.getShooter() instanceof Player p) {
            pearl.eject();
            p.setFallDistance(0f);
            int slot = getConfig().getInt("ender-incisi-ucus.slot", 4);
            if (p.getInventory().getItem(slot) == null) {
                giveLobbyItems(p);
            }
        }
    }

    @EventHandler
    public void onPlayerTeleport(PlayerTeleportEvent e) {
        if (e.getCause() == PlayerTeleportEvent.TeleportCause.ENDER_PEARL) {
            if (getConfig().getBoolean("ender-incisi-ucus.dusme-hasarini-engelle", true)) {
                e.setCancelled(true);
                e.getPlayer().setFallDistance(0f);
            }
        }
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player)) return;
        if (getConfig().getBoolean("ender-incisi-ucus.dusme-hasarini-engelle", true)) {
            if (e.getCause() == EntityDamageEvent.DamageCause.FALL || e.getCause() == EntityDamageEvent.DamageCause.PROJECTILE) {
                e.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEntityInteract(PlayerInteractEntityEvent e) {
        if (e.getRightClicked().hasMetadata("NPC") || e.getRightClicked() instanceof Villager) {
            e.setCancelled(true);
        }
    }

    private void startScoreboardTask() {
        new BukkitRunnable() {
            @Override
            public void run() {
                if (!getConfig().getBoolean("scoreboard.aktif", true)) return;
                for (Player p : Bukkit.getOnlinePlayers()) {
                    updatePlayerScoreboard(p);
                }
            }
        }.runTaskTimer(this, 10L, 20L);
    }

    private void updatePlayerScoreboard(Player p) {
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) return;
        Scoreboard board = manager.getNewScoreboard();

        String title = color(getConfig().getString("scoreboard.baslik", "&b&lHIZLI KOPRU"));
        Objective obj = board.registerNewObjective("hizlikopru", Criteria.DUMMY, title);
        obj.setDisplaySlot(DisplaySlot.SIDEBAR);

        double last = lastScores.getOrDefault(p.getUniqueId(), 0.0);
        double best = bestScores.getOrDefault(p.getUniqueId(), 0.0);
        String lastStr = last > 0 ? String.format(Locale.US, "%.2f sn", last) : "Yok";
        String bestStr = best > 0 ? String.format(Locale.US, "%.2f sn", best) : "Yok";

        List<String> lines = getConfig().getStringList("scoreboard.satirlar");
        int score = lines.size();
        Set<String> usedEntries = new HashSet<>();

        for (String raw : lines) {
            String formatted = color(raw
                    .replace("%oyuncu%", p.getName())
                    .replace("%son_skor%", lastStr)
                    .replace("%en_iyi_skor%", bestStr)
                    .replace("%ada%", p.getWorld().getName())
                    .replace("%aktif_oyuncu%", String.valueOf(Bukkit.getOnlinePlayers().size())));

            while (usedEntries.contains(formatted)) {
                formatted += ChatColor.RESET;
            }
            usedEntries.add(formatted);

            obj.getScore(formatted).setScore(score--);
        }

        p.setScoreboard(board);
    }

    public void openMainMenu(Player p) {
        ConfigurationSection sec = getConfig().getConfigurationSection("menuler.ana-menu");
        if (sec == null) return;

        String title = color(sec.getString("baslik", "&8Hizli Kopru"));
        int size = sec.getInt("boyut", 27);
        Inventory inv = Bukkit.createInventory(null, size, title);

        fillGlass(inv, sec.getString("doldurma-esyasi", "GRAY_STAINED_GLASS_PANE"));

        ConfigurationSection items = sec.getConfigurationSection("ogeler");
        if (items != null) {
            for (String key : items.getKeys(false)) {
                ConfigurationSection itemSec = items.getConfigurationSection(key);
                if (itemSec == null) continue;
                int slot = itemSec.getInt("slot");
                Material mat = Material.matchMaterial(itemSec.getString("materyal", "STONE"));
                if (mat == null) mat = Material.STONE;
                String name = color(itemSec.getString("isim", key));
                List<String> lore = new ArrayList<>();
                for (String l : itemSec.getStringList("aciklama")) lore.add(color(l));

                ItemStack stack = createGuiItem(mat, name, lore);
                if (mat == Material.PLAYER_HEAD && stack.getItemMeta() instanceof SkullMeta meta) {
                    meta.setOwningPlayer(p);
                    stack.setItemMeta(meta);
                }
                inv.setItem(slot, stack);
            }
        }

        p.openInventory(inv);
    }

    public void openReplayMenu(Player p) {
        ConfigurationSection sec = getConfig().getConfigurationSection("menuler.replay-menu");
        String title = color(sec != null ? sec.getString("baslik", "&8Gecmis Bitiris Replayleri") : "&8Gecmis Bitiris Replayleri");
        int size = sec != null ? sec.getInt("boyut", 36) : 36;
        Inventory inv = Bukkit.createInventory(null, size, title);

        fillGlass(inv, sec != null ? sec.getString("doldurma-esyasi", "BLACK_STAINED_GLASS_PANE") : "BLACK_STAINED_GLASS_PANE");

        int slotIndex = 10;
        for (int i = 0; i < completedReplays.size() && slotIndex < size - 9; i++) {
            ReplayRecord rec = completedReplays.get(i);
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (head.getItemMeta() instanceof SkullMeta meta) {
                meta.setOwningPlayer(Bukkit.getOfflinePlayer(rec.playerUuid));
                meta.setDisplayName(color("&d&l#" + (i + 1) + " &f" + rec.playerName));
                meta.setLore(Arrays.asList(
                        color("&7Bitiris Suresi: &a" + String.format(Locale.US, "%.2f sn", rec.durationSeconds)),
                        color("&7Tarih: &e" + rec.dateText),
                        color("&7Durum: &bTamamlanmis Kosu"),
                        "",
                        color("&e▶ Izlemek icin tikla!")
                ));
                head.setItemMeta(meta);
            }
            inv.setItem(slotIndex++, head);
            if (slotIndex % 9 == 8) slotIndex += 2;
        }

        if (sec != null && sec.isConfigurationSection("ogeler.geri-don")) {
            ConfigurationSection back = sec.getConfigurationSection("ogeler.geri-don");
            Material mat = Material.matchMaterial(back.getString("materyal", "BARRIER"));
            List<String> lore = new ArrayList<>();
            for (String l : back.getStringList("aciklama")) lore.add(color(l));
            inv.setItem(back.getInt("slot", 31), createGuiItem(mat != null ? mat : Material.BARRIER, color(back.getString("isim", "&cGeri Don")), lore));
        }

        p.openInventory(inv);
    }

    public void openBlockMenu(Player p) {
        ConfigurationSection sec = getConfig().getConfigurationSection("menuler.blok-menu");
        if (sec == null) return;
        Inventory inv = Bukkit.createInventory(null, sec.getInt("boyut", 27), color(sec.getString("baslik", "&8Blok Secimi")));
        fillGlass(inv, sec.getString("doldurma-esyasi", "GRAY_STAINED_GLASS_PANE"));

        ConfigurationSection opts = sec.getConfigurationSection("secenekler");
        if (opts != null) {
            for (String key : opts.getKeys(false)) {
                ConfigurationSection o = opts.getConfigurationSection(key);
                if (o == null) continue;
                Material mat = Material.matchMaterial(o.getString("materyal", "SANDSTONE"));
                if (mat == null) mat = Material.SANDSTONE;
                List<String> lore = new ArrayList<>();
                for (String l : o.getStringList("aciklama")) lore.add(color(l));
                inv.setItem(o.getInt("slot"), createGuiItem(mat, color(o.getString("isim", key)), lore));
            }
        }
        p.openInventory(inv);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        String viewTitle = e.getView().getTitle();
        String mainTitle = color(getConfig().getString("menuler.ana-menu.baslik", ""));
        String replayTitle = color(getConfig().getString("menuler.replay-menu.baslik", ""));
        String blockTitle = color(getConfig().getString("menuler.blok-menu.baslik", ""));

        if (viewTitle.equals(mainTitle)) {
            e.setCancelled(true);
            ItemStack clicked = e.getCurrentItem();
            if (clicked == null || clicked.getType() == Material.AIR) return;

            int slot = e.getSlot();
            if (slot == getConfig().getInt("menuler.ana-menu.ogeler.ada-sec.slot", 11)) {
                p.closeInventory();
                startNewRunRecording(p);
                p.sendMessage(color(getConfig().getString("genel.prefix") + "&aKopru kosusu baslatildi! Blok koyarak sureyi baslat."));
            } else if (slot == getConfig().getInt("menuler.ana-menu.ogeler.replay-izle.slot", 13)) {
                if (completedReplays.isEmpty()) {
                    p.sendMessage(color(getConfig().getString("genel.prefix") + getConfig().getString("mesajlar.replay-yok")));
                    p.closeInventory();
                } else {
                    openReplayMenu(p);
                }
            } else if (slot == getConfig().getInt("menuler.ana-menu.ogeler.blok-sec.slot", 15)) {
                openBlockMenu(p);
            }
        } else if (viewTitle.equals(replayTitle)) {
            e.setCancelled(true);
            ItemStack clicked = e.getCurrentItem();
            if (clicked == null) return;
            if (clicked.getType() == Material.BARRIER) {
                openMainMenu(p);
                return;
            }
            if (clicked.getType() == Material.PLAYER_HEAD && clicked.hasItemMeta()) {
                String disp = ChatColor.stripColor(clicked.getItemMeta().getDisplayName());
                if (disp.startsWith("#")) {
                    try {
                        int idx = Integer.parseInt(disp.split(" ")[0].substring(1)) - 1;
                        if (idx >= 0 && idx < completedReplays.size()) {
                            p.closeInventory();
                            playReplay(p, completedReplays.get(idx));
                        }
                    } catch (NumberFormatException ignored) {}
                }
            }
        } else if (viewTitle.equals(blockTitle)) {
            e.setCancelled(true);
            ItemStack clicked = e.getCurrentItem();
            if (clicked == null || clicked.getType().name().contains("GLASS_PANE")) return;
            selectedBlocks.put(p.getUniqueId(), clicked.getType());
            p.sendMessage(color(getConfig().getString("genel.prefix") +
                    getConfig().getString("mesajlar.blok-secildi", "").replace("%blok%", clicked.getType().name())));
            p.closeInventory();
        }
    }

    public void startNewRunRecording(Player p) {
        UUID uid = p.getUniqueId();
        runStartTimes.put(uid, System.currentTimeMillis());
        List<Frame> frames = new ArrayList<>();
        activeRecordings.put(uid, frames);

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!p.isOnline() || !activeRecordings.containsKey(uid)) {
                    cancel();
                    return;
                }
                Location loc = p.getLocation();
                frames.add(new Frame(loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ(),
                        loc.getYaw(), loc.getPitch(), p.isSneaking(), p.isSprinting(), null));
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    @EventHandler
    public void onBlockPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        UUID uid = p.getUniqueId();
        if (activeRecordings.containsKey(uid)) {
            Location bLoc = e.getBlock().getLocation();
            activeRecordings.get(uid).add(new Frame(bLoc.getWorld().getName(), bLoc.getX(), bLoc.getY(), bLoc.getZ(),
                    0, 0, p.isSneaking(), p.isSprinting(), e.getBlock().getType()));
        }
    }

    @EventHandler
    public void onPlayerMoveFinishCheck(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        UUID uid = p.getUniqueId();
        if (!activeRecordings.containsKey(uid)) return;

        Material under = p.getLocation().subtract(0, 1, 0).getBlock().getType();
        if (under == Material.GOLD_BLOCK || under == Material.EMERALD_BLOCK) {
            finishRunAndSaveReplay(p);
        }
    }

    public void finishRunAndSaveReplay(Player p) {
        UUID uid = p.getUniqueId();
        List<Frame> recorded = activeRecordings.remove(uid);
        Long start = runStartTimes.remove(uid);
        if (recorded == null || start == null || recorded.isEmpty()) return;

        double duration = (System.currentTimeMillis() - start) / 1000.0;
        lastScores.put(uid, duration);
        if (!bestScores.containsKey(uid) || duration < bestScores.get(uid)) {
            bestScores.put(uid, duration);
        }

        String dateStr = new SimpleDateFormat("dd.MM.yyyy HH:mm").format(new Date());
        ReplayRecord record = new ReplayRecord(uid, p.getName(), duration, dateStr, recorded);
        completedReplays.add(0, record);

        int max = getConfig().getInt("genel.maksimum-replay-sayisi", 10);
        while (completedReplays.size() > max) {
            completedReplays.remove(completedReplays.size() - 1);
        }
        saveReplaysToDisk();
        updatePlayerScoreboard(p);

        p.sendMessage(color(getConfig().getString("genel.prefix") +
                "&aTebrikler! Bitiris suresi: &e" + String.format(Locale.US, "%.2f sn", duration) + " &7(Replay kaydedildi)"));
    }

    private void playReplay(Player viewer, ReplayRecord record) {
        if (activeReplayTasks.contains(viewer.getUniqueId())) {
            viewer.sendMessage(color(getConfig().getString("genel.prefix") + "&cZaten bir replay izliyorsun!"));
            return;
        }
        activeReplayTasks.add(viewer.getUniqueId());

        String startMsg = getConfig().getString("mesajlar.replay-basladi", "")
                .replace("%oyuncu%", record.playerName)
                .replace("%sure%", String.format(Locale.US, "%.2f", record.durationSeconds));
        viewer.sendMessage(color(getConfig().getString("genel.prefix") + startMsg));

        List<Frame> frames = record.frames;
        Frame first = frames.get(0);
        World w = Bukkit.getWorld(first.world);
        if (w == null) w = viewer.getWorld();
        Location startLoc = new Location(w, first.x, first.y, first.z, first.yaw, first.pitch);

        final NPC citizenNpc;
        final ArmorStand fallbackActor;

        if (hasCitizens && getConfig().getBoolean("genel.replay-npc-kullan", true)) {
            citizenNpc = CitizensAPI.getNPCRegistry().createNPC(EntityType.PLAYER, record.playerName);
            SkinTrait skinTrait = citizenNpc.getOrAddTrait(SkinTrait.class);
            skinTrait.setSkinName(record.playerName, true);
            citizenNpc.spawn(startLoc);
            fallbackActor = null;
        } else {
            citizenNpc = null;
            fallbackActor = w.spawn(startLoc, ArmorStand.class, stand -> {
                stand.setVisible(false);
                stand.setGravity(false);
                stand.setBasePlate(false);
                stand.setArms(true);
                stand.setCustomName(color("&b" + record.playerName));
                stand.setCustomNameVisible(true);
                ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                if (head.getItemMeta() instanceof SkullMeta meta) {
                    meta.setOwningPlayer(Bukkit.getOfflinePlayer(record.playerUuid));
                    head.setItemMeta(meta);
                }
                if (stand.getEquipment() != null) {
                    stand.getEquipment().setHelmet(head);
                    stand.getEquipment().setChestplate(new ItemStack(Material.LEATHER_CHESTPLATE));
                }
            });
        }

        final List<Location> placedReplayBlocks = new ArrayList<>();

        new BukkitRunnable() {
            int index = 0;

            @Override
            public void run() {
                if (!viewer.isOnline() || index >= frames.size()) {
                    if (citizenNpc != null) citizenNpc.destroy();
                    if (fallbackActor != null && !fallbackActor.isDead()) fallbackActor.remove();
                    for (Location bLoc : placedReplayBlocks) {
                        bLoc.getBlock().setType(Material.AIR);
                    }
                    activeReplayTasks.remove(viewer.getUniqueId());
                    viewer.sendMessage(color(getConfig().getString("genel.prefix") + getConfig().getString("mesajlar.replay-bitti")));
                    cancel();
                    return;
                }

                Frame f = frames.get(index++);
                World fw = Bukkit.getWorld(f.world);
                if (fw == null) fw = viewer.getWorld();
                Location loc = new Location(fw, f.x, f.y, f.z, f.yaw, f.pitch);

                if (f.placedBlock != null) {
                    loc.getBlock().setType(f.placedBlock);
                    placedReplayBlocks.add(loc);
                    fw.playSound(loc, Sound.BLOCK_STONE_PLACE, 0.8f, 1.0f);
                } else {
                    if (citizenNpc != null && citizenNpc.isSpawned()) {
                        citizenNpc.teleport(loc, PlayerTeleportEvent.TeleportCause.PLUGIN);
                        if (citizenNpc.getEntity() instanceof Player npcPlayer) {
                            npcPlayer.setSneaking(f.sneaking);
                            npcPlayer.setSprinting(f.sprinting);
                        }
                    } else if (fallbackActor != null) {
                        fallbackActor.teleport(loc);
                        fallbackActor.setHeadPose(new org.bukkit.util.EulerAngle(Math.toRadians(f.pitch), 0, 0));
                    }
                }
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) return true;

        if (command.getName().equalsIgnoreCase("setlobby")) {
            Location l = p.getLocation();
            getConfig().set("lobi.dunya", l.getWorld().getName());
            getConfig().set("lobi.x", l.getX());
            getConfig().set("lobi.y", l.getY());
            getConfig().set("lobi.z", l.getZ());
            getConfig().set("lobi.yaw", l.getYaw());
            getConfig().set("lobi.pitch", l.getPitch());
            saveConfig();
            p.sendMessage(color(getConfig().getString("genel.prefix") + getConfig().getString("mesajlar.lobi-ayarlandi")));
            return true;
        }

        if (args.length > 0) {
            if (args[0].equalsIgnoreCase("reload")) {
                reloadConfig();
                p.sendMessage(color(getConfig().getString("genel.prefix") + "&aAyarlar (config.yml) yenilendi!"));
                return true;
            }
            if (args[0].equalsIgnoreCase("replay")) {
                openReplayMenu(p);
                return true;
            }
            if (args[0].equalsIgnoreCase("bitir")) {
                finishRunAndSaveReplay(p);
                return true;
            }
        }

        openMainMenu(p);
        return true;
    }

    private void teleportToLobby(Player p) {
        String wName = getConfig().getString("lobi.dunya");
        if (wName != null && Bukkit.getWorld(wName) != null) {
            Location loc = new Location(
                    Bukkit.getWorld(wName),
                    getConfig().getDouble("lobi.x"),
                    getConfig().getDouble("lobi.y"),
                    getConfig().getDouble("lobi.z"),
                    (float) getConfig().getDouble("lobi.yaw"),
                    (float) getConfig().getDouble("lobi.pitch")
            );
            p.teleport(loc);
        }
    }

    private void fillGlass(Inventory inv, String matName) {
        Material mat = Material.matchMaterial(matName);
        if (mat == null) mat = Material.GRAY_STAINED_GLASS_PANE;
        ItemStack pane = createGuiItem(mat, " ", Collections.emptyList());
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) == null) inv.setItem(i, pane);
        }
    }

    private ItemStack createGuiItem(Material mat, String name, List<String> lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(lore);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            item.setItemMeta(meta);
        }
        return item;
    }

    private String color(String s) {
        return ChatColor.translateAlternateColorCodes('&', s == null ? "" : s);
    }

    private void setupReplaysFile() {
        replaysFile = new File(getDataFolder(), "replays.yml");
        if (!replaysFile.exists()) {
            try {
                replaysFile.getParentFile().mkdirs();
                replaysFile.createNewFile();
            } catch (IOException ignored) {}
        }
        replaysConfig = YamlConfiguration.loadConfiguration(replaysFile);
    }

    private void saveReplaysToDisk() {
        replaysConfig.set("kayitlar", null);
        for (int i = 0; i < completedReplays.size(); i++) {
            ReplayRecord r = completedReplays.get(i);
            String path = "kayitlar." + i;
            replaysConfig.set(path + ".uuid", r.playerUuid.toString());
            replaysConfig.set(path + ".isim", r.playerName);
            replaysConfig.set(path + ".sure", r.durationSeconds);
            replaysConfig.set(path + ".tarih", r.dateText);
            List<String> serializedFrames = new ArrayList<>();
            for (Frame f : r.frames) {
                serializedFrames.add(f.world + ";" + f.x + ";" + f.y + ";" + f.z + ";" + f.yaw + ";" + f.pitch + ";" +
                        f.sneaking + ";" + f.sprinting + ";" + (f.placedBlock != null ? f.placedBlock.name() : "NONE"));
            }
            replaysConfig.set(path + ".kareler", serializedFrames);
        }
        try {
            replaysConfig.save(replaysFile);
        } catch (IOException ignored) {}
    }

    private void loadReplaysFromDisk() {
        completedReplays.clear();
        ConfigurationSection sec = replaysConfig.getConfigurationSection("kayitlar");
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            ConfigurationSection rSec = sec.getConfigurationSection(key);
            if (rSec == null) continue;
            UUID uuid = UUID.fromString(rSec.getString("uuid"));
            String name = rSec.getString("isim");
            double dur = rSec.getDouble("sure");
            String date = rSec.getString("tarih");
            List<Frame> frames = new ArrayList<>();
            for (String line : rSec.getStringList("kareler")) {
                String[] p = line.split(";");
                if (p.length >= 9) {
                    Material b = p[8].equals("NONE") ? null : Material.matchMaterial(p[8]);
                    frames.add(new Frame(p[0], Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]),
                            Float.parseFloat(p[4]), Float.parseFloat(p[5]), Boolean.parseBoolean(p[6]), Boolean.parseBoolean(p[7]), b));
                }
            }
            completedReplays.add(new ReplayRecord(uuid, name, dur, date, frames));
        }
    }

    public static class Frame {
        public final String world;
        public final double x, y, z;
        public final float yaw, pitch;
        public final boolean sneaking, sprinting;
        public final Material placedBlock;

        public Frame(String world, double x, double y, double z, float yaw, float pitch, boolean sneaking, boolean sprinting, Material placedBlock) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.pitch = pitch;
            this.sneaking = sneaking;
            this.sprinting = sprinting;
            this.placedBlock = placedBlock;
        }
    }

    public static class ReplayRecord {
        public final UUID playerUuid;
        public final String playerName;
        public final double durationSeconds;
        public final String dateText;
        public final List<Frame> frames;

        public ReplayRecord(UUID playerUuid, String playerName, double durationSeconds, String dateText, List<Frame> frames) {
            this.playerUuid = playerUuid;
            this.playerName = playerName;
            this.durationSeconds = durationSeconds;
            this.dateText = dateText;
            this.frames = frames;
        }
    }
}
