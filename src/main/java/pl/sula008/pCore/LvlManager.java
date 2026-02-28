package pl.sula008.pCore;

import me.clip.placeholderapi.PlaceholderAPI;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;


import java.io.File;
import java.sql.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.stream.Collectors;

public class LvlManager implements Listener, CommandExecutor, TabCompleter {

    private final pCore core;
    private final Map<Material, Double> baseXP = new HashMap<>();
    private final Set<String> placedBlocks = Collections.synchronizedSet(new HashSet<>());
    private final Map<Integer, RewardData> levelRewards = new TreeMap<>();
    private final Map<Integer, BonusEffect> allBonusEffects = new HashMap<>();
    private final NamespacedKey ratatajKey;
    private String prefix;
    private FileConfiguration lvlConfig;
    private File lvlConfigFile;
    // DODANE:
    private FileConfiguration pomocConfig;
    private File pomocConfigFile;

    public LvlManager(pCore core) {
        this.core = core;
        createLvlConfig();
        this.ratatajKey = new NamespacedKey(core, "ratataj_item");
        // DODANE:
        createPomocConfig();
        loadPluginData();
        loadPlacedBlocks();
    }

    private void createLvlConfig() {
        lvlConfigFile = new File(core.getDataFolder(), "config-lvl.yml");
        if (!lvlConfigFile.exists()) {
            core.saveResource("config-lvl.yml", false);
        }
        lvlConfig = YamlConfiguration.loadConfiguration(lvlConfigFile);
    }

    // DODANE:
    private void createPomocConfig() {
        pomocConfigFile = new File(core.getDataFolder(), "config-pomoc.yml");
        if (!pomocConfigFile.exists()) {
            core.saveResource("config-pomoc.yml", false);
        }
        pomocConfig = YamlConfiguration.loadConfiguration(pomocConfigFile);
    }

    private void loadPlacedBlocks() {
        try (Statement s = core.getSql().createStatement();
             ResultSet rs = s.executeQuery("SELECT location FROM placed_blocks")) {
            while (rs.next()) placedBlocks.add(rs.getString("location"));
        } catch (SQLException e) { e.printStackTrace(); }
    }

    public void loadPluginData() {
        lvlConfig = YamlConfiguration.loadConfiguration(lvlConfigFile);
        // DODANE:
        pomocConfig = YamlConfiguration.loadConfiguration(pomocConfigFile);

        prefix = ChatColor.translateAlternateColorCodes('&', lvlConfig.getString("settings.prefix", "&7[&6pCore&7] "));
        levelRewards.clear();
        allBonusEffects.clear();
        baseXP.clear();

        ConfigurationSection rewardsSec = lvlConfig.getConfigurationSection("rewards");
        if (rewardsSec != null) {
            for (String key : rewardsSec.getKeys(false)) {
                try {
                    int lvl = Integer.parseInt(key);
                    ConfigurationSection s = rewardsSec.getConfigurationSection(key);
                    List<ItemStack> items = new ArrayList<>();
                    for (String ri : s.getStringList("items")) {
                        if (ri == null || ri.equalsIgnoreCase("none") || ri.isEmpty()) continue;
                        String[] p = ri.split(";");
                        items.add(new ItemStack(Material.valueOf(p[0].toUpperCase()), Integer.parseInt(p[1])));
                    }
                    List<BonusEffect> effects = new ArrayList<>();
                    for (String re : s.getStringList("effects")) {
                        if (re == null || re.equalsIgnoreCase("none") || re.isEmpty()) continue;
                        String[] p = re.split(";");
                        BonusEffect be = new BonusEffect(PotionEffectType.getByName(p[0].toUpperCase()), Integer.parseInt(p[1]), Integer.parseInt(p[2]), ChatColor.translateAlternateColorCodes('&', p[3]), lvl);
                        effects.add(be);
                        allBonusEffects.put(be.slot, be);
                    }
                    levelRewards.put(lvl, new RewardData(ChatColor.translateAlternateColorCodes('&', s.getString("name")), items, s.getDouble("money"), effects));
                } catch (Exception e) { core.getLogger().warning("Blad poziomu: " + key); }
            }
        }

        ConfigurationSection ores = lvlConfig.getConfigurationSection("ores");
        if (ores != null) {
            for (String key : ores.getKeys(false)) {
                try { baseXP.put(Material.valueOf(key.toUpperCase()), ores.getDouble(key)); }
                catch (Exception e) { core.getLogger().warning("Blad rudy: " + key); }
            }
        }
    }

