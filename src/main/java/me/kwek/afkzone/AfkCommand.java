package me.kwek.afkzone;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

final class AfkCommand implements TabExecutor {
    private static final Map<UUID, Location[]> SELECTIONS = new HashMap<>();
    private final AfkZonePlugin plugin;

    AfkCommand(AfkZonePlugin plugin) { this.plugin = plugin; }

    static NamespacedKey wandKey(AfkZonePlugin plugin) { return new NamespacedKey(plugin, "wand"); }

    static void select(Player p, int corner, Location at) {
        SELECTIONS.computeIfAbsent(p.getUniqueId(), k -> new Location[2])[corner] = at;
        say(p, "Position " + (corner + 1) + " set: " + at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ());
    }

    private static void say(CommandSender to, String text) {
        to.sendMessage(Component.text(text, NamedTextColor.YELLOW));
    }

    static void teleport(AfkZonePlugin plugin, Player p, String zone) {
        Location spawn = plugin.zones.getLocation("zones." + zone + ".spawn");
        if (spawn == null || spawn.getWorld() == null) {
            say(p, "That zone has no spawn yet.");
            return;
        }
        String perm = plugin.zones.getString("zones." + zone + ".permission", "");
        if (!perm.isEmpty() && !p.hasPermission(perm)) {
            say(p, "You can't use that zone.");
            return;
        }
        p.teleport(spawn);
    }

