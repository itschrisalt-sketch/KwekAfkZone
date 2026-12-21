package me.kwek.afkzone;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class AfkZonePlugin extends JavaPlugin implements Listener {
    static final class Session {
        String zone;
        int left, seconds, earned;
        BossBar bar;
        PermissionAttachment kickExempt;
    }

    // insertion order decides which account on a shared IP earns
    final Map<UUID, Session> sessions = new LinkedHashMap<>();
    final Map<UUID, Long> combat = new HashMap<>();
    File zonesFile, dataFile;
    YamlConfiguration zones, data;
    private int ticks;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadFiles();
        getServer().getPluginManager().registerEvents(this, this);
        AfkCommand command = new AfkCommand(this);
        getCommand("afkzone").setExecutor(command);
        getCommand("afkzone").setTabCompleter(command);
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
    }

    @Override
    public void onDisable() {
        for (UUID id : new ArrayList<>(sessions.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) end(p, false);
        }
        save(data, dataFile);
    }

    void loadFiles() {
        zonesFile = new File(getDataFolder(), "zones.yml");
        dataFile = new File(getDataFolder(), "data.yml");
        zones = YamlConfiguration.loadConfiguration(zonesFile);
        data = YamlConfiguration.loadConfiguration(dataFile);
    }

    void save(YamlConfiguration yml, File file) {
        try {
            yml.save(file);
        } catch (IOException e) {
            getLogger().severe("Could not save " + file.getName() + ": " + e.getMessage());
        }
    }

    Component msg(String key, String... pairs) {
        String s = getConfig().getString("messages." + key, key);
        for (int i = 0; i + 1 < pairs.length; i += 2) s = s.replace(pairs[i], pairs[i + 1]);
        return MiniMessage.miniMessage().deserialize(s);
    }

    static String time(int s) {
        if (s >= 3600) return s / 3600 + "h " + s % 3600 / 60 + "m";
        return s / 60 + "m " + s % 60 + "s";
    }

    String zoneAt(Player p) {
        ConfigurationSection all = zones.getConfigurationSection("zones");
        if (all == null) return null;
        for (String name : all.getKeys(false)) {
            ConfigurationSection z = all.getConfigurationSection(name);
            if (!p.getWorld().getName().equals(z.getString("world"))) continue;
            List<Integer> a = z.getIntegerList("min"), b = z.getIntegerList("max");
            int x = p.getLocation().getBlockX(), y = p.getLocation().getBlockY(), zz = p.getLocation().getBlockZ();
            String perm = z.getString("permission", "");
            if (x >= a.get(0) && x <= b.get(0) && y >= a.get(1) && y <= b.get(1) && zz >= a.get(2) && zz <= b.get(2)
                    && (perm.isEmpty() || p.hasPermission(perm))) return name;
        }
        return null;
    }

    boolean isEssentialsAfk(Player p) {
        Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
        if (ess == null) return false;
        try {
            Object user = ess.getClass().getMethod("getUser", UUID.class).invoke(ess, p.getUniqueId());
            return user != null && (boolean) user.getClass().getMethod("isAfk").invoke(user);
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    private boolean inCombat(Player p) {
        return System.currentTimeMillis() < combat.getOrDefault(p.getUniqueId(), 0L);
    }

    private boolean ipTaken(Player p) {
        int max = getConfig().getInt("max-per-ip");
        if (max <= 0 || p.hasPermission("afkzone.bypass.iplimit") || p.getAddress() == null) return false;
        int before = 0;
        for (UUID id : sessions.keySet()) {
            if (id.equals(p.getUniqueId())) break;
            Player other = Bukkit.getPlayer(id);
            if (other != null && other.getAddress() != null
                    && other.getAddress().getAddress().equals(p.getAddress().getAddress())) before++;
        }
        return before >= max;
    }

    private int today(UUID id) {
        String base = "players." + id;
        return LocalDate.now().toString().equals(data.getString(base + ".day")) ? data.getInt(base + ".today") : 0;
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            String zone = p.isDead() || p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE
                    || inCombat(p) ? null : zoneAt(p);
            Session s = sessions.get(p.getUniqueId());
            if (s != null && !s.zone.equals(zone)) {
                end(p, true);
                s = null;
            }
            if (zone == null) continue;
            if (s == null) s = start(p, zone);

            int interval = Math.max(5, zones.getInt("zones." + zone + ".interval", 300));
            int limit = getConfig().getInt("daily-limit");
            if (ipTaken(p)) {
                s.bar.name(msg("ip-limit"));
                continue;
            }
            if (limit > 0 && today(p.getUniqueId()) >= limit) {
                s.bar.name(msg("daily-limit"));
                continue;
            }
            if (!getConfig().getBoolean("require-essentials-afk") || isEssentialsAfk(p)) {
                s.seconds++;
                String base = "players." + p.getUniqueId();
                data.set(base + ".name", p.getName());
                data.set(base + ".seconds", data.getInt(base + ".seconds") + 1);
                if (--s.left <= 0) {
                    reward(p, s);
                    s.left = interval;
                }
            }
            s.bar.name(msg("bossbar", "%time%", time(s.left), "%earned%", String.valueOf(s.earned)));
            s.bar.progress(Math.max(0f, Math.min(1f, 1f - (float) s.left / interval)));
        }
        if (++ticks % 300 == 0) save(data, dataFile);
    }

    private Session start(Player p, String zone) {
        Session s = new Session();
        s.zone = zone;
        s.left = Math.max(5, zones.getInt("zones." + zone + ".interval", 300));
        s.bar = BossBar.bossBar(Component.empty(), 0f, BossBar.Color.PINK, BossBar.Overlay.PROGRESS);
        p.showBossBar(s.bar);
        if (getConfig().getBoolean("prevent-essentials-kick"))
            s.kickExempt = p.addAttachment(this, "essentials.afk.kickexempt", true);
        p.showTitle(Title.title(msg("enter-title"), msg("enter-subtitle")));
        p.playSound(p.getLocation(), getConfig().getString("sounds.enter", ""), 1f, 1f);
        sessions.put(p.getUniqueId(), s);
        return s;
    }

    void end(Player p, boolean tell) {
        Session s = sessions.remove(p.getUniqueId());
        if (s == null) return;
        p.hideBossBar(s.bar);
        if (s.kickExempt != null) p.removeAttachment(s.kickExempt);
        if (tell && s.seconds > 0)
            p.sendMessage(msg("leave", "%time%", time(s.seconds), "%earned%", String.valueOf(s.earned)));
    }

    private void reward(Player p, Session s) {
        int rolls = 1;
        for (int i = 2; i <= 5; i++) if (p.hasPermission("afkzone.multiplier." + i)) rolls = i;
        ConfigurationSection rewards = zones.getConfigurationSection("zones." + s.zone + ".rewards");
        if (rewards == null) return;
        for (int roll = 0; roll < rolls; roll++) {
            for (String key : rewards.getKeys(false)) {
                if (ThreadLocalRandom.current().nextDouble(100) >= rewards.getDouble(key + ".chance", 100)) continue;
                String command = rewards.getString(key + ".command");
                ItemStack item = rewards.getItemStack(key + ".item");
                if (command != null)
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.replace("%player%", p.getName()));
                if (item != null) give(p, item.clone());
            }
        }
        s.earned++;
        String base = "players." + p.getUniqueId();
        int count = today(p.getUniqueId()) + 1;
        data.set(base + ".day", LocalDate.now().toString());
        data.set(base + ".today", count);
        data.set(base + ".rewards", data.getInt(base + ".rewards") + 1);
        p.sendMessage(msg("reward"));
        p.playSound(p.getLocation(), getConfig().getString("sounds.reward", ""), 1f, 1f);
    }

    private void give(Player p, ItemStack item) {
        Collection<ItemStack> leftover = p.getInventory().addItem(item).values();
        if (leftover.isEmpty()) return;
        List<ItemStack> pending = pending(p.getUniqueId());
        pending.addAll(leftover);
        data.set("players." + p.getUniqueId() + ".pending", pending);
        save(data, dataFile);
        p.sendMessage(msg("inventory-full"));
    }

    List<ItemStack> pending(UUID id) {
        List<ItemStack> out = new ArrayList<>();
        for (Object o : data.getList("players." + id + ".pending", new ArrayList<>()))
            if (o instanceof ItemStack i) out.add(i);
        return out;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        end(e.getPlayer(), false);
        save(data, dataFile);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!getConfig().getBoolean("protect-players")) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.KILL || e.getCause() == EntityDamageEvent.DamageCause.VOID) return;
        if (e.getEntity() instanceof Player p && sessions.containsKey(p.getUniqueId())) {
            e.setCancelled(true);
            return;
        }
        if (e instanceof EntityDamageByEntityEvent by) {
            Object source = by.getDamager() instanceof Projectile shot ? shot.getShooter() : by.getDamager();
            if (source instanceof Player attacker && sessions.containsKey(attacker.getUniqueId())) e.setCancelled(true);
        }
    }

    // tag both fighters so a zone can't be used to escape a fight
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCombat(EntityDamageByEntityEvent e) {
        Object source = e.getDamager() instanceof Projectile shot ? shot.getShooter() : e.getDamager();
        if (e.getEntity() instanceof Player victim && source instanceof Player attacker && victim != attacker) {
            long until = System.currentTimeMillis() + getConfig().getInt("combat-seconds") * 1000L;
            combat.put(victim.getUniqueId(), until);
            combat.put(attacker.getUniqueId(), until);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (getConfig().getBoolean("protect-players") && sessions.containsKey(e.getEntity().getUniqueId())
                && e.getFoodLevel() < e.getEntity().getFoodLevel()) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onAfk(PlayerCommandPreprocessEvent e) {
        String zone = getConfig().getString("tp-on-afk-zone", "");
        String typed = e.getMessage().split(" ")[0].toLowerCase(Locale.ROOT);
        if (zone.isEmpty() || !(typed.equals("/afk") || typed.equals("/eafk") || typed.equals("/essentials:afk"))) return;
        Player p = e.getPlayer();
        if (!isEssentialsAfk(p) && !inCombat(p)) AfkCommand.teleport(this, p, zone);
    }

    @EventHandler
    public void onWand(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null || !p.hasPermission("afkzone.admin")) return;
        ItemStack item = e.getItem();
        if (item == null || !item.hasItemMeta()
                || !item.getItemMeta().getPersistentDataContainer().has(AfkCommand.wandKey(this))) return;
        int corner = e.getAction() == Action.LEFT_CLICK_BLOCK ? 0 : 1;
        AfkCommand.select(p, corner, e.getClickedBlock().getLocation());
        e.setCancelled(true);
    }
}