    private String c(Player p, String path) {
        String msg = lvlConfig.getString(path, "&cError: " + path);
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI") && p != null) {
            msg = PlaceholderAPI.setPlaceholders(p, msg);
        }
        return ChatColor.translateAlternateColorCodes('&', msg);
    }

    private String c(String path) {
        return ChatColor.translateAlternateColorCodes('&', lvlConfig.getString(path, "&cError: " + path));
    }

    private boolean isCorrectTool(Material tool, Material block) {
        String tName = tool.name();
        if (!tName.endsWith("_PICKAXE")) return false;
        String bName = block.name();
        if (bName.contains("IRON_ORE") || bName.contains("LAPIS_ORE") || bName.contains("COPPER_ORE")) return !tName.startsWith("WOODEN") && !tName.startsWith("GOLDEN");
        if (bName.contains("DIAMOND_ORE") || bName.contains("EMERALD_ORE") || bName.contains("GOLD_ORE") || bName.contains("REDSTONE_ORE")) return tName.startsWith("IRON") || tName.startsWith("DIAMOND") || tName.startsWith("NETHERITE");
        if (block == Material.OBSIDIAN || block == Material.CRYING_OBSIDIAN || block == Material.ANCIENT_DEBRIS) return tName.startsWith("DIAMOND") || tName.startsWith("NETHERITE");
        return true;
    }

    @EventHandler
    public void onMine(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Material m = e.getBlock().getType();
        if (!baseXP.containsKey(m)) return;

        if (!isCorrectTool(p.getInventory().getItemInMainHand().getType(), m)) {
            p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(c(p, "messages.wrong-tool")));
            return;
        }

        if (placedBlocks.contains(serializeLoc(e.getBlock().getLocation()))) return;
        if (p.getInventory().getItemInMainHand().containsEnchantment(Enchantment.SILK_TOUCH)) return;

        pCore.PlayerData d = core.getCache().get(p.getUniqueId());
        if (d == null) return;

        double xp = baseXP.get(m);
        if (p.hasPermission("rp.vip")) xp *= lvlConfig.getDouble("settings.vip-multiplier", 1.1);
        d.xp += xp;

        double used = 0;
        for (int i = 1; i < d.lvl; i++) used += calculateExtoForLevel(i);

        boolean leveledUp = false;
        while (d.xp - used >= d.exto) {
            used += d.exto;
            d.lvl++;
            d.exto = calculateExtoForLevel(d.lvl);
            handleLevelUp(p, d);
            leveledUp = true;
        }

        if (leveledUp) {
            savePlayerData(p.getUniqueId(), false);
            core.updateTab(p, d);
        }

        String actionMsg = c(p, "messages.actionbar-xp")
                .replace("%xp%", String.format("%.1f", xp))
                .replace("%total%", String.valueOf((int)d.xp));
        p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(actionMsg));
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String l, String[] a) {
        // DODANO: Komenda /pomoc
        if (cmd.getName().equalsIgnoreCase("pomoc")) {
            for (String line : pomocConfig.getStringList("pomoc-wiadomosc")) {
                s.sendMessage(ChatColor.translateAlternateColorCodes('&', line));
            }
            return true;
        }

        if (cmd.getName().equalsIgnoreCase("pcore")) {
            if (!s.hasPermission("pcore.admin")) {
                s.sendMessage(prefix + color("&cMasz za małe uprawnienia!"));
                return true;
            }
            if (a.length == 0) {
                s.sendMessage(color("&6&lpCore &8- &7System Zarządzania"));
                s.sendMessage(color("&e/pcore reload &8- &7Przeładowuje konfigurację"));
                s.sendMessage(color("&e/pcore setlvl <nick> <lvl> &8- &7Ustawia poziom gracza"));
                return true;
            }
            if (a[0].equalsIgnoreCase("reload")) {
                core.reloadConfig();
                loadPluginData();
                s.sendMessage(prefix + color("&aWszystkie konfiguracje pCore zostały przeładowane!"));
                return true;
            }
            if (a[0].equalsIgnoreCase("setlvl")) {
                if (a.length < 3) {
                    s.sendMessage(prefix + color("&cPoprawne użycie: /pcore setlvl <nick> <lvl>"));
                    return true;
                }
                Player target = Bukkit.getPlayer(a[1]);
                if (target == null) {
                    s.sendMessage(prefix + color("&cGracz jest offline!"));
                    return true;
                }
                try {
                    int newLvl = Integer.parseInt(a[2]);
                    if (newLvl < 1) newLvl = 1;

                    pCore.PlayerData d = core.getCache().get(target.getUniqueId());
                    if (d != null) {
                        d.lvl = newLvl;
                        double totalXpNeeded = 0;
                        for (int i = 1; i < newLvl; i++) {
                            totalXpNeeded += calculateExtoForLevel(i);
                        }
                        d.xp = totalXpNeeded;
                        d.exto = calculateExtoForLevel(newLvl);

                        savePlayerData(target.getUniqueId(), false);
                        core.updateTab(target, d);
                        s.sendMessage(prefix + color("&7Ustawiono poziom &e" + newLvl + " &7dla gracza &6" + target.getName()));
                        target.sendMessage(prefix + color("&7Administrator ustawił Twój poziom na &e" + newLvl));
                    }
                } catch (NumberFormatException e) {
                    s.sendMessage(prefix + color("&cPoziom musi być liczbą!"));
                }
                return true;
            }
            if (a[0].equalsIgnoreCase("daj")) {
                if (a.length < 2) {
                    s.sendMessage(prefix + color("&cPoprawne użycie: /pcore daj <nick>"));
                    return true;
                }
                Player target = Bukkit.getPlayer(a[1]);
                if (target == null) {
                    s.sendMessage(prefix + color("&cGracz jest offline!"));
                    return true;
                }

                // Wywołujemy metodę z klasy RatatajHandler
                target.getInventory().addItem(RatatajHandler.getRatataj());
                s.sendMessage(prefix + color("&7Wreczono &6Ratataja &7graczowi &e" + target.getName()));
                return true;
            }
        }

        if (!(s instanceof Player)) return true;
        Player p = (Player) s;

        if (cmd.getName().equalsIgnoreCase("lvl")) {
            if (a.length == 0) { showLevelInfo(p, p); return true; }
            switch (a[0].toLowerCase()) {
                case "help": showHelp(p); break;
                case "bonus": openBonusMenu(p); break;
                case "odbierz": openStorageMenu(p); break;
                case "top": showTop(p); break;
                default:
                    Player target = Bukkit.getPlayer(a[0]);
                    if (target != null) showLevelInfo(p, target);
                    else s.sendMessage(prefix + c(p, "messages.player-not-found"));
                    break;
            }
            return true;
        }
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String l, String[] a) {
        if (cmd.getName().equalsIgnoreCase("pcore")) {
            if (!s.hasPermission("pcore.admin")) return Collections.emptyList();
            if (a.length == 1) {
                return Arrays.asList("reload", "setlvl", "daj").stream()
                        .filter(opt -> opt.startsWith(a[0].toLowerCase()))
                        .collect(Collectors.toList());
            }

            if (a.length == 2 && a[0].equalsIgnoreCase("daj")) {
                return null; // To podpowie nicki graczy online
            }
            if (a.length == 2 && a[0].equalsIgnoreCase("setlvl")) {
                return null;
            }
            if (a.length == 3 && a[0].equalsIgnoreCase("setlvl")) {
                return Arrays.asList("1", "10", "20", "50", "100");
            }
        }
        if (cmd.getName().equalsIgnoreCase("lvl")) {
            if (a.length == 1) {
                List<String> opts = new ArrayList<>(Arrays.asList("help", "bonus", "odbierz", "top"));
                for(Player online : Bukkit.getOnlinePlayers()) opts.add(online.getName());
                return opts.stream().filter(opt -> opt.toLowerCase().startsWith(a[0].toLowerCase())).collect(Collectors.toList());
            }
        }
        return Collections.emptyList();
    }

    private void showLevelInfo(Player viewer, Player target) {
        pCore.PlayerData d = core.getCache().get(target.getUniqueId());
        if (d == null) return;
        double used = 0; for (int i = 1; i < d.lvl; i++) used += calculateExtoForLevel(i);
        double prog = d.xp - used;
        int perc = (int) ((prog / d.exto) * 100);

        for (String line : lvlConfig.getStringList("messages.stats-format")) {
            String formatted = line
                    .replace("%prefix%", prefix)
                    .replace("%player%", target.getName())
                    .replace("%lvl%", String.valueOf(d.lvl))
                    .replace("%total%", String.format("%.1f", d.xp))
                    .replace("%prog%", String.valueOf((int)prog))
                    .replace("%exto%", String.valueOf((int)d.exto))
                    .replace("%perc%", String.valueOf(perc));

            if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                formatted = PlaceholderAPI.setPlaceholders(target, formatted);
            }

            viewer.sendMessage(ChatColor.translateAlternateColorCodes('&', formatted));
        }
    }

    private void showHelp(Player p) {
        p.sendMessage(c(p, "messages.help.header").replace("%prefix%", prefix));
        p.sendMessage(c(p, "messages.help.stats"));
        p.sendMessage(c(p, "messages.help.bonus"));
        p.sendMessage(c(p, "messages.help.claim"));
        p.sendMessage(c(p, "messages.help.top"));
        p.sendMessage(c(p, "messages.help.rewards-title"));

        for (Map.Entry<Integer, RewardData> entry : levelRewards.entrySet()) {
            RewardData rd = entry.getValue();
            TextComponent message = new TextComponent(c(p, "messages.help.reward-list-prefix").replace("%req_lvl%", String.valueOf(entry.getKey())));
            TextComponent rewardName = new TextComponent(ChatColor.translateAlternateColorCodes('&', "&f" + rd.name));

            StringBuilder tooltip = new StringBuilder(c(p, "messages.help.hover.header") + "\n");
            if (rd.money > 0) tooltip.append(c(p, "messages.help.hover.money").replace("%money%", String.valueOf(rd.money))).append("\n");
            if (!rd.items.isEmpty()) {
                tooltip.append(c(p, "messages.help.hover.items-title")).append("\n");
                for (ItemStack is : rd.items) tooltip.append(c(p, "messages.help.hover.item-format").replace("%amt%", String.valueOf(is.getAmount())).replace("%item%", is.getType().name())).append("\n");
            }
            if (!rd.effects.isEmpty()) {
                tooltip.append(c(p, "messages.help.hover.bonus-title")).append("\n");
                for (BonusEffect be : rd.effects) tooltip.append(c(p, "messages.help.hover.bonus-format").replace("%bonus%", be.displayName)).append("\n");
            }

            rewardName.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ComponentBuilder(tooltip.toString()).create()));
            message.addExtra(rewardName);
            p.spigot().sendMessage(message);
        }
    }

    private void handleLevelUp(Player player, pCore.PlayerData data) {
        player.sendTitle(c(player, "messages.levelup.title"), c(player, "messages.levelup.subtitle").replace("%lvl%", String.valueOf(data.lvl)), 10, 40, 10);
        spawnFirework(player.getLocation());
        if (levelRewards.containsKey(data.lvl)) {
            RewardData rd = levelRewards.get(data.lvl);
            player.sendMessage(prefix + c(player, "messages.levelup.reward-msg"));
            if (core.getEcon() != null && rd.money > 0) {
                core.getEcon().depositPlayer(player, rd.money);
                player.sendMessage(c(player, "messages.levelup.money-receive").replace("%money%", String.valueOf(rd.money)));
            }
            for (ItemStack is : rd.items) addItemToStorage(player.getUniqueId(), is.getType().name(), is.getAmount());
        }
    }

    private void openBonusMenu(Player p) {
        Inventory inv = Bukkit.createInventory(null, 27, c(p, "messages.gui.bonus-title"));
        pCore.PlayerData data = core.getCache().get(p.getUniqueId());
        for (BonusEffect be : allBonusEffects.values()) {
            boolean unl = data.lvl >= be.reqLvl;
            ItemStack item = new ItemStack(unl ? Material.LIME_STAINED_GLASS_PANE : Material.RED_STAINED_GLASS_PANE);
            ItemMeta m = item.getItemMeta();
            m.setDisplayName(c(p, "messages.gui.bonus-item-name").replace("%bonus%", be.displayName).replace("%status%", unl ? c(p, "messages.gui.status-unlocked") : c(p, "messages.gui.status-locked")));
            m.setLore(Arrays.asList(c(p, "messages.gui.bonus-req").replace("%req_lvl%", String.valueOf(be.reqLvl)), unl ? c(p, "messages.gui.bonus-click-toggle") : c(p, "messages.gui.bonus-click-locked")));
            item.setItemMeta(m);
            inv.setItem(be.slot, item);
        }
        p.openInventory(inv);
    }

    private void showTop(Player p) {
        for (Player online : Bukkit.getOnlinePlayers()) savePlayerData(online.getUniqueId(), false);

        Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
            try (PreparedStatement ps = core.getSql().prepareStatement("SELECT uuid, lvl FROM players ORDER BY lvl DESC, xp DESC LIMIT 10")) {
                ResultSet rs = ps.executeQuery();
                p.sendMessage(c(p, "messages.top.header"));
                int i = 1;
                while (rs.next()) {
                    String name = Bukkit.getOfflinePlayer(UUID.fromString(rs.getString("uuid"))).getName();
                    if (name == null) name = "Nieznany";

                    TextComponent line = new TextComponent(c(p, "messages.top.format")
                            .replace("%pos%", String.valueOf(i++))
                            .replace("%player%", name)
                            .replace("%lvl%", String.valueOf(rs.getInt("lvl"))));

                    line.setClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, name));
                    p.spigot().sendMessage(line);
                }
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    private void openStorageMenu(Player p) {
        Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
            try (PreparedStatement ps = core.getSql().prepareStatement("SELECT material, amount FROM storage WHERE uuid = ?")) {
                ps.setString(1, p.getUniqueId().toString());
                ResultSet rs = ps.executeQuery();
                List<ItemStack> items = new ArrayList<>();
                while (rs.next()) items.add(new ItemStack(Material.valueOf(rs.getString("material")), rs.getInt("amount")));
                Bukkit.getScheduler().runTask(core, () -> {
                    if (items.isEmpty()) { p.sendMessage(prefix + c(p, "messages.storage-empty")); return; }
                    Inventory inv = Bukkit.createInventory(null, 27, c(p, "messages.gui.storage-title"));
                    for (ItemStack item : items) inv.addItem(item);
                    p.openInventory(inv);
                });
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    private void addItemToStorage(UUID u, String mat, int amt) {
        Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
            try (PreparedStatement ps = core.getSql().prepareStatement("INSERT INTO storage (uuid, material, amount) VALUES (?, ?, ?)")) {
                ps.setString(1, u.toString()); ps.setString(2, mat); ps.setInt(3, amt); ps.executeUpdate();
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        if (e.getView().getTitle().equals(c("messages.gui.bonus-title"))) {
            e.setCancelled(true);
            BonusEffect be = allBonusEffects.get(e.getSlot());
            if (be == null) return;
            Player p = (Player) e.getWhoClicked();
            if (core.getCache().get(p.getUniqueId()).lvl < be.reqLvl) return;
            if (p.hasPotionEffect(be.type)) p.removePotionEffect(be.type);
            else p.addPotionEffect(new PotionEffect(be.type, Integer.MAX_VALUE, be.amp, false, false));
            openBonusMenu(p);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent e) {
        if (!e.getView().getTitle().equals(c("messages.gui.storage-title"))) return;
        Player p = (Player) e.getPlayer();
        Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
            try {
                PreparedStatement del = core.getSql().prepareStatement("DELETE FROM storage WHERE uuid = ?");
                del.setString(1, p.getUniqueId().toString()); del.executeUpdate();
                PreparedStatement ins = core.getSql().prepareStatement("INSERT INTO storage (uuid, material, amount) VALUES (?, ?, ?)");
                for (ItemStack is : e.getInventory().getContents()) {
                    if (is != null && is.getType() != Material.AIR) {
                        ins.setString(1, p.getUniqueId().toString()); ins.setString(2, is.getType().name()); ins.setInt(3, is.getAmount()); ins.executeUpdate();
                    }
                }
            } catch (SQLException ex) { ex.printStackTrace(); }
        });
    }

    @EventHandler public void onPlace(BlockPlaceEvent e) {
        if (baseXP.containsKey(e.getBlock().getType())) {
            String loc = serializeLoc(e.getBlock().getLocation());
            placedBlocks.add(loc);
            Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
                try (PreparedStatement ps = core.getSql().prepareStatement("INSERT OR IGNORE INTO placed_blocks (location) VALUES (?)")) {
                    ps.setString(1, loc); ps.executeUpdate();
                } catch (SQLException ex) { ex.printStackTrace(); }
            });
        }
    }

    @EventHandler public void onDmg(EntityDamageByEntityEvent e) { if (e.getDamager() instanceof Firework) e.setCancelled(true); }

    public void savePlayerData(UUID u, boolean remove) {
        pCore.PlayerData d = remove ? core.getCache().remove(u) : core.getCache().get(u);
        if (d == null) return;
        Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
            try (PreparedStatement ps = core.getSql().prepareStatement("INSERT INTO players (uuid, xp, lvl, exto, female) VALUES (?, ?, ?, ?, ?) ON CONFLICT(uuid) DO UPDATE SET xp=excluded.xp, lvl=excluded.lvl, exto=excluded.exto, female=excluded.female")) {
                ps.setString(1, u.toString()); ps.setDouble(2, d.xp); ps.setInt(3, d.lvl); ps.setDouble(4, d.exto); ps.setInt(5, d.isFemale ? 1 : 0); ps.executeUpdate();
            } catch (SQLException ex) { ex.printStackTrace(); }
        });
    }

    private double calculateExtoForLevel(int l) {
        double base = lvlConfig.getDouble("settings.xp-per-level-base", 75.0);
        return ((l / 4.0) + base * Math.pow(2, l / 7.0)) * 0.5;
    }

    private String color(String s) {
        return s == null ? "" : ChatColor.translateAlternateColorCodes('&', s);
    }

    private String serializeLoc(Location l) { return l.getWorld().getName() + ":" + l.getBlockX() + ":" + l.getBlockY() + ":" + l.getBlockZ(); }
    private void spawnFirework(Location l) { Firework fw = l.getWorld().spawn(l, Firework.class); FireworkMeta m = fw.getFireworkMeta(); m.addEffect(FireworkEffect.builder().withColor(Color.YELLOW).build()); fw.setFireworkMeta(m); }

    private static class RewardData { String name; List<ItemStack> items; double money; List<BonusEffect> effects; RewardData(String n, List<ItemStack> i, double m, List<BonusEffect> e) { name=n; items=i; money=m; effects=e; } }
    private static class BonusEffect { PotionEffectType type; int slot, amp, reqLvl; String displayName; BonusEffect(PotionEffectType t, int s, int a, String d, int r) { type=t; slot=s; amp=a; displayName=d; reqLvl=r; } }
}