    private Set<String> zoneNames() {
        ConfigurationSection all = plugin.zones.getConfigurationSection("zones");
        return all == null ? Set.of() : all.getKeys(false);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "tp" -> {
                if (!(sender instanceof Player p)) return true;
                String zone = args.length > 1 ? args[1] : zoneNames().stream().findFirst().orElse(null);
                if (zone == null || !zoneNames().contains(zone)) say(p, "No such zone.");
                else if (System.currentTimeMillis() < plugin.combat.getOrDefault(p.getUniqueId(), 0L)) say(p, "You're in combat!");
                else teleport(plugin, p, zone);
            }
            case "stats" -> {
                if (!(sender instanceof Player p)) return true;
                String base = "players." + p.getUniqueId();
                p.sendMessage(plugin.msg("stats", "%time%", AfkZonePlugin.time(plugin.data.getInt(base + ".seconds")),
                        "%earned%", String.valueOf(plugin.data.getInt(base + ".rewards"))));
            }
            case "top" -> top(sender);
            case "claim" -> {
                if (sender instanceof Player p) claim(p);
            }
            case "help" -> {
                sender.sendMessage(plugin.msg("help"));
                if (sender.hasPermission("afkzone.admin"))
                    say(sender, "Admin: wand, create, delete, list, setspawn, interval, permission, rewards, addcmd, additem, delreward, reload");
            }
            default -> {
                if (!sender.hasPermission("afkzone.admin")) say(sender, "No permission.");
                else admin(sender, sub, args);
            }
        }
        return true;
    }

    private void top(CommandSender sender) {
        ConfigurationSection players = plugin.data.getConfigurationSection("players");
        if (players == null) {
            say(sender, "No stats yet.");
            return;
        }
        List<String> ids = new ArrayList<>(players.getKeys(false));
        ids.sort(Comparator.comparingInt((String id) -> players.getInt(id + ".seconds")).reversed());
        say(sender, "Top AFKers:");
        for (int i = 0; i < Math.min(10, ids.size()); i++)
            say(sender, (i + 1) + ". " + players.getString(ids.get(i) + ".name", "?") + " - "
                    + AfkZonePlugin.time(players.getInt(ids.get(i) + ".seconds")));
    }

    private void claim(Player p) {
        List<ItemStack> left = new ArrayList<>();
        int claimed = 0;
        for (ItemStack item : plugin.pending(p.getUniqueId())) {
            Collection<ItemStack> rest = p.getInventory().addItem(item.clone()).values();
            if (rest.isEmpty()) claimed++;
            left.addAll(rest);
        }
        plugin.data.set("players." + p.getUniqueId() + ".pending", left);
        plugin.save(plugin.data, plugin.dataFile);
        p.sendMessage(plugin.msg("claimed", "%earned%", String.valueOf(claimed), "%left%", String.valueOf(left.size())));
    }

    private void admin(CommandSender sender, String sub, String[] args) {
        if (sub.equals("reload")) {
            plugin.save(plugin.data, plugin.dataFile);
            plugin.reloadConfig();
            plugin.loadFiles();
            say(sender, "Reloaded.");
            return;
        }
        if (sub.equals("list")) {
            say(sender, "Zones: " + String.join(", ", zoneNames()));
            return;
        }
        if (sub.equals("wand")) {
            if (!(sender instanceof Player p)) return;
            ItemStack wand = new ItemStack(Material.BLAZE_ROD);
            ItemMeta meta = wand.getItemMeta();
            meta.displayName(Component.text("AFK Zone Wand", NamedTextColor.LIGHT_PURPLE));
            meta.getPersistentDataContainer().set(wandKey(plugin), PersistentDataType.BYTE, (byte) 1);
            wand.setItemMeta(meta);
            p.getInventory().addItem(wand);
            say(p, "Left click = corner 1, right click = corner 2.");
            return;
        }
        if (args.length < 2) {
            say(sender, "Usage: /afkzone " + sub + " <zone> ...");
            return;
        }
        String name = args[1];
        String path = "zones." + name;
        if (sub.equals("create")) {
            if (!(sender instanceof Player p)) return;
            Location[] sel = SELECTIONS.get(p.getUniqueId());
            if (sel == null || sel[0] == null || sel[1] == null || !sel[0].getWorld().equals(sel[1].getWorld())) {
                say(p, "Select both corners in the same world first (/afkzone wand).");
                return;
            }
            if (!name.matches("[A-Za-z0-9_-]+") || zoneNames().contains(name)) {
                say(p, "Use a new name with letters, numbers, _ or -.");
                return;
            }
            World world = sel[0].getWorld();
            plugin.zones.set(path + ".world", world.getName());
            plugin.zones.set(path + ".min", List.of(Math.min(sel[0].getBlockX(), sel[1].getBlockX()),
                    Math.min(sel[0].getBlockY(), sel[1].getBlockY()), Math.min(sel[0].getBlockZ(), sel[1].getBlockZ())));
            // +3 height so clicking only the floor still covers a standing player
            plugin.zones.set(path + ".max", List.of(Math.max(sel[0].getBlockX(), sel[1].getBlockX()),
                    Math.max(sel[0].getBlockY(), sel[1].getBlockY()) + 3, Math.max(sel[0].getBlockZ(), sel[1].getBlockZ())));
            plugin.zones.set(path + ".interval", plugin.getConfig().getInt("default-interval", 300));
            plugin.zones.set(path + ".spawn", p.getLocation());
            ConfigurationSection defaults = plugin.getConfig().getConfigurationSection("default-rewards");
            if (defaults != null)
                for (String key : defaults.getKeys(false)) {
                    plugin.zones.set(path + ".rewards." + key + ".chance", defaults.getDouble(key + ".chance"));
                    plugin.zones.set(path + ".rewards." + key + ".command", defaults.getString(key + ".command"));
                }
        } else if (!zoneNames().contains(name)) {
            say(sender, "No such zone.");
            return;
        } else if (sub.equals("delete")) {
            plugin.zones.set(path, null);
        } else if (sub.equals("setspawn") && sender instanceof Player p) {
            plugin.zones.set(path + ".spawn", p.getLocation());
        } else if (sub.equals("permission")) {
            plugin.zones.set(path + ".permission", args.length > 2 ? args[2] : null);
        } else if (sub.equals("rewards")) {
            ConfigurationSection r = plugin.zones.getConfigurationSection(path + ".rewards");
            if (r != null)
                for (String key : r.getKeys(false)) {
                    ItemStack item = r.getItemStack(key + ".item");
                    say(sender, key + " (" + r.getDouble(key + ".chance") + "%): "
                            + (item != null ? item.getAmount() + "x " + item.getType() : r.getString(key + ".command")));
                }
            return;
        } else if (sub.equals("delreward") && args.length > 2) {
            plugin.zones.set(path + ".rewards." + args[2], null);
        } else if (sub.equals("interval") && args.length > 2 && number(args[2]) >= 5) {
            plugin.zones.set(path + ".interval", (int) number(args[2]));
        } else if ((sub.equals("addcmd") && args.length > 3 || sub.equals("additem") && args.length > 2)
                && number(args[2]) > 0 && number(args[2]) <= 100) {
            String id = path + ".rewards.r" + Long.toString(System.currentTimeMillis(), 36);
            if (sub.equals("addcmd")) {
                String text = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
                plugin.zones.set(id + ".command", text.startsWith("/") ? text.substring(1) : text);
            } else {
                if (!(sender instanceof Player p) || p.getInventory().getItemInMainHand().getType().isAir()) {
                    say(sender, "Hold the reward item in your hand.");
                    return;
                }
                plugin.zones.set(id + ".item", p.getInventory().getItemInMainHand().clone());
            }
            plugin.zones.set(id + ".chance", number(args[2]));
        } else {
            say(sender, "Wrong usage, check the README.");
            return;
        }
        plugin.save(plugin.zones, plugin.zonesFile);
        say(sender, "Done: " + sub + " " + name);
    }

    private static double number(String s) {
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            options.addAll(List.of("tp", "stats", "top", "claim"));
            if (sender.hasPermission("afkzone.admin"))
                options.addAll(List.of("wand", "create", "delete", "list", "setspawn", "interval", "permission",
                        "rewards", "addcmd", "additem", "delreward", "reload"));
        } else if (args.length == 2) {
            options.addAll(zoneNames());
        }
        options.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(args[args.length - 1].toLowerCase(Locale.ROOT)));
        return options;
    }
}
